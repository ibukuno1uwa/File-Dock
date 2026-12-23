import React, { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './styles.css';

const uploadUrlEndpoint = '/api/files/upload-url';
const filesEndpoint = '/api/files';
const downloadUrlEndpoint = '/api/files/download-url';
const maxFileSize = 10 * 1024 * 1024;

function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

function UploadForm({ onUploaded }) {
  const picker = useRef(null);
  const [file, setFile] = useState(null);
  const [dragging, setDragging] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [progress, setProgress] = useState(null);
  const [message, setMessage] = useState('');

  function chooseFile(nextFile) {
    setFile(nextFile);
    setProgress(null);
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
    setProgress(null);
    setMessage('');

    function finish(result) {
      setUploading(false);
      setProgress(null);
      setMessage(result);
    }

    // Must match the type the URL was signed for, or S3 rejects the upload.
    const contentType = file.type || 'application/octet-stream';
    let url;
    try {
      const response = await fetch(uploadUrlEndpoint, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ fileName: file.name, contentType, size: file.size }),
      });
      if (!response.ok) {
        finish(`Could not start the upload (HTTP ${response.status}).`);
        return;
      }
      ({ url } = await response.json());
    } catch {
      finish('Could not reach the server.');
      return;
    }

    // Send the file straight to S3. XMLHttpRequest is used because fetch has no upload progress.
    const request = new XMLHttpRequest();
    request.open('PUT', url);
    request.setRequestHeader('Content-Type', contentType);
    request.upload.onprogress = (event) => {
      if (event.lengthComputable) setProgress(Math.round(event.loaded / event.total * 100));
    };
    request.onload = () => {
      const uploaded = request.status >= 200 && request.status < 300;
      finish(uploaded ? 'Upload complete.' : `Upload failed (HTTP ${request.status}).`);
      if (uploaded) onUploaded();
    };
    request.onerror = () => finish('Could not upload to storage. Check your connection and the bucket CORS settings.');
    request.send(file);
  }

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
        {uploading ? 'Uploading…' : 'Upload file'}
      </button>
      {uploading && <progress aria-label="Upload progress" max="100" value={progress ?? undefined} />}
      <div className="status" role="status">{message}</div>
    </form>
  );
}

function FileList({ files, error }) {
  const [message, setMessage] = useState('');

  async function download(file) {
    setMessage('');
    try {
      const response = await fetch(`${downloadUrlEndpoint}?key=${encodeURIComponent(file.key)}`);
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
      {!files && !error && <p>Loading…</p>}
      {files?.length === 0 && <p>No files yet.</p>}
      {files?.length > 0 && (
        <ul>
          {files.map((file) => (
            <li key={file.key}>
              <div>
                <strong>{file.name}</strong>
                <small>{formatSize(file.size)} · {new Date(file.uploadedAt).toLocaleString()}</small>
              </div>
              <button type="button" aria-label={`Download ${file.name}`} onClick={() => download(file)}>
                Download
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="status" role="status">{message}</div>
    </section>
  );
}

function App() {
  const [files, setFiles] = useState(null);
  const [error, setError] = useState('');

  const loadFiles = useCallback(async () => {
    try {
      const response = await fetch(filesEndpoint);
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
    <main>
      <header>Cloud File Storage</header>
      <UploadForm onUploaded={loadFiles} />
      <FileList files={files} error={error} />
    </main>
  );
}

createRoot(document.getElementById('root')).render(<App />);
