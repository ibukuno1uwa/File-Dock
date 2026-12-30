import { useEffect, useRef, useState } from 'react';
import { cancelUpload, uploadFile } from './api.js';

const maxAtOnce = 3;
let nextId = 1;

export function useUploads(onUploaded) {
  const [uploads, setUploads] = useState([]);
  const waiting = useRef([]);
  const running = useRef(0);
  const controller = useRef(null);
  const busy = uploads.some((upload) => upload.status === 'uploading');

  // Stops everything when the user logs out.
  useEffect(() => {
    controller.current = new AbortController();
    return () => {
      waiting.current = [];
      controller.current.abort();
    };
  }, []);

  // Asks before the tab closes in the middle of an upload.
  useEffect(() => {
    if (!busy) return undefined;
    const warn = (event) => event.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [busy]);

  // Tidies the tray away shortly after everything has succeeded.
  useEffect(() => {
    if (uploads.length === 0 || uploads.some((upload) => upload.status !== 'done')) return undefined;
    const timer = setTimeout(() => setUploads([]), 4000);
    return () => clearTimeout(timer);
  }, [uploads]);

  function change(id, values) {
    setUploads((current) => current.map((upload) => (upload.id === id ? { ...upload, ...values } : upload)));
  }

  async function run({ id, file }) {
    try {
      const stored = await uploadFile(file, (progress) => change(id, { progress }), controller.current.signal);
      change(id, { status: 'done', progress: 100 });
      onUploaded(stored);
    } catch (error) {
      change(id, { status: 'failed', error: error.message });
    }
    running.current -= 1;
    startNext();
  }

  function startNext() {
    while (running.current < maxAtOnce && waiting.current.length > 0) {
      running.current += 1;
      run(waiting.current.shift());
    }
  }

  function add(files) {
    const added = files.map((file) => ({ id: nextId++, file, progress: 0, status: 'uploading' }));
    setUploads((current) => [...added, ...current]);
    waiting.current.push(...added);
    startNext();
  }

  function retry(upload) {
    change(upload.id, { status: 'uploading', progress: 0, error: undefined });
    waiting.current.push(upload);
    startNext();
  }

  // Running uploads carry on, so they stay in the tray.
  function dismiss() {
    uploads.filter((upload) => upload.status === 'failed').forEach((upload) => cancelUpload(upload.file));
    setUploads((current) => current.filter((upload) => upload.status === 'uploading'));
  }

  return { uploads, busy, add, retry, dismiss };
}
