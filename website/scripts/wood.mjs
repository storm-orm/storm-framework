// Draws what is on the slash of ST/ORM in the closing wordmark, which is a board
// of OSB painted yellow: the paint that has flaked off its edges, and the bare
// side of the board.
//
//   node scripts/wood.mjs        writes static/img/wood/*.svg
//
// The images hold no yellow and no strands. They lie over the paint the
// stylesheet puts underneath (--paint in custom.css) and over the strands of
// the board, which scripts/osb.mjs lays (--wood-painted).

import {mkdirSync, writeFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';

const OUT = fileURLToPath(new URL('../static/img/wood/', import.meta.url));

/* The shade on the bare side of the board, the wood under the paint with its
   shaded side, and the primer that shows where the paint has broken off. The wood is that of the
   storm board (TONES in scripts/osb.mjs). */
const INK = '#4a2c00';
const BARE = '#dbc59c';
const BARE_DARK = '#b08f62';
const PRIMER = '#f6e6a4';

function random(seed) {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let t = state;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/* Smooth value noise in [-1, 1] that repeats every `columns` by `rows` cells. */
function noise(seed, columns, rows) {
  const next = random(seed);
  const values = Array.from({length: columns * rows}, () => next() * 2 - 1);
  const at = (column, row) =>
    values[(((row % rows) + rows) % rows) * columns + (((column % columns) + columns) % columns)];
  const ease = t => t * t * t * (t * (t * 6 - 15) + 10);
  return (x, y) => {
    const column = Math.floor(x);
    const row = Math.floor(y);
    const across = ease(x - column);
    const down = ease(y - row);
    const top = at(column, row) * (1 - across) + at(column + 1, row) * across;
    const bottom = at(column, row + 1) * (1 - across) + at(column + 1, row + 1) * across;
    return top * (1 - down) + bottom * down;
  };
}

const round = value => String(Math.round(value * 10) / 10).replace(/^(-?)0\./, '$1.');

/* Paint flaked off along an edge. It lets go along the fibres, so the break is
   long and low and frayed rather than cut: several spans of noise, from the
   length of the flake down to a splinter. What lies bare is dry wood, darker
   toward the paint that still stands over it, and a hairline of primer runs
   along the break. Nothing is outlined. `edge` is the y of the edge, `inward`
   the direction into the board. */
function chip({at, length, depth, edge, inward, seed, weight}) {
  const next = random(seed);
  const step = weight * 1.5;
  const steps = Math.max(8, Math.round(length / step));
  const spans = [26, 9, 3].map((span, index) => noise(seed + 10 + index, Math.max(2, Math.round(length / (span * weight))) + 2, 1));
  const peak = 0.3 + next() * 0.4;
  const profile = t => {
    const swell = Math.sin(Math.PI * (t < peak ? (0.5 * t) / peak : 0.5 + (0.5 * (t - peak)) / (1 - peak))) ** 0.7;
    const at = (index, span) => spans[index]((t * length) / (span * weight), 0);
    return Math.max(0.04, swell * (0.52 + 0.4 * at(0, 26) + 0.24 * at(1, 9)) + 0.09 * at(2, 3) * swell);
  };
  const run = (share, lift = 0) => {
    const points = [];
    for (let index = 0; index <= steps; index++) {
      const t = index / steps;
      const y = index === 0 || index === steps ? 0 : depth * profile(t) * share + lift;
      points.push(`${round(at + t * length)} ${round(edge + inward * Math.max(0, y))}`);
    }
    return points;
  };
  const outside = edge - inward * 4;
  const close = `L${round(at + length)} ${round(outside)}L${round(at)} ${round(outside)}z`;
  const bare = `M${run(1).join('L')}`;
  /* Splinters: the fibres of the bare wood, only where it is wide enough. */
  let dark = '';
  let pale = '';
  const splinters = Math.round((length * depth) / (weight * weight * 18));
  for (let count = 0; count < splinters; count++) {
    const t = 0.08 + next() * 0.84;
    const level = next() * 0.86;
    const reach = Math.min(length * 0.3, weight * (5 + next() * 22));
    const ends = Math.min(0.99, t + reach / length);
    if (Math.min(profile(t), profile(ends), profile((t + ends) / 2)) < level) continue;
    const line = `M${round(at + t * length)} ${round(edge + inward * depth * level)}h${round(reach)}`;
    if (next() < 0.62) dark += line; else pale += line;
  }
  return `<path fill="${PRIMER}" d="M${run(1, weight * 0.55).join('L')}${close}"/>`
    + `<path fill="${BARE_DARK}" d="${bare}${close}"/>`
    + `<path fill="${BARE}" d="M${run(0.84).join('L')}${close}"/>`
    + `<g fill="none" stroke-width="${round(weight * 0.5)}"><path stroke="${BARE_DARK}" opacity=".6" d="${dark}"/><path stroke="#ecd9b4" opacity=".6" d="${pale}"/></g>`;
}

const svg = (width, height, body) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">${body}</svg>\n`;

/* The slash of ST/ORM is .43em by 1.09em (.mark-slash in custom.css) and drawn
   here at a thousand units to the em. The board lies along its long edges. */
const SLASH = {width: 430, height: 1090, length: 1240, breadth: 164, lean: 13.49};
const along = body =>
  `<g transform="translate(215 545)rotate(${SLASH.lean - 90})translate(${-SLASH.length / 2} ${-SLASH.breadth / 2})">${body}</g>`;

/* The page ends partway down the slash, so the foot of the board, and whatever
   holds it, is out of sight.

   No two boards in a stack are the same, so there are four of them, and a page
   names the one it closes with (navHtml in tutorialTheme.js). They differ in
   where the paint has chipped; the stylesheet cuts each from its own place in
   the sheet. Distances along the
   board count from its foot, and what lies below about 560 is never seen. A
   chip that is `far` breaks into the edge with the bare side, the others into
   the opposite one. */
const SLASH_BOARDS = [
  {
    chips: [
      {at: 470, length: 74, depth: 17, far: true, seed: 61}, {at: 760, length: 34, depth: 6, far: true, seed: 62},
      {at: 1010, length: 46, depth: 8, seed: 63}, {at: 610, length: 30, depth: 5, seed: 64},
    ],
    end: {at: 296, length: 78, depth: 15, seed: 65},
  },
  {
    chips: [
      {at: 1066, length: 70, depth: 15, far: true, seed: 71}, {at: 640, length: 28, depth: 5, far: true, seed: 72},
      {at: 846, length: 58, depth: 9, seed: 73},
    ],
    end: {at: 372, length: 40, depth: 8, seed: 74},
  },
  {
    chips: [
      {at: 820, length: 88, depth: 16, seed: 81}, {at: 1120, length: 26, depth: 5, seed: 82},
      {at: 930, length: 36, depth: 7, far: true, seed: 83},
    ],
    end: {at: 276, length: 52, depth: 9, seed: 84},
  },
  {
    chips: [
      {at: 700, length: 96, depth: 18, far: true, seed: 91}, {at: 1136, length: 40, depth: 7, seed: 92},
      {at: 880, length: 24, depth: 4, seed: 93}, {at: 980, length: 30, depth: 6, far: true, seed: 94},
    ],
    end: {at: 324, length: 64, depth: 12, seed: 95},
  },
];
function slashBoard({chips, end}) {
  const {length, breadth} = SLASH;
  const side = breadth - 7;
  const edge = `<path fill="${BARE_DARK}" d="M0 ${side}h${length}v12H0z"/><path fill="${INK}" opacity=".3" d="M0 ${side + 4}h${length}v8H0z"/><path fill="${INK}" opacity=".35" d="M0 ${side}h${length}v1.2H0z"/>`;
  const broken = chips.map(({far, ...entry}) =>
    chip({...entry, ...(far ? {edge: side, inward: -1} : {edge: 0, inward: 1}), weight: 1.8})).join('');
  return svg(SLASH.width, SLASH.height, along(edge + broken)
    + chip({...end, edge: 0, inward: 1, weight: 1.8}));
}

mkdirSync(OUT, {recursive: true});
const files = {};
SLASH_BOARDS.forEach((board, index) => { files[`slash-board-${index + 1}.svg`] = slashBoard(board); });
for (const [name, content] of Object.entries(files)) {
  writeFileSync(OUT + name, content);
  console.log(name, `${(content.length / 1024).toFixed(1)} kB`);
}
