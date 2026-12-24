const maxFileSize = 10 * 1024 * 1024;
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

// Uploads one file straight to S3 and returns its details. Errors have messages that can be shown.
export async function uploadFile(file, onProgress, signal) {
  if (file.size === 0) throw new Error('This file is empty');
  if (file.size > maxFileSize) throw new Error('Larger than 10 MB');

  async function call(path, options) {
    let response;
    try {
      response = await request(path, { ...options, method: 'POST', signal });
    } catch {
      throw new Error('Could not reach the server');
    }
    if (!response.ok) throw new Error(`Upload failed (HTTP ${response.status})`);
    return response.json();
  }

  // Must match the type the URL was signed for, or S3 rejects the upload.
  const contentType = file.type || 'application/octet-stream';
  const { url, key } = await call('/files/upload-url', {
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ fileName: file.name, contentType, size: file.size }),
  });
  await sendToStorage(url, file, contentType, onProgress, signal);
  // The file is only listed once the server has confirmed it is in S3.
  return call(`/files/complete?key=${encodeURIComponent(key)}`);
}
