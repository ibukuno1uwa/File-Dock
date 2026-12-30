import React, { useEffect, useState } from 'react';
import { canView, formatDate, formatSize, getExtension, getKind, isVideo, kinds } from './files.js';
import { FileIcon, Icon, IconButton } from './icons.jsx';
import { Preview, Thumbnail } from './previews.jsx';

const columns = [['name', 'Name'], ['size', 'Size'], ['uploadedAt', 'Uploaded']];

function Checkbox({ file, checked, onToggle }) {
  return (
    <button
      type="button"
      className={checked ? 'ck on' : 'ck'}
      role="checkbox"
      aria-checked={checked}
      aria-label={`Select ${file.name}`}
      onClick={(event) => {
        event.stopPropagation();
        onToggle(file.key);
      }}
    >
      <i><Icon name="check" /></i>
    </button>
  );
}

// Lets the browser slide each file to its new place. Too many at once would be slow.
function transitionStyle(file, animated) {
  return animated ? { viewTransitionName: `f${file.key.replace(/[^a-zA-Z0-9]/g, '')}`.slice(0, 80) } : undefined;
}

export function Card({ file, on, fresh, checked, animated, onOpen, onToggle, onView }) {
  return (
    <div
      className={`card f ${on ? 'on' : ''} ${fresh ? 'fresh' : ''}`}
      style={transitionStyle(file, animated)}
      onClick={() => onOpen(file.key)}
      onDoubleClick={(event) => onView(file, event)}
    >
      {onToggle && <Checkbox file={file} checked={checked} onToggle={onToggle} />}
      <Preview file={file} />
      <button type="button" className="cap" title={file.name}><FileIcon name={file.name} /><b>{file.name}</b></button>
    </div>
  );
}

function Row({ file, on, fresh, checked, animated, onOpen, onToggle, onView, onDownload, onDelete }) {
  return (
    <div
      className={`row f ${on ? 'on' : ''} ${fresh ? 'fresh' : ''}`}
      style={transitionStyle(file, animated)}
      onClick={() => onOpen(file.key)}
      onDoubleClick={(event) => onView(file, event)}
    >
      <Checkbox file={file} checked={checked} onToggle={onToggle} />
      <button type="button" className="nm">
        <Thumbnail file={file} />
        <span><b>{file.name}</b><small>{formatSize(file.size)}, {formatDate(file.uploadedAt)}</small></span>
      </button>
      <span>{formatSize(file.size)}</span>
      <span>{formatDate(file.uploadedAt)}</span>
      <div className="acts" onClick={(event) => event.stopPropagation()}>
        <IconButton icon="download" label={`Download ${file.name}`} onClick={() => onDownload([file])} />
        <IconButton icon="delete" className="g" label={`Delete ${file.name}`} onClick={() => onDelete([file])} />
      </div>
    </div>
  );
}

export function FileList({ files, view, sort, onSort, selected, openKey, freshKey, ...actions }) {
  const animated = files.length <= 100;
  const itemProps = (file) => ({
    file,
    animated,
    on: selected.has(file.key) || openKey === file.key,
    checked: selected.has(file.key),
    fresh: freshKey === file.key,
  });

  if (view === 'grid') {
    return (
      <div className="grid">
        {files.map((file) => (
          <Card key={file.key} {...itemProps(file)} onOpen={actions.onOpen} onToggle={actions.onToggle} onView={actions.onView} />
        ))}
      </div>
    );
  }
  return (
    <>
      <div className="row hd">
        <i />
        {columns.map(([by, label]) => (
          <button
            key={by}
            type="button"
            className={`${sort.by === by ? 'on' : ''} ${sort.descending ? 'dn' : ''}`}
            aria-label={`Sort by ${label.toLowerCase()}`}
            onClick={() => onSort(by)}
          >
            {label}<Icon name="arrow" />
          </button>
        ))}
        <i />
      </div>
      {files.map((file) => <Row key={file.key} {...itemProps(file)} {...actions} />)}
    </>
  );
}

export function Details({ file, onClose, onView, onDownload, onDelete }) {
  // Keeps showing the last file while the panel slides away.
  const [last, setLast] = useState(file);
  useEffect(() => {
    if (file) setLast(file);
  }, [file]);
  const shown = file ?? last;

  return (
    <section className={file ? 'side on' : 'side'} aria-label="File details" inert={!file}>
      <div className="pan">
        {shown && (
          <>
            <header>
              <FileIcon name={shown.name} />
              <h2>{shown.name}</h2>
              <IconButton icon="close" label="Close details" onClick={onClose} />
            </header>
            <div className="look">
              <Preview file={shown} />
              {canView(shown.name) && (
                <button type="button" aria-label={`Open ${shown.name}`} onClick={() => onView(shown)}>
                  {/* The drawing for videos already has a play button. */}
                  {!isVideo(shown.name) && <span><Icon name={getKind(shown.name) === 'media' ? 'play' : 'expand'} /></span>}
                </button>
              )}
            </div>
            <div className="two">
              <button type="button" className="p" onClick={() => onDownload([shown])}><Icon name="download" />Download</button>
              <button type="button" className="d" onClick={() => onDelete([shown])}><Icon name="delete" />Delete</button>
            </div>
            <dl>
              <dt>Type</dt>
              <dd>
                {kinds[getKind(shown.name)].label}
                {getExtension(shown.name) && ` (${getExtension(shown.name).toUpperCase()})`}
              </dd>
              <dt>Size</dt>
              <dd>{formatSize(shown.size)}</dd>
              <dt>Uploaded</dt>
              <dd>{new Date(shown.uploadedAt).toLocaleString(undefined, { dateStyle: 'long', timeStyle: 'short' })}</dd>
            </dl>
          </>
        )}
      </div>
    </section>
  );
}
