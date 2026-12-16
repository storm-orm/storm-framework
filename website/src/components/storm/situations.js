// The weather situations of the storm field (stormField.js), one per page. Each
// is a situation a forecaster would recognize, drawn with the same lines. The
// landing page is drawn at full strength and every other page more quietly, all
// at the same strength, so those differ in what the chart shows and not in how
// loudly it shows it.
//
// Positions are in pixels from the main centre, x to the right and y down.
// Angles are in radians, clockwise from the right, as on a canvas.
//
//   low, inset   where the main centre stands: `low` pixels below the top of
//                the page's hero, `inset` pixels in from the right end of its
//                content lane. Small values push it into the corner, where the
//                navigation and the edge of the window crop it.
//   letter       'L' for low pressure, 'H' for high.
//   hurricane    whether the main centre is marked with the symbol of a
//                hurricane instead of its letter.
//   pressure     hectopascal at the main centre, before `wells` are added.
//   ring, spread isobar n lies ring * n^spread pixels out. A small ring packs
//                the isobars, and a spread above 1 opens them outward.
//   bend         how far the isobars are bent out of round.
//   trend        a slope across the whole chart, in isobars per pixel along x
//                and y. It opens the outer isobars, so that only those close to
//                the centre are closed.
//   wells        places where the pressure dips (a negative depth) or rises, as
//                {x, y, radius, depth}, with the depth in isobars. One that has
//                a `letter` is a centre of its own and is marked as one.
//   presence     how strongly the chart is drawn around its centres, from 0 to 1.
//                The lines that run on under the rest of the page do not follow
//                it.
//   region       size of the area around a centre that is drawn at full
//                strength, as a share of the usual one.
//   wind         how strong the wind is for the spacing of the isobars, as a share
//                of the usual. The wind at a station and the drift of the streaks
//                both follow from it.
//   swing        radians that the fronts swing back and forth.
//   fronts       spirals around the main centre, as {type, start, sweep, inner,
//                length}: from the bearing `start` at `inner` pixels out, over
//                `sweep` radians while moving `length` pixels further out. The
//                types are listed in stormField.js. `joined` marks a front that
//                runs into another one or into a centre, and so does not fade
//                out at its end. `well` makes it start from the centre of that
//                well, counted from 0, instead of the main centre.
//   track        the way a hurricane came and is forecast to go, as {past,
//                forecast, cone, hours}. Each way is a curve from the centre,
//                [control x, control y, end x, end y]. The forecast lies in a
//                cone that widens to `cone` pixels on either side, with a
//                position for each of the `hours` at even distances.
//   thunder      places where a thunderstorm is reported, as [x, y].
//   labels       isobars that carry their pressure, as [isobar, bearing].
//   stations     [name, x, y, cloud cover in quarters]. Pressure and wind are read
//                from the field where the station stands. One with hardly any
//                wind reports a calm, which a chart marks with a second circle
//                instead of a barb.
//
// The charts are of the northern hemisphere and have to hold up as such. A cold
// front trails south and west of its low and a warm one runs east of it, with
// the marks on the side each moves toward. Between two lows on one front, the
// part nearest the western low is that low's warm front. A front that does not
// move has its teeth toward the warm south and its half circles toward the cold
// north. A squall line runs ahead of its low, in the warm air, and a hurricane
// has no fronts and curves from west to north to east.

const USUAL = {
  low: 66, inset: 24, letter: 'L', pressure: 968, ring: 26, spread: 1.3, bend: 1,
  trend: [0, 0], wells: [], presence: 0.58, region: 1, wind: 1, swing: 0.06,
  fronts: [], track: null, thunder: [], labels: [], stations: [],
};

const situation = (changes) => ({...USUAL, ...changes});

export const SITUATIONS = {
  // A mature low: the cold front swept well round behind the warm one.
  home: situation({
    low: 190, inset: 84, presence: 1,
    fronts: [
      {type: 'warm', start: -0.62, sweep: 0.5, length: 165},
      {type: 'cold', start: 0.29, sweep: 1.3, length: 255},
    ],
    labels: [[4, 2.45]],
    stations: [
      ['OWNER', 152, 34, 4], ['PET', -118, 148, 3], ['VISIT', 98, 208, 2],
      ['CITY', 204, -92, 1], ['VET', 262, 168, 1], ['COUNTRY', -236, 226, 0],
    ],
  }),

  // A hurricane: round isobars packed around the eye, the strongest wind of all
  // pages, and the cone of its forecast track.
  benchmarks: situation({
    low: 268, inset: 150, hurricane: true, pressure: 960, bend: 0.35, region: 0.95, wind: 2.4,
    wells: [{x: 0, y: 0, radius: 70, depth: -3}],
    track: {past: [120, 104, 262, 96], forecast: [-84, -128, 92, -212], cone: 52, hours: [12, 24, 36]},
    labels: [[2, 2.5]],
    stations: [
      ['VISIT', 176, 26, 4], ['OWNER', -132, 104, 4],
      ['PET_TYPE', 74, 168, 2],
    ],
  }),

  // A low and a high next to each other, with the isobars squeezed between
  // them, where the cold front runs and the wind is strongest.
  comparison: situation({
    low: 176, inset: 262, pressure: 984, bend: 0.7, region: 0.9, wind: 0.8,
    wells: [{x: 250, y: -36, radius: 118, depth: 7, letter: 'H'}],
    fronts: [{type: 'cold', start: 0.1, sweep: 1.35, length: 215}],
    labels: [[3, 3.5]],
    stations: [
      ['OWNER', 128, -88, 2], ['PET', -72, 122, 4],
      ['COUNTRY', 366, -16, 0],
    ],
  }),

  // Two lows on one front: an older one, and a younger one that has formed
  // where the cold front of the first trails off. Between them that front
  // becomes the warm front of the younger low, which trails a cold one itself.
  tutorials: situation({
    low: 92, inset: 44, pressure: 984, ring: 38, spread: 1.2, bend: 0.6, region: 0.9, swing: 0,
    wells: [{x: -196, y: 152, radius: 74, depth: -3.2, letter: 'L'}],
    fronts: [
      {type: 'warm', start: -0.1, sweep: 0.35, length: 210},
      {type: 'cold', start: 1.25, sweep: 0.63, inner: 36, length: 100, joined: true},
      {type: 'warm', well: 0, start: 0.3, sweep: -0.37, inner: 20, length: 115, joined: true},
      {type: 'cold', well: 0, start: 1.6, sweep: 0.7, inner: 36, length: 130},
    ],
    labels: [[2, 3.7]],
    stations: [
      ['OWNER', 86, 128, 3], ['CITY', -186, -14, 2], ['PET', -60, 246, 1],
    ],
  }),

  // An older low: the cold front has caught up with the warm one, and the two
  // run on as one occluded front from the centre to the point where they part.
  examples: situation({
    low: 128, inset: 168, pressure: 976, ring: 30,
    fronts: [
      {type: 'occluded', start: -1.5, sweep: 1.65, length: 130, joined: true},
      {type: 'warm', start: 0.15, sweep: 0.22, inner: 146, length: 130},
      {type: 'cold', start: 0.15, sweep: 1.15, inner: 146, length: 120},
    ],
    labels: [[3, 1.9]],
    stations: [
      ['VISIT', -92, 92, 4], ['OWNER', 224, -6, 4],
      ['VET', 18, 218, 1],
    ],
  }),

  // A low just forming on a stationary front: a ring or two around it, and
  // beyond those the isobars still run across the chart.
  templates: situation({
    low: 140, inset: 132, pressure: 1004, ring: 52, spread: 1.2, bend: 0.6, trend: [0.0015, 0.0095], wind: 0.7,
    fronts: [
      {type: 'stationary', start: 2.95, sweep: -0.3, length: 180},
      {type: 'stationary', start: -0.2, sweep: 0.25, length: 250, flip: true},
    ],
    stations: [
      ['CITY', 108, 112, 1], ['OWNER', -128, -62, 3], ['PET', -84, 172, 0],
    ],
    labels: [[2, 1.5]],
  }),

  // A broad, shallow low with a squall line running out of it, and the
  // thunderstorms that travel along that line.
  blog: situation({
    low: 92, inset: 120, pressure: 1000, ring: 62, spread: 1.05, bend: 1.2, region: 1.1, wind: 0.8,
    fronts: [{type: 'squall', start: 0.95, sweep: 1.0, inner: 52, length: 220}],
    thunder: [[70, 88], [50, 162], [-4, 226]],
    labels: [[2, 3.4]],
    stations: [
      ['VET', 158, -8, 2], ['COUNTRY', -186, 30, 3], ['VISIT', -96, 148, 4],
    ],
  }),

  // A high: slack isobars, no fronts, and stations reporting a calm.
  notfound: situation({
    low: 176, inset: 120, letter: 'H', pressure: 1036, ring: 96, spread: 0.8, bend: 0.9, wind: 0.15,
    labels: [[2, 0.95]],
    stations: [
      ['CITY', 168, 36, 0], ['OWNER', -146, -38, 0], ['PET', -84, 148, 1],
    ],
  }),
};
