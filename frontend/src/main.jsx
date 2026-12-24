import React, { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';

const uploadUrlEndpoint = '/api/files/upload-url';
const completeEndpoint = '/api/files/complete';
const filesEndpoint = '/api/files';
const downloadUrlEndpoint = '/api/files/download-url';
const meEndpoint = '/api/auth/me';
const signupEndpoint = '/api/auth/signup';
const loginEndpoint = '/api/auth/login';
const logoutEndpoint = '/api/auth/logout';
const maxFileSize = 10 * 1024 * 1024;

function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

// Calls the server with the token that proves the request came from this page.
async function request(url, options = {}) {
  const token = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1];
  const headers = { ...options.headers };
  if (token) headers['X-XSRF-TOKEN'] = decodeURIComponent(token);
  const response = await fetch(url, { ...options, headers });
  // The session ended, so go back to the login form.
  if (response.status === 401) window.dispatchEvent(new Event('signed-out'));
  return response;
}

function AuthForm({ onSignedIn }) {
  const [creating, setCreating] = useState(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');

  async function signIn(email, password) {
    if (creating) {
      const response = await request(signupEndpoint, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email, password }),
      });
      if (response.status === 409) return 'An account with this email already exists.';
      if (response.status === 400) return 'Enter a valid email and a password of 8 to 72 characters.';
      if (!response.ok) return `Could not create the account (HTTP ${response.status}).`;
    }
    const response = await request(loginEndpoint, { method: 'POST', body: new URLSearchParams({ email, password }) });
    if (response.status === 401) return 'Wrong email or password.';
    if (!response.ok) return `Could not log in (HTTP ${response.status}).`;
    await onSignedIn();
    return '';
  }

  async function submit(event) {
    event.preventDefault();
    if (busy) return;
    const { email, password } = Object.fromEntries(new FormData(event.currentTarget));
    setBusy(true);
    setMessage('');
    try {
      setMessage(await signIn(email, password));
    } catch {
      setMessage('Could not reach the server.');
    }
    setBusy(false);
  }

  return (
    <form onSubmit={submit}>
      <h1>{creating ? 'Create account' : 'Log in'}</h1>
      <label>
        Email
        <input name="email" type="email" autoComplete="username" maxLength="254" required />
      </label>
      <label>
        Password
        <input
          name="password"
          type="password"
          autoComplete={creating ? 'new-password' : 'current-password'}
          minLength={creating ? 8 : undefined}
          maxLength="72"
          required
        />
        {creating && <small>At least 8 characters</small>}
      </label>
      <button className="upload" disabled={busy} type="submit">
        {busy ? 'Please wait…' : creating ? 'Create account' : 'Log in'}
      </button>
      <div className="status" role="status">{message}</div>
      <button
        type="button"
        className="link"
        disabled={busy}
        onClick={() => {
          setCreating(!creating);
          setMessage('');
        }}
      >
        {creating ? 'Already have an account? Log in' : 'New here? Create an account'}
      </button>
    </form>
  );
}

function UploadForm({ onUploaded }) {
  const picker = useRef(null);
  const [file, setFile] = useState(null);
  const [dragging, setDragging] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [progress, setProgress] = useState(0);
  const [message, setMessage] = useState('');

  function chooseFile(nextFile) {
    setFile(nextFile);
    setProgress(0);
    setMessage('');
  }

  async function upload(event) {
    event.preventDefault();
    if (!file || uploading) return;

    if (file.size === 0) {
      setMessage('This file is empty.');
      return;
    }
    if (file.size > maxFileSize) {
      setMessage('File must be 10MB or less.');
      return;
    }

    setUploading(true);
    setProgress(0);
    setMessage('');

    function fail(reason) {
      setUploading(false);
      setProgress(0);
      setMessage(reason);
    }

    // Must match the type the URL was signed for, or S3 rejects the upload.
    const contentType = file.type || 'application/octet-stream';
    let url;
    let key;
    try {
      const response = await request(uploadUrlEndpoint, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ fileName: file.name, contentType, size: file.size }),
      });
      if (!response.ok) {
        fail(`Could not start the upload (HTTP ${response.status}).`);
        return;
      }
      ({ url, key } = await response.json());
    } catch {
      fail('Could not reach the server.');
      return;
    }

    // Send the file straight to S3. XMLHttpRequest is used because fetch has no upload progress.
    const s3Request = new XMLHttpRequest();
    s3Request.open('PUT', url);
    s3Request.setRequestHeader('Content-Type', contentType);
    s3Request.upload.onprogress = (event) => {
      if (event.lengthComputable) setProgress(Math.round(event.loaded / event.total * 100));
    };
    s3Request.onload = async () => {
      if (s3Request.status < 200 || s3Request.status >= 300) {
        fail(`Upload failed (HTTP ${s3Request.status}).`);
        return;
      }
      setProgress(100);
      // The file only appears in the list once the server has confirmed it is in S3.
      try {
        const response = await request(`${completeEndpoint}?key=${encodeURIComponent(key)}`, { method: 'POST' });
        if (!response.ok) {
          fail(`Could not finish the upload (HTTP ${response.status}). Please try again.`);
          return;
        }
      } catch {
        fail('Could not reach the server to finish the upload. Please try again.');
        return;
      }
      // Wait for the refreshed list so the file appears there before it leaves the box.
      await onUploaded();
      setFile(null);
      setUploading(false);
      setMessage(`${file.name} uploaded.`);
    };
    s3Request.onerror = () => fail('Could not upload to storage. Check your connection and the bucket CORS settings.');
    s3Request.send(file);
  }

  const uploadLabel = progress === 100 ? 'Finishing…' : `Uploading… ${progress}%`;

  return (
    <form onSubmit={upload}>
      <h1>Upload a file</h1>
      <div
        className={dragging ? 'drop-zone dragging' : 'drop-zone'}
        onDragOver={(event) => {
          event.preventDefault();
          if (!uploading) setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={(event) => {
          event.preventDefault();
          setDragging(false);
          if (uploading) return;
          const files = event.dataTransfer.files;
          if (files.length === 1) chooseFile(files[0]);
          if (files.length > 1) setMessage('Choose one file at a time.');
        }}
      >
        <p>{file ? 'Selected file' : 'Drag and drop a file here'}</p>
        {file && <strong className="filename">{file.name}</strong>}
        <input
          hidden
          type="file"
          ref={picker}
          onChange={(event) => {
            const selected = event.target.files[0];
            if (selected) chooseFile(selected);
            event.target.value = '';
          }}
        />
        <button type="button" disabled={uploading} onClick={() => picker.current.click()}>
          {file ? 'Change file' : 'Browse files'}
        </button>
      </div>
      <button className="upload" disabled={!file || uploading} type="submit">
        {uploading ? uploadLabel : 'Upload file'}
      </button>
      <div
        className={uploading ? 'progress active' : 'progress'}
        role="progressbar"
        aria-label="Upload progress"
        aria-valuemin="0"
        aria-valuemax="100"
        aria-valuenow={progress}
        aria-hidden={!uploading}
      >
        {/* No transition at 0, so a new upload does not animate backwards. */}
        <div style={{ transform: `scaleX(${progress / 100})`, transition: progress === 0 ? 'none' : undefined }} />
      </div>
      <div className="status" role="status">{message}</div>
    </form>
  );
}

function FileList({ files, error, onDeleted }) {
  const [message, setMessage] = useState('');
  const [confirmingKey, setConfirmingKey] = useState(null);
  const [deletingKey, setDeletingKey] = useState(null);

  async function remove(file) {
    setMessage('');
    setDeletingKey(file.key);
    try {
      const response = await request(`${filesEndpoint}?key=${encodeURIComponent(file.key)}`, { method: 'DELETE' });
      if (response.ok) {
        await onDeleted();
        setMessage(`${file.name} deleted.`);
      } else {
        setMessage(`Could not delete ${file.name} (HTTP ${response.status}).`);
      }
    } catch {
      setMessage('Could not reach the server.');
    }
    setDeletingKey(null);
    setConfirmingKey(null);
  }

  async function download(file) {
    setMessage('');
    try {
      const response = await request(`${downloadUrlEndpoint}?key=${encodeURIComponent(file.key)}`);
      if (!response.ok) {
        setMessage(`Could not download ${file.name} (HTTP ${response.status}).`);
        return;
      }
      const { url } = await response.json();
      // S3 sends the file as an attachment, so the browser saves it and stays on this page.
      window.location.assign(url);
    } catch {
      setMessage('Could not reach the server.');
    }
  }

  return (
    <section className="files">
      <h2>Your files</h2>
      {error && <p role="alert">{error}</p>}
      {!files && !error && (
        <div className="skeleton" role="status" aria-label="Loading files">
          <div /><div /><div />
        </div>
      )}
      {files?.length === 0 && <p>No files yet.</p>}
      {files?.length > 0 && (
        <ul>
          {files.map((file) => (
            <li key={file.key}>
              <div>
                <strong>{file.name}</strong>
                <small>{formatSize(file.size)} · {new Date(file.uploadedAt).toLocaleString()}</small>
              </div>
              {confirmingKey === file.key ? (
                <div className="actions" role="group" aria-label={`Delete ${file.name}?`}>
                  <button type="button" autoFocus disabled={deletingKey !== null} onClick={() => setConfirmingKey(null)}>
                    Cancel
                  </button>
                  <button type="button" className="danger" disabled={deletingKey !== null} onClick={() => remove(file)}>
                    {deletingKey === file.key ? 'Deleting…' : 'Yes, delete'}
                  </button>
                </div>
              ) : (
                <div className="actions">
                  <button type="button" aria-label={`Download ${file.name}`} onClick={() => download(file)}>
                    Download
                  </button>
                  <button
                    type="button"
                    aria-label={`Delete ${file.name}`}
                    disabled={deletingKey !== null}
                    onClick={() => setConfirmingKey(file.key)}
                  >
                    Delete
                  </button>
                </div>
              )}
            </li>
          ))}
        </ul>
      )}
      <div className="status" role="status">{message}</div>
    </section>
  );
}

function Files() {
  const [files, setFiles] = useState(null);
  const [error, setError] = useState('');

  const loadFiles = useCallback(async () => {
    try {
      const response = await request(filesEndpoint);
      if (!response.ok) {
        setError(`Could not load your files (HTTP ${response.status}).`);
        return;
      }
      setFiles(await response.json());
      setError('');
    } catch {
      setError('Could not reach the server.');
    }
  }, []);

  useEffect(() => {
    loadFiles();
  }, [loadFiles]);

  return (
    <>
      <UploadForm onUploaded={loadFiles} />
      <FileList files={files} error={error} onDeleted={loadFiles} />
    </>
  );
}

function App() {
  // undefined while checking, null when signed out.
  const [user, setUser] = useState(undefined);
  const [error, setError] = useState('');

  const loadUser = useCallback(async () => {
    try {
      const response = await request(meEndpoint);
      if (response.ok) setUser(await response.json());
      setError(response.ok || response.status === 401 ? '' : `Could not load your account (HTTP ${response.status}).`);
    } catch {
      setError('Could not reach the server.');
    }
  }, []);

  useEffect(() => {
    const signedOut = () => setUser(null);
    window.addEventListener('signed-out', signedOut);
    loadUser();
    return () => window.removeEventListener('signed-out', signedOut);
  }, [loadUser]);

  async function logOut() {
    try {
      const response = await request(logoutEndpoint, { method: 'POST' });
      if (!response.ok) {
        setError(`Could not log out (HTTP ${response.status}).`);
        return;
      }
    } catch {
      setError('Could not reach the server.');
      return;
    }
    // Shows the login form and fetches the fresh token that logging in needs.
    await loadUser();
  }

  return (
    <main>
      <header>
        <span>Cloud File Storage</span>
        {user && (
          <div>
            <span>{user.email}</span>
            <button type="button" onClick={logOut}>Log out</button>
          </div>
        )}
      </header>
      {error && <p role="alert">{error}</p>}
      {user === null && <AuthForm onSignedIn={loadUser} />}
      {user && <Files />}
    </main>
  );
}

createRoot(document.getElementById('root')).render(<App />);
