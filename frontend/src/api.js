// Larger files are sent in parts.
const maxSinglePutSize = 10 * 1024 * 1024;
const maxFileSize = 100 * 1024 * 1024;
// Unfinished multipart uploads by file, so trying again only sends the missing parts.
const unfinished = new WeakMap();
// Download links from the server work for 5 minutes, so reuse them for a little less.
const urlLifetime = 4 * 60 * 1000;
const urls = new Map();

// Calls the server with the token that proves the request came from this page.
export async function request(path, options = {}) {
  const token = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1];
  const headers = { ...options.headers };
  if (token) headers['X-XSRF-TOKEN'] = decodeURIComponent(token);
  const response = await fetch(`/api${path}`, { ...options, headers });
  // The session ended, so go back to the login form.
  if (response.status === 401) window.dispatchEvent(new Event('signed-out'));
  return response;
}

export async function listFiles() {
  const response = await request('/files');
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}

// keepalive lets the request finish even if the page is being closed.
export async function deleteFile(key) {
  const response = await request(`/files?key=${encodeURIComponent(key)}`, { method: 'DELETE', keepalive: true });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
}

export async function getFileUrl(key) {
  const saved = urls.get(key);
  if (saved && Date.now() - saved.time < urlLifetime) return saved.url;
  const response = await request(`/files/download-url?key=${encodeURIComponent(key)}`);
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  const { url } = await response.json();
  urls.set(key, { url, time: Date.now() });
  return url;
}

// XMLHttpRequest is used because fetch has no upload progress.
function sendToStorage(url, file, contentType, onProgress, signal) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', url);
    xhr.setRequestHeader('Content-Type', contentType);
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress(event.loaded / event.total * 100);
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) resolve();
      else reject(new Error(`Upload failed (HTTP ${xhr.status})`));
    };
    xhr.onerror = () => reject(new Error('Could not reach storage'));
    xhr.onabort = () => reject(new Error('Upload cancelled'));
    signal.addEventListener('abort', () => xhr.abort());
    xhr.send(file);
  });
}

// Calls the server for one upload step. Errors have messages that can be shown.
async function call(path, signal, options) {
  let response;
  try {
    response = await request(path, { ...options, method: 'POST', signal });
  } catch {
    throw new Error('Could not reach the server');
  }
  if (response.status === 507) throw new Error('Not enough storage left');
  if (!response.ok) throw new Error(`Upload failed (HTTP ${response.status})`);
  return response.json();
}

function describe(file, contentType) {
  return {
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ fileName: file.name, contentType, size: file.size }),
  };
}

// Uploads one file straight to S3 and returns its details. Errors have messages that can be shown.
export async function uploadFile(file, onProgress, signal) {
  if (file.size === 0) throw new Error('This file is empty');
  if (file.size > maxFileSize) throw new Error('Larger than 100 MB');

  const contentType = file.type || 'application/octet-stream';
  const upload = file.size <= maxSinglePutSize ? uploadFileRegular : uploadFileMultipart;
  return upload(file, contentType, onProgress, signal);
}

async function uploadFileRegular(file, contentType, onProgress, signal) {
  const { url, key } = await call('/files/upload-url', signal, describe(file, contentType));
  try {
    // Must match the type the URL was signed for, or S3 rejects the upload.
    await sendToStorage(url, file, contentType, onProgress, signal);
    // The file is only listed once the server has confirmed it is in S3.
    return await call(`/files/complete?key=${encodeURIComponent(key)}`, signal);
  } catch (error) {
    // Trying again starts a new upload, so this one should stop using storage.
    if (!signal.aborted) deleteFile(key).catch(() => {});
    throw error;
  }
}

async function uploadFileMultipart(file, contentType, onProgress, signal) {
  const { key, partSize, missing } = await startOrResume(file, contentType, signal);
  const query = `key=${encodeURIComponent(key)}`;
  const parts = missing.map((partNumber) => {
    const start = (partNumber - 1) * partSize;
    return { partNumber, blob: file.slice(start, start + partSize) };
  });

  // Parts that are already in S3 count as sent.
  let sent = file.size - parts.reduce((total, { blob }) => total + blob.size, 0);
  onProgress(sent / file.size * 100);
  for (const { partNumber, blob } of parts) {
    const { url } = await call(`/files/multipart/part-url?${query}&partNumber=${partNumber}`, signal);
    await sendToStorage(url, blob, contentType, (percent) => {
      onProgress((sent + blob.size * percent / 100) / file.size * 100);
    }, signal);
    sent += blob.size;
  }

  const stored = await call(`/files/multipart/complete?${query}`, signal);
  unfinished.delete(file);
  return stored;
}

async function startOrResume(file, contentType, signal) {
  const saved = unfinished.get(file);
  if (saved) {
    const path = `/files/multipart/missing-parts?key=${encodeURIComponent(saved.key)}`;
    let response;
    try {
      response = await request(path, { method: 'POST', signal });
    } catch {
      throw new Error('Could not reach the server');
    }
    if (response.ok) return { ...saved, missing: await response.json() };
    // 404 and 409 mean the old upload is gone, so start again. Other errors may pass.
    if (response.status !== 404 && response.status !== 409) throw new Error(`Upload failed (HTTP ${response.status})`);
    unfinished.delete(file);
  }

  const { key, partSize } = await call('/files/multipart', signal, describe(file, contentType));
  unfinished.set(file, { key, partSize });
  const partCount = Math.ceil(file.size / partSize);
  return { key, partSize, missing: Array.from({ length: partCount }, (_, index) => index + 1) };
}

// Discards the parts of an upload that failed and will not be tried again.
export async function cancelUpload(file) {
  const saved = unfinished.get(file);
  if (!saved) return;
  unfinished.delete(file);
  try {
    await request(`/files/multipart/cancel?key=${encodeURIComponent(saved.key)}`, { method: 'POST', keepalive: true });
  } catch {
    // Nothing to show: the upload was already dismissed.
  }
}
