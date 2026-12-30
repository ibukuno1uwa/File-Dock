import React, { useEffect, useRef, useState } from 'react';
import { getFileUrl } from './api.js';
import { getKind, isVideo } from './files.js';
import { FileIcon, IconButton } from './icons.jsx';

const cannotOpen = 'Your browser can’t open this type of file. Download it to view it.';

// Shows a photo, video or audio file over the whole page.
export function Viewer({ file, onClose, onDownload }) {
  const dialog = useRef(null);
  // Where to carry on from when the link has to be replaced.
  const resume = useRef({ time: 0, playing: true });
  const [url, setUrl] = useState(null);
  const [problem, setProblem] = useState('');
  const kind = getKind(file.name);

  async function load() {
    setProblem('');
    try {
      setUrl(await getFileUrl(file.key));
    } catch {
      setProblem('Could not reach the server.');
    }
  }

  useEffect(() => {
    // This keeps focus inside and closes on Escape.
    if (!dialog.current.open) dialog.current.showModal();
    load();
  }, []);

  function start(event) {
    const media = event.currentTarget;
    // Some formats play sound but have no picture the browser can show.
    if (isVideo(file.name) && media.videoWidth === 0) {
      setProblem(cannotOpen);
      return;
    }
    media.currentTime = resume.current.time;
    // Browsers may block this, and then the play button still works.
    if (resume.current.playing) media.play().catch(() => {});
    media.focus();
  }

  // Links stop working after a few minutes, so a long video needs a new one part of the way through.
  async function recover(event) {
    const { currentTime, paused, error } = event.currentTarget;
    if (currentTime > 0) resume.current = { time: currentTime, playing: !paused };
    try {
      const nextUrl = await getFileUrl(file.key);
      if (nextUrl !== url) setUrl(nextUrl);
      else setProblem(error?.code === MediaError.MEDIA_ERR_NETWORK ? 'The connection was lost.' : cannotOpen);
    } catch {
      setProblem('Could not reach the server.');
    }
  }

  const mediaProps = { src: url, controls: true, onLoadedMetadata: start, onError: recover };

  return (
    <dialog
      ref={dialog}
      className="viewer"
      aria-label={file.name}
      onClose={onClose}
      onKeyDown={(event) => {
        // Escape should only close this, not the details behind it.
        if (event.key === 'Escape') event.stopPropagation();
      }}
    >
      <header>
        <FileIcon name={file.name} />
        <h2>{file.name}</h2>
        <IconButton icon="download" label="Download this file" onClick={() => onDownload([file])} />
        <IconButton icon="close" label="Close viewer" onClick={() => dialog.current.close()} />
      </header>
      <div
        className="stage"
        onClick={(event) => {
          if (event.target === event.currentTarget) dialog.current.close();
        }}
      >
        {problem && (
          <div className="problem" role="alert">
            <p>{problem}</p>
            {problem === cannotOpen
              ? <button type="button" className="big" onClick={() => onDownload([file])}>Download</button>
              : <button type="button" className="big" onClick={() => { setUrl(null); load(); }}>Try again</button>}
          </div>
        )}
        {!problem && !url && <p role="status">Opening…</p>}
        {!problem && url && kind === 'image' && <img src={url} alt={file.name} onError={() => setProblem(cannotOpen)} />}
        {!problem && url && kind === 'media' && (isVideo(file.name)
          ? <video playsInline {...mediaProps} />
          : <audio {...mediaProps} />)}
      </div>
    </dialog>
  );
}
