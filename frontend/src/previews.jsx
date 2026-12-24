import React, { useEffect, useRef, useState } from 'react';
import { getFileUrl } from './api.js';
import { getKind, isVideo } from './files.js';
import { FileIcon } from './icons.jsx';

// The drawings are fixed SVG text. File names only choose which one is used and never end up inside it.
const pictures = {
  dunes:
    '<svg viewBox="0 0 500 400" preserveAspectRatio="xMidYMid slice"><defs><linearGradient id="a" x2="0" y2="1"><stop stop-color="#ff7e5f"/><stop offset="1" stop-color="#ffd59a"/></linearGradient></defs><path fill="url(#a)" d="M0 0h500v400H0z"/><circle cx="345" cy="150" r="46" fill="#fff3d6"/><path fill="#e8925f" d="M0 250Q130 170 270 235T500 205V400H0z"/><path fill="#b9573f" d="M0 310Q120 215 250 270Q360 320 500 255V400H0z"/><path fill="#7a2f35" d="M250 270Q200 330 60 400H500V255Q360 320 250 270z"/></svg>',
  harbour:
    '<svg viewBox="0 0 500 400" preserveAspectRatio="xMidYMid slice"><defs><linearGradient id="b" x2="0" y2="1"><stop stop-color="#8bd3f0"/><stop offset="1" stop-color="#e9f8f4"/></linearGradient><linearGradient id="c" x2="0" y2="1"><stop stop-color="#1c8fa8"/><stop offset="1" stop-color="#0b4d6e"/></linearGradient></defs><path fill="url(#b)" d="M0 0h500v400H0z"/><path fill="url(#c)" d="M0 205h500v195H0z"/><path fill="#5d8f8a" d="M300 205Q360 130 420 160T500 140V205z"/><path fill="#0a3550" d="M120 262h130q-14 34-40 34h-56q-26 0-34-34z"/><path fill="#fff" d="M182 90v160h-66q46-66 66-160z"/><path fill="#ffdf6b" d="M192 112q56 70 54 138h-54z"/><path stroke="#7fd0dc" stroke-width="5" d="M60 325h110M260 345h150M330 285h90"/></svg>',
};

function draw(background, shapes) {
  return `<svg viewBox="0 0 320 210" preserveAspectRatio="xMidYMid slice"><path fill="${background}" d="M0 0h320v210H0z"/>${shapes}</svg>`;
}

// Gives each file its own drawing that stays the same every time it is shown.
function createRandom(name) {
  let state = [...name].reduce((hash, letter) => (hash * 31 + letter.codePointAt(0)) >>> 0, 7);
  return (limit) => {
    state = (Math.imul(state, 1103515245) + 12345) >>> 0;
    return (state >>> 8) % limit;
  };
}

function drawDocument(random) {
  let shapes = '<path fill="#fff" d="M66 26h188v200H66z"/>';
  shapes += `<rect x="88" y="48" width="${70 + random(50)}" height="11" rx="2" fill="#34435e"/>`;
  for (let line = 0; line < 9; line++) {
    const width = line % 4 === 3 ? 50 + random(50) : 124 + random(20);
    shapes += `<rect x="88" y="${76 + line * 14}" width="${width}" height="5" rx="2" fill="#c3cddd"/>`;
  }
  return draw('#dfe8f8', shapes);
}

function drawSpreadsheet(random) {
  let shapes = '<path fill="#fff" d="M36 28h260v190H36z"/><path fill="#2f9a62" d="M36 28h260v24H36z"/>';
  for (let row = 0; row < 7; row++) {
    for (let column = 0; column < 4; column++) {
      const color = column === 3 ? '#86c7a4' : '#c9d5ce';
      shapes += `<rect x="${48 + column * 64}" y="${62 + row * 22}" width="${column ? 22 + random(22) : 44}" height="6" rx="2" fill="${color}"/>`;
    }
    shapes += `<path stroke="#e3ebe6" d="M36 ${76 + row * 22}h260"/>`;
  }
  return draw('#d9efe2', shapes);
}

function drawAudio(random) {
  let shapes = '';
  for (let bar = 0; bar < 34; bar++) {
    const height = 14 + random(50) + 50 * Math.sin(bar / 33 * Math.PI);
    shapes += `<rect x="${26 + bar * 8}" y="${105 - height / 2}" width="4.5" height="${height}" rx="2" fill="#8059d4"/>`;
  }
  return draw('#e8e0f8', shapes);
}

const video = draw('#2b2140', '<path fill="#57418a" d="M0 150Q80 90 160 140T320 110v100H0z"/><circle cx="160" cy="100" r="30" fill="#fff"/><path fill="#2b2140" d="M152 86l22 14-22 14z"/>');
const archive = draw('#f8e8cb', '<path fill="#c98516" d="M92 62h52l12 14h72v92H92z"/><path fill="#e5a63b" d="M92 88h136v80H92z"/><path stroke="#fff" stroke-width="7" stroke-dasharray="7 7" d="M160 88v52"/><rect x="151" y="136" width="18" height="20" rx="4" fill="#fff"/>');
const image = draw('#f9e1eb', '<circle cx="216" cy="70" r="18" fill="#fff"/><path fill="#e79bbb" d="M0 210l100-110 74 80 46-44 100 74z"/>');

function drawFile(name) {
  const random = createRandom(name);
  switch (getKind(name)) {
    case 'spreadsheet': return drawSpreadsheet(random);
    case 'media': return isVideo(name) ? video : drawAudio(random);
    case 'archive': return archive;
    case 'image': return image;
    default: return drawDocument(random);
  }
}

// Loads the real picture once it is close to being on screen.
function Picture({ file, fallback }) {
  const holder = useRef(null);
  const [url, setUrl] = useState(null);
  const [state, setState] = useState('loading');

  useEffect(() => {
    let active = true;
    const observer = new IntersectionObserver(async ([entry]) => {
      if (!entry.isIntersecting) return;
      observer.disconnect();
      try {
        const nextUrl = await getFileUrl(file.key);
        if (active) setUrl(nextUrl);
      } catch {
        if (active) setState('failed');
      }
    }, { rootMargin: '200px' });
    observer.observe(holder.current);
    return () => {
      active = false;
      observer.disconnect();
    };
  }, [file.key]);

  if (state === 'failed') return fallback;
  return (
    <span ref={holder} className={state === 'loaded' ? 'picture loaded' : 'picture'}>
      {url && <img src={url} alt="" draggable="false" onLoad={() => setState('loaded')} onError={() => setState('failed')} />}
    </span>
  );
}

function Drawing({ html }) {
  return <span className="drawing" dangerouslySetInnerHTML={{ __html: html }} />;
}

export function Preview({ file }) {
  const drawing = <Drawing html={drawFile(file.name)} />;
  return (
    <div className="pv">
      {getKind(file.name) === 'image' ? <Picture key={file.key} file={file} fallback={drawing} /> : drawing}
    </div>
  );
}

export function Thumbnail({ file }) {
  const icon = <FileIcon name={file.name} />;
  return (
    <span className="th">
      {getKind(file.name) === 'image' ? <Picture file={file} fallback={icon} /> : icon}
    </span>
  );
}

const sceneFiles = [
  { name: 'Dunes at sunset.jpg', picture: 'dunes', x: '8%', y: '9%', width: '44%', tilt: '-5deg', depth: 14 },
  { name: 'Lease agreement.pdf', x: '56%', y: '5%', width: '35%', tilt: '4deg', depth: 8 },
  { name: 'Monthly budget.xlsx', x: '50%', y: '38%', width: '44%', tilt: '-3deg', depth: 22 },
  { name: 'Harbour morning.jpg', picture: 'harbour', x: '7%', y: '47%', width: '35%', tilt: '5deg', depth: 10 },
  { name: 'Voice memo.mp3', x: '30%', y: '72%', width: '36%', tilt: '-4deg', depth: 16 },
];

// The pile of files beside the login form. It shifts slightly with the mouse.
export function Scene() {
  const scene = useRef(null);

  useEffect(() => {
    function move(event) {
      scene.current.style.setProperty('--mx', 1 - event.clientX / window.innerWidth * 2);
      scene.current.style.setProperty('--my', 1 - event.clientY / window.innerHeight * 2);
    }
    window.addEventListener('pointermove', move);
    return () => window.removeEventListener('pointermove', move);
  }, []);

  return (
    <div className="scene" ref={scene} aria-hidden="true">
      {sceneFiles.map(({ name, picture, x, y, width, tilt, depth }) => (
        <div key={name} style={{ '--x': x, '--y': y, '--w': width, '--r': tilt, '--d': depth }}>
          <Drawing html={picture ? pictures[picture] : drawFile(name)} />
          <span className="cap"><FileIcon name={name} /><b>{name}</b></span>
        </div>
      ))}
    </div>
  );
}
