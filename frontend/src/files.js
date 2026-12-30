const kindsByExtension = {
  document: 'pdf doc docx txt md rtf odt ppt pptx',
  image: 'jpg jpeg png gif webp avif bmp svg',
  spreadsheet: 'xls xlsx csv ods',
  media: 'mp3 wav m4a ogg flac mp4 mov webm mkv avi',
  archive: 'zip rar 7z tar gz',
};
const kindOf = Object.fromEntries(
  Object.entries(kindsByExtension).flatMap(([kind, list]) => list.split(' ').map((extension) => [extension, kind])),
);

export const kinds = {
  document: { label: 'Document', plural: 'Documents', color: 'var(--doc)' },
  image: { label: 'Image', plural: 'Images', color: 'var(--pic)' },
  spreadsheet: { label: 'Spreadsheet', plural: 'Spreadsheets', color: 'var(--sheet)' },
  media: { label: 'Audio or video', plural: 'Audio and video', color: 'var(--media)' },
  archive: { label: 'Archive', plural: 'Archives', color: 'var(--zip)' },
  other: { label: 'Other', plural: 'Other files', color: 'var(--etc)' },
};

export function getExtension(name) {
  return name.includes('.') ? name.split('.').pop().toLowerCase() : '';
}

export function getKind(name) {
  return kindOf[getExtension(name)] ?? 'other';
}

// Must match MAX_BYTES_PER_USER in StorageLimit.java.
export const storageLimit = 500 * 1024 * 1024;

// Files the viewer can try to show.
export function canView(name) {
  return ['image', 'media'].includes(getKind(name));
}

export function isVideo(name) {
  return ['mp4', 'mov', 'webm', 'mkv', 'avi'].includes(getExtension(name));
}

export function formatSize(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

export function formatDate(value) {
  const date = new Date(value);
  const today = new Date();
  if (date.toDateString() === today.toDateString()) return 'Today';
  const year = date.getFullYear() === today.getFullYear() ? undefined : 'numeric';
  return date.toLocaleDateString(undefined, { month: 'short', day: 'numeric', year });
}

export function sortFiles(files, { by, descending }) {
  const compare = {
    name: (a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }),
    size: (a, b) => a.size - b.size,
    uploadedAt: (a, b) => new Date(a.uploadedAt) - new Date(b.uploadedAt),
  }[by];
  return [...files].sort((a, b) => (descending ? compare(b, a) : compare(a, b)));
}
