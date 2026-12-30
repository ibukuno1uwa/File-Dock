import React from 'react';
import { getKind, kinds } from './files.js';

const paths = {
  search: ['M11 4a7 7 0 1 0 0 14a7 7 0 0 0 0-14M16 16l5 5'],
  upload: ['M12 16V4M7 9l5-5 5 5', 'M4 16v4h16v-4'],
  download: ['M12 4v11M7 11l5 5 5-5M4 20h16'],
  delete: ['M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13'],
  play: ['M8 5l11 7-11 7z'],
  expand: ['M4 10V4h6M20 14v6h-6M4 4l6 6M20 20l-6-6'],
  close: ['M6 6l12 12M18 6L6 18'],
  check: ['M5 12l5 5 9-10'],
  retry: ['M20 12a8 8 0 1 1-2.5-5.8M20 3v5h-5'],
  arrow: ['M12 19V5M6 11l6-6 6 6'],
  logout: ['M14 4H5v16h9M10 12h11M17 8l4 4-4 4'],
  list: ['M4 6h16M4 12h16M4 18h16'],
  grid: ['M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z'],
  all: ['M3 6h6l2 2h10v11H3z'],
  document: ['M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6'],
  image: ['M4 5h16v14H4zM4 16l5-5 4 4 3-3 4 4M15 9h.01'],
  spreadsheet: ['M4 4h16v16H4zM4 10h16M10 4v16'],
  media: ['M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0a2.5 2.5 0 0 1 5 0M19 16a2.5 2.5 0 1 1-5 0a2.5 2.5 0 0 1 5 0'],
  archive: ['M4 8h16v12H4zM3 4h18v4H3zM10 12h4'],
  other: ['M6 3h8l4 4v14H6zM14 3v4h4'],
};

const symbols = {
  document: 'M6 13h10M6 17h10M6 21h6',
  image: 'M5 21l4-5 3 3 2-2 3 4z',
  spreadsheet: 'M6 13h10v8H6zM6 17h10M11 13v8',
  media: 'M9 13l6 4-6 4z',
  archive: 'M11 4v3M11 10v3M11 16v4',
};

export function Icon({ name }) {
  return (
    <svg className="i" viewBox="0 0 24 24" aria-hidden="true">
      {paths[name].map((path) => <path key={path} d={path} />)}
    </svg>
  );
}

export function IconButton({ icon, label, className = '', ...props }) {
  return (
    <button type="button" className={`ib ${className}`} aria-label={label} title={label} {...props}>
      <Icon name={icon} />
    </button>
  );
}

export function FileIcon({ name }) {
  const kind = getKind(name);
  return (
    <svg className="fi" style={{ '--c': kinds[kind].color }} viewBox="0 0 22 26" aria-hidden="true">
      <path fill="currentColor" d="M3 0h11l8 8v15a3 3 0 0 1-3 3H3a3 3 0 0 1-3-3V3a3 3 0 0 1 3-3z" />
      <path fill="#fff" opacity=".45" d="M14 0l8 8h-6a2 2 0 0 1-2-2z" />
      {symbols[kind] && (
        <path d={symbols[kind]} fill="none" stroke="#fff" strokeWidth="1.7" strokeLinejoin="round" strokeLinecap="round" />
      )}
    </svg>
  );
}

export function Logo() {
  return (
    <div className="brand">
      <svg viewBox="0 0 30 30" aria-hidden="true">
        <path fill="#07564a" d="M3 8a3 3 0 0 1 3-3h6l3 3h9a3 3 0 0 1 3 3v3H3z" />
        <path fill="#fff" d="M7 9h16v8H7z" />
        <path fill="#0f8a77" d="M3 13h24v10a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3z" />
      </svg>
      <span>File Dock</span>
    </div>
  );
}
