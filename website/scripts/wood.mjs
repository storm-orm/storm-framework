// Draws the painted wood of the site: the storm boards on the landing page and
// the slash of ST/ORM in the headline and the closing wordmark.
//
//   node scripts/wood.mjs        writes static/img/wood/*.svg
//
// The images hold no yellow. Grain, knots and chips are transparent layers over
// whatever paint the stylesheet puts underneath (--paint in custom.css), so the
// color of the boards is set in one place and the texture never has to follow.
//
// Grain is traced, not tiled from noise: a board is a field that gives the
// growth ring at every point of its face. It rises away from the heart of the
// trunk, which comes nearer to the face and further from it along the length,
// is bent by slow waves, and parts around each knot the way water parts around
// a stone. The lines are the contours of that field, so they run together,
// close into long arches and flow around knots without ever crossing.

import {mkdirSync, writeFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';

const OUT = fileURLToPath(new URL('../static/img/wood/', import.meta.url));

/* The ink of the grain, the wood under the paint with its shaded side, and the
   primer that shows where the paint has broken off. */
const INK = '#4a2c00';
const BARE = '#c9a878';
const BARE_DARK = '#8d683f';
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

/* The field of a board: its value is the growth ring a point belongs to. The
   board repeats in both directions, so it can be laid over any length. */
function field({width, height, heart, waves, knots, seed}) {
  const wander = noise(seed + 900, heart.turns, 1);
  const deepen = noise(seed + 901, heart.turns, 1);
  const layers = waves.map(({along, across, depth}, index) => {
    const columns = Math.max(1, Math.round(width / along));
    const rows = Math.max(1, Math.round(height / across));
    const sample = noise(seed + index * 101, columns, rows);
    return (x, y) => depth * sample((x / width) * columns, (y / height) * rows);
  });
  return (x, y) => {
    let across = y;
    for (const layer of layers) across += layer(x, y);
    for (const knot of knots) {
      for (const shift of [-width, 0, width]) {
        const dx = (x - knot.x - shift) / knot.stretch;
        const dy = y - knot.y;
        const square = dx * dx + dy * dy;
        const reach = (knot.radius * 1.7) ** 2;
        across -= (dy * reach) / Math.max(square, reach * 0.6);
      }
    }
    const turn = (x / width) * heart.turns;
    let aside = across - heart.y - heart.wander * wander(turn, 0);
    aside -= height * Math.round(aside / height);
    const below = heart.depth * (0.5 + 0.5 * deepen(turn + 0.5, 0));
    /* One flank of the trunk is sawn steeper than the other. They agree again
       where the image wraps, or the lines would pile up there. */
    const wrap = (aside / (height / 2)) ** 2;
    if (aside > 0) aside *= heart.slant + (1 - heart.slant) * wrap;
    return Math.hypot(aside, below);
  };
}

/* The contours of a field at one level, as open or closed runs of points. */
function contours(sampled, columns, rows, cell, level) {
  const crossings = new Map();
  const point = (column, row, horizontal) => {
    const a = sampled[row * (columns + 1) + column];
    const b = horizontal
      ? sampled[row * (columns + 1) + column + 1]
      : sampled[(row + 1) * (columns + 1) + column];
    const t = (level - a) / (b - a);
    return horizontal
      ? [(column + t) * cell.x, row * cell.y]
      : [column * cell.x, (row + t) * cell.y];
  };
  const link = (from, to) => {
    for (const [here, there] of [[from, to], [to, from]]) {
      if (!crossings.has(here.key)) crossings.set(here.key, {at: here.at, next: []});
      crossings.get(here.key).next.push(there.key);
    }
  };
  for (let row = 0; row < rows; row++) {
    for (let column = 0; column < columns; column++) {
      const corner = row * (columns + 1) + column;
      const above = [sampled[corner], sampled[corner + 1]].map(value => value > level);
      const below = [sampled[corner + columns + 1], sampled[corner + columns + 2]].map(value => value > level);
      const edges = [];
      const edge = (c, r, horizontal) =>
        edges.push({key: `${horizontal ? 'h' : 'v'}${c},${r}`, at: point(c, r, horizontal)});
      if (above[0] !== above[1]) edge(column, row, true);
      if (above[1] !== below[1]) edge(column + 1, row, false);
      if (below[0] !== below[1]) edge(column, row + 1, true);
      if (above[0] !== below[0]) edge(column, row, false);
      if (edges.length >= 2) link(edges[0], edges[1]);
      if (edges.length === 4) link(edges[2], edges[3]);
    }
  }
  const seen = new Set();
  const runs = [];
  const walk = start => {
    const run = [];
    let key = start;
    while (key !== undefined && !seen.has(key)) {
      seen.add(key);
      const node = crossings.get(key);
      run.push(node.at);
      key = node.next.find(candidate => !seen.has(candidate));
    }
    return run;
  };
  for (const [key, node] of crossings) if (node.next.length === 1 && !seen.has(key)) runs.push(walk(key));
  for (const key of crossings.keys()) if (!seen.has(key)) runs.push(walk(key));
  return runs;
}

/* Points at an even distance along a run, so that a line can be given a width
   that varies with its length. */
function resample(run, step) {
  const points = [run[0]];
  let carried = 0;
  for (let index = 1; index < run.length; index++) {
    const [x0, y0] = run[index - 1];
    const [x1, y1] = run[index];
    const length = Math.hypot(x1 - x0, y1 - y0);
    let at = step - carried;
    while (at <= length) {
      points.push([x0 + ((x1 - x0) * at) / length, y0 + ((y1 - y0) * at) / length]);
      at += step;
    }
    carried = length - (at - step);
  }
  points.push(run[run.length - 1]);
  return points;
}

const round = value => String(Math.round(value * 10) / 10).replace(/^(-?)0\./, '$1.');

/* A smooth closed outline through the midpoints of its corners, in relative
   coordinates, which keeps the files small. */
function outline(points) {
  const middle = (a, b) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
  const snap = p => [Math.round(p[0] * 10) / 10, Math.round(p[1] * 10) / 10];
  let at = snap(points[0]);
  let path = `M${round(at[0])} ${round(at[1])}`;
  for (let index = 1; index < points.length; index++) {
    const corner = snap(points[index]);
    const end = index === points.length - 1 ? corner : snap(middle(points[index], points[index + 1]));
    const numbers = [corner[0] - at[0], corner[1] - at[1], end[0] - at[0], end[1] - at[1]].map(round);
    path += `q${numbers.join(' ').replace(/ -/g, '-')}`;
    at = end;
  }
  return `${path}z`;
}

/* Whether a point lies in the rings of a knot, which no line of grain enters. */
const insideKnot = ({x, y, radius, stretch}, point) =>
  Math.hypot((point[0] - x) / Math.min(1.35, stretch * 0.75), (point[1] - y) / 0.92) < radius * 1.7;

/* A grain line as a ribbon: it swells and thins along its length, tapers to
   nothing at its ends, and breaks where the wood is softer. */
function ribbons(run, {weight, step, seed, width, knots}) {
  const points = resample(run, step);
  if (points.length < 5) return [];
  /* The swell follows the length of the board and repeats with it, so a line
     leaves one end of the image as it enters the other. */
  const cells = Math.round(width / 130);
  const swell = noise(seed + 7, cells, 1);
  const ripple = noise(seed + 8, cells * 3, 1);
  const pieces = [];
  let piece = [];
  points.forEach(point => {
    const along = (point[0] / width) * cells;
    const strength = 0.62 + 0.55 * swell(along, 0) + 0.3 * ripple(along * 3, 0);
    if (strength > 0.16 && !knots.some(knot => insideKnot(knot, point))) piece.push({point, strength});
    else if (piece.length) { pieces.push(piece); piece = []; }
  });
  if (piece.length) pieces.push(piece);
  return pieces.filter(entries => entries.length > 4).map(entries => {
    const left = [];
    const right = [];
    entries.forEach(({point, strength}, index) => {
      const before = entries[Math.max(0, index - 1)].point;
      const after = entries[Math.min(entries.length - 1, index + 1)].point;
      const length = Math.hypot(after[0] - before[0], after[1] - before[1]) || 1;
      const normal = [-(after[1] - before[1]) / length, (after[0] - before[0]) / length];
      const taper = Math.min(1, index / 3, (entries.length - 1 - index) / 3);
      const half = (weight * Math.min(1.25, strength) * taper) / 2;
      left.push([point[0] + normal[0] * half, point[1] + normal[1] * half]);
      right.push([point[0] - normal[0] * half, point[1] - normal[1] * half]);
    });
    return outline([...left, ...right.reverse()]);
  });
}

/* The grain of one board. `rings` sets how far apart the lines stand; the
   distance wanders, because a tree does not grow evenly. */
function grain(board) {
  const {width, height, rings, weight, seed, step, resolution, alpha} = board;
  const value = field(board);
  /* Traced a little past both ends, where the lines taper out of sight. */
  const margin = resolution.x * Math.ceil((step * 5) / resolution.x);
  const columns = Math.round((width + margin * 2) / resolution.x);
  const rows = Math.round(height / resolution.y);
  const cell = {x: (width + margin * 2) / columns, y: height / rows};
  const sampled = new Float64Array((columns + 1) * (rows + 1));
  for (let row = 0; row <= rows; row++) {
    for (let column = 0; column <= columns; column++) {
      sampled[row * (columns + 1) + column] = value(column * cell.x - margin, row * cell.y) + 1e-7;
    }
  }
  const next = random(seed + 1);
  const levels = [];
  const last = (height / 2) * 0.97;
  let level = rings * 0.5;
  let pace = 1;
  while (level < last) {
    levels.push(level);
    pace = Math.min(1.75, Math.max(0.45, pace + (next() - 0.5) * 0.9));
    /* Near the heart the saw meets the rings at a shallow angle, and the same
       growth covers more of the face: closer contours keep it from going bare. */
    level += rings * pace * Math.min(1, 0.34 + level / (height * 0.3));
  }
  /* Three strengths of line: most are faint, a few carry the figure. */
  const groups = {faint: [], plain: [], strong: []};
  levels.forEach((base, index) => {
    const draw = next();
    const group = draw < 0.4 ? 'faint' : draw < 0.82 ? 'plain' : 'strong';
    const heavy = {faint: 0.8, plain: 1, strong: 1.45}[group];
    for (const run of contours(sampled, columns, rows, cell, base)) {
      const placed = run.map(([x, y]) => [x - margin, y]);
      groups[group].push(...ribbons(placed, {weight: weight * heavy, step, seed: seed + index * 37 + 3, width, knots: board.knots}));
    }
  });
  const lines = Object.entries(groups)
    .map(([name, paths]) => `<path opacity="${alpha[name]}" d="${paths.join('')}"/>`)
    .join('');
  /* Fibres: the bulk of what is seen of wood under a coat of paint. Very many,
     hair-fine and faint, lying the way the rings run, most of them shaded and
     some catching light. No single one is meant to be noticed. */
  const hairs = {shade: '', deep: '', light: ''};
  for (let count = 0; count < board.fibres; count++) {
    const x = next() * width;
    const y = next() * height;
    const reach = board.hair * (14 + next() ** 2 * 110);
    const slope = (value(x - 4, y) - value(x + 4, y)) / 8 / ((value(x, y + 1) - value(x, y - 1)) / 2 || 1);
    if (Math.abs(slope) > 0.3 || board.knots.some(entry => insideKnot(entry, [x, y]))) continue;
    const draw = next();
    hairs[draw < 0.64 ? 'shade' : draw < 0.74 ? 'deep' : 'light'] += `M${Math.round(x)} ${round(y)}l${Math.round(reach)} ${round(reach * slope)}`;
  }
  const hair = (d, color, share, opacity) =>
    `<path stroke="${color}" stroke-width="${round(board.hair * share)}" opacity="${opacity}" d="${d}"/>`;
  return {
    lines,
    hairs: `<g fill="none">${hair(hairs.shade, INK, 0.7, alpha.fibre)}${hair(hairs.deep, INK, 0.8, alpha.fibre * 1.4)}${hair(hairs.light, '#fff', 0.8, alpha.fibre * 1.6)}</g>`,
  };
}

/* The unevenness of a painted face: broad, soft patches along the board where
   the coat is a little thinner or the wood under it a little darker. They wrap
   with the image. */
function patches({width, height, seed}, count, opacity) {
  const next = random(seed + 500);
  let body = '';
  for (let index = 0; index < count; index++) {
    const x = next() * width;
    const y = next() * height;
    const rx = width * (0.1 + next() * 0.16);
    const ry = height * (0.12 + next() * 0.22);
    const fill = index % 3 === 2 ? 'light' : 'shade';
    for (const shift of [-width, 0, width]) {
      if (x + shift + rx < 0 || x + shift - rx > width) continue;
      body += `<ellipse cx="${round(x + shift)}" cy="${round(y)}" rx="${round(rx)}" ry="${round(ry)}" fill="url(#${fill})"/>`;
    }
  }
  return `<g opacity="${opacity}">${body}</g>`;
}

/* Soft fills: shade and light that fade out to nothing, the wood in a chip and
   the steel of a nail. */
const SOFT = '<defs>'
  + `<radialGradient id="shade"><stop stop-color="${INK}"/><stop offset=".45" stop-color="${INK}" stop-opacity=".5"/><stop offset="1" stop-color="${INK}" stop-opacity="0"/></radialGradient>`
  + '<radialGradient id="light"><stop stop-color="#fff"/><stop offset=".45" stop-color="#fff" stop-opacity=".5"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></radialGradient>'
  + '<linearGradient id="steel" x1=".2" y1="0" x2=".8" y2="1"><stop stop-color="#6f7579"/><stop offset="1" stop-color="#4b5154"/></linearGradient>'
  + '<linearGradient id="rim" x1=".2" y1="0" x2=".8" y2="1"><stop stop-color="#a3a9ac"/><stop offset=".45" stop-color="#596064"/><stop offset="1" stop-color="#23282b"/></linearGradient>'
  + '</defs>';

/* A knot under paint: a soft darkening that the grain flows around, a denser
   heart a little off its middle, and fine broken traces of its rings. */
function knot({x, y, radius, stretch}, {seed, weight, opacity}) {
  const next = random(seed);
  const wide = radius * Math.min(1.35, stretch * 0.75);
  const blot = (scale, share, dx = 0, dy = 0) =>
    `<ellipse cx="${round(x + dx * wide)}" cy="${round(y + dy * radius)}" rx="${round(wide * scale)}" ry="${round(radius * scale * 0.9)}" fill="url(#shade)" opacity="${round(opacity * share * 100) / 100}"/>`;
  let traces = '';
  for (let index = 0; index < 13; index++) {
    const scale = 0.3 + (index / 13) * 1.15 + next() * 0.06;
    const from = next() * Math.PI * 2;
    const sweep = 0.5 + next() * 1.3;
    const at = angle => {
      const uneven = scale * (1 + 0.06 * Math.sin(angle * 2 + seed) + 0.04 * Math.sin(angle * 3 + index));
      return `${round(x + Math.cos(angle) * wide * uneven)} ${round(y + Math.sin(angle) * radius * 0.9 * uneven)}`;
    };
    const steps = [0, 0.25, 0.5, 0.75, 1].map(share => at(from + sweep * share));
    traces += `M${steps[0]}Q${steps[1]} ${steps[2]}T${steps[4]}`;
  }
  return blot(2.1, 0.55) + blot(1.15, 0.8, 0.06, 0.04) + blot(0.5, 1.2, 0.1, 0.08)
    + `<path fill="none" stroke="${INK}" stroke-width="${round(weight * 0.6)}" opacity="${round(opacity * 70) / 100}" d="${traces}"/>`;
}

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

/* The flat head of a steel nail, driven flush: a dull disc, a worn rim that
   catches light on one side and turns dark on the other, and a soft hollow where
   it has pressed the paint down, with a scuff from the hammer. `turn` is how far it went in askew, which turns the
   scuff. */
function nail({x, y, radius, turn}) {
  const at = share => round(radius * share);
  return `<g transform="translate(${round(x)} ${round(y)})">`
    + `<ellipse cx="${at(0.12)}" cy="${at(0.2)}" rx="${at(1.65)}" ry="${at(1.6)}" fill="url(#shade)" opacity=".75"/>`
    + `<ellipse rx="${at(1)}" ry="${at(0.95)}" fill="url(#rim)"/><ellipse rx="${at(0.87)}" ry="${at(0.82)}" fill="url(#steel)"/>`
    + `<path transform="rotate(${turn - 30})" d="M${at(-0.42)} ${at(-0.1)}h${at(0.62)}M${at(-0.2)} ${at(0.12)}h${at(0.5)}M${at(-0.34)} ${at(0.3)}h${at(0.3)}" stroke="#b3babd" stroke-opacity=".28" stroke-width="${at(0.07)}"/></g>`;
}

const svg = (width, height, body) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">${SOFT}${body}</svg>\n`;

/* The grain twice: dark in the hollows, and once more in white just beside it,
   which is how a line of grain catches light through a coat of paint. */
const relief = (body, shift, light) =>
  `<defs><g id="g">${body}</g></defs><use href="#g" fill="#fff" opacity="${light}" transform="translate(0 ${shift})"/><use href="#g" fill="${INK}"/>`;

/* The face of the storm boards, repeating in both directions. */
function boardFace() {
  const board = {
    width: 1920, height: 300, seed: 41, rings: 3.6, weight: 0.62, step: 26, fibres: 2800, hair: 0.62, resolution: {x: 8, y: 1.5},
    heart: {y: 128, wander: 34, depth: 58, turns: 4, slant: 0.72},
    waves: [{along: 640, across: 100, depth: 13}, {along: 274, across: 60, depth: 5}, {along: 96, across: 25, depth: 1.1}],
    knots: [{x: 1392, y: 122, radius: 12, stretch: 2.1}, {x: 330, y: 226, radius: 9, stretch: 2.3}],
    alpha: {faint: 0.07, plain: 0.11, strong: 0.14, fibre: 0.09},
  };
  const knots = board.knots.map((entry, index) => knot(entry, {seed: 5 + index, weight: 0.9, opacity: 0.2})).join('');
  const {lines, hairs} = grain(board);
  return svg(board.width, board.height, patches(board, 11, 0.07) + relief(lines, 0.7, 0.22) + hairs + knots);
}

/* Chips along the edge of a board, drawn for the top; the stylesheet flips the
   strip for the bottom and lays each one at its own offset. */
function boardEdge() {
  const chips = [
    [262, 148, 8], [452, 22, 2], [748, 58, 3.5], [1096, 17, 1.8],
    [1318, 40, 2.6], [1540, 176, 9.5], [1846, 30, 2.4],
  ];
  return svg(1920, 14, chips.map(([at, length, depth], index) =>
    chip({at, length, depth, edge: 0, inward: 1, seed: 300 + index, weight: 0.9})).join(''));
}

/* The slash of ST/ORM is .43em by 1.09em (.mark-slash in custom.css) and drawn
   here at a thousand units to the em. The board lies along its long edges. */
const SLASH = {width: 430, height: 1090, length: 1240, breadth: 164, lean: 13.49};
const along = body =>
  `<g transform="translate(215 545)rotate(${SLASH.lean - 90})translate(${-SLASH.length / 2} ${-SLASH.breadth / 2})">${body}</g>`;

/* In the headline: grain and one knot, nothing else. */
function slashPlain() {
  const board = {
    width: SLASH.length, height: SLASH.breadth, seed: 77, rings: 12, weight: 4, step: 30, fibres: 520, hair: 3.4, resolution: {x: 8, y: 2},
    heart: {y: 84, wander: 20, depth: 60, turns: 2, slant: 0.8},
    waves: [{along: 620, across: 82, depth: 10}, {along: 248, across: 55, depth: 4}],
    knots: [{x: 742, y: 98, radius: 19, stretch: 2.2}],
    alpha: {faint: 0.09, plain: 0.13, strong: 0.18, fibre: 0.1},
  };
  const {lines, hairs} = grain(board);
  return svg(SLASH.width, SLASH.height,
    along(`${patches(board, 5, 0.09)}<g fill="${INK}">${lines}</g>${hairs}${knot(board.knots[0], {seed: 12, weight: 4, opacity: 0.26})}`));
}

/* In the closing wordmark, four times the size: finer grain, the bare side of
   the board, chips and the nails at the top. The page ends partway down the
   slash, so the foot of the board, and whatever holds it there, is out of
   sight.

   No two boards in a stack are the same, so there are four of them, and a page
   names the one it closes with (navHtml in tutorialTheme.js). They differ in
   where the heart of the trunk runs, where the knots sit, where the paint has
   chipped and how many nails went in, and where. Distances along the board count
   from its foot, and what lies below about 560 is never seen. A chip that is
   `far` breaks into the edge with the bare side, the others into the opposite
   one. */
const SLASH_BOARDS = [
  {
    seed: 19, heart: {y: 70, wander: 26, depth: 64, turns: 2, slant: 0.75},
    knots: [{x: 872, y: 74, radius: 15, stretch: 2}],
    chips: [
      {at: 470, length: 74, depth: 17, far: true, seed: 61}, {at: 760, length: 34, depth: 6, far: true, seed: 62},
      {at: 1010, length: 46, depth: 8, seed: 63}, {at: 610, length: 30, depth: 5, seed: 64},
    ],
    end: {at: 296, length: 78, depth: 15, seed: 65},
    nails: [{x: 318, y: 70, turn: 12}],
  },
  {
    seed: 46, heart: {y: 108, wander: 18, depth: 78, turns: 3, slant: 0.7},
    knots: [{x: 716, y: 48, radius: 18, stretch: 2.2}],
    chips: [
      {at: 1066, length: 70, depth: 15, far: true, seed: 71}, {at: 640, length: 28, depth: 5, far: true, seed: 72},
      {at: 846, length: 58, depth: 9, seed: 73},
    ],
    end: {at: 372, length: 40, depth: 8, seed: 74},
    nails: [{x: 296, y: 58, turn: -16}, {x: 367, y: 83, turn: 21}],
  },
  {
    seed: 83, heart: {y: 44, wander: 30, depth: 46, turns: 2, slant: 0.85},
    knots: [{x: 1004, y: 112, radius: 12, stretch: 2.1}, {x: 668, y: 92, radius: 16, stretch: 1.9}],
    chips: [
      {at: 820, length: 88, depth: 16, seed: 81}, {at: 1120, length: 26, depth: 5, seed: 82},
      {at: 930, length: 36, depth: 7, far: true, seed: 83},
    ],
    end: {at: 276, length: 52, depth: 9, seed: 84},
    nails: [{x: 341, y: 52, turn: -9}],
  },
  {
    seed: 128, heart: {y: 84, wander: 34, depth: 92, turns: 2, slant: 0.78},
    knots: [],
    chips: [
      {at: 700, length: 96, depth: 18, far: true, seed: 91}, {at: 1136, length: 40, depth: 7, seed: 92},
      {at: 880, length: 24, depth: 4, seed: 93}, {at: 980, length: 30, depth: 6, far: true, seed: 94},
    ],
    end: {at: 324, length: 64, depth: 12, seed: 95},
    nails: [{x: 291, y: 92, turn: 18}, {x: 350, y: 61, turn: -22}],
  },
];
function slashBoard({seed, heart, knots, chips, end, nails}) {
  const {length, breadth} = SLASH;
  const board = {
    width: length, height: breadth, seed, rings: 4.2, weight: 1.15, step: 20, fibres: 1700, hair: 1.05, resolution: {x: 6, y: 1.2},
    heart, knots,
    waves: [{along: 620, across: 82, depth: 10}, {along: 248, across: 41, depth: 4}],
    alpha: {faint: 0.08, plain: 0.13, strong: 0.19, fibre: 0.11},
  };
  const side = breadth - 7;
  const {lines, hairs} = grain(board);
  const hearts = knots.map((entry, index) => knot(entry, {seed: 8 + index, weight: 1.7, opacity: 0.24})).join('');
  const face = patches(board, 6, 0.09) + relief(lines, 1.2, 0.22) + hairs + hearts;
  const edge = `<path fill="${BARE_DARK}" d="M0 ${side}h${length}v12H0z"/><path fill="${INK}" opacity=".3" d="M0 ${side + 4}h${length}v8H0z"/><path fill="${INK}" opacity=".35" d="M0 ${side}h${length}v1.2H0z"/>`;
  const broken = chips.map(({far, ...entry}) =>
    chip({...entry, ...(far ? {edge: side, inward: -1} : {edge: 0, inward: 1}), weight: 1.8})).join('');
  return svg(SLASH.width, SLASH.height, along(face + edge + broken)
    + chip({...end, edge: 0, inward: 1, weight: 1.8}) + nails.map(entry => nail({...entry, radius: 11.5})).join(''));
}

/* The image is wider than the head, for the hollow around it. */
const nailHead = () => svg(32, 32, nail({x: 16, y: 16, radius: 8.8, turn: 0}));

mkdirSync(OUT, {recursive: true});
const files = {
  'board.svg': boardFace(), 'edge.svg': boardEdge(), 'nail.svg': nailHead(),
  'slash.svg': slashPlain(),
};
SLASH_BOARDS.forEach((board, index) => { files[`slash-board-${index + 1}.svg`] = slashBoard(board); });
for (const [name, content] of Object.entries(files)) {
  writeFileSync(OUT + name, content);
  console.log(name, `${(content.length / 1024).toFixed(1)} kB`);
}
