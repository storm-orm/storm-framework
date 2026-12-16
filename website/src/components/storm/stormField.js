// The storm field: a living synoptic weather chart drawn behind a whole page.
//
// It is drawn the way a forecaster's surface analysis is drawn. Isobars close
// around a centre of low or high pressure that sits in the page's hero, every
// fourth one heavier, with the central pressure under the centre's letter.
// Fronts run out of a low: the toothed line of a cold front, in the accent, and
// the scalloped line of a warm one. A hurricane has a symbol of its own, and the
// cone of its forecast track. Around the centre stand a handful of
// stations, each plotted as a station is plotted on a real chart: a circle
// filled by its cloud cover, a wind barb flying from it, and its pressure
// beside it. They carry the names of the tables used throughout the docs.
//
// What the chart shows differs per page. situations.js describes the situation
// of each, and everything in this file draws whatever it is given.
//
// The chart covers the page, not the hero: the isobars run on under every
// section, and the wind is drawn as short streaks moving along them. Only the
// few hundred pixels around a centre are drawn as a chart, with its fronts and
// stations. From there it drops off quickly to a trace of the
// isobars alone, fainter still the further out it lies, so beyond the centre it
// reads as texture behind the content rather than as a drawing competing with
// it. Sections with a fill of
// their own (cards, code blocks, the accent band) simply cover it.
//
// It is a background and must stay one, so everything about it is quiet. It
// moves slowly: the isobars change shape over minutes, the fronts swing a few
// degrees, and a sparse scatter of wind streaks drifts along the isobars at
// walking pace. The pointer is a shallow low of its own: the isobars lean a
// little toward it and a station it passes reads a hectopascal lower. It
// follows the pointer closely and is redrawn on every display frame while the
// pointer moves, so the lean is small but never behind the hand. Under
// `prefers-reduced-motion: reduce` the chart is drawn once, still, and ignores
// the pointer.
//
// One scalar field drives everything: level(x, y), which is 1 on the isobar
// nearest the main centre, 2 on the next, and so on outward. Isobars are its
// integer contours, the wind follows its gradient, a station reads its value.
// A second centre, the pointer and the slow change of shape are terms in that
// one function, so every part of the chart responds to them together.
//
// A canvas rather than SVG: the field is re-contoured many times a second, and
// a few thousand short segments per frame is canvas work. The canvas is fixed
// to the viewport and the chart is laid out in page coordinates, so it scrolls
// with the page while only ever painting one screen.

import {useEffect} from 'react';
import {SITUATIONS} from './situations';

// Markup for the field, showing one of the situations in situations.js. Place it
// inside the page's hero: the main centre is positioned against that element.
export const stormFieldHtml = (name) =>
  `<canvas class="stormfield" data-situation="${name}" aria-hidden="true"></canvas>`;

// A small deterministic generator (mulberry32), so a page keeps the shape of
// its storm from one visit to the next.
const seeded = (seed) => () => {
  seed = (seed + 0x6d2b79f5) | 0;
  let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};

// Hectopascal from one isobar to the next.
const STEP = 4;
// Contour grid, in pixels: fine within CORE pixels of a centre, where the rings
// are small and must stay round, and coarse everywhere else, where they are
// long gentle arcs. COARSE is a multiple of FINE so the two grids share nodes
// along the edge where they meet.
const FINE = 10, COARSE = 20, CORE = 340;
// Left alone, the chart changes slowly: it is drawn on every second display
// frame and its isobars are contoured on every third drawing, redrawn from the
// last contouring in between. While the pointer moves, and for POINTER_SETTLE
// milliseconds after, it is contoured and drawn on every display frame.
const CONTOUR_EVERY = 3, POINTER_SETTLE = 900;
// Pixels between the points a front is drawn through, and the number of those
// points from one of its marks to the next.
const FRONT_STEP = 6.6, MARK_EVERY = 5;
// Knots of wind for a gradient of one isobar per pixel.
const KNOTS = 1080;
// Radians per second that the symbol of a hurricane turns: once in some three
// quarters of a minute.
const HURRICANE_TURN = 0.14;
// Upper bound on canvas pixels. A large high-density display is drawn at a
// lower ratio rather than at several times the work.
const MAX_PIXELS = 5e6;
// Strength of the chart outside the region of a centre, as a share of its
// strength there: FAINT_NEAR just outside, easing down to FAINT_FAR over
// FAINT_FALL pixels of further distance.
const FAINT_NEAR = 0.06, FAINT_FAR = 0.04, FAINT_FALL = 800;
// Distinct opacities the isobars are drawn in. Each is one stroke call. Enough
// of them that the long fade toward the edges shows no steps.
const SHADES = 24;
// The pointer's low: its depth in isobars and its radius in pixels. Shallow
// and broad, so it leans the isobars rather than denting them. Around the
// chart's own centres, where the isobars are drawn at full strength and any
// movement shows, it keeps only POINTER_NEAR_CENTRE of that depth.
const POINTER_DEPTH = 0.08, POINTER_RADIUS = 170, POINTER_NEAR_CENTRE = 0.2;
// Below this viewport width the hero has no room beside its copy. The field
// stays, held faint throughout, and the chart's annotations are left out.
const DETAIL_MIN_WIDTH = 1100;

const clamp = (value, low, high) => Math.max(low, Math.min(high, value));

/**
 * Starts the field on a canvas made by stormFieldHtml and returns a function
 * that stops it.
 */
export function mountStormField(canvas) {
  const context = canvas.getContext('2d');
  const host = canvas.parentElement;
  const style = getComputedStyle(canvas);
  const token = (name) => style.getPropertyValue(name).trim();
  const name = canvas.dataset.situation, situation = SITUATIONS[name];
  // A color as its red, green and blue. The canvas reads it, so that it may be
  // written in any way CSS knows.
  const channels = (color) => {
    context.fillStyle = color;
    return [1, 3, 5].map((at) => parseInt(context.fillStyle.slice(at, at + 2), 16));
  };
  // The inks the chart is annotated in are mixed toward the page by the
  // presence of the situation. They stay solid, so a line that crosses another
  // does not show through it.
  const page = channels(token('--bg'));
  const ink = (color) =>
    `rgb(${channels(token(color)).map((value, i) => Math.round(page[i] + (value - page[i]) * situation.presence)).join()})`;
  const COLOR = {
    page: token('--bg'), rule: token('--border'), faint: token('--faint'), contour: token('--muted'),
    muted: ink('--muted'), text: ink('--text'), accent: ink('--accent'),
  };
  const FONT = {mono: token('--mono'), display: token('--display')};
  const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  // Pressure rises away from a low and falls away from a high.
  const rise = situation.letter === 'L' ? 1 : -1;
  const pressureAt = (x, y) => situation.pressure + rise * level(x, y) * STEP;

  const random = seeded([...name].reduce((hash, ch) => (hash * 31 + ch.charCodeAt(0)) | 0, 7));
  // Three harmonics bend the isobars out of round. Each turns at its own slow
  // rate, so the shape never repeats within a visit.
  const phaseStart = [random() * 6.28, random() * 6.28, random() * 6.28];
  const PHASE_RATE = [0.007, -0.011, 0.015];
  const WEIGHT = [0.15, 0.08, 0.04].map((weight) => weight * situation.bend);
  // The centre of an isobar lags behind the low in proportion to its size, so
  // the outer ones trail off to one side, as around a real low.
  const lagX = -(0.13 + random() * 0.1), lagY = 0.08 + random() * 0.08;

  let width = 0, height = 0, scroll = 0, lowX = 0, lowY = 0, detail = true, reach = 1;
  let cos = [1, 1, 1], sin = [0, 0, 0];
  // The centres marked with a letter: the main one, and any well that has a
  // letter. Where the isobars close around a well depends on the field it lies
  // in, so its centre is sought from where it is described (see seekCentres).
  const centres = [{letter: situation.letter, dx: 0, dy: 0}];
  situation.wells.forEach((well, index) => {
    if (well.letter) centres.push({letter: well.letter, well: index, dx: well.x, dy: well.y, uphill: Math.sign(well.depth)});
  });
  const pointer = {x: 0, y: 0, targetX: 0, targetY: 0, depth: 0, targetDepth: 0, pull: 0};

  // The field. See the file comment.
  function level(x, y) {
    const fromLowX = x - lowX, fromLowY = y - lowY;
    const lag = Math.min(Math.sqrt(fromLowX * fromLowX + fromLowY * fromLowY), 1600);
    const dx = fromLowX - lagX * lag, dy = fromLowY - lagY * lag;
    const distance = Math.sqrt(dx * dx + dy * dy) + 1e-6;
    const c = dx / distance, s = dy / distance;
    // cos and sin of twice and three times the bearing, without calling them.
    const c2 = 2 * c * c - 1, s2 = 2 * s * c, c3 = c * (4 * c * c - 3), s3 = s * (3 - 4 * s * s);
    const shape = 1
      + WEIGHT[0] * (c * cos[0] + s * sin[0])
      + WEIGHT[1] * (c2 * cos[1] + s2 * sin[1])
      + WEIGHT[2] * (c3 * cos[2] + s3 * sin[2]);
    let value = Math.pow(distance / (situation.ring * shape), 1 / situation.spread)
      + situation.trend[0] * fromLowX + situation.trend[1] * fromLowY;
    for (const well of situation.wells) {
      const wx = fromLowX - well.x, wy = fromLowY - well.y;
      value += well.depth * Math.exp(-(wx * wx + wy * wy) / (2 * well.radius * well.radius));
    }
    if (pointer.pull > 0.001) {
      const px = x - pointer.x, py = y - pointer.y;
      value -= pointer.pull * Math.exp(-(px * px + py * py) / (2 * POINTER_RADIUS * POINTER_RADIUS));
    }
    return value;
  }

  // Moves the centre of each well to the top or the bottom of the field around
  // it, a few pixels at a time. The field changes slowly, so once found a centre
  // is never far from where it was.
  function seekCentres(steps) {
    for (const centre of centres) {
      if (!centre.uphill) continue;
      for (let i = 0; i < steps; i++) {
        const x = lowX + centre.dx, y = lowY + centre.dy;
        const gx = (level(x + 4, y) - level(x - 4, y)) / 8, gy = (level(x, y + 4) - level(x, y - 4)) / 8;
        centre.dx += clamp(centre.uphill * gx * 400, -4, 4);
        centre.dy += clamp(centre.uphill * gy * 400, -4, 4);
      }
    }
  }

  // How near a centre a point is, from 1 around it to 0 outside its region.
  // The region is small and drops off steeply: full within some 100 pixels,
  // down to a quarter by 200, gone within 335. It is cut a little shorter
  // toward the left, where the hero's copy stands. In a narrow window a second
  // centre lies behind that copy, so only the main one has a region there.
  function nearCentre(x, y) {
    let nearest = 0;
    for (const centre of detail ? centres : centres.slice(0, 1)) {
      const dx = x - lowX - centre.dx, dy = y - lowY - centre.dy;
      const u = dx / ((dx < 0 ? 290 : 335) * reach), v = dy / ((dy < 0 ? 280 : 320) * reach);
      const t = clamp((1 - Math.sqrt(u * u + v * v)) / 0.7, 0, 1);
      const eased = t * t * (3 - 2 * t);
      nearest = Math.max(nearest, eased * eased);
    }
    return nearest;
  }
  // How strongly the chart is drawn at a point: at the presence of the situation
  // around a centre, faint outside its region, and fainter with every step
  // further out. What lies outside is the same on every page.
  function strengthAt(x, y) {
    const near = nearCentre(x, y);
    const beyond = Math.max(0, Math.hypot(x - lowX, y - lowY) - 330 * reach);
    const faint = FAINT_FAR + (FAINT_NEAR - FAINT_FAR) * Math.exp(-beyond / FAINT_FALL);
    return (faint + (situation.presence - faint) * near) * (detail ? 1 : 0.5);
  }

  // Unit wind at a point and the gradient that drives it, in isobars per pixel:
  // along the isobars, counter-clockwise around a low and leaning in toward it,
  // clockwise around a high and leaning out, as on the northern hemisphere.
  function wind(x, y) {
    const gx = level(x + 3, y) - level(x - 3, y), gy = level(x, y + 3) - level(x, y - 3);
    const length = rise * (Math.sqrt(gx * gx + gy * gy) + 1e-9);
    const nx = gx / length, ny = gy / length;
    return [ny * 0.94 - nx * 0.34, -nx * 0.94 - ny * 0.34, Math.abs(length) / 6];
  }

  // Layout: the canvas fills the viewport, and the main centre is placed against
  // the hero, near the right end of its content lane, held far enough inside the
  // viewport that the centre itself is never cropped by the edge.
  function layout() {
    width = window.innerWidth;
    height = window.innerHeight;
    const ratio = Math.max(1, Math.min(window.devicePixelRatio || 1, 2, Math.sqrt(MAX_PIXELS / (width * height))));
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
    context.setTransform(ratio, 0, 0, ratio, 0, 0);
    scroll = window.scrollY;
    detail = width >= DETAIL_MIN_WIDTH;
    reach = situation.region * (detail ? 1 : 0.5);
    const lane = (host.querySelector('.wrap') || host).getBoundingClientRect();
    const hostTop = host.getBoundingClientRect().top + scroll;
    lowX = detail ? Math.min(lane.right - situation.inset, width - situation.inset - 86) : width + 10;
    lowY = hostTop + (detail ? situation.low : 110);
    turn(0);
    seekCentres(60);
    sinceContour = CONTOUR_EVERY;
    particles.length = 0;
    const count = clamp(Math.round((width * height) / 16000), 24, 110);
    for (let i = 0; i < count; i++) particles.push(spawn({}, true));
  }

  // Wind streaks: few, slow and long-lived. Each fades in, drifts for a while
  // and fades out, then starts again somewhere else on the screen.
  const particles = [];
  function spawn(particle, anywhereInLife) {
    particle.x = Math.random() * width;
    particle.y = scroll + Math.random() * height;
    particle.life = 7 + Math.random() * 8;
    particle.age = anywhereInLife ? Math.random() * particle.life : 0;
    return particle;
  }

  // Isobars, by marching squares over one screen of the field plus a margin
  // for scrolling between two contourings. Segments are sorted into shades by
  // the strength of the chart where they lie.
  let thin = [], heavy = [], grid = new Float32Array(0), contouredAt = 0, sinceContour = CONTOUR_EVERY;
  const MARGIN = 120;
  const cut = [0, 0, 0, 0, 0, 0, 0, 0];
  function contour() {
    thin = Array.from({length: SHADES}, () => new Path2D());
    heavy = Array.from({length: SHADES}, () => new Path2D());
    contouredAt = scroll;
    sinceContour = 0;
    const snap = (value, round) => round(value / COARSE) * COARSE;
    const top = snap(scroll - MARGIN, Math.floor), bottom = scroll + height + MARGIN;
    const across = centres.map(({dx}) => lowX + dx), down = centres.map(({dy}) => lowY + dy);
    const core = [
      snap(Math.min(...across) - CORE, Math.floor), snap(Math.min(...down) - CORE, Math.floor),
      snap(Math.max(...across) + CORE, Math.ceil), snap(Math.max(...down) + CORE, Math.ceil),
    ];
    march(0, top, width, bottom, COARSE, core);
    const left = Math.max(core[0], 0), upper = Math.max(core[1], top);
    const right = Math.min(core[2], snap(width, Math.ceil)), lower = Math.min(core[3], snap(bottom, Math.ceil));
    if (right > left && lower > upper) march(left, upper, right, lower, FINE, null);
  }
  // Contours one rectangle of the field on a grid of the given cell size,
  // leaving out the cells inside `hole`.
  function march(left, top, right, bottom, cell, hole) {
    const columns = Math.ceil((right - left) / cell) + 1, rows = Math.ceil((bottom - top) / cell) + 1;
    if (grid.length < columns * rows) grid = new Float32Array(columns * rows);
    for (let row = 0; row < rows; row++) {
      for (let column = 0; column < columns; column++) {
        grid[row * columns + column] = level(left + column * cell, top + row * cell);
      }
    }
    for (let row = 0; row < rows - 1; row++) {
      for (let column = 0; column < columns - 1; column++) {
        const x = left + column * cell, y = top + row * cell;
        if (hole && x >= hole[0] && x + cell <= hole[2] && y >= hole[1] && y + cell <= hole[3]) continue;
        const at = row * columns + column;
        const a = grid[at], b = grid[at + 1], c = grid[at + columns + 1], d = grid[at + columns];
        const lowest = Math.min(a, b, c, d), highest = Math.max(a, b, c, d);
        const first = Math.ceil(lowest);
        if (first > highest) continue;
        const shade = Math.min(SHADES - 1, Math.floor(strengthAt(x, y) * SHADES));
        for (let isobar = first; isobar <= highest; isobar++) {
          // Where this isobar crosses the cell's edges: top, right, bottom, left.
          let cuts = 0;
          if ((a < isobar) !== (b < isobar)) { cut[cuts++] = x + cell * (isobar - a) / (b - a); cut[cuts++] = y; }
          if ((b < isobar) !== (c < isobar)) { cut[cuts++] = x + cell; cut[cuts++] = y + cell * (isobar - b) / (c - b); }
          if ((d < isobar) !== (c < isobar)) { cut[cuts++] = x + cell * (isobar - d) / (c - d); cut[cuts++] = y + cell; }
          if ((a < isobar) !== (d < isobar)) { cut[cuts++] = x; cut[cuts++] = y + cell * (isobar - a) / (d - a); }
          const path = (isobar % 4 === 0 ? heavy : thin)[shade];
          for (let i = 0; i + 3 < cuts; i += 4) {
            path.moveTo(cut[i], cut[i + 1]);
            path.lineTo(cut[i + 2], cut[i + 3]);
          }
        }
      }
    }
  }

  // A front as [x, y] points some FRONT_STEP pixels apart, turned by `swing`.
  function front({start, sweep, inner = 16, length, well}, swing) {
    const origin = centres.find((centre) => centre.well === well);
    const fromX = lowX + origin.dx, fromY = lowY + origin.dy;
    const along = Math.hypot(length, sweep * (inner + length / 2));
    const points = [], steps = Math.round(along / FRONT_STEP);
    for (let step = 0; step <= steps; step++) {
      const t = step / steps, angle = start + swing + sweep * t, radius = inner + length * t;
      points.push([fromX + radius * Math.cos(angle), fromY + radius * Math.sin(angle)]);
    }
    return points;
  }
  // Draws a front and the marks that ride on it, taken in turn. A mark stands on
  // the side the front advances toward, which is the outside of its spiral; one
  // with side -1 stands on the other. The line thins out along its last third,
  // so it ends by fading instead of stopping, unless it runs into another front.
  function drawFront(shape, swing) {
    const {line, weight, dash, marks} = FRONTS[shape.type];
    const points = front(shape, swing);
    context.lineWidth = weight;
    for (let i = 1; i < points.length; i++) {
      context.globalAlpha = shape.joined ? 1 : clamp((points.length - i) / (points.length * 0.33), 0.12, 1);
      if (!dash || dash[i % dash.length]) {
        context.strokeStyle = line;
        context.beginPath();
        context.moveTo(points[i - 1][0], points[i - 1][1]);
        context.lineTo(points[i][0], points[i][1]);
        context.stroke();
      }
      if (marks.length && i % MARK_EVERY === 0 && i < points.length - 1) {
        const {mark, color, side = 1} = marks[(i / MARK_EVERY - 1) % marks.length];
        const tx = points[i + 1][0] - points[i - 1][0], ty = points[i + 1][1] - points[i - 1][1];
        const length = Math.hypot(tx, ty) * side * (shape.flip ? -1 : 1);
        context.fillStyle = color;
        context.beginPath();
        mark(points[i][0], points[i][1], tx / length, ty / length);
        context.fill();
      }
    }
  }
  const tooth = (x, y, tx, ty) => {
    context.moveTo(x - tx * 9, y - ty * 9);
    context.lineTo(x + tx * 9, y + ty * 9);
    context.lineTo(x + ty * 13, y - tx * 13);
  };
  const scallop = (x, y, tx, ty) => {
    const angle = Math.atan2(ty, tx);
    context.arc(x, y, 8, angle + Math.PI, angle, false);
  };
  // The types of front, with the marks a chart gives them. An occluded front
  // carries those of both fronts it came from. A stationary one carries them on
  // opposite sides, because neither air mass gives way; `flip` on its shape
  // swaps the two. A squall line is a dash and two dots, without marks. `dash`
  // tells for a run of steps which of them are drawn.
  const cold = {mark: tooth, color: COLOR.accent}, warm = {mark: scallop, color: COLOR.text};
  const FRONTS = {
    cold: {line: COLOR.accent, weight: 3, marks: [cold]},
    warm: {line: COLOR.text, weight: 2, marks: [warm]},
    occluded: {line: COLOR.accent, weight: 3, marks: [cold, warm]},
    stationary: {line: COLOR.accent, weight: 2, marks: [cold, {...warm, side: -1}]},
    squall: {line: COLOR.accent, weight: 3, dash: [1, 1, 1, 1, 0, 1, 0, 1, 0], marks: []},
  };

  // Text that knocks the chart out behind it with an outline in the page color.
  function label(text, x, y, color, outline) {
    context.lineWidth = outline;
    context.strokeStyle = COLOR.page;
    context.lineJoin = 'round';
    context.strokeText(text, x, y);
    context.fillStyle = color;
    context.fillText(text, x, y);
  }

  // The symbol of a hurricane: a ring around the eye with two arms that trail
  // behind its counter-clockwise turn.
  function drawHurricane(x, y, seconds) {
    const eye = 5, body = 12, reachOut = 26, sweep = 2.3;
    context.save();
    context.translate(x, y);
    context.rotate(-seconds * HURRICANE_TURN);
    context.beginPath();
    for (const start of [Math.PI, 0]) {
      for (let i = 0; i <= 16; i++) {
        const t = i / 16, angle = start + sweep * t, radius = body + (reachOut - body) * t * t;
        context.lineTo(radius * Math.cos(angle), radius * Math.sin(angle));
      }
      // Back along the inside of the arm, which thins toward its tip and runs
      // into the ring at its root.
      for (let i = 16; i >= 0; i--) {
        const t = i / 16, angle = start + sweep * t, outer = body + (reachOut - body) * t * t;
        const radius = Math.max(body - 2, outer - 9 * Math.pow(1 - t, 0.6));
        context.lineTo(radius * Math.cos(angle), radius * Math.sin(angle));
      }
      context.closePath();
    }
    context.lineWidth = 8;
    context.lineJoin = 'round';
    context.strokeStyle = COLOR.page;
    context.stroke();
    context.fillStyle = COLOR.accent;
    context.fill();
    context.beginPath();
    context.arc(0, 0, body, 0, 6.2832);
    context.fill();
    context.fillStyle = COLOR.page;
    context.beginPath();
    context.arc(0, 0, eye, 0, 6.2832);
    context.fill();
    context.restore();
  }

  // The track of a hurricane: a solid line for the way it came and, inside the
  // cone it is expected to stay in, a dashed one for the way it is forecast to
  // go, with the hours ahead at which it should pass each position.
  const onCurve = ([controlX, controlY, endX, endY], t) => [
    lowX + 2 * (1 - t) * t * controlX + t * t * endX,
    lowY + 2 * (1 - t) * t * controlY + t * t * endY,
  ];
  function drawTrack({past, forecast, cone, hours}) {
    const left = [], right = [];
    let heading = 0, end = [0, 0];
    for (let i = 0; i <= 24; i++) {
      const t = i / 24, [x, y] = onCurve(forecast, t), [aheadX, aheadY] = onCurve(forecast, t + 0.01);
      heading = Math.atan2(aheadY - y, aheadX - x);
      end = [x, y];
      const half = 6 + (cone - 6) * t;
      left.push([x + half * Math.sin(heading), y - half * Math.cos(heading)]);
      right.unshift([x - half * Math.sin(heading), y + half * Math.cos(heading)]);
    }
    context.beginPath();
    for (const [x, y] of left) context.lineTo(x, y);
    context.arc(end[0], end[1], cone, heading - Math.PI / 2, heading + Math.PI / 2);
    for (const [x, y] of right) context.lineTo(x, y);
    context.closePath();
    context.globalAlpha = 0.05;
    context.fillStyle = COLOR.accent;
    context.fill();
    context.globalAlpha = 0.55;
    context.strokeStyle = COLOR.accent;
    context.lineWidth = 1.2;
    context.stroke();

    context.lineWidth = 2;
    const line = (curve, from, to) => {
      context.beginPath();
      context.moveTo(...onCurve(curve, from));
      context.lineTo(...onCurve(curve, to));
      context.stroke();
    };
    for (let i = 0; i < 24; i++) {
      context.globalAlpha = clamp((24 - i) / 12, 0.08, 1);
      line(past, i / 24, (i + 1) / 24);
    }
    context.globalAlpha = 1;
    for (let i = 2; i < 24; i += 2) line(forecast, i / 24, (i + 1) / 24);
    context.font = `9px ${FONT.mono}`;
    context.textAlign = 'left';
    context.textBaseline = 'middle';
    hours.forEach((hour, index) => {
      const [x, y] = onCurve(forecast, (index + 1) / hours.length);
      context.fillStyle = COLOR.page;
      context.strokeStyle = COLOR.accent;
      context.lineWidth = 2;
      context.beginPath();
      context.arc(x, y, 4.5, 0, 6.2832);
      context.fill();
      context.stroke();
      context.fillStyle = COLOR.text;
      context.fillText(`+${hour}H`, x + 10, y);
    });
  }

  // The symbol a station reports a thunderstorm with.
  function drawThunder(x, y) {
    context.beginPath();
    context.moveTo(x - 6, y + 8);
    context.lineTo(x - 6, y - 8);
    context.lineTo(x + 5, y - 8);
    context.lineTo(x - 1, y);
    context.lineTo(x + 6, y + 8);
    context.moveTo(x + 6, y + 3);
    context.lineTo(x + 6, y + 8);
    context.lineTo(x + 1, y + 8);
    context.lineJoin = 'miter';
    context.lineWidth = 8;
    context.strokeStyle = COLOR.page;
    context.stroke();
    context.lineWidth = 2;
    context.strokeStyle = COLOR.accent;
    context.stroke();
  }

  // Turns the harmonics that bend the isobars to where they stand at a time.
  function turn(seconds) {
    for (let i = 0; i < 3; i++) {
      const phase = phaseStart[i] + seconds * PHASE_RATE[i];
      cos[i] = Math.cos(phase);
      sin[i] = Math.sin(phase);
    }
  }

  function draw(seconds, elapsed) {
    turn(seconds);
    seekCentres(1);
    // The pointer's low follows the pointer closely, with just enough easing
    // to take the jitter out of the hand, and deepens over about a second.
    const follow = 1 - Math.pow(1e-6, elapsed);
    pointer.x += (pointer.targetX - pointer.x) * follow;
    pointer.y += (pointer.targetY - pointer.y) * follow;
    pointer.depth += (pointer.targetDepth - pointer.depth) * (1 - Math.pow(0.03, elapsed));
    pointer.pull = pointer.depth * (1 - (1 - POINTER_NEAR_CENTRE) * nearCentre(pointer.x, pointer.y));

    if (pointerLive || ++sinceContour >= CONTOUR_EVERY || Math.abs(scroll - contouredAt) > MARGIN - COARSE) contour();
    context.clearRect(0, 0, width, height);
    context.save();
    context.translate(0, -scroll);
    context.lineCap = 'butt';

    // Graticule: dotted meridians and parallels across the whole page.
    const hostTop = lowY - (detail ? situation.low : 110);
    context.globalAlpha = 0.3;
    context.strokeStyle = COLOR.rule;
    context.lineWidth = 1;
    context.setLineDash([1, 7]);
    context.beginPath();
    const firstMeridian = lowX - 36 - 190 * Math.ceil((lowX - 36) / 190);
    for (let x = firstMeridian; x < width; x += 190) { context.moveTo(x, scroll); context.lineTo(x, scroll + height); }
    const firstParallel = hostTop + 78 + 150 * Math.floor((scroll - hostTop - 78) / 150);
    for (let y = firstParallel; y < scroll + height; y += 150) { context.moveTo(0, y); context.lineTo(width, y); }
    context.stroke();
    context.setLineDash([]);

    // Isobars.
    for (let shade = 0; shade < SHADES; shade++) {
      const opacity = (shade + 0.5) / SHADES;
      context.globalAlpha = opacity * 0.72;
      context.strokeStyle = COLOR.faint;
      context.lineWidth = 1;
      context.stroke(thin[shade]);
      context.globalAlpha = opacity;
      context.strokeStyle = COLOR.contour;
      context.lineWidth = 1.7;
      context.stroke(heavy[shade]);
    }

    // Wind streaks: a little faster and brighter toward a centre.
    context.strokeStyle = COLOR.muted;
    context.lineWidth = 1;
    for (const particle of particles) {
      const near = nearCentre(particle.x, particle.y);
      const [wx, wy] = wind(particle.x, particle.y);
      const speed = (7 + 22 * near) * Math.sqrt(situation.wind);
      particle.x += wx * speed * elapsed;
      particle.y += wy * speed * elapsed;
      particle.age += elapsed;
      if (particle.age > particle.life || particle.x < -40 || particle.x > width + 40
        || particle.y < scroll - 60 || particle.y > scroll + height + 60) {
        spawn(particle, false);
        continue;
      }
      const envelope = Math.sin(Math.PI * particle.age / particle.life);
      context.globalAlpha = envelope * envelope * strengthAt(particle.x, particle.y) * 0.5;
      const tail = 7 + speed * 0.45;
      context.beginPath();
      context.moveTo(particle.x - wx * tail, particle.y - wy * tail);
      context.lineTo(particle.x, particle.y);
      context.stroke();
    }

    if (detail) {
      // Fronts, swinging a few degrees back and forth.
      const swing = situation.swing * Math.sin(seconds * 0.045);
      for (const shape of situation.fronts) drawFront(shape, swing);
      if (situation.track) drawTrack(situation.track);
      context.globalAlpha = 1;
      for (const [x, y] of situation.thunder) drawThunder(lowX + x, lowY + y);

      // Pressure labels on isobars near the main centre, found along one
      // bearing from it by bisection.
      context.font = `9.5px ${FONT.mono}`;
      context.textAlign = 'center';
      context.textBaseline = 'middle';
      for (const [isobar, bearing] of situation.labels) {
        const alongX = Math.cos(bearing), alongY = Math.sin(bearing);
        let inner = 0, outer = 1400;
        for (let i = 0; i < 16; i++) {
          const middle = (inner + outer) / 2;
          if (level(lowX + middle * alongX, lowY + middle * alongY) < isobar) inner = middle; else outer = middle;
        }
        const x = lowX + inner * alongX, y = lowY + inner * alongY;
        context.globalAlpha = strengthAt(x, y);
        label(String(situation.pressure + rise * isobar * STEP), x, y, COLOR.muted, 7);
      }

      // Stations, plotted by the station model: the circle is filled by the
      // station's cloud cover, the barb flies from it into the wind and
      // carries the wind speed, which follows from how close the isobars lie
      // there, the pressure of the field where it
      // stands is written to its upper right and its name below that. A station
      // in a calm has a second circle around it and no barb. A station further
      // from a centre is drawn fainter, and one whose name would run off the
      // window is left out.
      context.font = `9px ${FONT.mono}`;
      context.textAlign = 'left';
      for (const [table, dx, dy, cover] of situation.stations) {
        const x = lowX + dx, y = lowY + dy;
        if (y < scroll - 40 || y > scroll + height + 40) continue;
        const [wx, wy, gradient] = wind(x, y);
        const knots = 5 * Math.round(gradient * KNOTS * situation.wind / 5);
        const beside = knots === 0 ? 13 : 9;
        if (x + beside + context.measureText(table).width > width) continue;
        // Feathers stand on the side of the staff where the pressure is lower and
        // lean back from the station.
        const staff = 24, featherX = -wx * 0.5 + wy * 0.866, featherY = -wy * 0.5 - wx * 0.866;
        context.globalAlpha = 0.45 + 0.55 * nearCentre(x, y);
        context.strokeStyle = COLOR.text;
        context.lineWidth = 1.2;
        context.beginPath();
        if (knots === 0) {
          context.arc(x, y, 8, 0, 6.2832);
        } else {
          context.moveTo(x, y);
          context.lineTo(x - wx * staff, y - wy * staff);
        }
        // From the tip inward: a pennant for fifty knots, a feather for ten, half
        // a feather for five. Half a feather on its own stands a little in from
        // the tip, so that it is not taken for a whole one.
        let along = knots === 5 ? staff - 5 : staff;
        const feather = (length, base) => {
          context.moveTo(x - wx * along, y - wy * along);
          context.lineTo(x - wx * along + featherX * length, y - wy * along + featherY * length);
          if (base) context.lineTo(x - wx * (along - base), y - wy * (along - base));
          along -= base ? base + 3 : 4.4;
        };
        for (let left = knots; left > 0;) {
          const flag = left >= 50 ? 50 : left >= 10 ? 10 : 5;
          feather(flag === 5 ? 4.5 : 8.5, flag === 50 ? 6 : 0);
          left -= flag;
        }
        context.stroke();
        if (knots >= 50) {
          context.fillStyle = COLOR.text;
          context.fill();
        }
        context.fillStyle = COLOR.page;
        context.beginPath();
        context.arc(x, y, 4.5, 0, 6.2832);
        context.fill();
        context.stroke();
        if (cover > 0) {
          context.fillStyle = COLOR.text;
          context.beginPath();
          context.moveTo(x, y);
          context.arc(x, y, 4.5, -Math.PI / 2, -Math.PI / 2 + cover * Math.PI / 2);
          context.fill();
        }
        label(String(Math.round(pressureAt(x, y))), x + beside, y - 6, COLOR.text, 6);
        label(table, x + beside, y + 6, COLOR.muted, 6);
      }

      // The centres, each with its pressure under the letter, as a chart
      // gives it.
      context.globalAlpha = 1;
      context.textAlign = 'center';
      context.textBaseline = 'alphabetic';
      for (const {letter, well, dx, dy} of centres) {
        const x = lowX + dx, y = lowY + dy;
        const hurricane = situation.hurricane && well === undefined;
        if (hurricane) {
          drawHurricane(x, y, seconds);
        } else {
          context.font = `900 36px ${FONT.display}`;
          label(letter, x, y + 12, COLOR.text, 9);
        }
        context.font = `9.5px ${FONT.mono}`;
        label(String(Math.round(pressureAt(x, y))), x, y + (hurricane ? 40 : 27), COLOR.muted, 6);
      }
    }
    context.restore();
  }

  // The loop. See CONTOUR_EVERY for its two rates.
  let frame = 0, last = 0, parity = false, pointerLive = false, pointerMovedAt = -Infinity;
  function tick(now) {
    frame = requestAnimationFrame(tick);
    pointerLive = now - pointerMovedAt < POINTER_SETTLE;
    parity = !parity;
    if (parity && !pointerLive) return;
    const elapsed = last ? Math.min((now - last) / 1000, 0.1) : 0;
    last = now;
    scroll = window.scrollY;
    draw(now / 1000, elapsed);
  }
  const drawStill = () => {
    scroll = window.scrollY;
    draw(0, 0);
  };

  const onResize = () => { layout(); if (still) drawStill(); };
  const onPointerMove = (event) => {
    if (event.pointerType !== 'mouse') return;
    pointer.targetX = event.clientX;
    pointer.targetY = event.clientY + window.scrollY;
    if (pointer.targetDepth === 0) { pointer.x = pointer.targetX; pointer.y = pointer.targetY; }
    pointer.targetDepth = POINTER_DEPTH;
    pointerMovedAt = performance.now();
  };
  const onPointerLeave = () => { pointer.targetDepth = 0; };

  layout();
  window.addEventListener('resize', onResize);
  if (still) {
    drawStill();
    window.addEventListener('scroll', drawStill, {passive: true});
  } else {
    window.addEventListener('pointermove', onPointerMove, {passive: true});
    document.documentElement.addEventListener('pointerleave', onPointerLeave);
    frame = requestAnimationFrame(tick);
  }
  // The display face arrives after first paint; the letters of the centres are
  // redrawn in it by the loop, and by hand where there is no loop.
  if (still && document.fonts) document.fonts.ready.then(drawStill);

  return () => {
    cancelAnimationFrame(frame);
    window.removeEventListener('resize', onResize);
    window.removeEventListener('scroll', drawStill);
    window.removeEventListener('pointermove', onPointerMove);
    document.documentElement.removeEventListener('pointerleave', onPointerLeave);
  };
}

/**
 * Runs the storm field for as long as the calling page is mounted. The page's
 * markup must contain a canvas from stormFieldHtml.
 */
export function useStormField() {
  useEffect(() => {
    const canvas = document.querySelector('canvas.stormfield');
    return canvas ? mountStormField(canvas) : undefined;
  }, []);
}
