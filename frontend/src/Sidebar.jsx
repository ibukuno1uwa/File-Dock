import React, { useLayoutEffect, useRef } from 'react';
import { formatSize, getKind, kinds, storageLimit } from './files.js';
import { Icon } from './icons.jsx';

export function Sidebar({ files, tab, onTab, onUpload }) {
  const nav = useRef(null);
  const pill = useRef(null);
  const picker = useRef(null);

  const sizes = {};
  const counts = { all: files.length };
  for (const file of files) {
    const kind = getKind(file.name);
    sizes[kind] = (sizes[kind] ?? 0) + file.size;
    counts[kind] = (counts[kind] ?? 0) + 1;
  }
  const used = files.reduce((total, file) => total + file.size, 0);
  const largestFirst = Object.keys(sizes).sort((a, b) => sizes[b] - sizes[a]);
  // "Other files" only appears when there are some.
  const tabs = ['all', ...Object.keys(kinds).filter((kind) => kind !== 'other' || counts.other || tab === 'other')];

  // Slides the highlight behind the chosen tab.
  useLayoutEffect(() => {
    function place() {
      const button = nav.current.querySelector('.on');
      Object.assign(pill.current.style, {
        transform: `translate(${button.offsetLeft}px, ${button.offsetTop}px)`,
        width: `${button.offsetWidth}px`,
        height: `${button.offsetHeight}px`,
      });
    }
    place();
    const observer = new ResizeObserver(place);
    observer.observe(nav.current);
    return () => observer.disconnect();
  }, [tab, tabs.length]);

  return (
    <aside>
      <button type="button" className="upb" onClick={() => picker.current.click()}><Icon name="upload" />Upload</button>
      <input
        hidden
        multiple
        type="file"
        ref={picker}
        onChange={(event) => {
          onUpload([...event.target.files]);
          event.target.value = '';
        }}
      />
      <nav ref={nav} aria-label="File types">
        <i className="pill" ref={pill} />
        {tabs.map((name) => (
          <button
            key={name}
            type="button"
            className={name === tab ? 'on' : ''}
            aria-current={name === tab ? 'page' : undefined}
            onClick={() => onTab(name)}
          >
            <Icon name={name} />
            <span>{name === 'all' ? 'All files' : kinds[name].plural}</span>
            <small>{counts[name] ?? 0}</small>
          </button>
        ))}
      </nav>
      {files.length > 0 && (
        <div className="use">
          <strong>{formatSize(used)} of {storageLimit / 1024 / 1024} MB used</strong>
          <div>
            {largestFirst.map((kind) => (
              <i
                key={kind}
                style={{ '--c': kinds[kind].color, flexGrow: sizes[kind], flexBasis: 0 }}
                title={`${kinds[kind].plural}: ${formatSize(sizes[kind])}`}
              />
            ))}
            <i style={{ '--c': '#d9dbd8', flexGrow: Math.max(0, storageLimit - used), flexBasis: 0 }} />
          </div>
          <p>Mostly {kinds[largestFirst[0]].plural.toLowerCase()}</p>
        </div>
      )}
    </aside>
  );
}
