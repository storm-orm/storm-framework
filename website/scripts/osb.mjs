// Draws the storm board of the landing page (.storm-board in
// src/css/custom.css): a sheet of OSB as it is nailed over a window before a
// storm, and the cut edges of that sheet. It also lays the same OSB under a
// coat of paint, for the slash of ST/ORM.
//
//   node scripts/osb.mjs      writes static/img/osb/*
//
// The sheet is a photograph-like texture, so it is a raster and not a drawing.
// It is encoded with cwebp, which has to be installed (brew install webp).
//
// OSB is pressed from strands of wood: thin flakes a hand long and the slivers
// that split off them, strewn with a lean toward the length of the sheet and
// glued flat on top of each other. The sheet is built the same way. Every
// strand has its own grain running along its length, sides that are not quite
// parallel and ends that the knife cut at an angle. They are laid one over
// another until nothing of what is underneath shows, the ones on top in the
// most light. Light falls from the upper left, so an edge that
// faces it is a little lighter and the one that faces away shades the strand
// it lies on. Strands that leave the image on one side return on the other, so
// the sheet repeats without a seam.

import {execFileSync} from 'node:child_process';
import {mkdirSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {deflateSync} from 'node:zlib';

const OUT = fileURLToPath(new URL('../static/img/osb/', import.meta.url));

/* The sheet: its size on a wide page, where it is as wide as the sheet gets,
   how many pixels of the image go into one of the
   page, and the color the whole of it averages. */
const SHEET = {width: 1280, height: 640, density: 1.5, seed: 20261217, average: [218, 184, 129]};
/* The piece the slash is cut from, with its strands along the slash, which
   leans by `lean` degrees (.mark-slash in custom.css). The image holds no
   color: it is the shade and the light of the strands under a coat of paint,
   to lay over any paint. */
const PAINTED = {width: 512, height: 512, density: 1.5, seed: 4099, painted: true, lean: 13.49 - 90};

/* The tones of the strands, from the lightest to the darkest. A sheet is of
   one wood, golden with the resin it was pressed with: what differs is how
   much light a strand gets, and those on top get the most. */
const TONES = [[253, 233, 190], [246, 220, 174], [233, 201, 149], [221, 184, 128], [207, 167, 109], [187, 144, 86], [160, 116, 62]];
/* The way the light travels, across and down. */
const LIGHT = [0.45, 0.89];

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

/* A value in [-1, 1] for every whole number, the same one each time. */
function hash(index, seed) {
  let t = Math.imul(index ^ seed, 0x9e3779b1);
  t = Math.imul(t ^ (t >>> 15), 0x85ebca6b);
  t = Math.imul(t ^ (t >>> 13), 0xc2b2ae35);
  return ((t ^ (t >>> 16)) >>> 0) / 2147483648 - 1;
}

/* Smooth noise in [-1, 1] along one axis. */
function wave(position, seed) {
  const cell = Math.floor(position);
  const within = position - cell;
  const eased = within * within * (3 - 2 * within);
  return hash(cell, seed) * (1 - eased) + hash(cell + 1, seed) * eased;
}

/* Smooth noise in [-1, 1] over the sheet that repeats every `columns` by `rows` cells. */
function cloud(x, y, columns, rows, seed) {
  const column = Math.floor(x);
  const row = Math.floor(y);
  const acrossWithin = x - column;
  const downWithin = y - row;
  const across = acrossWithin * acrossWithin * (3 - 2 * acrossWithin);
  const down = downWithin * downWithin * (3 - 2 * downWithin);
  const corner = (columnOffset, rowOffset) =>
    hash(((column + columnOffset) % columns) + ((row + rowOffset) % rows) * columns, seed);
  return (corner(0, 0) * (1 - across) + corner(1, 0) * across) * (1 - down)
    + (corner(0, 1) * (1 - across) + corner(1, 1) * across) * down;
}

const clamp = (value, low, high) => Math.min(high, Math.max(low, value));

/* One strand, in units of the page: a flake, a sliver that split off a flake,
   or one of the fines that fill the gaps. Four in ten lie close to the length
   of the sheet, the rest fell as they came. `depth` runs from 0 for the first
   strand laid to 1 for the last, which lies on top. */
function strand(next, seed, sheet, depth) {
  const bell = () => (next() + next() + next() - 1.5) / 1.5;
  const kind = next();
  const [length, breadth] = kind < 0.12 ? [6 + 14 * next(), 2 + 4 * next()]
    : kind < 0.44 ? [26 + 100 * next(), 1.5 + 5 * next() ** 1.5]
    : [58 + 118 * next() ** 1.2, 13 + 31 * next() ** 1.4];
  const angle = (sheet.lean ?? 0) * Math.PI / 180 + (next() < 0.4 ? bell() * 0.6 : (next() - 0.5) * Math.PI);
  /* Where the strand stands among the tones: the deeper it lies, the darker. */
  const rise = clamp((depth - 0.5) / 0.45, 0, 1);
  const tone = clamp(4.9 - 2.8 * rise * rise * (3 - 2 * rise) + bell() * 2.6, 0, TONES.length - 1);
  const lower = Math.min(TONES.length - 2, Math.floor(tone));
  const warmth = bell() * 4;
  return {
    x: next() * sheet.width,
    y: next() * sheet.height,
    cos: Math.cos(angle),
    sin: Math.sin(angle),
    length,
    breadth,
    /* Under paint a strand has no tone of its own, only a coat that took a
       little better or worse. */
    color: sheet.painted
      ? Array(3).fill(200 * (1 + 0.0075 * warmth))
      : TONES[lower].map((value, channel) =>
        value + (TONES[lower + 1][channel] - value) * (tone - lower) + warmth * [1, 0.2, -1.3][channel]),
    bend: bell() * 0.0012,
    taper: [0.4 * next() ** 2, 0.4 * next() ** 2],
    slant: [bell() * 1.1, bell() * 1.1],
    /* The knife cut the ends clean, the sides split along the grain. */
    ragged: 0.5 + 3.6 * next() ** 2,
    /* How strongly the grain shows, and how tight its lines stand. Paint
       fills most of it. */
    figure: (0.06 + 0.07 * next()) * (sheet.painted ? 0.3 : 1),
    rings: 0.55 + 0.9 * next(),
    /* One end of a strand is a little lighter than the other. */
    fall: bell() * 0.035,
    seed,
  };
}

/* Lays the strands of a sheet into a field of red, green and blue values. */
function lay(sheet) {
  const scale = sheet.density;
  const width = sheet.width * scale;
  const height = sheet.height * scale;
  const pixels = new Float32Array(width * height * 3);
  /* What shows where no strand lies: the dark of a gap, or paint that ran into it. */
  const gap = sheet.painted ? [176, 176, 176] : [96, 62, 30];
  for (let at = 0; at < pixels.length; at++) {
    pixels[at] = gap[at % 3];
  }

  const next = random(sheet.seed);
  const count = Math.round(sheet.width * sheet.height / 170);
  /* How far past its edge a strand shades what it lies on, how deep that
     shade is, and how much an edge gains or loses by the way it faces. A coat
     of paint rounds every edge, so there the relief is all there is to see. */
  const cast = 3.2;
  const shade = sheet.painted ? 0.12 : 0.32;
  const arris = sheet.painted ? 0.02 : 0.05;
  const facet = sheet.painted ? 0.075 : 0.05;
  for (let number = 0; number < count; number++) {
    const flake = strand(next, 7919 * (number + 1), sheet, number / count);
    const half = flake.length / 2;
    const reach = Math.hypot(half, flake.breadth) + cast + 2;
    const left = Math.floor((flake.x - reach) * scale);
    const right = Math.ceil((flake.x + reach) * scale);
    const top = Math.floor((flake.y - reach) * scale);
    const bottom = Math.ceil((flake.y + reach) * scale);
    for (let row = top; row <= bottom; row++) {
      const offsetDown = (row + 0.5) / scale - flake.y;
      const wrappedRow = ((row % height) + height) % height;
      for (let column = left; column <= right; column++) {
        const offsetAcross = (column + 0.5) / scale - flake.x;
        const along = offsetAcross * flake.cos + offsetDown * flake.sin;
        const across = -offsetAcross * flake.sin + offsetDown * flake.cos - flake.bend * along * along;
        const end = along > 0 ? 1 : 0;
        const share = Math.abs(along) / half;
        const side = flake.breadth / 2 * (1 - flake.taper[end] * share * share) * (1 + 0.13 * wave(along * 0.07, flake.seed + 1))
          - Math.abs(across);
        const tip = half - Math.abs(along) - flake.slant[end] * across - flake.ragged * (0.5 + 0.5 * wave(across * 0.3, flake.seed + 2 + end));
        const inside = Math.min(side, tip);
        if (inside <= -cast) {
          continue;
        }
        /* How squarely the nearest edge faces the light: 1 toward it, -1 away. */
        const facing = side < tip
          ? (across > 0 ? 1 : -1) * (flake.sin * LIGHT[0] - flake.cos * LIGHT[1])
          : (along > 0 ? -1 : 1) * (flake.cos * LIGHT[0] + flake.sin * LIGHT[1]);
        const at = (wrappedRow * width + ((column % width) + width) % width) * 3;
        if (inside < 0) {
          const shadow = 1 - shade * (0.3 + 0.7 * clamp(-facing * 1.6, 0, 1)) * (1 + inside / cast) ** 2;
          pixels[at] *= shadow;
          pixels[at + 1] *= shadow;
          pixels[at + 2] *= shadow;
        }
        const cover = clamp(inside * scale + 0.5, 0, 1);
        if (cover === 0) {
          continue;
        }
        /* Grain: fibres and fine lines that wander a little along the strand,
           broader bands of early and late wood, short streaks where the
           knife tore the surface, patches where the resin took, and a slow
           change from end to end. */
        const fibre = across + 1.4 * wave(along * 0.035, flake.seed + 3);
        const fibres = wave(fibre * flake.rings * 4.3, flake.seed + 8);
        const lines = wave(fibre * flake.rings * 1.9, flake.seed + 4);
        const bands = wave(fibre * flake.rings * 0.42, flake.seed + 5);
        const late = Math.max(0, wave(fibre * flake.rings * 0.9, flake.seed + 6) - 0.4) * 1.7;
        const torn = cloud(along * 0.11 + 4096, fibre * 1.7 + 4096, 8192, 8192, flake.seed + 9);
        const rim = (1 - clamp(inside / 1.2, 0, 1)) ** 2;
        const mottle = cloud(along * 0.028 + 4096, across * 0.16 + 4096, 8192, 8192, flake.seed + 10);
        const light = 1 + flake.figure * (0.3 * fibres + 0.4 * lines + 0.3 * bands - 0.6 * late + 0.6 * torn) + 0.045 * mottle
          + flake.fall * along / half
          /* The arris of a flake is pressed down and takes more glue. */
          + (facet * facing - arris) * rim;
        pixels[at] += (flake.color[0] * light - pixels[at]) * cover;
        pixels[at + 1] += (flake.color[1] * light - pixels[at + 1]) * cover;
        pixels[at + 2] += (flake.color[2] * light - pixels[at + 2]) * cover;
      }
    }
  }
  return {pixels, width, height};
}

/* The finish of the pressed face: slow, faint clouds over the whole sheet and
   the tooth of the fibres. Returns the mean of each channel as well. */
function finish(sheet, {pixels, width, height}) {
  const scale = sheet.density;
  const tooth = sheet.painted ? 0.005 : 0.011;
  /* How many clouds go into the sheet each way, so that they repeat with it. */
  const slow = [Math.round(sheet.width / 160), Math.round(sheet.height / 160)];
  const quick = [Math.round(sheet.width / 40), Math.round(sheet.height / 40)];
  const mean = [0, 0, 0];
  for (let row = 0; row < height; row++) {
    for (let column = 0; column < width; column++) {
      const at = (row * width + column) * 3;
      const x = column / scale;
      const y = row / scale;
      const light = 1 + 0.018 * cloud(x / sheet.width * slow[0], y / sheet.height * slow[1], slow[0], slow[1], 11)
        + 0.012 * cloud(x / sheet.width * quick[0], y / sheet.height * quick[1], quick[0], quick[1], 12)
        + tooth * hash(row * width + column, 13);
      for (let channel = 0; channel < 3; channel++) {
        pixels[at + channel] *= light;
        mean[channel] += pixels[at + channel] / (width * height);
      }
    }
  }
  return mean;
}

/* The sheet in its own colors, brought to the average it is meant to have. */
function bare(sheet) {
  const laid = lay(sheet);
  const mean = finish(sheet, laid);
  const bytes = Buffer.alloc(laid.width * laid.height * 3);
  for (let at = 0; at < laid.pixels.length; at++) {
    bytes[at] = clamp(Math.round(laid.pixels[at] * sheet.average[at % 3] / mean[at % 3]), 0, 255);
  }
  return {bytes, width: laid.width, height: laid.height};
}

/* The sheet under paint, as shade and light alone: middle grey where the
   strands leave the paint as it is, darker by as much as they shade it and
   lighter by as much as they light it. The stylesheet lays it over the paint
   as hard light, which does exactly that with it. */
function painted(sheet) {
  const laid = lay(sheet);
  const mean = finish(sheet, laid);
  const bytes = Buffer.alloc(laid.width * laid.height * 3);
  for (let pixel = 0; pixel < laid.width * laid.height; pixel++) {
    bytes.fill(clamp(Math.round(127.5 * (1 + 1.5 * (laid.pixels[pixel * 3] / mean[0] - 1))), 0, 255), pixel * 3, pixel * 3 + 3);
  }
  return {bytes, width: laid.width, height: laid.height};
}

const CHECKSUMS = Array.from({length: 256}, (unused, byte) => {
  let remainder = byte;
  for (let bit = 0; bit < 8; bit++) {
    remainder = remainder & 1 ? 0xedb88320 ^ (remainder >>> 1) : remainder >>> 1;
  }
  return remainder >>> 0;
});
function checksum(data) {
  let remainder = 0xffffffff;
  for (const byte of data) {
    remainder = CHECKSUMS[(remainder ^ byte) & 0xff] ^ (remainder >>> 8);
  }
  return (remainder ^ 0xffffffff) >>> 0;
}

function png({bytes, width, height}) {
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type, 'latin1'), data]);
    const frame = Buffer.alloc(body.length + 8);
    frame.writeUInt32BE(data.length, 0);
    body.copy(frame, 4);
    frame.writeUInt32BE(checksum(body), body.length + 4);
    return frame;
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8);
  const line = width * 3;
  const rows = Buffer.alloc((line + 1) * height);
  for (let row = 0; row < height; row++) {
    bytes.copy(rows, row * (line + 1) + 1, row * line, (row + 1) * line);
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', header),
    chunk('IDAT', deflateSync(rows, {level: 1})),
    chunk('IEND', Buffer.alloc(0)),
  ]);
}

function writeImage(name, image, quality) {
  const drawn = join(tmpdir(), `${name}-${process.pid}.png`);
  writeFileSync(drawn, png(image));
  try {
    execFileSync('cwebp', ['-quiet', '-q', String(quality), '-m', '6', '-sharp_yuv', drawn, '-o', OUT + name]);
  } finally {
    rmSync(drawn, {force: true});
  }
}

const round = value => String(Math.round(value * 10) / 10).replace(/^(-?)0\./, '$1.');

/* A mask: black where there is wood. Its points are kept to a hundredth,
   because the cut of the saw is uneven by less than a tenth. */
const mask = (width, height, points) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">`
  + `<path d="M${points.map(point => point.map(value => Math.round(value * 100) / 100).join(' ')).join('L')}Z"/></svg>\n`;

/* A cut edge of the sheet, twice: of the sheet as a whole, and of its face.

   A saw does not leave OSB clean. The cut wanders by a fraction of a pixel,
   here and there a fibre or the end of a strand stands a little proud of it,
   and now and then a nick goes through the whole sheet. That is the first
   line. The face follows it, and breaks further back where a strand has come
   away from it, which shows the layer of strands underneath.

   Both are sampled twice to the pixel and then thinned to the points that
   matter. A point is how far along the edge it lies and how far in from the
   side of the image; the cut lies `rest` in, which leaves room outside it for
   what stands proud. */
const EDGE = {length: 1280, breadth: 14, rest: 3};
function edges(seed) {
  const next = random(seed);
  const {length} = EDGE;
  const samples = length * 2;
  const wander = [[3, 0.3], [11, 0.2], [41, 0.13], [137, 0.08]].map(([cycles, size]) => {
    const phase = next();
    return at => size * Math.sin((at / samples * cycles + phase) * 2 * Math.PI);
  });
  const sheet = Array.from({length: samples + 1}, (unused, at) => EDGE.rest + wander.reduce((sum, part) => sum + part(at), 0));
  const face = [...sheet];
  /* Moves a stretch of a line in or out by a shape that is 0 at its ends. */
  const work = (line, from, width, shape) => {
    for (let at = Math.max(0, Math.round(from * 2)); at <= Math.min(samples, Math.round((from + width) * 2)); at++) {
      line[at] += shape(clamp((at / 2 - from) / width, 0, 1));
    }
  };
  const peaked = (height, peak) => share => height * (share < peak ? share / peak : (1 - share) / (1 - peak));
  let position = 30 + 60 * next();
  while (position < length - 80) {
    const kind = next();
    if (kind < 0.3) {
      /* What stands proud: low, and steeper on one side than on the other. */
      const width = 3 + 10 * next();
      work(sheet, position, width, peaked(-(0.7 + 1.3 * next()), 0.15 + 0.7 * next()));
      position += width;
    } else if (kind < 0.48) {
      /* A nick through the sheet. */
      const width = 2 + 4.5 * next();
      work(sheet, position, width, peaked(1.2 + 2 * next(), 0.25 + 0.5 * next()));
      position += width;
    } else {
      /* A strand gone from the face: in steeply, along the grain at an uneven
         depth, and out again. */
      const width = 12 + 46 * next() ** 1.5;
      const deepest = 2 + 3.6 * next();
      const steps = 2 + Math.floor(width / 11 + next());
      const depths = Array.from({length: steps}, () => deepest * (0.45 + 0.55 * next()));
      work(face, position, width, share => {
        const edge = Math.min(1, share * width / 1.2, (1 - share) * width / 1.2);
        const at = share * (steps - 1);
        const lower = Math.min(steps - 2, Math.floor(at));
        return edge * (depths[lower] + (depths[lower + 1] - depths[lower]) * (at - lower));
      });
      position += width;
    }
    position += 24 + 92 * next();
  }
  /* The face never stands outside the sheet it is the face of. */
  const line = inward => thin(inward.map((value, at) => [at / 2, value]), 0.12);
  return {sheet: line(sheet), face: line(face.map((value, at) => Math.max(value, sheet[at])))};
}

/* Leaves out the points of a line that lie within `slack` of the straight run
   between the ones kept. */
function thin(points, slack) {
  const kept = [points[0]];
  let from = 0;
  for (let to = 2; to < points.length; to++) {
    const [fromX, fromY] = points[from];
    const [toX, toY] = points[to];
    for (let between = from + 1; between < to; between++) {
      const [x, y] = points[between];
      if (Math.abs(fromY + (toY - fromY) * (x - fromX) / (toX - fromX) - y) > slack) {
        kept.push(points[to - 1]);
        from = to - 1;
        break;
      }
    }
  }
  kept.push(points[points.length - 1]);
  return kept;
}

/* The masks of the four cut edges of the sheet. */
const {length, breadth} = EDGE;
const SIDES = {
  top: {seed: 53, size: [length, breadth], place: ([along, inward]) => [along, inward], close: [[length, breadth], [0, breadth]]},
  bottom: {seed: 67, size: [length, breadth], place: ([along, inward]) => [along, breadth - inward], close: [[length, 0], [0, 0]]},
  left: {seed: 59, size: [breadth, length], place: ([along, inward]) => [inward, along], close: [[breadth, length], [breadth, 0]]},
  right: {seed: 61, size: [breadth, length], place: ([along, inward]) => [breadth - inward, along], close: [[0, length], [0, 0]]},
};

mkdirSync(OUT, {recursive: true});
const files = {};
for (const [side, {seed, size, place, close}] of Object.entries(SIDES)) {
  const lines = edges(seed);
  files[`edge-${side}.svg`] = mask(...size, [...lines.sheet.map(place), ...close]);
  files[`face-${side}.svg`] = mask(...size, [...lines.face.map(place), ...close]);
}
for (const [name, content] of Object.entries(files)) {
  writeFileSync(OUT + name, content);
}
writeImage('osb.webp', bare(SHEET), 52);
writeImage('osb-painted.webp', painted(PAINTED), 86);
