import React, {useEffect} from 'react';
import Head from '@docusaurus/Head';
import {stormFieldHtml, useStormField} from '../components/storm/stormField';
import {LIBS, WORKLOADS} from '../components/benchmarks/workloads';
import {TUT_CSS, navHtml, FOOT_HTML, wireSqlToggles, clonebar} from '../components/tutorial/tutorialTheme';

const TITLE = 'Benchmarks · ST/ORM vs Hibernate, jOOQ, Exposed, Ktorm and Jimmer';
const DESC = 'Thirteen workloads, eight implementations, one database: Storm runs 9% behind hand-written JDBC on average, the closest of the seven framework setups measured, and needs the fewest lines of query code.';

function fmt(v) {
  return v >= 1000 ? (v / 1000).toFixed(2) + ' ms' : Math.round(v) + ' µs';
}

// Frameworks inside this band of the fastest are reported as level rather than ranked. Scores move
// by about 1% between two runs of the suite (METHODOLOGY.md, "Measured precision"), so a smaller
// difference between two frameworks does not say which one is faster.
const BAND_PCT = 3;
const BAND = 1 + BAND_PCT / 100;

// What to know when reading a chart. The code and the SQL behind it are on the comparison page.
const WHY = {
  singleRowById: 'What separates the libraries here is the work per call: building the statement, binding one value and mapping one row.',
  selectedColumns: 'With three strings per row there is little to map, so most of the time is spent in the database.',
  dynamic: 'The statement carries only the filters that are active, so its text changes from call to call.',
  multiStatement: 'Storm and Hibernate write the full row in the update, the others only the changed column. jOOQ also reads the isolation level before each transaction, which is a round trip of its own.',
  updateById: 'Every implementation reads the owner row alone and updates one column. jOOQ also reads the isolation level before the transaction.',
  graphInsert: 'Hibernate and Jimmer send one statement per row, in JDBC batches. The others send one multi-row statement per table.',
  batchInsert: 'Storm, JDBC, jOOQ, Exposed and Ktorm send all hundred rows in one statement. Hibernate, Exposed DAO and Jimmer send a JDBC batch of a hundred statements.',
  keyset: 'With the page size as a literal, PostgreSQL settles on one cached plan. As a bind parameter it plans the join again on every call, which costs about as much as running it. Ktorm and Jimmer bind it. Exposed DAO reads owner and city in two more queries.',
  joinWithMapping10: 'At this size PostgreSQL makes a new plan for every call, for every implementation.',
  joinWithMapping100: 'At this size PostgreSQL can settle on a cached plan or on a new plan per call, and that choice is part of these numbers.',
  joinWithMapping1000: 'The best view of what it costs a library to map a row.',
  objectGraph: 'Storm, JDBC, Jimmer, Exposed and Ktorm read the pets of all owners in a second query. Exposed DAO reads the city and the pets in two more queries. Hibernate reads one join with a row per pet. jOOQ nests the pets as JSON in the database.',
  manyToMany: 'Storm, JDBC, Hibernate, jOOQ, Exposed and Ktorm read one left join. Exposed DAO and Jimmer read them in a second query.',
};
// The suite measures the join at three sizes; its code is one query.
const queryOf = (id) => id.replace(/\d+$/, '');

function chartHtml(w) {
  const entries = Object.entries(w.results).sort((a, b) => a[1][0] - b[1][0]);
  const max = entries[entries.length - 1][1][0];
  const frameworkBest = Math.min(...entries.filter(([l]) => l !== 'jdbc').map(([, v]) => v[0]));
  // How many frameworks sit inside the band. One means a real lead; more than one means a tie.
  const leadCount = entries.filter(([l, v]) => l !== 'jdbc' && v[0] <= frameworkBest * BAND).length;
  // JDBC is the reference, not a competitor: it renders first, with the frameworks ranked below it.
  const ordered = [...entries.filter(([l]) => l === 'jdbc'), ...entries.filter(([l]) => l !== 'jdbc')];
  // One unit for the whole card, so a row never reads in ms beside a neighbour in µs. Milliseconds
  // only once even the fastest row clears 1 ms; below that, microseconds keep the smaller cards aligned.
  const useMs = Math.min(...ordered.map(([, v]) => v[0])) >= 1000;
  const val = (v) => (useMs ? (v / 1000).toFixed(2) + ' ms' : Math.round(v) + ' µs');
  const bound = (v) => (useMs ? (v / 1000).toFixed(2) : Math.round(v));
  const unit = useMs ? 'ms' : 'µs';
  const rows = ordered.map(([lib, [mean, lo, hi]]) => {
    const meta = LIBS[lib];
    const width = Math.max(1.5, (mean / max) * 100);
    const leading = lib !== 'jdbc' && mean <= frameworkBest * BAND;
    const marked = (w.mark || []).includes(lib);
    const gap = (mean / frameworkBest - 1) * 100;
    // Percentages are the distance to the fastest framework. JDBC is signed against the same
    // reference: a negative reads as the raw driver running that much ahead of the fastest
    // framework, positive where a framework passes it.
    //
    // A row is only called "fastest" when it is alone inside the band. Where several frameworks
    // are within it the run-to-run noise is larger than the gap between them, so they all read
    // "level": naming a winner there would be reporting which way the noise fell, not a result.
    const signed = (g) => (g >= 0 ? '+' : '') + (Math.abs(g) < 10 ? g.toFixed(1) : Math.round(g)) + '%';
    const delta = lib === 'jdbc'
      ? signed(gap)
      : leadCount > 1
      ? (leading ? 'level' : '+' + (gap < 10 ? gap.toFixed(1) : Math.round(gap)) + '%')
      : mean === frameworkBest
      ? 'fastest'
      : '+' + (gap < 0.05 ? '0' : gap < 10 ? gap.toFixed(1) : Math.round(gap)) + '%';
    return `<div class="bm-row ${lib === 'storm' ? '' : meta.cls}${leading ? ' win' : ''}">
      <span class="bm-name"${leading ? ` title="within ${BAND_PCT}% of the fastest framework"` : ''}>${meta.name}${marked ? '<sup class="bm-mark">†</sup>' : ''}</span>
      <span class="bm-track"><span class="bm-bar" style="width:${width.toFixed(1)}%"></span></span>
      <span class="bm-val" data-range="Fork range ${bound(lo)}–${bound(hi)} ${unit}">${val(mean)}</span>
      <span class="bm-delta">${delta}</span>
    </div>`;
  }).join('');
  return `<div class="bm-card">
    <h3>${w.title}</h3>
    <p class="bm-desc">${w.desc}</p>
    ${rows}
    <p class="bm-why">${WHY[w.id]}${w.note ? ` ${w.note}` : ''} <a class="tlink" href="/comparison?query=${queryOf(w.id)}#queries">Code and SQL</a></p>
  </div>`;
}

// Queries LOC: the benchmark workload file per library, all thirteen workloads, including its row mapping and without
// the benchmark methods that hand the parameters of a run to the queries.
// Entities LOC (below): the entity or table definition file. Both are non-blank, non-comment, non-import,
// non-package source lines counted the same way; a type that queries on a table return counts as model code,
// and the row of one query as query code (fairness rule 3). Generated code (Storm's metamodel, jOOQ's table classes) and the
// result types of JDBC and jOOQ in the common module are excluded on all sides. The numbers
// are the output of scripts/count_loc.py in the benchmark repository.
const LOC = [
  ['storm', 112, []],
  ['ktorm', 131, []],
  ['exposedDao', 143, []],
  ['exposed', 147, ['hand-mapped rows']],
  ['hibernate', 160, ['string queries']],
  ['jimmer', 163, []],
  ['jooq', 184, ['hand-mapped rows']],
  ['jdbc', 383, ['hand-mapped rows', 'string queries']],
];

// The entity or table definition file per library, same counting rule. Result types shared by every
// implementation live in the common module and are excluded on all sides.
const MODEL_LOC = [
  ['jimmer', 66], ['storm', 69], ['exposed', 77], ['ktorm', 85], ['exposedDao', 99], ['hibernate', 153],
];

function modelLocHtml() {
  const max = Math.max(...MODEL_LOC.map(([, n]) => n));
  const rows = MODEL_LOC.map(([lib, n]) => `<div class="bm-row ${LIBS[lib].cls}">
      <span class="bm-name">${LIBS[lib].name}</span>
      <span class="bm-track"><span class="bm-bar" style="width:${((n / max) * 100).toFixed(1)}%"></span></span>
      <span class="bm-val">${n} lines</span>
    </div>`).join('');
  return `<div class="bm-card bm-loc">
    <h3>Entities LOC</h3>
    <p class="bm-desc">The entity or table definition file by the same counting rule. This is the model code developers write and maintain. For Storm it includes the three projections that the queries return, such as an owner with its pets.</p>
    ${rows}
    <p class="bm-note">JDBC and jOOQ have no hand-written model: JDBC maps rows by hand and jOOQ generates its table classes, so their cost appears in the query lines below instead. The Hibernate model is plain Java; with Lombok for the getters and setters it is 108 lines.</p>
  </div>`;
}

function locHtml() {
  const max = Math.max(...LOC.map(([, n]) => n));
  const rows = LOC.map(([lib, n, tags]) => `<div class="bm-row ${LIBS[lib].cls}">
      <span class="bm-name">${LIBS[lib].name}${tags.map((t) => `<i class="bm-tag">${t}</i>`).join('')}</span>
      <span class="bm-track"><span class="bm-bar" style="width:${((n / max) * 100).toFixed(1)}%"></span></span>
      <span class="bm-val">${n} lines</span>
    </div>`).join('');
  return `<div class="bm-card bm-loc">
    <h3>Queries LOC</h3>
    <p class="bm-desc">The workload file for all thirteen workloads, including its row mapping, counted as non-blank, non-comment, non-import, non-package lines. Generated code is excluded for the two libraries that use it, Storm's metamodel and jOOQ's table classes, and result types shared across every implementation are excluded on all sides. The row type of a query counts toward its query lines; a type that queries on a table share counts toward the model.</p>
    ${rows}
    <p class="bm-note">Storm implements all thirteen workloads in the fewest lines; every other implementation needs 17% to 242% more. The counts come from <code>scripts/count_loc.py</code> in the benchmark repository, so they can be reverified against any checkout. Beyond the line count, the labels show what a low number can leave unsaid: hand-mapped rows are written and maintained by hand, and string queries are not compile-checked.</p>
  </div>`;
}

// ---- Relative line chart: every workload as a multiple of the JDBC baseline. Storm carries the
// accent; the other frameworks render in shades of gray and light up from the legend. Frameworks
// within 3% of the fastest share the lead: differences that small are within run-to-run variation.
const CHART_LIBS = ['storm', 'hibernate', 'jooq', 'exposed', 'exposedDao', 'ktorm', 'jimmer'];
const CHART_STORM = '#ffd60a';
const CHART_GRAYS = {
  hibernate: '#b4bec4', jooq: '#9faab1', exposed: '#8a969e', exposedDao: '#6c7880',
  ktorm: '#7b878f', jimmer: '#959fa6',
};
const CHART_LABELS = {
  singleRowById: 'PK lookup', joinWithMapping10: 'join·10', joinWithMapping100: 'join·100',
  joinWithMapping1000: 'join·1k', selectedColumns: 'columns', keyset: 'keyset', dynamic: 'dynamic',
  objectGraph: 'object graph', manyToMany: 'many-to-many', batchInsert: 'batch insert', updateById: 'update',
  multiStatement: 'multi-stmt', graphInsert: 'graph insert',
};

function lineChartHtml() {
  const W = 1000, H = 470, m = {t: 18, r: 118, b: 54, l: 44};
  const pw = W - m.l - m.r, ph = H - m.t - m.b;
  const yMin = 0.8, yMax = 3.1;
  const y = (v) => m.t + ph - ((Math.min(v, yMax) - yMin) / (yMax - yMin)) * ph;
  const ratio = (w, lib) => w.results[lib][0] / w.results.jdbc[0];
  // The x-axis opens with the primary key lookup, every application's entry point, then sorts
  // the rest by the field's worst multiple so the envelope opens toward the right: the harder
  // the workload, the further the field drifts from JDBC. The three join sizes travel as one
  // family (keyed by the family's worst multiple, ascending row count inside) so the hydration
  // ramp reads as one story. The per-workload cards above follow the same
  // order, frozen from this dataset.
  const maxRatio = (w) => Math.max(...CHART_LIBS.map((lib) => ratio(w, lib)));
  const joinIds = ['joinWithMapping10', 'joinWithMapping100', 'joinWithMapping1000'];
  const familyMax = Math.max(...WORKLOADS.filter((w) => joinIds.includes(w.id)).map(maxRatio));
  const sortKey = (w) => (joinIds.includes(w.id) ? familyMax : maxRatio(w));
  const chartWorkloads = [
    ...WORKLOADS.filter((w) => w.id === 'singleRowById'),
    ...WORKLOADS.filter((w) => w.id !== 'singleRowById')
      .sort((a, b) => sortKey(a) - sortKey(b) || joinIds.indexOf(a.id) - joinIds.indexOf(b.id)),
  ];
  const x = (i) => m.l + i * (pw / (chartWorkloads.length - 1));

  const grid = [1, 2, 3].map((v) =>
    v === 1
      ? `<line class="bm-lc-baseline" x1="${m.l}" y1="${y(1)}" x2="${W - m.r}" y2="${y(1)}"/>`
      : `<line class="bm-lc-grid" x1="${m.l}" y1="${y(v)}" x2="${W - m.r}" y2="${y(v)}"/>`).join('');
  const yLabels = [1, 2, 3].map((v) =>
    `<text class="bm-lc-ylab" x="${m.l - 9}" y="${y(v) + 3.5}" text-anchor="end">${v}×</text>`).join('');
  // Two staggered label rows: the pitch is narrower than the longest names, so neighbors
  // alternate baselines instead of colliding.
  const xLabels = chartWorkloads.map((w, i) =>
    `<text class="bm-lc-xlab" x="${x(i)}" y="${m.t + ph + (i % 2 === 0 ? 18 : 34)}" text-anchor="middle">${CHART_LABELS[w.id] || w.id}</text>`).join('');

  // End-of-line name labels: two lines can finish within a few pixels of each other, so their
  // names would overprint. Anchor each at its line end, then push any closer than MIN_GAP apart,
  // top to bottom.
  const lastW = chartWorkloads[chartWorkloads.length - 1];
  const MIN_GAP = 13;
  const endLabelY = {};
  let prevEndY = -Infinity;
  [...CHART_LIBS].sort((a, b) => y(ratio(lastW, a)) - y(ratio(lastW, b))).forEach((lib) => {
    prevEndY = endLabelY[lib] = Math.max(y(ratio(lastW, lib)), prevEndY + MIN_GAP);
  });

  const series = CHART_LIBS.map((lib) => {
    const pts = chartWorkloads.map((w, i) => `${x(i).toFixed(1)},${y(ratio(w, lib)).toFixed(1)}`).join(' ');
    const stroke = lib === 'storm' ? CHART_STORM : CHART_GRAYS[lib];
    const dots = chartWorkloads.map((w, i) => {
      const r = ratio(w, lib);
      return `<circle class="bm-lc-dot" data-lib="${lib}" cx="${x(i).toFixed(1)}" cy="${y(r).toFixed(1)}" r="${lib === 'storm' ? 3.4 : 2.6}" fill="${lib === 'storm' ? CHART_STORM : CHART_GRAYS[lib]}"><title>${LIBS[lib].name} · ${CHART_LABELS[w.id]} · ${r.toFixed(2)}× JDBC (${fmt(w.results[lib][0])})</title></circle>`;
    }).join('');
    // Each line carries its own name at its right end; the label rides in the series group and
    // dims with it. endLabelY (computed above) spreads any names that would otherwise overprint.
    const endLabel = `<text class="bm-lc-endlab${lib === 'storm' ? ' storm' : ''}" x="${W - m.r + 10}" y="${(endLabelY[lib] + 3.5).toFixed(1)}" fill="${lib === 'storm' ? CHART_STORM : CHART_GRAYS[lib]}">${LIBS[lib].name}</text>`;
    return `<g class="bm-lc-series${lib === 'storm' ? ' storm' : ''}" data-lib="${lib}">
      <polyline class="bm-lc-line" points="${pts}" stroke="${stroke}"/>${dots}${endLabel}</g>`;
  }).join('\n');

  const legend = CHART_LIBS.map((lib) => `<button type="button" class="bm-lc-lg${lib === 'storm' ? ' storm' : ''}" data-lib="${lib}" aria-pressed="true"><span class="sw"${lib === 'storm' ? '' : ` style="background:${CHART_GRAYS[lib]}"`}></span>${LIBS[lib].name}</button>`).join('');

  // The two Exposed dots at the point lookup sit far above their mapping cost: Exposed's API
  // mandates a transaction per operation, so most of that multiple is the commit round trip.
  // The label sits directly above the dot pair; thin halo rings around the two dots do the
  // anchoring without extra strokes crossing the plot.
  const pkIndex = chartWorkloads.findIndex((w) => w.id === 'singleRowById');
  const pkX = x(pkIndex);
  const pkYs = ['exposed', 'exposedDao'].map((lib) => y(ratio(chartWorkloads[pkIndex], lib)));
  const pkTopY = Math.min(...pkYs);
  const rings = ['exposed', 'exposedDao'].map((lib) => `<circle class="bm-lc-ring" data-lib="${lib}" cx="${pkX}" cy="${y(ratio(chartWorkloads[pkIndex], lib)).toFixed(1)}" r="5.2"/>`).join('');
  const daggerMark = `<g class="bm-lc-anno">${rings}<text class="bm-lc-mark" x="${pkX - 2}" y="${(pkTopY - 10).toFixed(1)}">transaction overhead, not ORM mapping</text></g>`;

  return `<div class="bm-lc" id="bm-lc">
    <div class="bm-lc-head"><h3>Time relative to hand-written JDBC</h3><span class="bm-lc-hint">library ÷ JDBC · lower is faster</span></div>
    <svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Each framework's time as a multiple of the JDBC baseline across the thirteen workloads">
      ${grid}${yLabels}${xLabels}
      ${series}
      ${daggerMark}
    </svg>
    <div class="bm-lc-legend">${legend}<span class="bm-lc-note">hover to highlight · click to toggle</span></div>
  </div>`;
}

// Wires legend hover (highlight one framework) and click (toggle a framework) after mount.
export function wireBenchChart() {
  const root = document.getElementById('bm-lc');
  if (!root || root.dataset.bmWired) return undefined;
  root.dataset.bmWired = '1';
  const seriesFor = (lib) => root.querySelectorAll(`.bm-lc-series[data-lib="${lib}"]`);
  const listeners = [];
  const listen = (el, type, fn) => { el.addEventListener(type, fn); listeners.push([el, type, fn]); };
  root.querySelectorAll('.bm-lc-lg').forEach((chip) => {
    const lib = chip.getAttribute('data-lib');
    const spotlight = () => {
      if (chip.classList.contains('off')) return;
      seriesFor(lib).forEach((n) => {
        n.classList.add('active');
        n.parentNode.appendChild(n); // SVG paint order: bring the highlighted series to the front
      });
    };
    const unspotlight = () => {
      root.querySelectorAll('.bm-lc-series.active').forEach((n) => n.classList.remove('active'));
    };
    listen(chip, 'mouseenter', spotlight);
    listen(chip, 'mouseleave', unspotlight);
    listen(chip, 'focus', spotlight);
    listen(chip, 'blur', unspotlight);
    listen(chip, 'click', () => {
      const chips = [...root.querySelectorAll('.bm-lc-lg')];
      const setOn = (c, on) => {
        c.classList.toggle('off', !on);
        c.setAttribute('aria-pressed', String(on));
        seriesFor(c.getAttribute('data-lib')).forEach((n) => n.classList.toggle('off', !on));
      };
      // From the everything-on state, a tap isolates the tapped library against Storm.
      // Switching off the last library other than Storm restores the full chart.
      // In any other state, a tap toggles that library.
      if (chips.every((c) => !c.classList.contains('off'))) {
        chips.forEach((c) => {
          const l = c.getAttribute('data-lib');
          setOn(c, l === lib || l === 'storm');
        });
      } else if (!chip.classList.contains('off')
          && chips.filter((c) => c !== chip && !c.classList.contains('off') && c.getAttribute('data-lib') !== 'storm').length === 0) {
        chips.forEach((c) => setOn(c, true));
      } else {
        setOn(chip, chip.classList.contains('off'));
      }
    });
  });
  return () => {
    listeners.forEach(([el, type, fn]) => el.removeEventListener(type, fn));
    delete root.dataset.bmWired;
  };
}

const BM_CSS = `
  .bm-grid{display:grid;grid-template-columns:repeat(2,1fr);gap:22px;margin:26px 0 10px}
  @media(max-width:900px){.bm-grid{grid-template-columns:1fr}}
  .bm-card{border:1px solid var(--border);background:var(--panel);padding:28px 30px 24px}
  .storm-tut .art .bm-card h3{margin:0 0 6px;font-size:15.5px;letter-spacing:.01em}
  .bm-desc{margin:0 0 24px;color:var(--muted);font-size:13px;line-height:1.55}
  .bm-card .bm-desc{min-height:2lh}
  .bm-row{display:grid;grid-template-columns:92px 1fr 70px 52px;align-items:center;gap:11px;margin:11px 0}
  .bm-name{font-family:var(--mono);font-size:12px;color:var(--muted);white-space:nowrap}
  .bm-track{height:9px;background:var(--panel-2);overflow:hidden;border:1px solid var(--border-soft)}
  .bm-bar{display:block;height:100%;background:#3d4a53}
  .bm-row.jdbc .bm-name{color:var(--muted)}
  .bm-row.jdbc .bm-bar{background:repeating-linear-gradient(117deg,#3d4a53 0 2px,#1a232a 2px 5px)}
  .bm-row.storm .bm-bar{background:var(--accent)}
  .bm-row.storm .bm-name{color:var(--accent);font-weight:700}
  .bm-val{font-family:var(--mono);font-size:11.5px;color:var(--body);text-align:right;white-space:nowrap}
  .bm-val[data-range]{position:relative;cursor:help}
  .bm-val[data-range]::after{content:attr(data-range);position:absolute;bottom:calc(100% + 7px);right:0;white-space:nowrap;
    background:var(--panel);border:1px solid var(--border);padding:5px 9px;font-size:10.5px;color:var(--muted);
    opacity:0;transform:translateY(3px);pointer-events:none;transition:opacity .12s ease,transform .12s ease;z-index:6}
  .bm-val[data-range]:hover::after{opacity:1;transform:translateY(0)}
  .bm-delta{font-family:var(--mono);font-size:11px;color:var(--muted);justify-self:end;white-space:nowrap}
  .bm-row.win .bm-delta{color:var(--accent);font-weight:700}
  .bm-note{margin:10px 0 0;color:var(--faint);font-size:12px}
  .storm-tut .art .bm-card .bm-why{margin:20px 0 0;color:var(--muted);font-size:13.5px;line-height:1.6}
  .bm-why a{white-space:nowrap}
  .bm-mark{color:var(--faint);font-size:9px;margin-left:2px}
  .bm-stats{display:grid;grid-template-columns:repeat(3,1fr);gap:0 40px;margin:30px 0 6px;border-top:1px solid var(--border)}
  @media(max-width:900px){.bm-stats{grid-template-columns:1fr}}
  .bm-stat{padding:16px 0 0}
  .bm-stat b{display:block;font-family:var(--display);font-size:38px;font-weight:900;line-height:1;text-transform:uppercase;margin-bottom:6px}
  .bm-stat > span{color:var(--body);font-size:14px;line-height:1.5}
  .bm-meta{color:var(--faint);font-size:12.5px;font-family:var(--mono);margin:8px 0 0}
  .storm-tut .art h2{margin:52px 0 14px}
  .storm-tut .art h3{margin:44px 0 10px}
  .storm-tut .art h3 + p{margin-top:0}
  .bm-stat b{color:var(--accent)}
  .bm-stat b .ol{-webkit-text-stroke-color:var(--accent)}
  .storm-tut .getit{display:flex;gap:12px;margin-top:26px;flex-wrap:wrap;align-items:stretch}
  .bm-lc{border:1px solid var(--border);background:var(--statusbg);margin:22px 0 10px;padding:20px 20px 14px}
  .bm-lc-head{display:flex;justify-content:space-between;align-items:baseline;gap:16px;flex-wrap:wrap;margin-bottom:8px}
  .storm-tut .art .bm-lc h3{margin:0;font-size:14.5px;color:var(--body)}
  .bm-lc-hint{font-family:var(--mono);font-size:11px;color:var(--muted)}
  .bm-lc svg{display:block;width:100%;height:auto}
  .bm-lc-grid{stroke:#1a232a;stroke-width:1}
  .bm-lc-baseline{stroke:#8e9ba4;stroke-width:1.3;stroke-dasharray:2 5;opacity:.8}
  .bm-lc-ylab{fill:#73838e;font-family:var(--mono);font-size:11px}
  .bm-lc-endlab{font-family:var(--mono);font-size:11px}
  .bm-lc-endlab.storm{font-weight:700}
  .bm-lc-mark{fill:#8e9ba4;font-family:var(--mono);font-size:10.5px}
  .bm-lc-ring{fill:none;stroke:#8e9ba4;stroke-width:1;opacity:.8}
  .bm-lc:has(.bm-lc-series[data-lib="exposed"].off) .bm-lc-ring[data-lib="exposed"]{display:none}
  .bm-lc:has(.bm-lc-series[data-lib="exposedDao"].off) .bm-lc-ring[data-lib="exposedDao"]{display:none}
  .bm-lc:has(.bm-lc-series[data-lib="exposed"].off):has(.bm-lc-series[data-lib="exposedDao"].off) .bm-lc-anno text{display:none}
  .bm-lc-xlab{fill:#8e9ba4;font-family:var(--mono);font-size:10.5px}
  .bm-lc-line{fill:none;stroke-width:1.6;stroke-linejoin:round;stroke-linecap:round}
  .bm-lc-series{transition:opacity .18s ease}
  .bm-lc-series .bm-lc-line{transition:stroke-width .15s ease}
  .bm-lc-series.storm .bm-lc-line{stroke-width:3}
  .bm-lc-series.active:not(.storm) .bm-lc-line{stroke:#e9eef0;stroke-width:3.5}
  .bm-lc-series.active:not(.storm) .bm-lc-dot{fill:#e9eef0}
  .bm-lc-series.active.storm .bm-lc-line{stroke-width:4}
  .bm-lc-series.off{display:none}
  .bm-lc-legend{display:flex;flex-wrap:wrap;align-items:center;gap:6px 8px;margin-top:14px;padding-top:12px;border-top:1px solid #1a232a}
  .bm-lc-lg{display:inline-flex;align-items:center;gap:8px;font-family:var(--mono);font-size:11.5px;color:var(--body);
    background:transparent;border:1px solid #27333b;padding:5px 11px 5px 9px;cursor:pointer;
    transition:border-color .15s ease,opacity .15s ease}
  .bm-lc-lg:hover{border-color:#8e9ba4}
  .bm-lc-lg .sw{width:15px;height:3px;flex:none}
  .bm-lc-lg.storm{color:var(--text);font-weight:600}
  .bm-lc-lg.storm .sw{background:var(--accent)}
  .bm-lc-lg.off{opacity:.35}
  .bm-lc-lg.off .sw{background:#27333b !important}
  .bm-lc-note{font-family:var(--mono);font-size:10.5px;color:var(--muted);margin-left:auto}
  .bm-row.win .bm-name{color:var(--accent);font-weight:700}
  .bm-row.win .bm-bar{background:var(--accent)}
  .bm-scroll{overflow-x:auto;margin:6px 0 26px}
  .bm-facts{display:table;width:100%;border-collapse:collapse;font-size:13px;line-height:1.6;margin:0}
  .bm-facts thead,.bm-facts thead tr{background:transparent;border:0}
  .bm-facts tbody tr,.bm-facts tr{background:transparent;border:0}
  .bm-facts tr:nth-child(2n){background:transparent}
  .bm-facts th{background:transparent;border:0;border-bottom:1px solid var(--border);text-align:left;color:var(--muted);font-weight:600;font-size:11px;letter-spacing:.6px;text-transform:uppercase;padding:6px 26px 10px 0;white-space:nowrap}
  .bm-facts td{border:0;border-bottom:1px solid var(--border-soft);vertical-align:top;color:var(--muted);padding:13px 26px 13px 0}
  .bm-facts tr:last-child td{border-bottom:none}
  .bm-facts th:last-child,.bm-facts td:last-child{padding-right:0}
  .bm-facts td:first-child{color:var(--text);white-space:nowrap}
  .bm-matrix-read{color:var(--muted);font-size:13.5px}
  .bm-details{margin:20px 0 8px;border:1px solid var(--border);background:var(--panel-2)}
  .bm-matrix-read + .bm-details{margin-top:44px}
  .bm-details summary{cursor:pointer;padding:14px 18px;font-size:14px;font-weight:600;color:var(--body);list-style:none;display:flex;align-items:center;gap:10px;user-select:none}
  .bm-details summary::-webkit-details-marker{display:none}
  .bm-details summary::before{content:'▸';color:var(--accent);font-size:12px;transition:transform .15s ease}
  .bm-details[open] summary::before{transform:rotate(90deg)}
  .bm-details > .bm-desc{margin:0 18px 6px}
  .bm-details .bm-grid{padding:0 16px 16px;margin:8px 0 0}
  .bm-details .bm-scroll{margin:18px 18px 18px}
  .bm-loc{margin:22px 0 8px}
  .bm-loc .bm-desc{margin-bottom:20px}
  .bm-loc .bm-row{grid-template-columns:250px 1fr 90px;margin:9px 0}
  .bm-loc .bm-note{margin-top:16px}
  .bm-loc .bm-name{white-space:normal}
  /* On a phone the fixed 250px label column plus the 90px value column and the
     gaps exceed the content lane, and the value column is what spills: the page
     picks up a horizontal scrollbar. Make the label column elastic and size the
     value column to its content instead. */
  @media(max-width:760px){
    .bm-loc .bm-row{grid-template-columns:minmax(0,1fr) minmax(48px,.55fr) auto;gap:10px}
    .bm-loc .bm-name{overflow-wrap:anywhere}
  }
  .bm-tag{display:inline-block;font-style:normal;font-size:9.5px;line-height:1;padding:3px 7px;margin-left:6px;border:1px solid var(--border);color:var(--muted);white-space:nowrap;vertical-align:1px}
  .bm-limits{border:1px solid var(--border);border-left:3px solid var(--accent);background:var(--panel-2);padding:16px 20px;margin:8px 0 24px}
  .storm-tut .art .bm-limits h3{margin:0 0 6px;font-size:15px}
  .bm-limits p{margin:0;color:var(--muted);font-size:13.5px;line-height:1.6}
`;

function buildBody() {
  const charts = WORKLOADS.map(chartHtml).join('\n');
  return `
${navHtml('benchmarks')}

<div class="pagehero">
  <h1>Concise <span class="ol">by design.</span><br><span class="grad">Fast <span class="ol">by default.</span></span></h1>
  <p class="dek">Across thirteen workloads Storm adds less than half the overhead of the next closest framework: 9% over hand-written JDBC on average, against 19%. Storm is in the leading group on twelve of the thirteen workloads, and it needs the fewest lines of query code for the same work.</p>
  <p class="dek">Eight implementations run against the same database with identical schema, data, and transaction boundaries. Every result includes a real TCP round trip, and the source behind every number is open for inspection.</p>
  <p class="bm-meta">PostgreSQL 17 over TCP · JMH · Storm 1.18.0 · measured 2026-12-30</p>

  <div class="bm-stats">
    <div class="bm-stat"><b>2x</b><span>less overhead than the next closest framework. Storm averages 9% over hand-written JDBC across the thirteen workloads, the next closest 19%.</span></div>
    <div class="bm-stat"><b>12 <span class="ol">of 13</span></b><span>workloads on which Storm is in the leading group, within 3% of the fastest framework. No other framework is there on more than four.</span></div>
    <div class="bm-stat"><b>112 <span class="ol">lines</span></b><span>of query code for all thirteen workloads, the fewest of the eight implementations. The next needs 131.</span></div>
  </div>
  ${stormFieldHtml('benchmarks')}
</div>

<div class="art art-wide">
  <h2>Performance results</h2>
  <p>The workloads cover common data-access paths: point reads, joined entity hydration, selected columns, keyset pagination, dynamic queries, batch and dependency-ordered writes, change-aware updates, one-to-many object graphs and many-to-many lists.</p>
  <p>Eight implementations, one database, one discipline: same schema, same data, same transaction boundaries, every score a real network round trip away from PostgreSQL. The chart plots every workload as a multiple of the hand-written JDBC baseline, so each line traces a framework's overhead across the thirteen workloads. The chart opens with the primary key lookup and then orders the workloads by how far the field spreads from JDBC, keeping the three join sizes together, so overhead grows to the right and a flat line means the framework does not follow. Lower is faster; the dashed line is JDBC itself.</p>
  ${lineChartHtml()}
  <p class="bm-matrix-read">Storm is in the leading group, within 3% of the fastest framework, on twelve of the thirteen workloads. The exception is the hundred-row join, where Storm is 4% behind Jimmer, the fastest there, and 3% behind jOOQ. No other framework is in the leading group on more than four workloads. Storm is in front alone on four: the primary-key lookup, the thousand-row join, the object graph and the many-to-many lists. Inside a leading group the frameworks are at most 3% apart, which is too close to rank them.</p>

  <p class="bm-matrix-read">Storm has no workload where it falls far behind. Its most expensive one, the thousand-row join, costs 18% over hand-written JDBC. For jOOQ that is the object graph, at 44%. Every other framework has at least one workload that takes twice as long as hand-written JDBC or longer.</p>

  <p class="bm-matrix-read">Hydration is where the field spreads furthest. On the thousand-row join Storm is 18% behind hand-written JDBC, Jimmer 22% and jOOQ 25%, and the other frameworks are between 54% and 179% behind. Lists separate the frameworks as well. Storm reads the object graph 14% behind hand-written JDBC and the many-to-many lists 9% behind. The next framework is 29% behind on the first and 16% on the second, and the last one takes more than twice as long as hand-written JDBC on both.</p>

  <p class="bm-matrix-read">On the writes the largest differences are in volume: Hibernate needs 1.7x as long as Storm for the batch insert and 1.4x as long for the graph insert.</p>

  <details class="bm-details">
    <summary>Per-workload charts: each framework's distance to the fastest, fork range on hover</summary>
    <p class="bm-desc">Compare within a chart; each chart is a same-session comparison. The percentage is each framework's distance to the fastest; gold marks the leading group, every framework within 3%. Where more than one framework is in it they read level rather than ranked, because the gap between them is too small to rank them. Hover a row for its fork range.</p>
    <div class="bm-grid">
${charts}
    </div>
  </details>

  <details class="bm-details" id="optimizations">
    <summary>Optimizations applied: each library's fastest documented setup</summary>
    <p class="bm-desc">Each library gets the most performant solution its ecosystem documents; every entry is documented, recommended by production guidance for that library, and free of semantic penalty for its workload (the full rules are under Methodology). Storm runs unconfigured with its PostgreSQL dialect module on the classpath. Its row in the table is part of the model in the code, not a setting, and its fast paths (updates of the changed columns, multi-row RETURNING batches, the literal page size) are defaults.</p>
    <div class="bm-scroll"><table class="bm-facts">
    <thead><tr><th>Scope</th><th>Optimization</th><th>Effect</th></tr></thead>
    <tbody>
      <tr><td>Everyone</td><td>Sequence-fed primary keys on the insert-target tables</td><td>No library loses JDBC batching to an identity column; Hibernate's pooled generator (<code>allocationSize&nbsp;=&nbsp;50</code>) allocates ids client-side.</td></tr>
      <tr><td>Storm</td><td><code>@Projected(joined&nbsp;=&nbsp;true)</code> on the specialties of a vet</td><td>The many-to-many lists come with the statement of the vets; without it they are read by a second one.</td></tr>
      <tr><td>Hibernate</td><td><code>@DynamicUpdate</code> on the owner entity</td><td>Writes only the changed column.</td></tr>
      <tr><td>Hibernate</td><td>HQL <code>limit 20</code>, a literal</td><td>PostgreSQL caches the generic plan for the keyset join instead of replanning it on every call.</td></tr>
      <tr><td>jOOQ</td><td><code>limit(inline(20))</code></td><td>The same plan-cache effect on the keyset query.</td></tr>
      <tr><td>jOOQ</td><td>Flat columns and <code>Records.mapping</code> in the joins and the keyset query</td><td>PostgreSQL returns a nested <code>row(…)</code> as one text value, which jOOQ parses for every row; flat columns are read from the result set directly.</td></tr>
      <tr><td>jOOQ</td><td>One left join, grouped by the vet, for the many-to-many lists</td><td><code>MULTISET</code> would join the specialties again for every vet. For the object graph it is the fastest form, and stays.</td></tr>
      <tr><td>Exposed</td><td>Two queries for the object graph</td><td>The owners with their city, then the pets of all of them; one join repeats the owner and the city for every pet.</td></tr>
      <tr><td>Exposed, and Exposed&nbsp;DAO in the graph insert</td><td><code>batchInsert(…, useMultiRowValues&nbsp;=&nbsp;true)</code></td><td>One multi-row <code>INSERT … RETURNING</code> per batch; the default sends one statement per row in a JDBC batch.</td></tr>
      <tr><td>Ktorm</td><td>Two entity sequences for the object graph</td><td>The owners with their city, then the pets without their references; one join creates an owner and a city entity for every pet.</td></tr>
      <tr><td>Ktorm</td><td>Named columns in the <code>select</code> of the many-to-many lists</td><td>Ktorm finds a named column by its label, and a column of a <code>select&nbsp;*</code> by the names of its table and column, for every value.</td></tr>
      <tr><td>Ktorm</td><td><code>bulkInsertReturning</code> from <code>ktorm-support-postgresql</code></td><td>One multi-row <code>INSERT … RETURNING</code> per batch; core Ktorm would retrieve keys row by row.</td></tr>
      <tr><td>Jimmer</td><td><code>ReferenceFetchType.JOIN_ALWAYS</code> on the owner and city of a fetcher</td><td>The references come with the main query; the default loads each with a separate batched query.</td></tr>
      <tr><td>Jimmer</td><td><code>setDefaultListBatchSize(128)</code></td><td>The lists of up to 128 parents come with one statement; the default of 16 takes four for the 50 owners or vets of a city.</td></tr>
      <tr><td>Jimmer</td><td><code>setConstraintViolationTranslatable(false)</code></td><td>Removes the SAVEPOINT / RELEASE pair around each save command; constraint violations surface as raw exceptions, which these workloads never read.</td></tr>
    </tbody>
  </table></div>
  </details>

  <details class="bm-details" id="semantics">
    <summary>Semantic differences inside the scores</summary>
    <p class="bm-desc">Result shapes are equivalent across libraries, but not every implementation does identical work. These are the differences worth knowing when reading a row.</p>
    <div class="bm-scroll"><table class="bm-facts">
    <thead><tr><th>Where</th><th>Difference</th><th>In the numbers</th></tr></thead>
    <tbody>
      <tr><td>Create then amend</td><td>Storm and Hibernate write the full row, the others only the amended column. Storm compares a row with what the transaction read, and this one was inserted; Hibernate's <code>@DynamicUpdate</code> is on the owner entity.</td><td>Same statement count, wider UPDATE.</td></tr>
      <tr><td>Keyset, Ktorm and Jimmer</td><td><code>take(n)</code> and <code>limit(n)</code> have no literal form, so the page size stays a bind parameter.</td><td>PostgreSQL replans the three-table join on every call, a planning pass the literal-limit implementations skip.</td></tr>
      <tr><td>Joins and keyset, Exposed&nbsp;DAO</td><td>Its eager loading fetches associations in follow-up batched queries.</td><td>Extra round trips by design; the comparison page shows every statement.</td></tr>
      <tr><td>Batch insert, Hibernate</td><td>Ids are allocated client-side from the pooled sequence; no keys are requested from the driver.</td><td>About two <code>nextval</code> calls per hundred rows; the rows go out as one JDBC batch of single-row statements.</td></tr>
    </tbody>
  </table></div>
  </details>

  <h2>Code comparison</h2>
  <p>The counts below are those of the code that ran. The <a class="tlink" href="/comparison#side-by-side">comparison page</a> shows that code side by side, copied from the benchmark repository: the entities, every query, and the SQL each library sends.</p>
  ${modelLocHtml()}
  ${locHtml()}
  <p class="bm-note">LOC is indicative, not conclusive: thirteen workloads over an eight-table schema is a small corpus, and a different application profile shifts the counts. It is presented as an illustration of these benchmark implementations, not as a universal measure of framework complexity.</p>

  <h2>Methodology and reproduction</h2>

  <div class="bm-limits">
    <h3>Scope and limitations</h3>
    <p>These benchmarks measure single-threaded operation latency on PostgreSQL. They do not measure application throughput, connection-pool contention, startup time, memory use, native-image performance or behaviour on other databases.</p>
  </div>

  <p>Every rule below is enforced by the harness code, not just described here.</p>
  <ul>
    <li><b>Real round trips.</b> One tuned PostgreSQL 17 container, reached over TCP. On the published runner the bare <code>SELECT 1</code> baseline measured about 120 µs, and every score includes it. That compresses relative differences; the mapping-heavy workloads are where library differences show.</li>
    <li><b>JMH, properly.</b> Five forks, five 3-second measurement iterations after warmup, single thread: latency, not throughput. Each figure is the median of the five forks, with the fork range, fastest to slowest, in brackets alongside. The median is robust to a fork drawing an unlucky GC, scheduling or JIT profile, and does not reward implementations whose forks vary more; the raw per-fork data is committed with each run, so any other estimator can be recomputed from the same artifacts. Sanity checks run every workload once per trial, before anything is timed: they verify the row counts, and that every library has loaded the type of a pet and the city of an owner.</li>
    <li><b>Same work for everyone.</b> Identical schema and data, identical transaction boundaries on writes, and update values derived from the value just read, so change-detecting libraries can never silently skip a write. On the update workload every implementation reads a lazy association shape and issues a single UPDATE.</li>
    <li><b>The fastest documented setup for everyone.</b> Each library runs the most performant solution its ecosystem documents: its own modules and configuration are allowed, the benchmark code stays within its API, and the JDBC driver and database run stock for everyone, so the suite measures the ORM rather than driver tuning. Every optimization must be documented, recommended by production guidance, and free of semantic penalty for its workload; best practice takes precedence over raw speed. Each application is tracked in <a href="#optimizations">the optimizations table</a>.</li>
    <li><b>One entity per table.</b> Every library maps a table with one entity, which all workloads use. A type that queries on the table return, such as an owner with its pets, counts as model code for every library that declares one. The row type of a single query counts as query code.</li>
    <li><b>Rows are the unit of comparison.</b> Libraries within one chart ran in the same session under the same conditions. Comparing across charts, or treating values as absolute costs, carries environment drift that comparing within a chart does not.</li>
  </ul>

  <p>Versions: Storm 1.18.0, Hibernate 7.4.18, jOOQ 3.21.10, Exposed 1.6.2, Ktorm 4.2.1, Jimmer 0.12.6, PostgreSQL 17, JDK 21.</p>

  <h3>Reproducing these numbers</h3>
  <p>The published figures come from the repository's <code>benchmark</code> GitHub Actions workflow on a GitHub-hosted dedicated runner (dedicated, 4 vCPU, 16 GB, Ubuntu 26.04), which builds Storm from source at the commit stated with each run, executes the full suite against PostgreSQL 17 in Docker, and uploads the results as an artifact. The raw per-fork JMH data, the merged tables and a metadata file recording the exact versions, runner and JMH configuration are committed under <code>results/</code> in the repository, so every published number can be recomputed from its artifacts. The figures on this page are those of <a class="tlink" href="https://github.com/storm-orm/storm-benchmarks/actions/runs/52728586234" target="_blank" rel="noopener">the run of 2026-12-30</a>.</p>
  <p>To reproduce: fork the repository and dispatch the <code>benchmark</code> workflow, choosing the Storm ref to build, the runner label and the mode; a comparable dedicated runner class gives comparable stability. Or run the suite locally with JDK 21 and Docker: <code>scripts/run.sh</code> starts one tuned container and runs every module. Absolute numbers depend on the hardware; the comparison within a table is the point.</p>
  <div class="getit">
    ${clonebar('git clone https://github.com/storm-orm/storm-benchmarks.git')}
    <a class="btn" href="https://github.com/storm-orm/storm-benchmarks" target="_blank" rel="noopener">View on GitHub →</a>
  </div>

</div>

${FOOT_HTML}
`;
}

export default function Benchmarks() {
  useStormField();
  useEffect(() => {
    const cleanupToggles = wireSqlToggles();
    const cleanupChart = wireBenchChart();
    return () => {
      if (typeof cleanupToggles === 'function') cleanupToggles();
      if (typeof cleanupChart === 'function') cleanupChart();
    };
  }, []);
  const url = 'https://orm.st/benchmarks';
  return (
    <>
      <Head>
        <html lang="en" />
        <title>{TITLE}</title>
        <meta name="description" content={DESC} />
        <link rel="canonical" href={url} />
        <meta property="og:type" content="website" />
        <meta property="og:title" content={TITLE} />
        <meta property="og:description" content={DESC} />
        <meta property="og:url" content={url} />
        <meta name="twitter:card" content="summary_large_image" />
        <meta name="twitter:title" content={TITLE} />
        <meta name="twitter:description" content={DESC} />
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link href="https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap" rel="stylesheet" />
        <script type="application/ld+json">{JSON.stringify({
          '@context': 'https://schema.org',
          '@type': 'WebPage',
          name: TITLE,
          description: DESC,
          url,
        })}</script>
      </Head>
      <style dangerouslySetInnerHTML={{__html: TUT_CSS + BM_CSS}} />
      <div className="storm-tut" dangerouslySetInnerHTML={{__html: buildBody()}} />
    </>
  );
}
