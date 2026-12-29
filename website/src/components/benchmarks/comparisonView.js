import {highlightJava, highlightKotlin} from '../tutorial/tutorialTheme';
import {MODELS, QUERIES, countLines} from './comparison';

// The same code in Storm and in another library, side by side. The landing page shows one query; /comparison shows
// the eight tables and all eleven queries. The code itself is in comparison.js, which scripts/comparison.mjs writes.

export const LIBRARIES = {
  hibernate: {label: 'Hibernate'},
  jooq: {label: 'jOOQ',
    model: 'jOOQ has no model to write: it generates classes from the schema, and rows are mapped by hand where they are queried.'},
  exposed: {label: 'Exposed'},
  exposedDao: {label: 'Exposed DAO'},
  ktorm: {label: 'Ktorm'},
  jimmer: {label: 'Jimmer'},
  jdbc: {label: 'JDBC',
    model: 'JDBC has no model: every row is mapped by hand where it is queried.'},
};
export const VS_ORDER = ['hibernate', 'jooq', 'exposed', 'exposedDao', 'ktorm', 'jimmer', 'jdbc'];
export const VS_DEFAULT = 'hibernate';

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

/** The styles of the comparison, for a page whose root has the class in `scope`. */
export const comparisonCss = (scope) => `
  ${scope} .tl{color:var(--text);font-weight:500;text-decoration:underline;text-decoration-color:var(--accent);text-decoration-thickness:1px;text-underline-offset:4px;transition:color .12s}
  ${scope} .tl:hover{color:var(--accent)}
  ${scope} .label{font-size:11.5px;font-weight:600;letter-spacing:.09em;text-transform:uppercase;color:var(--muted)}
  ${scope} .vs-label{margin-right:6px}
  /* A row of plain text tabs; the pressed one is underlined in the accent, the
     same mark the navigation uses for the current page. */
  ${scope} .vs-chips{display:flex;align-items:baseline;flex-wrap:wrap;gap:6px 22px;margin-bottom:10px}
  ${scope} .vs-chips button{font:inherit;font-size:14.5px;font-weight:500;color:var(--muted);background:none;border:0;border-radius:0;
    padding:6px 0;cursor:pointer;box-shadow:inset 0 -2px 0 transparent;transition:color .12s}
  ${scope} .vs-chips button:hover{color:var(--text)}
  ${scope} .vs-chips button[aria-pressed="true"]{color:var(--text);box-shadow:inset 0 -2px 0 var(--accent)}
  /* The same code in Storm and in another library, as it stands in the
     repositories. Both files are set in one size and nothing
     frames them, so the difference in length is the thing to see. The left
     file sets the height; the right one is cut off there until it is opened.
     Lines that count are numbered. */
  ${scope} .models{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:0 56px;margin-top:88px}
  ${scope} .models-head{grid-column:1 / -1;margin-bottom:30px}
  ${scope} .models-head h2{font-family:var(--display);font-size:clamp(32px,3.9vw,44px);line-height:.94;letter-spacing:.005em;font-weight:900;text-transform:uppercase;margin:0}
  ${scope} .models-head p{margin:14px 0 0;max-width:66ch;color:var(--body);font-size:15.5px;line-height:1.62;text-wrap:pretty}
  ${scope} .mhead{display:flex;flex-wrap:wrap;align-items:baseline;gap:2px 12px;padding-bottom:11px;border-bottom:1px solid var(--border);font-size:15px}
  ${scope} .mhead b{font-weight:600;color:var(--text)}
  ${scope} .mform{display:inline-flex;gap:14px}
  ${scope} .mform button{font:inherit;font-size:13.5px;color:var(--muted);background:none;border:0;border-radius:0;padding:2px 0;margin:-2px 0;cursor:pointer}
  ${scope} .mform button:hover{color:var(--text)}
  ${scope} .mform button[aria-pressed="true"]{color:var(--text);box-shadow:inset 0 -2px 0 var(--accent)}
  ${scope} .mhead .tl{font-family:var(--mono);font-size:12.5px;font-weight:400}
  ${scope} .mhead .mcount{margin-left:auto;white-space:nowrap;font-weight:600;color:var(--text);font-variant-numeric:tabular-nums}
  ${scope} .models .us .mcount{color:var(--accent)}
  ${scope} .listing{margin:0;padding:14px 0 0;font-family:var(--mono);font-size:12px;line-height:18.5px;white-space:pre-wrap;overflow-wrap:anywhere;color:var(--plain);background:none}
  ${scope} .listing .ln{display:block;position:relative;min-height:18.5px;padding-left:calc(38px + var(--in,0) * 1ch + 4ch);text-indent:calc(var(--in,0) * -1ch - 4ch)}
  ${scope} .listing .ln::before{content:attr(data-n);position:absolute;left:0;width:26px;text-indent:0;text-align:right;color:var(--faint)}
  ${scope} .mside{display:flex;flex-direction:column;min-width:0}
  ${scope} .mbody{position:relative;flex:1;min-height:0}
  ${scope} .mpane[hidden],${scope} .mmore[hidden]{display:none}
  ${scope} .them .mpane{position:absolute;inset:0;overflow:hidden}
  ${scope} .them.open .mpane{position:static;overflow:visible}
  ${scope} .them:not(.open) .mpane.long::after{content:"";position:absolute;left:0;right:0;bottom:0;height:92px;background:linear-gradient(to bottom,transparent,var(--bg))}
  ${scope} .mmore{align-self:flex-start;margin:14px 0 0 38px;padding:0;font:inherit;font-size:14.5px;background:none;border:0;cursor:pointer}
  ${scope} .mnone{margin:14px 0 0;max-width:46ch;color:var(--body);font-size:15px;line-height:1.62}
  ${scope} .mhead .lv{display:contents}
  ${scope} .qlib{appearance:none;field-sizing:content;margin:0;padding:0 18px 0 0;font:inherit;font-weight:600;color:var(--text);border:0;border-radius:0;cursor:pointer;
    background:url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='10' height='6' fill='none' stroke='%23ffd60a' stroke-width='1.6'%3E%3Cpath d='m1 1 4 4 4-4'/%3E%3C/svg%3E") no-repeat right 58%}
  ${scope} .qlib option{color:#111;background:#fff}
  ${scope} .mfoot:empty{display:none}
  ${scope} .queries .mside{justify-content:flex-start}
  ${scope} .queries .mbody{flex:none}
  /* The eleven queries stand on one line where the page has its full width. */
  ${scope} .vs-chips.qtabs{column-gap:19px;margin:26px 0 0}
  ${scope} .qtabs button{white-space:nowrap}
  ${scope} .models-head .qwhat{margin-top:12px}
  ${scope} .mhelp{margin:18px 0 0 38px;color:var(--muted);font-size:13px}
  ${scope} .mhelp + .listing{padding-top:6px}
  ${scope} .qsqlrow{grid-column:1 / -1;margin:26px 0 0}
  ${scope} .qsqlrow button{padding:0;font:inherit;font-size:14.5px;font-weight:500;background:none;border:0;cursor:pointer}
  ${scope} .queries .qsql{margin-top:22px}
  ${scope} .queries [hidden]{display:none}
  ${scope} .qsql .sqlk{color:var(--kw,var(--accent))}${scope} .qsql .sqlq{color:var(--str)}${scope} .qsql .sqlc{color:var(--com)}
  ${scope} .mfoot{grid-column:1 / -1;margin:30px 0 0;max-width:78ch;color:var(--body);font-size:14.5px;line-height:1.62;text-wrap:pretty}
  @media(max-width:480px){${scope} .mhead{column-gap:8px}${scope} .mform{gap:9px}}
  @media(max-width:820px){
    ${scope} .models{grid-template-columns:1fr;margin-top:64px}
    ${scope} .models .them{margin-top:36px}
    ${scope} .them .mbody.has{min-height:360px}
    ${scope} .listing{font-size:11px;line-height:17px}
    ${scope} .listing .ln{min-height:17px}
  }
`;

// Source text as numbered lines. A line that wraps hangs under its own start, and may break after a bracket.
function listingHtml({language, source}) {
  const highlight = language === 'java' ? highlightJava : highlightKotlin;
  let number = 0;
  return `<pre class="listing">${source.split('\n').map((line) => {
    const counts = countLines(line) === 1;
    const indent = line.length - line.trimStart().length;
    return `<span class="ln" style="--in:${indent}"${counts ? ` data-n="${++number}"` : ''}>${highlight(line).replace(/\((?!\))/g, '(<wbr>')}</span>`;
  }).join('')}</pre>`;
}
// The statements a library sends, laid out like the code. They are not numbered: they are not written by anyone.
const SQL_TOKENS = new RegExp(`--.*|'[^']*'|"[^"]*"|\\b(?:select|from|where|and|or|as|on|in|any|asc|row|cast|inner|left|join|order|by|limit|fetch|` +
  'first|next|rows|only|insert|into|values|returning|update|set|begin|commit|show|transaction|isolation|level)\\b', 'gi');
const highlightSql = (line) => {
  let html = '', end = 0;
  for (const {0: token, index} of line.matchAll(SQL_TOKENS)) {
    const style = token.startsWith('--') ? 'sqlc' : token.startsWith("'") ? 'sqlq' : token.startsWith('"') ? '' : 'sqlk';
    html += esc(line.slice(end, index)) + (style ? `<span class="${style}">${esc(token)}</span>` : esc(token));
    end = index + token.length;
  }
  return html + esc(line.slice(end));
};
const sqlHtml = (sql) => `<pre class="listing">${sql.split('\n').map((line) =>
  `<span class="ln" style="--in:${line.length - line.trimStart().length}">${highlightSql(line).replace(/,(?=\S)/g, ',<wbr>')}</span>`).join('')}</pre>`;
const sqlSide = (label, sql) => `<div class="mhead"><b>SQL of ${esc(label)}</b></div><div class="mbody">${sqlHtml(sql)}</div>`;
const fileLink = ({file, href}) => `<a class="tl" href="${href}" target="_blank" rel="noopener">${file}</a>`;
// Storm is shown in the language of the page: its Kotlin and its Java form are both in the markup.
const inBoth = (html) => `<div class="lv only-kotlin">${html('storm')}</div><div class="lv only-java">${html('stormJava')}</div>`;
// The library next to Storm, in the language of the page where it has a form in both. The suite runs these four
// from Java; Exposed and Ktorm are Kotlin libraries, and are shown in Kotlin next to the Java of Storm too.
const KOTLIN_FORM = {hibernate: 'hibernateKotlin', jooq: 'jooqKotlin', jimmer: 'jimmerKotlin', jdbc: 'jdbcKotlin'};
const inBothOf = (key, html, tag = 'div') => KOTLIN_FORM[key]
  ? `<${tag} class="lv only-kotlin">${html(KOTLIN_FORM[key])}</${tag}><${tag} class="lv only-java">${html(key)}</${tag}>` : html(key);
const libraryOptions = (selected) => VS_ORDER.map((key) =>
  `<option value="${key}"${key === selected ? ' selected' : ''}>${esc(LIBRARIES[key].label)}</option>`).join('');

// The Java model of Hibernate is shown plain or with Lombok; the visitor picks.
const LOMBOK = 'hibernateLombok';
const lombokSwitch = (key) => key !== 'hibernate' && key !== LOMBOK ? '' :
  `<span class="mform" role="group" aria-label="Form of the Hibernate model">${[['hibernate', 'Plain'], [LOMBOK, 'Lombok']].map(([form, label]) =>
    `<button type="button" data-form="${form}" aria-pressed="${form === key}">${label}</button>`).join('')}</span>`;
// The key of the Java model of a library, given the form of Hibernate that is picked.
const javaModel = (key, form) => (key === 'hibernate' ? form : key);
const modelSource = (key) => `${fileLink(MODELS[key])}<span class="mcount">${countLines(MODELS[key].source)} lines</span>`;
const stormModelHead = (key) => `<b>Storm</b>${modelSource(key)}`;
const ofModel = (key, form, html, tag) => !MODELS[key] ? '' : inBothOf(key, (name) => html(name === key ? javaModel(key, form) : name), tag);
const modelHead = (key, form) => ofModel(key, form, (name) => lombokSwitch(name) + modelSource(name));
const modelBody = (key, form) => MODELS[key] ? ofModel(key, form, (name) => listingHtml(MODELS[name])) : `<p class="mnone">${esc(LIBRARIES[key].model)}</p>`;
const modelMore = (key, form) => ofModel(key, form, (name) => `Show all ${countLines(MODELS[name].source)} lines`, 'span');
const modelFoot = (key, form) => javaModel(key, form) === LOMBOK
  ? '<span class="only-java">The suite runs the plain form. The Lombok form is compiled next to it.</span>' : '';
export function modelsHtml(selected) {
  return `<div class="models" id="models">
    <div class="models-head">
      <h2>The same eight tables</h2>
      <p>The entity models of the benchmark suite, copied from its repository. Imports, comments and blank lines are not numbered.<span class="only-java"> ${JAVA_NOTE}</span><span class="only-kotlin"> ${KOTLIN_NOTE}</span></p>
    </div>
    <div class="mside us"><div class="mhead">${inBoth(stormModelHead)}</div><div class="mbody">${inBoth((key) => listingHtml(MODELS[key]))}</div></div>
    <div class="mside them"><div class="mhead"><select class="qlib" id="mlib" aria-label="Library next to Storm">${libraryOptions(selected)}</select><div class="lv" id="mhead">${modelHead(selected, selected)}</div></div>
      <div class="mbody has"><div class="mpane long" id="mpane">${modelBody(selected, selected)}</div></div>
      <button type="button" class="mmore tl" id="mmore" aria-expanded="false">${modelMore(selected, selected)}</button></div>
    <p class="mfoot" id="mfoot">${modelFoot(selected, selected)}</p>
  </div>`;
}
const KOTLIN_NOTE = 'The suite runs Hibernate, jOOQ, Jimmer and JDBC from Java. The Kotlin shown here is in the same repository, where a test runs it.';
const JAVA_NOTE = 'The suite runs Storm from Kotlin. The Java shown here is the same code in the test sources of Storm, where it runs against a database.';

// The queries of the suite, in the order of the tabs. The three joins of the suite are one method.
const QUERY_ORDER = [
  ['singleRowById', 'One row', 'One visit by its id.'],
  ['joinWithMapping', 'Join', 'The pets in a range of ids, each with its owner and the city of that owner.'],
  ['selectedColumns', 'Selected columns', 'Three columns from three tables, for the pets of one city.'],
  ['dynamic', 'Filters', 'The pets of one city, filtered by birth date and by type only when those are given.'],
  ['keyset', 'Next page', 'The twenty pets after a given one, with owner and city.'],
  ['objectGraph', 'One-to-many', 'The owners of one city, ordered by id, each with a list of pets. In Storm the result is a projection of the owner, listed with the entities above.'],
  ['manyToMany', 'Many-to-many', 'The vets of one city, ordered by id, each with a list of specialties. A table of its own connects the two. In Storm the result is a projection of the vet, listed with the entities above.'],
  ['updateById', 'Update', 'Read an owner without its city and write a new telephone number, and only that column.'],
  ['batchInsert', 'Batch insert', 'A hundred visits, returning the generated ids.'],
  ['multiStatement', 'Insert and update', 'Insert a visit, then update it, in one transaction.'],
  ['graphInsert', 'Graph insert', 'Twenty new owners, each with a new pet and a visit for that pet.'],
];
const QUERY_DEFAULT = 'joinWithMapping';
// The code calls classes of the suite for its test data. They look like part of a library, so the page says what
// they are at each query that uses them.
const suiteNote = (name) => {
  const code = Object.values(QUERIES).flatMap(({sources}) => sources[name]).join('\n');
  const used = ['Params', 'Dataset'].filter((type) => new RegExp(`\\b${type}\\.`).test(code)).map((type) => `<code>${type}</code>`);
  return used.length === 0 ? '' : used.length === 1
    ? ` ${used[0]} is a class of the benchmark suite and not of a library: it provides the test data.`
    : ` ${used.join(' and ')} are classes of the benchmark suite and not of a library: they provide the test data.`;
};
const queryWhat = (name) => esc(QUERY_ORDER.find(([key]) => key === name)[2]) + suiteNote(name);
const queryCount = (key, name) => {
  const [own, helpers] = QUERIES[key].sources[name].map(countLines);
  return `<span class="mcount">${own} lines${helpers ? ` + ${helpers} in helpers` : ''}</span>`;
};
const queryHead = (key, name) => `${fileLink(QUERIES[key])}${queryCount(key, name)}`;
const queryBody = (key, name) => {
  const {language, sources} = QUERIES[key];
  const [own, helpers] = sources[name];
  return listingHtml({language, source: own}) +
    (helpers ? `<p class="mhelp">Helper methods it uses</p>${listingHtml({language, source: helpers})}` : '');
};
const queryFoot = (key) => `All eleven together take <span class="only-kotlin">${QUERIES.storm.total}</span><span class="only-java">${QUERIES.stormJava.total}</span> lines in Storm and ${inBothOf(key, (name) => QUERIES[name].total, 'span')} in ${esc(LIBRARIES[key].label)}. Code that queries share is counted once.`;
const queryPanes = (selected) => `<div class="mside us"><div class="mhead"><b>Storm</b><div class="lv" id="qfile-us">${inBoth((key) => queryHead(key, QUERY_DEFAULT))}</div></div><div class="mbody" id="qbody-us">${inBoth((key) => queryBody(key, QUERY_DEFAULT))}</div></div>
    <div class="mside them"><div class="mhead" id="qhead"><select class="qlib" id="qlib" aria-label="Library next to Storm">${libraryOptions(selected)}</select><div class="lv" id="qfile">${inBothOf(selected, (name) => queryHead(name, QUERY_DEFAULT))}</div></div><div class="mbody" id="qbody">${inBothOf(selected, (name) => queryBody(name, QUERY_DEFAULT))}</div></div>`;
export function queriesHtml(selected) {
  const tabs = QUERY_ORDER.map(([key, label]) =>
    `<button type="button" data-query="${key}" aria-pressed="${key === QUERY_DEFAULT}">${label}</button>`).join('');
  return `<div class="models queries" id="queries">
    <div class="models-head">
      <h2>The same eleven queries</h2>
      <p>Every query of the suite, copied the same way. The code that only runs the benchmark is left out. The suite measures the join at three sizes, which makes thirteen workloads.</p>
      <div class="vs-chips qtabs" role="group" aria-label="Query">${tabs}</div>
      <p class="qwhat" id="qwhat" aria-live="polite">${queryWhat(QUERY_DEFAULT)}</p>
    </div>
    ${queryPanes(selected)}
    <p class="qsqlrow"><button type="button" class="tl" id="qsql" aria-expanded="false" aria-controls="qsql-us qsql-them">Show SQL</button></p>
    <div class="mside us qsql" id="qsql-us" hidden></div>
    <div class="mside them qsql" id="qsql-them" hidden></div>
    <p class="mfoot" id="qsql-note" hidden>One call of the query in the suite, from the statement log of PostgreSQL. Long lists of rows and parameters are cut short. Inserts that are repeated travel in JDBC batches.</p>
    <p class="mfoot" id="qfoot">${queryFoot(selected)}</p>
  </div>`;
}

/** One query of the eleven, for a page that shows the code of a library without going through all of it. */
export const queryHtml = (selected) => `<div class="models queries" id="queries">
    <div class="models-head">
      <h2>The same query</h2>
      <p>${queryWhat(QUERY_DEFAULT)} Both sides are copied from source files that run against a database.</p>
    </div>
    ${queryPanes(selected)}
    <p class="mfoot"><a class="tl" id="qall" href="/comparison?with=${selected}#side-by-side">All eight tables and eleven queries</a></p>
  </div>`;

/** The tabs that pick the library next to Storm. */
export const libraryTabs = (selected) => VS_ORDER.map((key) =>
  `<button type="button" data-vs="${key}" aria-pressed="${key === selected}">${esc(LIBRARIES[key].label)}</button>`).join('');

/**
 * Makes the comparison on the page follow the visitor. The library is picked in the tabs or in the list at the head
 * of a block, and every block on the page shows it.
 *
 * @param onLibrary called with the key of the library when it changes.
 * @param statements the SQL per library and query, for a page that can show it.
 * @return a function that takes the listeners away.
 */
export function wireComparison(onLibrary = () => {}, statements = {}) {
  const byId = (id) => document.getElementById(id);
  const listeners = new AbortController();
  const on = (element, type, handler) => element?.addEventListener(type, handler, {signal: listeners.signal});
  const libraryButtons = [...document.querySelectorAll('.vs-chips [data-vs]')];
  const librarySelects = [byId('mlib'), byId('qlib')].filter(Boolean);
  const queryButtons = [...document.querySelectorAll('.qtabs [data-query]')];
  let library = VS_DEFAULT, queryName = QUERY_DEFAULT, hibernateForm = 'hibernate';

  // The SQL of both sides opens and closes together, and stays open when another query is picked.
  const sqlButton = byId('qsql');
  function showSql(open) {
    if (!sqlButton) return;
    sqlButton.setAttribute('aria-expanded', open ? 'true' : 'false');
    sqlButton.textContent = open ? 'Hide SQL' : 'Show SQL';
    ['qsql-us', 'qsql-them', 'qsql-note'].forEach((id) => { byId(id).hidden = !open; });
    if (!open) return;
    byId('qsql-us').innerHTML = sqlSide('Storm', statements.storm[queryName]);
    byId('qsql-them').innerHTML = sqlSide(LIBRARIES[library].label, statements[library][queryName]);
  }
  const sqlIsOpen = () => sqlButton?.getAttribute('aria-expanded') === 'true';
  on(sqlButton, 'click', () => showSql(!sqlIsOpen()));

  function showQuery() {
    byId('qfile').innerHTML = inBothOf(library, (name) => queryHead(name, queryName));
    byId('qbody').innerHTML = inBothOf(library, (name) => queryBody(name, queryName));
    if (byId('qfoot')) byId('qfoot').innerHTML = queryFoot(library);
    showSql(sqlIsOpen());
    if (byId('qall')) {
      // The library that is picked goes along in the link.
      const url = new URL(byId('qall').href);
      url.searchParams.set('with', library);
      byId('qall').href = url.href;
    }
  }

  const more = byId('mmore'), modelSide = more?.closest('.them');
  function showModel(open) {
    if (!more) return;
    const has = Boolean(MODELS[library]);
    const pane = byId('mpane');
    byId('mhead').innerHTML = modelHead(library, hibernateForm);
    pane.innerHTML = modelBody(library, hibernateForm);
    pane.classList.toggle('long', has);
    pane.parentElement.classList.toggle('has', has);
    byId('mfoot').innerHTML = modelFoot(library, hibernateForm);
    modelSide.classList.toggle('open', open);
    more.hidden = !has;
    more.setAttribute('aria-expanded', open ? 'true' : 'false');
    more.innerHTML = open ? 'Show less' : modelMore(library, hibernateForm);
  }
  on(more, 'click', () => showModel(!modelSide.classList.contains('open')));
  on(byId('mhead'), 'click', (event) => {
    const form = event.target.closest('[data-form]')?.dataset.form;
    if (!form) return;
    hibernateForm = form;
    showModel(modelSide.classList.contains('open'));
    // The head is written again; the keyboard stays on the button that was pressed.
    byId('mhead').querySelector(`[data-form="${form}"]`).focus({preventScroll: true});
  });

  function showLibrary(key) {
    library = key;
    libraryButtons.forEach((button) => button.setAttribute('aria-pressed', button.dataset.vs === key ? 'true' : 'false'));
    librarySelects.forEach((select) => { select.value = key; });
    showModel(false);
    showQuery();
    onLibrary(key);
  }
  libraryButtons.forEach((button) => on(button, 'click', () => showLibrary(button.dataset.vs)));
  librarySelects.forEach((select) => on(select, 'change', () => showLibrary(select.value)));

  function pickQuery(name) {
    queryName = name;
    queryButtons.forEach((button) => button.setAttribute('aria-pressed', button.dataset.query === name ? 'true' : 'false'));
    byId('qwhat').innerHTML = queryWhat(queryName);
    byId('qfile-us').innerHTML = inBoth((key) => queryHead(key, queryName));
    byId('qbody-us').innerHTML = inBoth((key) => queryBody(key, queryName));
    showQuery();
  }
  queryButtons.forEach((button) => on(button, 'click', () => pickQuery(button.dataset.query)));

  // A link can name the library and the query to start with.
  const asked = new URLSearchParams(window.location.search);
  const askedLibrary = asked.get('with'), askedQuery = asked.get('query');
  if (VS_ORDER.includes(askedLibrary) && askedLibrary !== library) showLibrary(askedLibrary);
  if (queryButtons.some((button) => button.dataset.query === askedQuery) && askedQuery !== queryName) pickQuery(askedQuery);
  return () => listeners.abort();
}
