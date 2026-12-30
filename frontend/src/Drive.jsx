import React, { useCallback, useEffect, useRef, useState } from 'react';
import { flushSync } from 'react-dom';
import { deleteFile, getFileUrl, listFiles } from './api.js';
import { Card, Details, FileList } from './FileViews.jsx';
import { canView, getKind, kinds, sortFiles } from './files.js';
import { FileIcon, Icon, IconButton, Logo } from './icons.jsx';
import { Sidebar } from './Sidebar.jsx';
import { useUploads } from './useUploads.js';
import { Viewer } from './Viewer.jsx';

const undoTime = 5000;
const recentCount = 5;
const wait = (time) => new Promise((resolve) => setTimeout(resolve, time));

// Applies a change and lets files glide to their new places, where the browser supports it.
function animate(update) {
  if (!document.startViewTransition || matchMedia('(prefers-reduced-motion: reduce)').matches) {
    update();
    return;
  }
  // The change itself always happens; only the animation can be skipped, such as when another one starts.
  document.startViewTransition(() => flushSync(update)).ready.catch(() => {});
}

function UploadTray({ uploads, busy, onRetry, onDismiss }) {
  const active = uploads.filter((upload) => upload.status === 'uploading').length;
  const failed = uploads.filter((upload) => upload.status === 'failed').length;
  let title = `${uploads.length} uploaded`;
  if (failed) title = `${failed} could not be uploaded`;
  if (busy) title = `Uploading ${active} of ${uploads.length}`;

  return (
    <section className={uploads.length > 0 ? 'tray on' : 'tray'} aria-label="Uploads" inert={uploads.length === 0}>
      <header>
        <span role="status">{uploads.length > 0 && title}</span>
        {!busy && <IconButton icon="close" label="Close uploads" onClick={onDismiss} />}
      </header>
      <ul>
        {uploads.map((upload) => (
          <li key={upload.id}>
            <FileIcon name={upload.file.name} />
            <span><b>{upload.file.name}</b>{upload.error && <small>{upload.error}</small>}</span>
            {upload.status === 'uploading' && (
              <svg className="ring" viewBox="0 0 24 24" style={{ '--p': upload.progress }} aria-hidden="true">
                <circle cx="12" cy="12" r="10" /><circle cx="12" cy="12" r="10" pathLength="100" />
              </svg>
            )}
            {upload.status === 'done' && <span className="ok"><Icon name="check" /></span>}
            {upload.status === 'failed' && (
              <IconButton icon="retry" className="retry" label={`Try ${upload.file.name} again`} onClick={() => onRetry(upload)} />
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}

export function Drive({ user, onLogOut }) {
  const [files, setFiles] = useState(null);
  const [error, setError] = useState('');
  const [tab, setTab] = useState('all');
  const [view, setView] = useState('list');
  const [sort, setSort] = useState({ by: 'uploadedAt', descending: true });
  const [searchText, setSearchText] = useState('');
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState(new Set());
  const [openKey, setOpenKey] = useState(null);
  const [viewed, setViewed] = useState(null);
  const [freshKey, setFreshKey] = useState(null);
  const [notice, setNotice] = useState({ text: '', visible: false });
  const [dropping, setDropping] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const main = useRef(null);
  const noticeTimer = useRef(null);
  const pendingDelete = useRef(null);

  const { uploads, busy, add, retry, dismiss } = useUploads((stored) => {
    animate(() => {
      setFiles((current) => [stored, ...(current ?? []).filter((file) => file.key !== stored.key)]);
      setFreshKey(stored.key);
    });
  });

  const load = useCallback(async () => {
    setError('');
    try {
      const loaded = await listFiles();
      // Keeps anything that finished uploading while the list was loading.
      setFiles((current) => [
        ...(current ?? []).filter((file) => !loaded.some((other) => other.key === file.key)),
        ...loaded,
      ]);
    } catch {
      setError('Could not load your files.');
    }
  }, []);

  function say(text, canUndo = false) {
    setNotice({ text, canUndo, visible: true });
    clearTimeout(noticeTimer.current);
    noticeTimer.current = setTimeout(() => setNotice((current) => ({ ...current, visible: false })), undoTime);
  }

  // Deletes are only sent once the time to undo has passed.
  const finishDelete = useCallback(async () => {
    const pending = pendingDelete.current;
    if (!pending) return;
    pendingDelete.current = null;
    clearTimeout(pending.timer);
    const results = await Promise.allSettled(pending.files.map((file) => deleteFile(file.key)));
    const failed = pending.files.filter((file, index) => results[index].status === 'rejected');
    if (failed.length > 0) {
      setFiles((current) => [...current, ...failed]);
      say(failed.length === 1 ? `Could not delete ${failed[0].name}` : `Could not delete ${failed.length} files`);
    }
  }, []);

  function remove(removed) {
    finishDelete();
    const keys = new Set(removed.map((file) => file.key));
    pendingDelete.current = { files: removed, timer: setTimeout(finishDelete, undoTime) };
    animate(() => {
      setFiles((current) => current.filter((file) => !keys.has(file.key)));
      setSelected(new Set());
      setOpenKey((current) => (keys.has(current) ? null : current));
      say(removed.length === 1 ? `${removed[0].name} deleted` : `${removed.length} files deleted`, true);
    });
  }

  function undoDelete() {
    const pending = pendingDelete.current;
    if (!pending) return;
    pendingDelete.current = null;
    clearTimeout(pending.timer);
    animate(() => {
      setFiles((current) => [...current, ...pending.files]);
      setNotice((current) => ({ ...current, visible: false }));
    });
  }

  async function download(chosen) {
    try {
      for (const file of chosen) {
        const url = await getFileUrl(file.key);
        // S3 sends the file as an attachment, so the hidden frame saves it and this page stays open.
        const frame = document.createElement('iframe');
        frame.hidden = true;
        frame.src = url;
        document.body.append(frame);
        setTimeout(() => frame.remove(), 60000);
        // Browsers drop downloads that start at the same moment.
        if (chosen.length > 1) await wait(400);
      }
    } catch {
      say('Could not start the download');
    }
  }

  useEffect(() => {
    load();
    window.addEventListener('pagehide', finishDelete);
    return () => {
      window.removeEventListener('pagehide', finishDelete);
      clearTimeout(noticeTimer.current);
      finishDelete();
    };
  }, [load, finishDelete]);

  useEffect(() => {
    let depth = 0;
    const hasFiles = (event) => event.dataTransfer?.types.includes('Files');
    function enter(event) {
      if (!hasFiles(event)) return;
      event.preventDefault();
      depth += 1;
      setDropping(true);
    }
    function leave(event) {
      if (!hasFiles(event)) return;
      depth -= 1;
      if (depth <= 0) {
        depth = 0;
        setDropping(false);
      }
    }
    function over(event) {
      if (hasFiles(event)) event.preventDefault();
    }
    function drop(event) {
      if (!hasFiles(event)) return;
      event.preventDefault();
      depth = 0;
      setDropping(false);
      const items = [...event.dataTransfer.items].filter((item) => item.kind === 'file');
      const dropped = items.filter((item) => !item.webkitGetAsEntry?.()?.isDirectory).map((item) => item.getAsFile());
      if (dropped.length < items.length) say('Folders cannot be uploaded yet');
      if (dropped.length > 0) add(dropped);
    }
    const listeners = { dragenter: enter, dragleave: leave, dragover: over, drop };
    for (const [name, listener] of Object.entries(listeners)) window.addEventListener(name, listener);
    return () => {
      for (const [name, listener] of Object.entries(listeners)) window.removeEventListener(name, listener);
    };
  }, []);

  useEffect(() => {
    function keyDown(event) {
      if (event.key !== 'Escape') return;
      if (menuOpen) setMenuOpen(false);
      else if (selected.size > 0) setSelected(new Set());
      else setOpenKey(null);
    }
    const closeMenu = () => setMenuOpen(false);
    window.addEventListener('keydown', keyDown);
    window.addEventListener('click', closeMenu);
    return () => {
      window.removeEventListener('keydown', keyDown);
      window.removeEventListener('click', closeMenu);
    };
  }, [menuOpen, selected]);

  const allFiles = files ?? [];
  const search = query.trim().toLowerCase();
  const shown = sortFiles(
    allFiles.filter((file) => (tab === 'all' || getKind(file.name) === tab) && file.name.toLowerCase().includes(search)),
    sort,
  );
  const chosen = allFiles.filter((file) => selected.has(file.key));
  const open = (key) => setOpenKey((current) => (current === key ? null : key));
  const title = tab === 'all' ? 'All files' : kinds[tab].plural;

  function toggle(key) {
    setSelected((current) => {
      const next = new Set(current);
      if (!next.delete(key)) next.add(key);
      return next;
    });
  }

  function viewFile(file, event) {
    // Quick clicks on a checkbox or a button inside the row are not a request to open the file.
    if (event?.target.closest('.ck, .acts')) return;
    setOpenKey(file.key);
    if (canView(file.name)) setViewed(file);
  }

  function chooseTab(nextTab) {
    animate(() => {
      setTab(nextTab);
      setSelected(new Set());
    });
    main.current.scrollTop = 0;
  }

  // The first click on size or date shows the largest or newest first; names start at A.
  function chooseSort(by) {
    animate(() => setSort((current) => (
      current.by === by ? { by, descending: !current.descending } : { by, descending: by !== 'name' }
    )));
  }

  return (
    <div className="app">
      <div className="top">
        <Logo />
        <label className="find">
          <Icon name="search" />
          <input
            type="search"
            placeholder="Search your files"
            aria-label="Search your files"
            value={searchText}
            onChange={(event) => {
              const text = event.target.value;
              setSearchText(text);
              animate(() => {
                setQuery(text);
                setSelected(new Set());
              });
            }}
          />
        </label>
        <div className="me" onClick={(event) => event.stopPropagation()}>
          <button type="button" className="av" aria-label="Account menu" aria-expanded={menuOpen} onClick={() => setMenuOpen(!menuOpen)}>
            {user.email[0].toUpperCase()}
          </button>
          <div className={menuOpen ? 'menu on' : 'menu'}>
            <p>{user.email}</p>
            <button
              type="button"
              onClick={async () => {
                await finishDelete();
                onLogOut();
              }}
            >
              <Icon name="logout" />Log out
            </button>
          </div>
        </div>
      </div>

      <Sidebar files={allFiles} tab={tab} onTab={chooseTab} onUpload={add} />

      <main className={chosen.length > 0 ? 'main some' : 'main'} ref={main}>
        {chosen.length > 0 ? (
          <div className="head sel">
            <IconButton icon="close" label="Clear selection" onClick={() => setSelected(new Set())} />
            <span className="cnt" role="status">{chosen.length} selected</span>
            <IconButton icon="download" label="Download selected" onClick={() => download(chosen)} />
            <IconButton icon="delete" label="Delete selected" onClick={() => remove(chosen)} />
          </div>
        ) : (
          <div className="head">
            <h1>{search ? 'Search results' : title}</h1>
            <div className={view === 'grid' ? 'vs g' : 'vs'}>
              {['list', 'grid'].map((name) => (
                <button
                  key={name}
                  type="button"
                  aria-label={name === 'list' ? 'List view' : 'Grid view'}
                  aria-pressed={view === name}
                  onClick={() => animate(() => setView(name))}
                >
                  <Icon name={name} />
                </button>
              ))}
            </div>
          </div>
        )}

        {error && (
          <div className="empty" role="alert">
            <b>{error}</b>Check that the server is running.<br />
            <button type="button" className="big" onClick={load}>Try again</button>
          </div>
        )}
        {!files && !error && <div className="skeleton" role="status" aria-label="Loading files"><i /><i /><i /><i /></div>}
        {files && !error && shown.length === 0 && (
          <div className="empty">
            <b>{search ? 'No matches' : 'Nothing here yet'}</b>
            {search ? 'Try a different name.' : 'Drop files here or press Upload. Each can be up to 100 MB.'}
          </div>
        )}
        {shown.length > 0 && (
          <>
            {tab === 'all' && !search && view === 'list' && (
              <>
                <h2 className="sec">Recent</h2>
                <div className="rec">
                  {sortFiles(allFiles, { by: 'uploadedAt', descending: true }).slice(0, recentCount).map((file) => (
                    <Card key={file.key} file={file} on={openKey === file.key} onOpen={open} onView={viewFile} />
                  ))}
                </div>
              </>
            )}
            <FileList
              files={shown}
              view={view}
              sort={sort}
              onSort={chooseSort}
              selected={selected}
              openKey={openKey}
              freshKey={freshKey}
              onOpen={open}
              onToggle={toggle}
              onView={viewFile}
              onDownload={download}
              onDelete={remove}
            />
          </>
        )}
      </main>

      <Details
        file={allFiles.find((file) => file.key === openKey)}
        onClose={() => setOpenKey(null)}
        onView={viewFile}
        onDownload={download}
        onDelete={remove}
      />

      {viewed && <Viewer key={viewed.key} file={viewed} onClose={() => setViewed(null)} onDownload={download} />}
      <div className={dropping ? 'drop on' : 'drop'} aria-hidden="true"><span>Drop files to upload</span></div>
      <UploadTray uploads={uploads} busy={busy} onRetry={retry} onDismiss={dismiss} />
      <div className={notice.visible ? 'bar on' : 'bar'}>
        <span role="status">{notice.text}</span>
        {notice.canUndo && <button type="button" onClick={undoDelete}>Undo</button>}
      </div>
    </div>
  );
}
