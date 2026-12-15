// The storm field: a living synoptic weather chart drawn behind a whole page.
//
// It is drawn the way a forecaster's surface analysis is drawn. Isobars close
// around a low that sits in the page's hero, every fourth one heavier and
// labelled with its pressure, with the central pressure under the low's
// letter. A cold front sweeps out of the centre (the toothed line, in the
// accent) with a warm front ahead of it (the scalloped line). Around the low
// stand a handful of stations, each plotted as a station is plotted on a real
// chart: a circle filled by its cloud cover, a wind barb flying from it, and
// its pressure beside it. They carry the names of the tables used throughout
// the docs.
//
// The chart covers the page, not the hero: the isobars run on under every
// section, and the wind is drawn as short streaks moving along them. Only the
// few hundred pixels around the low are drawn as a chart, with its fronts and
// stations. From there it drops off quickly to a trace of the
// isobars alone, fainter still the further out it lies, so beyond the low it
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
// One scalar field drives everything: level(x, y), which is 1 on the innermost
// isobar, 2 on the next, and so on outward. Isobars are its integer contours,
// the wind follows its gradient, a station reads its value. The pointer and
// the slow change of shape are terms in that one function, so every part of
// the chart responds to them together.
//
// A canvas rather than SVG: the field is re-contoured many times a second, and
// a few thousand short segments per frame is canvas work. The canvas is fixed
// to the viewport and the chart is laid out in page coordinates, so it scrolls
// with the page while only ever painting one screen.

import {useEffect} from 'react';

// Markup for the field. Place it inside the page's hero: the low is positioned
// against that element, `low` pixels below its top edge and `inset` pixels in
// from the right end of its content lane. A small `low` and `inset` push the
// storm into the corner, where the page's navigation and edge crop it. `seed`
// gives each page its own storm, cut from the same system.
export const stormFieldHtml = (seed, {low = 170, inset = 84} = {}) =>
  `<canvas class="stormfield" data-seed="${seed}" data-low="${low}" data-inset="${inset}" aria-hidden="true"></canvas>`;

// A small deterministic generator (mulberry32), so a page keeps the shape of
// its storm from one visit to the next.
const seeded = (seed) => () => {
  seed = (seed + 0x6d2b79f5) | 0;
  let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};

// Isobar spacing: isobar n lies RING * n^SPREAD pixels from the low, so the
// rings are tight at the centre and open outward.
const RING = 26, SPREAD = 1.3;
// Pressure on the chart: BASE at the low, STEP hectopascal per isobar.
const BASE = 968, STEP = 4;
// Contour grid, in pixels: fine within CORE pixels of the low, where the rings
// are small and must stay round, and coarse everywhere else, where they are
// long gentle arcs. COARSE is a multiple of FINE so the two grids share nodes
// along the edge where they meet.
const FINE = 10, COARSE = 20, CORE = 340;
// Left alone, the chart changes slowly: it is drawn on every second display
// frame and its isobars are contoured on every third drawing, redrawn from the
// last contouring in between. While the pointer moves, and for POINTER_SETTLE
// milliseconds after, it is contoured and drawn on every display frame.
const CONTOUR_EVERY = 3, POINTER_SETTLE = 900;
// Upper bound on canvas pixels. A large high-density display is drawn at a
// lower ratio rather than at several times the work.
const MAX_PIXELS = 5e6;
// Strength of the chart outside the low's own region, as a share of its
// strength there: FAINT_NEAR just outside, easing down to FAINT_FAR over
// FAINT_FALL pixels of further distance.
const FAINT_NEAR = 0.06, FAINT_FAR = 0.04, FAINT_FALL = 800;
// Distinct opacities the isobars are drawn in. Each is one stroke call. Enough
// of them that the long fade toward the edges shows no steps.
const SHADES = 24;
// The pointer's low: its depth in isobars and its radius in pixels. Shallow
// and broad, so it leans the isobars rather than denting them. Around the
// chart's own low, where the isobars are drawn at full strength and any
// movement shows, it keeps only POINTER_NEAR_LOW of that depth.
const POINTER_DEPTH = 0.08, POINTER_RADIUS = 170, POINTER_NEAR_LOW = 0.2;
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
  const COLOR = {
    page: token('--bg'), rule: token('--border'), faint: token('--faint'),
    muted: token('--muted'), text: token('--text'), accent: token('--accent'),
  };
  const FONT = {mono: token('--mono'), display: token('--display')};
  const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  const random = seeded([...canvas.dataset.seed].reduce((hash, ch) => (hash * 31 + ch.charCodeAt(0)) | 0, 7));
  const lowOffset = Number(canvas.dataset.low), lowInset = Number(canvas.dataset.inset);
  // Three harmonics bend the isobars out of round. Each turns at its own slow
  // rate, so the shape never repeats within a visit.
  const phaseStart = [random() * 6.28, random() * 6.28, random() * 6.28];
  const PHASE_RATE = [0.007, -0.011, 0.015];
  const WEIGHT = [0.15, 0.08, 0.04];
  // The centre of an isobar lags behind the low in proportion to its size, so
  // the outer ones trail off to one side, as around a real low.
  const lagX = -(0.13 + random() * 0.1), lagY = 0.08 + random() * 0.08;
  const coldStart = 0.25 + random() * 0.3;

  let width = 0, height = 0, scroll = 0, lowX = 0, lowY = 0, detail = true, reach = 1;
  let cos = [1, 1, 1], sin = [0, 0, 0];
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
    let value = Math.pow(distance / (RING * shape), 1 / SPREAD);
    if (pointer.pull > 0.001) {
      const px = x - pointer.x, py = y - pointer.y;
      value -= pointer.pull * Math.exp(-(px * px + py * py) / (2 * POINTER_RADIUS * POINTER_RADIUS));
    }
    return value;
  }

  // How near the low a point is, from 1 around it to 0 outside its region.
  // The region is small and drops off steeply: full within some 100 pixels,
  // down to a quarter by 200, gone within 335. It is cut a little shorter
  // toward the left, where the hero's copy stands.
  function nearLow(x, y) {
    const dx = x - lowX, dy = y - lowY;
    const u = dx / ((dx < 0 ? 290 : 335) * reach), v = dy / ((dy < 0 ? 280 : 320) * reach);
    const t = clamp((1 - Math.sqrt(u * u + v * v)) / 0.7, 0, 1);
    const eased = t * t * (3 - 2 * t);
    return eased * eased;
  }
  // How strongly the chart is drawn at a point: full around the low, faint
  // outside its region, and fainter with every step further out.
  function strengthAt(x, y) {
    const near = nearLow(x, y);
    const beyond = Math.max(0, Math.hypot(x - lowX, y - lowY) - 330 * reach);
    const faint = FAINT_FAR + (FAINT_NEAR - FAINT_FAR) * Math.exp(-beyond / FAINT_FALL);
    return (faint + (1 - faint) * near) * (detail ? 1 : 0.5);
  }

  // Unit wind at a point: along the isobars, counter-clockwise around the low,
  // leaning in toward it.
  function wind(x, y) {
    const gx = level(x + 3, y) - level(x - 3, y), gy = level(x, y + 3) - level(x, y - 3);
    const length = Math.sqrt(gx * gx + gy * gy) + 1e-9;
    const nx = gx / length, ny = gy / length;
    return [ny * 0.94 - nx * 0.34, -nx * 0.94 - ny * 0.34];
  }

  // Layout: the canvas fills the viewport, and the low is placed against the
  // hero, near the right end of its content lane, held far enough inside the
  // viewport that the low itself is never cropped by the edge.
  function layout() {
    width = window.innerWidth;
    height = window.innerHeight;
    const ratio = Math.max(1, Math.min(window.devicePixelRatio || 1, 2, Math.sqrt(MAX_PIXELS / (width * height))));
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
    context.setTransform(ratio, 0, 0, ratio, 0, 0);
    scroll = window.scrollY;
    detail = width >= DETAIL_MIN_WIDTH;
    reach = detail ? 1 : 0.5;
    const lane = (host.querySelector('.wrap') || host).getBoundingClientRect();
    const hostTop = host.getBoundingClientRect().top + scroll;
    lowX = detail ? Math.min(lane.right - lowInset, width - lowInset - 86) : width + 10;
    lowY = hostTop + (detail ? lowOffset : 110);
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
    const core = [snap(lowX - CORE, Math.floor), snap(lowY - CORE, Math.floor), snap(lowX + CORE, Math.ceil), snap(lowY + CORE, Math.ceil)];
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
        const first = Math.max(1, Math.ceil(lowest));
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

  // A front: a spiral out of the low, as [x, y] points.
  function front(startAngle, sweep, length, steps) {
    const points = [];
    for (let step = 0; step <= steps; step++) {
      const t = step / steps, angle = startAngle + sweep * t, radius = 16 + length * t;
      points.push([lowX + radius * Math.cos(angle), lowY + radius * Math.sin(angle)]);
    }
    return points;
  }
  // Draws a front and the marks that ride on the side it advances toward. It
  // thins out along its last third, so it ends by fading instead of stopping.
  function drawFront(points, color, weight, every, mark) {
    context.strokeStyle = color;
    context.fillStyle = color;
    context.lineWidth = weight;
    for (let i = 1; i < points.length; i++) {
      context.globalAlpha = clamp((points.length - i) / (points.length * 0.33), 0.12, 1);
      context.beginPath();
      context.moveTo(points[i - 1][0], points[i - 1][1]);
      context.lineTo(points[i][0], points[i][1]);
      context.stroke();
      if (i % every === 0 && i < points.length - 1) {
        const tx = points[i + 1][0] - points[i - 1][0], ty = points[i + 1][1] - points[i - 1][1];
        const length = Math.hypot(tx, ty);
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

  // Text that knocks the chart out behind it with an outline in the page color.
  function label(text, x, y, color, outline) {
    context.lineWidth = outline;
    context.strokeStyle = COLOR.page;
    context.lineJoin = 'round';
    context.strokeText(text, x, y);
    context.fillStyle = color;
    context.fillText(text, x, y);
  }

  // Stations: name, offset from the low, and cloud cover in quarters of the sky.
  const STATIONS = [
    ['OWNER', 152, 34, 4], ['PET', -118, 148, 3], ['VISIT', 98, 208, 2],
    ['CITY', 204, -92, 1], ['VET', 262, 168, 1], ['COUNTRY', -236, 226, 0],
  ];

  function draw(seconds, elapsed) {
    for (let i = 0; i < 3; i++) {
      const phase = phaseStart[i] + seconds * PHASE_RATE[i];
      cos[i] = Math.cos(phase);
      sin[i] = Math.sin(phase);
    }
    // The pointer's low follows the pointer closely, with just enough easing
    // to take the jitter out of the hand, and deepens over about a second.
    const follow = 1 - Math.pow(1e-6, elapsed);
    pointer.x += (pointer.targetX - pointer.x) * follow;
    pointer.y += (pointer.targetY - pointer.y) * follow;
    pointer.depth += (pointer.targetDepth - pointer.depth) * (1 - Math.pow(0.03, elapsed));
    pointer.pull = pointer.depth * (1 - (1 - POINTER_NEAR_LOW) * nearLow(pointer.x, pointer.y));

    if (pointerLive || ++sinceContour >= CONTOUR_EVERY || Math.abs(scroll - contouredAt) > MARGIN - COARSE) contour();
    context.clearRect(0, 0, width, height);
    context.save();
    context.translate(0, -scroll);
    context.lineCap = 'butt';

    // Graticule: dotted meridians and parallels across the whole page.
    const hostTop = lowY - (detail ? lowOffset : 110);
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
      context.strokeStyle = COLOR.muted;
      context.lineWidth = 1.7;
      context.stroke(heavy[shade]);
    }

    // Wind streaks: a little faster and brighter toward the low.
    context.strokeStyle = COLOR.muted;
    context.lineWidth = 1;
    for (const particle of particles) {
      const near = nearLow(particle.x, particle.y);
      const [wx, wy] = wind(particle.x, particle.y);
      const speed = 7 + 22 * near;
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
      const swing = coldStart + 0.06 * Math.sin(seconds * 0.045);
      drawFront(front(swing - 1.05, -0.5, 155, 30), COLOR.text, 2, 6, scallop);
      drawFront(front(swing, 1.3, 255, 48), COLOR.accent, 3, 5, tooth);

      // Pressure labels on the heavy isobars near the low, found along one
      // bearing from it by bisection.
      context.font = `9.5px ${FONT.mono}`;
      context.textAlign = 'center';
      context.textBaseline = 'middle';
      for (const isobar of [4]) {
        let inner = 0, outer = 1400;
        for (let i = 0; i < 16; i++) {
          const middle = (inner + outer) / 2;
          if (level(lowX + middle * -0.77, lowY + middle * 0.638) < isobar) inner = middle; else outer = middle;
        }
        const x = lowX + inner * -0.77, y = lowY + inner * 0.638;
        context.globalAlpha = strengthAt(x, y);
        label(String(BASE + isobar * STEP), x, y, COLOR.muted, 7);
      }

      // Stations, plotted by the station model: the circle is filled by the
      // station's cloud cover, the barb flies from it into the wind with more
      // feathers the stronger the wind (the closer to the low), the pressure
      // of the field where it stands is written to its upper right and its
      // name below that. A station further from the low is drawn fainter.
      context.font = `9px ${FONT.mono}`;
      context.textAlign = 'left';
      for (const [name, dx, dy, cover] of STATIONS) {
        const x = lowX + dx, y = lowY + dy;
        if (y < scroll - 40 || y > scroll + height + 40) continue;
        const [wx, wy] = wind(x, y);
        const staff = 24, feathers = Math.max(1, 3 - Math.floor(Math.hypot(dx, dy) / 130));
        // Feathers lean back from the staff on its left side.
        const featherX = (-wx * 0.5 - wy * 0.866) * 8, featherY = (-wy * 0.5 + wx * 0.866) * 8;
        context.globalAlpha = 0.45 + 0.55 * nearLow(x, y);
        context.strokeStyle = COLOR.text;
        context.lineWidth = 1.2;
        context.beginPath();
        context.moveTo(x, y);
        context.lineTo(x - wx * staff, y - wy * staff);
        for (let feather = 0; feather < feathers; feather++) {
          const along = staff - feather * 5;
          context.moveTo(x - wx * along, y - wy * along);
          context.lineTo(x - wx * along + featherX, y - wy * along + featherY);
        }
        context.stroke();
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
        label(String(Math.round(BASE + level(x, y) * STEP)), x + 9, y - 6, COLOR.text, 6);
        label(name, x + 9, y + 6, COLOR.muted, 6);
      }

      // The low.
      context.globalAlpha = 1;
      context.font = `900 36px ${FONT.display}`;
      context.textAlign = 'center';
      context.textBaseline = 'alphabetic';
      label('L', lowX, lowY + 12, COLOR.text, 9);
      // Its central pressure, as a chart gives it under the letter.
      context.font = `9.5px ${FONT.mono}`;
      label(String(BASE), lowX, lowY + 27, COLOR.muted, 6);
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
  // The display face arrives after first paint; the low's letter is redrawn in
  // it by the loop, and by hand where there is no loop.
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
