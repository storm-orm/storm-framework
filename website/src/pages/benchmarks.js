import React, {useEffect} from 'react';
import Head from '@docusaurus/Head';
import {stormFieldHtml, useStormField} from '../components/storm/stormField';
import {LIBS, WORKLOADS} from '../components/benchmarks/workloads';
import {
  TUT_CSS, navHtml, FOOT_HTML, wireSqlToggles, editor, clonebar,
  K, T, S, C, F, N, A, P, QK, QQ, QC,
} from '../components/tutorial/tutorialTheme';

const TITLE = 'Benchmarks · ST/ORM vs Hibernate, jOOQ, Exposed, Ktorm and Jimmer';
const DESC = 'Twelve workloads, eight implementations, one database: Storm runs 10% behind hand-written JDBC on average, the closest of the seven framework setups measured, and needs the fewest lines of code.';

function fmt(v) {
  return v >= 1000 ? (v / 1000).toFixed(2) + ' ms' : Math.round(v) + ' µs';
}

// Frameworks inside this band of the fastest are reported as level rather than ranked. Scores move
// by about 1% between two runs of the suite (METHODOLOGY.md, "Measured precision"), so a smaller
// difference between two frameworks does not say which one is faster.
const BAND_PCT = 3;
const BAND = 1 + BAND_PCT / 100;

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
    ${w.note ? `<p class="bm-note">${w.note}</p>` : ''}
  </div>`;
}

// Queries LOC: the benchmark workload file per library, all twelve workloads, including its row mapping and without
// the benchmark methods that hand the parameters of a run to the queries.
// Entities LOC (below): the entity or table definition file. Both are non-blank, non-comment, non-import,
// non-package source lines counted the same way; purpose-built workload shapes (fairness rule 3) count
// toward queries rather than the model. Generated code (Storm's metamodel, jOOQ's table classes) and the
// result types shared by every implementation in the common module are excluded on all sides. The numbers
// are the output of scripts/count_loc.py in the benchmark repository.
const LOC = [
  ['storm', 111, []],
  ['ktorm', 125, []],
  ['exposedDao', 136, []],
  ['exposed', 138, ['hand-mapped rows']],
  ['hibernate', 150, ['string queries']],
  ['jimmer', 151, []],
  ['jooq', 162, ['hand-mapped rows']],
  ['jdbc', 351, ['hand-mapped rows', 'string queries']],
];

// The entity or table definition file per library, same counting rule. Result types shared by every
// implementation live in the common module and are excluded on all sides.
const MODEL_LOC = [
  ['storm', 31], ['jimmer', 48], ['exposed', 58], ['ktorm', 60], ['exposedDao', 74], ['hibernate', 115],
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
    <p class="bm-desc">The entity or table definition file by the same counting rule. This is the model code developers write and maintain.</p>
    ${rows}
    <p class="bm-note">JDBC and jOOQ have no hand-written model: JDBC maps rows by hand and jOOQ generates its table classes, so their cost appears in the suite total above instead. The Hibernate model is plain Java; with Lombok for the getters and setters it is 86 lines.</p>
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
    <p class="bm-desc">The workload file for all twelve workloads, including its row mapping, counted as non-blank, non-comment, non-import, non-package lines. Generated code is excluded for the two libraries that use it, Storm's metamodel and jOOQ's table classes, and result types shared across every implementation are excluded on all sides. Purpose-built shapes defined on top of a library's regular entity to speed a workload count toward its query lines.</p>
    ${rows}
    <p class="bm-note">Storm implements all twelve workloads in the fewest lines; every other implementation needs 13% to 216% more. The counts come from <code>scripts/count_loc.py</code> in the benchmark repository, so they can be reverified against any checkout. Beyond the line count, the labels show what a low number can leave unsaid: hand-mapped rows are written and maintained by hand, and string queries are not compile-checked.</p>
  </div>`;
}

// ---- Code snippets: the operative lines of each workload, trimmed of JMH plumbing. ----

const CODE_ENTITIES = [
  `${K('data class')} ${T('City')}(`,
  `    ${A('@PK')} ${K('val')} id: ${T('Long')} = ${N('0')},`,
  `    ${K('val')} name: ${T('String')},`,
  `) : ${T('Entity')}&lt;${T('Long')}&gt;`,
  ``,
  `${K('data class')} ${T('Owner')}(`,
  `    ${A('@PK')} ${K('val')} id: ${T('Long')} = ${N('0')},`,
  `    ${K('val')} firstName: ${T('String')},`,
  `    ${K('val')} lastName: ${T('String')},`,
  `    ${K('val')} address: ${T('String')},`,
  `    ${K('val')} telephone: ${T('String')},`,
  `    ${A('@FK')} ${K('val')} city: ${T('City')},`,
  `) : ${T('Entity')}&lt;${T('Long')}&gt;`,
  ``,
  `${K('data class')} ${T('Pet')}(`,
  `    ${A('@PK')} ${K('val')} id: ${T('Long')} = ${N('0')},`,
  `    ${K('val')} name: ${T('String')},`,
  `    ${K('val')} birthDate: ${T('LocalDate')},`,
  `    ${A('@FK')} ${K('val')} type: ${T('Ref')}&lt;${T('PetType')}&gt;,`,
  `    ${A('@FK')} ${K('val')} owner: ${T('Owner')},`,
  `) : ${T('Entity')}&lt;${T('Long')}&gt;`,
].join('\n');
const CODE_MODEL_JDBC = [
  `${C('// No ORM model. Rows are hand-mapped into plain records:')}`,
  `${K('record')} ${T('City')}(${K('long')} id, ${T('String')} name) {}`,
  ``,
  `${K('record')} ${T('Owner')}(${K('long')} id, ${T('String')} firstName, ${T('String')} lastName,`,
  `               ${T('String')} address, ${T('String')} telephone, ${T('City')} city) {}`,
  ``,
  `${K('record')} ${T('Pet')}(${K('long')} id, ${T('String')} name, ${T('LocalDate')} birthDate,`,
  `             ${K('long')} typeId, ${T('Owner')} owner) {}`,
].join('\n');
const CODE_MODEL_HIBERNATE = [
  `${C('// Private fields, field access. Constructors and accessors are left out here.')}`,
  `${A('@Entity')}`,
  `${K('class')} ${T('City')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = IDENTITY) ${T('Long')} id;`,
  `    ${T('String')} name;`,
  `}`,
  ``,
  `${A('@Entity')} ${A('@DynamicUpdate')}`,
  `${K('class')} ${T('Owner')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = SEQUENCE) ${T('Long')} id;`,
  `    ${T('String')} firstName;`,
  `    ${T('String')} lastName;`,
  `    ${T('String')} address;`,
  `    ${T('String')} telephone;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('City')} city;`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"owner"')}, cascade = ${T('PERSIST')}) ${T('List')}&lt;${T('Pet')}&gt; pets = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `}`,
  ``,
  `${A('@Entity')}`,
  `${K('class')} ${T('Pet')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = SEQUENCE) ${T('Long')} id;`,
  `    ${T('String')} name;`,
  `    ${T('LocalDate')} birthDate;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('PetType')} type;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('Owner')} owner;`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"pet"')}, cascade = ${T('PERSIST')}) ${T('List')}&lt;${T('Visit')}&gt; visits = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `}`,
].join('\n');
const CODE_MODEL_HIBERNATE_LOMBOK = [
  `${C('// Constructors are left out here.')}`,
  `${A('@Entity')} ${A('@Getter')}`,
  `${K('class')} ${T('City')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = IDENTITY) ${T('Long')} id;`,
  `    ${T('String')} name;`,
  `}`,
  ``,
  `${A('@Entity')} ${A('@Getter')} ${A('@DynamicUpdate')}`,
  `${K('class')} ${T('Owner')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = SEQUENCE) ${T('Long')} id;`,
  `    ${T('String')} firstName;`,
  `    ${T('String')} lastName;`,
  `    ${T('String')} address;`,
  `    ${A('@Setter')} ${T('String')} telephone;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('City')} city;`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"owner"')}, cascade = ${T('PERSIST')}) ${T('List')}&lt;${T('Pet')}&gt; pets = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `}`,
  ``,
  `${A('@Entity')} ${A('@Getter')}`,
  `${K('class')} ${T('Pet')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = SEQUENCE) ${T('Long')} id;`,
  `    ${T('String')} name;`,
  `    ${T('LocalDate')} birthDate;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('PetType')} type;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('Owner')} owner;`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"pet"')}, cascade = ${T('PERSIST')}) ${T('List')}&lt;${T('Visit')}&gt; visits = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `}`,
].join('\n');
const CODE_MODEL_JOOQ = [
  `${C('// jOOQ generates the table classes from the schema; there is no entity model.')}`,
  `${C('// You still write the result records it maps into, shared here with JDBC:')}`,
  `${K('record')} ${T('City')}(${K('long')} id, ${T('String')} name) {}`,
  ``,
  `${K('record')} ${T('Owner')}(${K('long')} id, ${T('String')} firstName, ${T('String')} lastName,`,
  `               ${T('String')} address, ${T('String')} telephone, ${T('City')} city) {}`,
  ``,
  `${K('record')} ${T('Pet')}(${K('long')} id, ${T('String')} name, ${T('LocalDate')} birthDate,`,
  `             ${K('long')} typeId, ${T('Owner')} owner) {}`,
].join('\n');
const CODE_MODEL_EXPOSED = [
  `${K('object')} ${T('Cities')} : ${T('Table')}(${S('"city"')}) {`,
  `    ${K('val')} id = ${F('long')}(${S('"id"')}).${F('autoIncrement')}()`,
  `    ${K('val')} name = ${F('varchar')}(${S('"name"')}, ${N('100')})`,
  `    ${K('override val')} primaryKey = ${T('PrimaryKey')}(id)`,
  `}`,
  ``,
  `${K('object')} ${T('Owners')} : ${T('Table')}(${S('"owner"')}) {`,
  `    ${K('val')} id = ${F('long')}(${S('"id"')}).${F('autoIncrement')}()`,
  `    ${K('val')} firstName = ${F('varchar')}(${S('"first_name"')}, ${N('50')})`,
  `    ${K('val')} lastName = ${F('varchar')}(${S('"last_name"')}, ${N('50')})`,
  `    ${K('val')} address = ${F('varchar')}(${S('"address"')}, ${N('120')})`,
  `    ${K('val')} telephone = ${F('varchar')}(${S('"telephone"')}, ${N('20')})`,
  `    ${K('val')} cityId = ${F('long')}(${S('"city_id"')}).${F('references')}(${T('Cities')}.id)`,
  `    ${K('override val')} primaryKey = ${T('PrimaryKey')}(id)`,
  `}`,
  ``,
  `${K('object')} ${T('Pets')} : ${T('Table')}(${S('"pet"')}) {`,
  `    ${K('val')} id = ${F('long')}(${S('"id"')}).${F('autoIncrement')}()`,
  `    ${K('val')} name = ${F('varchar')}(${S('"name"')}, ${N('50')})`,
  `    ${K('val')} birthDate = ${F('date')}(${S('"birth_date"')})`,
  `    ${K('val')} typeId = ${F('long')}(${S('"type_id"')}).${F('references')}(${T('PetTypes')}.id)`,
  `    ${K('val')} ownerId = ${F('long')}(${S('"owner_id"')}).${F('references')}(${T('Owners')}.id)`,
  `    ${K('override val')} primaryKey = ${T('PrimaryKey')}(id)`,
  `}`,
].join('\n');
const CODE_MODEL_EXPOSED_DAO = [
  `${K('object')} ${T('Cities')} : ${T('LongIdTable')}(${S('"city"')}) { ${K('val')} name = ${F('varchar')}(${S('"name"')}, ${N('100')}) }`,
  ``,
  `${K('object')} ${T('Owners')} : ${T('LongIdTable')}(${S('"owner"')}) {`,
  `    ${K('val')} firstName = ${F('varchar')}(${S('"first_name"')}, ${N('50')})`,
  `    ${K('val')} lastName = ${F('varchar')}(${S('"last_name"')}, ${N('50')})`,
  `    ${K('val')} address = ${F('varchar')}(${S('"address"')}, ${N('120')})`,
  `    ${K('val')} telephone = ${F('varchar')}(${S('"telephone"')}, ${N('20')})`,
  `    ${K('val')} cityId = ${F('reference')}(${S('"city_id"')}, ${T('Cities')})`,
  `}`,
  ``,
  `${K('object')} ${T('Pets')} : ${T('LongIdTable')}(${S('"pet"')}) {`,
  `    ${K('val')} name = ${F('varchar')}(${S('"name"')}, ${N('50')})`,
  `    ${K('val')} birthDate = ${F('date')}(${S('"birth_date"')})`,
  `    ${K('val')} typeId = ${F('reference')}(${S('"type_id"')}, ${T('PetTypes')})`,
  `    ${K('val')} ownerId = ${F('reference')}(${S('"owner_id"')}, ${T('Owners')})`,
  `}`,
  ``,
  `${K('class')} ${T('CityDao')}(id: ${T('EntityID')}&lt;${T('Long')}&gt;) : ${T('LongEntity')}(id) {`,
  `    ${K('companion object')} : ${T('LongEntityClass')}&lt;${T('CityDao')}&gt;(${T('Cities')})`,
  `    ${K('var')} name ${K('by')} ${T('Cities')}.name`,
  `}`,
  ``,
  `${K('class')} ${T('OwnerDao')}(id: ${T('EntityID')}&lt;${T('Long')}&gt;) : ${T('LongEntity')}(id) {`,
  `    ${K('companion object')} : ${T('LongEntityClass')}&lt;${T('OwnerDao')}&gt;(${T('Owners')})`,
  `    ${K('var')} firstName ${K('by')} ${T('Owners')}.firstName`,
  `    ${K('var')} lastName ${K('by')} ${T('Owners')}.lastName`,
  `    ${K('var')} address ${K('by')} ${T('Owners')}.address`,
  `    ${K('var')} telephone ${K('by')} ${T('Owners')}.telephone`,
  `    ${K('var')} city ${K('by')} ${T('CityDao')} ${F('referencedOn')} ${T('Owners')}.cityId`,
  `    ${K('val')} pets ${K('by')} ${T('PetDao')} ${F('referrersOn')} ${T('Pets')}.ownerId`,
  `}`,
  ``,
  `${K('class')} ${T('PetDao')}(id: ${T('EntityID')}&lt;${T('Long')}&gt;) : ${T('LongEntity')}(id) {`,
  `    ${K('companion object')} : ${T('LongEntityClass')}&lt;${T('PetDao')}&gt;(${T('Pets')})`,
  `    ${K('var')} name ${K('by')} ${T('Pets')}.name`,
  `    ${K('var')} birthDate ${K('by')} ${T('Pets')}.birthDate`,
  `    ${K('var')} typeId ${K('by')} ${T('Pets')}.typeId`,
  `    ${K('var')} owner ${K('by')} ${T('OwnerDao')} ${F('referencedOn')} ${T('Pets')}.ownerId`,
  `}`,
].join('\n');
const CODE_MODEL_JIMMER = [
  `${A('@Entity')}`,
  `${K('interface')} ${T('City')} {`,
  `    ${A('@Id')} ${K('long')} ${F('id')}();`,
  `    ${T('String')} ${F('name')}();`,
  `}`,
  ``,
  `${A('@Entity')}`,
  `${K('interface')} ${T('Owner')} {`,
  `    ${A('@Id')} ${K('long')} ${F('id')}();`,
  `    ${T('String')} ${F('firstName')}();`,
  `    ${T('String')} ${F('lastName')}();`,
  `    ${T('String')} ${F('address')}();`,
  `    ${T('String')} ${F('telephone')}();`,
  `    ${A('@ManyToOne')} ${T('City')} ${F('city')}();`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"owner"')}) ${T('List')}&lt;${T('Pet')}&gt; ${F('pets')}();`,
  `}`,
  ``,
  `${A('@Entity')}`,
  `${K('interface')} ${T('Pet')} {`,
  `    ${A('@Id')} ${K('long')} ${F('id')}();`,
  `    ${T('String')} ${F('name')}();`,
  `    ${T('LocalDate')} ${F('birthDate')}();`,
  `    ${A('@ManyToOne')} ${T('PetType')} ${F('type')}();`,
  `    ${A('@ManyToOne')} ${T('Owner')} ${F('owner')}();`,
  `}`,
].join('\n');

const CODE_MODEL_KTORM = [
  `${K('interface')} ${T('Owner')} : ${T('Entity')}&lt;${T('Owner')}&gt; {`,
  `    ${K('companion object')} : ${T('Entity')}.${T('Factory')}&lt;${T('Owner')}&gt;()`,
  `    ${K('val')} id: ${T('Long')}`,
  `    ${K('var')} firstName: ${T('String')}`,
  `    ${K('var')} lastName: ${T('String')}`,
  `    ${K('var')} address: ${T('String')}`,
  `    ${K('var')} telephone: ${T('String')}`,
  `    ${K('var')} city: ${T('City')}`,
  `}`,
  ``,
  `${K('object')} ${T('Owners')} : ${T('Table')}&lt;${T('Owner')}&gt;(${S('"owner"')}) {`,
  `    ${K('val')} id = ${F('long')}(${S('"id"')}).${F('primaryKey')}().${F('bindTo')} { it.id }`,
  `    ${K('val')} firstName = ${F('varchar')}(${S('"first_name"')}).${F('bindTo')} { it.firstName }`,
  `    ${C('// … lastName, address and telephone bindings …')}`,
  `    ${K('val')} cityId = ${F('long')}(${S('"city_id"')}).${F('references')}(${T('Cities')}) { it.city }`,
  `}`,
].join('\n');

const CODE_SINGLE_KTORM = [
  `database.${F('sequenceOf')}(${T('Visits')}).${F('find')} { it.id ${F('eq')} id }!!`,
].join('\n');
const SQL_SINGLE_KTORM = [
  `${QK('SELECT')} v.id, v.pet_id, v.visit_date, v.description`,
  `${QK('FROM')} visit v`,
  `${QK('WHERE')} v.id = ${QQ('?')}`,
  `${QK('LIMIT')} ${QQ('?')}  ${QC('-- find appends a bound limit')}`,
].join('\n');

const CODE_JOIN_KTORM = [
  `database.${F('sequenceOf')}(${T('Pets')})`,
  `    .${F('filter')} { (it.id ${F('greater')} base) ${K('and')} (it.id ${F('lessEq')} base + rows) }`,
  `    .${F('toList')}()  ${C('// reference bindings join owner and city')}`,
].join('\n');
const SQL_JOIN_KTORM = [
  `${QK('SELECT')} …  ${QC('-- all pet, owner and city columns')}`,
  `${QK('FROM')} pet`,
  `${QK('LEFT JOIN')} owner _ref0 ${QK('ON')} pet.owner_id = _ref0.id  ${QC('-- reference bindings join with LEFT JOIN')}`,
  `${QK('LEFT JOIN')} city _ref1 ${QK('ON')} _ref0.city_id = _ref1.id`,
  `${QK('WHERE')} (pet.id > ${QQ('?')}) ${QK('AND')} (pet.id &lt;= ${QQ('?')})`,
].join('\n');

const CODE_COLUMNS_KTORM = [
  `database.${F('from')}(${T('Pets')})`,
  `    .${F('innerJoin')}(${T('Owners')}, on = ${T('Pets')}.ownerId ${F('eq')} ${T('Owners')}.id)`,
  `    .${F('innerJoin')}(${T('Cities')}, on = ${T('Owners')}.cityId ${F('eq')} ${T('Cities')}.id)`,
  `    .${F('select')}(${T('Pets')}.name, ${T('Owners')}.lastName, ${T('Cities')}.name)`,
  `    .${F('where')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `    .${F('map')} { ${T('PetRow')}(it[${T('Pets')}.name]!!, it[${T('Owners')}.lastName]!!, it[${T('Cities')}.name]!!) }`,
].join('\n');

const CODE_GRAPH_KTORM = [
  `database.${F('from')}(${T('Owners')})`,
  `    .${F('innerJoin')}(${T('Cities')}, on = ${T('Owners')}.cityId ${F('eq')} ${T('Cities')}.id)`,
  `    .${F('innerJoin')}(${T('Pets')}, on = ${T('Pets')}.ownerId ${F('eq')} ${T('Owners')}.id)`,
  `    .${F('select')}()`,
  `    .${F('where')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `    .${F('orderBy')}(${T('Owners')}.id.${F('asc')}())`,
  `    .${F('map')} { ${T('Pets')}.${F('createEntity')}(it) }`,
  `    .${F('groupBy')} { it.owner.id }`,
  `    .${F('map')} { (_, pets) -> ${T('OwnerWithPets')}(pets.${F('first')}().owner, pets) }`,
].join('\n');
const SQL_GRAPH_KTORM = [
  `${QK('SELECT')} *  ${QC('-- the DSL join selects every column of the three tables')}`,
  `${QK('FROM')} owner`,
  `${QK('INNER JOIN')} city ${QK('ON')} owner.city_id = city.id`,
  `${QK('INNER JOIN')} pet ${QK('ON')} pet.owner_id = owner.id`,
  `${QK('WHERE')} owner.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} owner.id`,
].join('\n');

const CODE_UPDATE_KTORM = [
  `database.${F('useTransaction')} {`,
  `    ${C('// withReferences = false keeps the read lazy: owner columns only, no city join')}`,
  `    ${K('val')} owner = database.${F('sequenceOf')}(${T('Owners')}, withReferences = ${K('false')}).${F('find')} { it.id ${F('eq')} id }!!`,
  `    owner.telephone = ${T('Params')}.${F('toggleTelephone')}(owner.telephone)`,
  `    owner.${F('flushChanges')}()  ${C('// dirty tracking writes only the changed column')}`,
  `}`,
].join('\n');

const CODE_SINGLE = [
  `${K('val')} visit = visits.${F('getById')}(id)`,
].join('\n');
const SQL_SINGLE = [
  `${QK('SELECT')} v.id, v.pet_id, v.visit_date, v.description`,
  `${QK('FROM')} visit v`,
  `${QK('WHERE')} v.id = ${QQ('?')}`,
].join('\n');
const CODE_SINGLE_JDBC = [
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(`,
  `        ${S('"SELECT id, pet_id, visit_date, description FROM visit WHERE id = ?"')})) {`,
  `    ps.${F('setLong')}(${N('1')}, id);`,
  `    ${K('try')} (${K('var')} rs = ps.${F('executeQuery')}()) {`,
  `        rs.${F('next')}();`,
  `        ${K('return')} ${K('new')} ${T('Visit')}(rs.${F('getLong')}(${N('1')}), rs.${F('getLong')}(${N('2')}),`,
  `                rs.${F('getObject')}(${N('3')}, ${T('LocalDate')}.${K('class')}), rs.${F('getString')}(${N('4')}));`,
  `    }`,
  `}`,
].join('\n');
const CODE_SINGLE_HIBERNATE = [
  `${K('return')} sessionFactory.${F('fromSession')}(session -> session.${F('find')}(${T('Visit')}.${K('class')}, id));`,
].join('\n');
const CODE_SINGLE_JOOQ = [
  `${K('return')} ctx.${F('select')}(${T('VISIT')}.ID, ${T('VISIT')}.PET_ID, ${T('VISIT')}.VISIT_DATE, ${T('VISIT')}.DESCRIPTION)`,
  `        .${F('from')}(${T('VISIT')})`,
  `        .${F('where')}(${T('VISIT')}.ID.${F('eq')}(id))`,
  `        .${F('fetchOne')}(${T('Records')}.${F('mapping')}(${T('Visit')}::new));`,
].join('\n');
const CODE_SINGLE_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    ${T('Visits')}.${F('selectAll')}().${F('where')} { ${T('Visits')}.id ${F('eq')} id }.${F('single')}().${F('toVisit')}()`,
  `}`,
].join('\n');
const CODE_SINGLE_EXPOSED_DAO = [
  `${F('transaction')}(database) {`,
  `    ${T('VisitDao')}.${F('findById')}(id)!!.${F('toVisit')}()`,
  `}`,
].join('\n');
const CODE_SINGLE_JIMMER = [
  `${K('return')} sqlClient.${F('findById')}(${T('Visit')}.${K('class')}, id);`,
].join('\n');

const CODE_JOIN = [
  `${K('val')} result = pets.${F('findAll')}((${T('Pet_')}.id ${F('greater')} base) ${K('and')} (${T('Pet_')}.id ${F('lessEq')} base + rows))`,
  `${C('// Pet, Owner and City hydrated from one query')}`,
].join('\n');
const SQL_JOIN = [
  `${QK('SELECT')} p.id, p.name, p.birth_date, p.type_id, p.owner_id,`,
  `       o.first_name, o.last_name, o.address, o.telephone, o.city_id, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} p.id > ${QQ('?')} ${QK('AND')} p.id &lt;= ${QQ('?')}`,
].join('\n');
const CODE_JOIN_JDBC = [
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(`,
  `        ${S('"SELECT p.id, p.name, ..., c.id, c.name FROM pet p"')}`,
  `        + ${S('" JOIN owner o ON p.owner_id = o.id JOIN city c ON o.city_id = c.id"')}`,
  `        + ${S('" WHERE p.id > ? AND p.id <= ?"')})) {`,
  `    ps.${F('setLong')}(${N('1')}, base); ps.${F('setLong')}(${N('2')}, base + rows);`,
  `    ${K('try')} (${K('var')} rs = ps.${F('executeQuery')}()) {`,
  `        ${T('List')}&lt;${T('Pet')}&gt; pets = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `        ${K('while')} (rs.${F('next')}()) pets.${F('add')}(${F('mapPet')}(rs));  ${C('// hand-map each row -> Pet, Owner, City')}`,
  `        ${K('return')} pets;`,
  `    }`,
  `}`,
].join('\n');
const CODE_JOIN_HIBERNATE = [
  `${K('return')} sessionFactory.${F('fromSession')}(session -> session`,
  `    .${F('createSelectionQuery')}(`,
  `        ${S('"from Pet p join fetch p.owner o join fetch o.city where p.id > :base and p.id <= :top"')},`,
  `        ${T('Pet')}.${K('class')})`,
  `    .${F('setParameter')}(${S('"base"')}, base)`,
  `    .${F('setParameter')}(${S('"top"')}, base + rows)`,
  `    .${F('getResultList')}());`,
].join('\n');
const CODE_JOIN_JOOQ = [
  `${K('return')} ctx.${F('select')}(`,
  `        ${T('PET')}.ID, ${T('PET')}.NAME, ${T('PET')}.BIRTH_DATE, ${T('PET')}.TYPE_ID,`,
  `        ${F('row')}(${T('OWNER')}.ID, ${T('OWNER')}.FIRST_NAME, ${T('OWNER')}.LAST_NAME, ${T('OWNER')}.ADDRESS, ${T('OWNER')}.TELEPHONE,`,
  `                ${F('row')}(${T('CITY')}.ID, ${T('CITY')}.NAME).${F('mapping')}(${T('City')}::new)).${F('mapping')}(${T('Owner')}::new))`,
  `    .${F('from')}(${T('PET')})`,
  `    .${F('join')}(${T('OWNER')}).${F('on')}(${T('PET')}.OWNER_ID.${F('eq')}(${T('OWNER')}.ID))`,
  `    .${F('join')}(${T('CITY')}).${F('on')}(${T('OWNER')}.CITY_ID.${F('eq')}(${T('CITY')}.ID))`,
  `    .${F('where')}(${T('PET')}.ID.${F('gt')}(base).${F('and')}(${T('PET')}.ID.${F('le')}(base + rows)))`,
  `    .${F('fetch')}(${T('Records')}.${F('mapping')}(${T('Pet')}::new));`,
].join('\n');
const CODE_JOIN_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    (${T('Pets')} ${F('innerJoin')} ${T('Owners')} ${F('innerJoin')} ${T('Cities')})`,
  `        .${F('selectAll')}()`,
  `        .${F('where')} { (${T('Pets')}.id ${F('greater')} base) ${K('and')} (${T('Pets')}.id ${F('lessEq')} base + rows) }`,
  `        .${F('map')} { it.${F('toPet')}() }`,
  `}`,
].join('\n');
const CODE_JOIN_EXPOSED_DAO = [
  `${F('transaction')}(database) {`,
  `    ${T('PetDao')}.${F('find')} { (${T('Pets')}.id ${F('greater')} base) ${K('and')} (${T('Pets')}.id ${F('lessEq')} base + rows) }`,
  `        .${F('with')}(${T('PetDao')}::owner, ${T('OwnerDao')}::city)  ${C('// 2 extra batched SELECT ... IN queries')}`,
  `        .${F('map')} { it.${F('toPet')}() }`,
  `}`,
].join('\n');
const CODE_JOIN_JIMMER = [
  `${K('static')} ${K('final')} ${T('Fetcher')}&lt;${T('Pet')}&gt; PET_WITH_OWNER = ${T('Fetchers')}.PET_FETCHER.${F('allScalarFields')}().${F('type')}()`,
  `    .${F('owner')}(${T('ReferenceFetchType')}.JOIN_ALWAYS, ${T('Fetchers')}.OWNER_FETCHER.${F('allScalarFields')}()`,
  `        .${F('city')}(${T('ReferenceFetchType')}.JOIN_ALWAYS, ${T('Fetchers')}.CITY_FETCHER.${F('allScalarFields')}()));`,
  ``,
  `${T('PetTable')} table = ${T('PetTable')}.$;`,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `    .${F('where')}(table.${F('id')}().${F('gt')}(base)).${F('where')}(table.${F('id')}().${F('le')}(base + rows))`,
  `    .${F('select')}(table.${F('fetch')}(PET_WITH_OWNER))  ${C('// JOIN_ALWAYS: one query, not a batched load per association')}`,
  `    .${F('execute')}();`,
].join('\n');
const SQL_JOIN_EXPOSED_DAO = [
  `${QC('-- 1) main pet query')}`,
  `${QK('SELECT')} p.id, p.name, p.birth_date, p.type_id, p.owner_id`,
  `${QK('FROM')} pet p ${QK('WHERE')} p.id > ${QQ('?')} ${QK('AND')} p.id &lt;= ${QQ('?')}`,
  ``,
  `${QC('-- 2) batched owners')}`,
  `${QK('SELECT')} o.id, o.first_name, o.last_name, o.address, o.telephone, o.city_id`,
  `${QK('FROM')} owner o ${QK('WHERE')} o.id ${QK('IN')} (${QQ('?')}, ${QQ('?')}, ...)`,
  ``,
  `${QC('-- 3) batched cities')}`,
  `${QK('SELECT')} c.id, c.name ${QK('FROM')} city c ${QK('WHERE')} c.id ${QK('IN')} (${QQ('?')}, ${QQ('?')}, ...)`,
].join('\n');
const SQL_JOIN_JIMMER = [
  `${QK('SELECT')} p.id, p.name, p.birth_date, p.type_id,`,
  `       o.id, o.first_name, o.last_name, o.address, o.telephone, c.id, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id  ${QC('-- JOIN_ALWAYS joins the references')}`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} p.id > ${QQ('?')} ${QK('AND')} p.id &lt;= ${QQ('?')}`,
].join('\n');

const CODE_COLUMNS = [
  `${K('data class')} ${T('PetRow')}(${K('val')} petName: ${T('String')}, ${K('val')} ownerLastName: ${T('String')}, ${K('val')} cityName: ${T('String')})`,
  ``,
  `${K('val')} rows = pets.${F('select')}(${T('PetRow')}::${K('class')}) { ${S('"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}"')} }`,
  `    .${F('where')}(${T('Pet_')}.owner.city.id ${F('eq')} cityId)`,
  `    .resultList`,
].join('\n');
const SQL_COLUMNS = [
  `${QK('SELECT')} p.name, o.last_name, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} o.city_id = ${QQ('?')}`,
].join('\n');
const CODE_COLUMNS_JDBC = [
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(`,
  `        ${S('"SELECT p.name, o.last_name, c.name FROM pet p"')}`,
  `        + ${S('" JOIN owner o ON p.owner_id = o.id JOIN city c ON o.city_id = c.id"')}`,
  `        + ${S('" WHERE o.city_id = ?"')})) {`,
  `    ps.${F('setLong')}(${N('1')}, cityId);`,
  `    ${K('try')} (${K('var')} rs = ps.${F('executeQuery')}()) {`,
  `        ${T('List')}&lt;${T('PetRow')}&gt; rows = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `        ${K('while')} (rs.${F('next')}()) rows.${F('add')}(${K('new')} ${T('PetRow')}(rs.${F('getString')}(${N('1')}), rs.${F('getString')}(${N('2')}), rs.${F('getString')}(${N('3')})));`,
  `        ${K('return')} rows;`,
  `    }`,
  `}`,
].join('\n');
const CODE_COLUMNS_HIBERNATE = [
  `${K('return')} sessionFactory.${F('fromSession')}(session -> session`,
  `    .${F('createSelectionQuery')}(`,
  `        ${S('"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where c.id = :cityId"')},`,
  `        ${T('PetRow')}.${K('class')})`,
  `    .${F('setParameter')}(${S('"cityId"')}, cityId)`,
  `    .${F('getResultList')}());`,
].join('\n');
const CODE_COLUMNS_JOOQ = [
  `${K('return')} ctx.${F('select')}(${T('PET')}.NAME, ${T('OWNER')}.LAST_NAME, ${T('CITY')}.NAME)`,
  `    .${F('from')}(${T('PET')})`,
  `    .${F('join')}(${T('OWNER')}).${F('on')}(${T('PET')}.OWNER_ID.${F('eq')}(${T('OWNER')}.ID))`,
  `    .${F('join')}(${T('CITY')}).${F('on')}(${T('OWNER')}.CITY_ID.${F('eq')}(${T('CITY')}.ID))`,
  `    .${F('where')}(${T('OWNER')}.CITY_ID.${F('eq')}(cityId))`,
  `    .${F('fetch')}(${T('Records')}.${F('mapping')}(${T('PetRow')}::new));`,
].join('\n');
const CODE_COLUMNS_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    (${T('Pets')} ${F('innerJoin')} ${T('Owners')} ${F('innerJoin')} ${T('Cities')})`,
  `        .${F('select')}(${T('Pets')}.name, ${T('Owners')}.lastName, ${T('Cities')}.name)`,
  `        .${F('where')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `        .${F('map')} { ${T('PetRow')}(it[${T('Pets')}.name], it[${T('Owners')}.lastName], it[${T('Cities')}.name]) }`,
  `}`,
].join('\n');
const CODE_COLUMNS_EXPOSED_DAO = [
  `${C('// Exposed DAO drops to the same DSL query for selected columns')}`,
  `${F('transaction')}(database) {`,
  `    (${T('Pets')} ${F('innerJoin')} ${T('Owners')} ${F('innerJoin')} ${T('Cities')})`,
  `        .${F('select')}(${T('Pets')}.name, ${T('Owners')}.lastName, ${T('Cities')}.name)`,
  `        .${F('where')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `        .${F('map')} { ${T('PetRow')}(it[${T('Pets')}.name], it[${T('Owners')}.lastName], it[${T('Cities')}.name]) }`,
  `}`,
].join('\n');
const CODE_COLUMNS_JIMMER = [
  `${T('PetTable')} table = ${T('PetTable')}.$;`,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `    .${F('where')}(table.${F('owner')}().${F('city')}().${F('id')}().${F('eq')}(cityId))`,
  `    .${F('select')}(table.${F('name')}(), table.${F('owner')}().${F('lastName')}(), table.${F('owner')}().${F('city')}().${F('name')}())`,
  `    .${F('execute')}();`,
].join('\n');

const CODE_BATCH = [
  `${K('val')} ids = ${F('transactionBlocking')} {`,
  `    visits.${F('insertAndFetchIds')}(newVisits)  ${C('// 100 visits, one multi-row INSERT returning the keys')}`,
  `}`,
].join('\n');
const CODE_BATCH_JDBC = [
  `${T('List')}&lt;${T('Long')}&gt; ids = ${F('multiRowInsertReturningKeys')}(connection, ${S('"visit"')},`,
  `        ${S('"pet_id, visit_date, description"')}, ${N('3')}, BATCH_SIZE, (ps, base, i) -> {`,
  `    ps.${F('setLong')}(base + ${N('1')}, ...); ps.${F('setObject')}(base + ${N('2')}, ...); ps.${F('setString')}(base + ${N('3')}, ...);`,
  `});`,
  `${C('// one INSERT ... VALUES (...),(...) RETURNING id: the driver disables batch rewriting')}`,
  `${C('// when generated keys are requested, so executeBatch cannot express this technique')}`,
].join('\n');
const CODE_BATCH_HIBERNATE = [
  `sessionFactory.${F('fromTransaction')}(session -> {`,
  `    ${T('List')}&lt;${T('Visit')}&gt; visits = ${K('new')} ${T('ArrayList')}&lt;&gt;(${T('BATCH_SIZE')});`,
  `    ${K('for')} (${K('int')} i = ${N('0')}; i &lt; ${T('BATCH_SIZE')}; i++) {`,
  `        ${T('Pet')} pet = session.${F('getReference')}(${T('Pet')}.${K('class')}, ...);  ${C('// proxy, no SELECT')}`,
  `        ${T('Visit')} visit = ${K('new')} ${T('Visit')}(pet, ..., ...);`,
  `        session.${F('persist')}(visit);`,
  `        visits.${F('add')}(visit);`,
  `    }`,
  `    session.${F('flush')}();  ${C('// ids pre-fetched from visit_seq')}`,
  `    ${K('return')} visits.${F('stream')}().${F('map')}(${T('Visit')}::getId).${F('toList')}();`,
  `});`,
].join('\n');
const CODE_BATCH_JOOQ = [
  `${K('var')} rows = ${T('IntStream')}.${F('range')}(${N('0')}, ${T('BATCH_SIZE')}).${F('mapToObj')}(i -> ${F('row')}(..., ..., ...)).${F('toList')}();`,
  `${K('return')} ctx.${F('insertInto')}(${T('VISIT')}, ${T('VISIT')}.PET_ID, ${T('VISIT')}.VISIT_DATE, ${T('VISIT')}.DESCRIPTION)`,
  `        .${F('valuesOfRows')}(rows)  ${C('// one VALUES tuple per row')}`,
  `        .${F('returning')}(${T('VISIT')}.ID)`,
  `        .${F('fetch')}(${T('VISIT')}.ID);`,
].join('\n');
const CODE_BATCH_EXPOSED = [
  `${T('Visits')}.${F('batchInsert')}(${N('0')} ${K('until')} ${T('BATCH_SIZE')}, useMultiRowValues = ${K('true')}) { i ->`,
  `    ${K('this')}[${T('Visits')}.petId] = ...`,
  `    ${K('this')}[${T('Visits')}.visitDate] = ...`,
  `    ${K('this')}[${T('Visits')}.description] = ...`,
  `}.${F('map')} { it[${T('Visits')}.id] }  ${C('// one multi-row INSERT … RETURNING')}`,
].join('\n');
const CODE_BATCH_EXPOSED_DAO = [
  `${K('val')} daos = (${N('0')} ${K('until')} ${T('BATCH_SIZE')}).${F('map')} {`,
  `    ${T('VisitDao')}.${F('new')} { petId = ...; visitDate = ...; description = ... }`,
  `}`,
  `daos.${F('map')} { it.id.value }  ${C('// reading ids flushes the pending inserts as a batch')}`,
].join('\n');
const CODE_BATCH_JIMMER = [
  `${T('List')}&lt;${T('Visit')}&gt; visits = ...;  ${C('// 100x Immutables.createVisit(d -> { d.setPet(makeIdOnly(..)); .. })')}`,
  `${K('return')} sqlClient.${F('transaction')}(() -> sqlClient.${F('saveEntitiesCommand')}(visits)`,
  `    .${F('setMode')}(${T('SaveMode')}.INSERT_ONLY)`,
  `    .${F('setAssociatedModeAll')}(${T('AssociatedSaveMode')}.APPEND)`,
  `    .${F('execute')}()  ${C('// JDBC batch, keys from RETURNING')}`,
  `    .${F('getItems')}().${F('stream')}().${F('map')}(item -> item.${F('getModifiedEntity')}().${F('id')}()).${F('toList')}());`,
].join('\n');
const SQL_BATCH = [
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')}), (${QQ('?')}, ${QQ('?')}, ${QQ('?')}), ...  ${QC('-- 100 tuples, one statement')}`,
  `${QK('RETURNING')} id`,
].join('\n');
const CODE_BATCH_KTORM = [
  `database.${F('useTransaction')} {`,
  `    ${C('// bulkInsertReturning (ktorm-support-postgresql): one multi-row INSERT … RETURNING')}`,
  `    database.${F('bulkInsertReturning')}(${T('Visits')}, ${T('Visits')}.id) {`,
  `        ${K('for')} (i ${K('in')} ${N('0')} ${K('until')} ${T('BATCH_SIZE')}) {`,
  `            ${F('item')} { ${F('set')}(it.petId, …); ${F('set')}(it.visitDate, …); ${F('set')}(it.description, …) }`,
  `        }`,
  `    }`,
  `}`,
].join('\n');
const SQL_BATCH_EXPOSED_DAO = [
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')})  ${QC('-- one row per statement, sent as a single JDBC batch of 100')}`,
  `${QK('RETURNING')} *  ${QC('-- appended by the driver to serve getGeneratedKeys')}`,
].join('\n');
const SQL_BATCH_JIMMER = [
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')})  ${QC('-- one row per statement, sent as a single JDBC batch of 100')}`,
  `${QK('RETURNING')} id  ${QC('-- keys collected per batched statement')}`,
].join('\n');
const SQL_BATCH_HIBERNATE = [
  `${QK('SELECT')} nextval('visit_seq')  ${QC('-- pooled sequence, ~2 calls for 100 rows')}`,
  ``,
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description, id)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')}, ${QQ('?')})  ${QC('-- batched x100, ids assigned client-side')}`,
].join('\n');

const CODE_UPDATE = [
  `${A('@DbTable')}(${S('"owner"')})  ${C('// in-place optimization for writing: city as lazy ref')}`,
  `${A('@DynamicUpdate')}(${T('UpdateMode')}.FIELD)`,
  `${K('data class')} ${T('OwnerCityRef')}(`,
  `    ${A('@PK')} ${K('val')} id: ${T('Long')} = ${N('0')},`,
  `    ${K('val')} firstName: ${T('String')},`,
  `    ${K('val')} lastName: ${T('String')},`,
  `    ${K('val')} address: ${T('String')},`,
  `    ${K('val')} telephone: ${T('String')},`,
  `    ${A('@FK')} ${K('val')} city: ${T('Ref')}&lt;${T('City')}&gt;,`,
  `) : ${T('Entity')}&lt;${T('Long')}&gt;`,
  ``,
  `${F('transactionBlocking')} {`,
  `    ${K('val')} owner = ownerCityRefs.${F('getById')}(id)`,
  `    owner.${F('copy')}(telephone = ${T('Params')}.${F('toggleTelephone')}(owner.telephone))`,
  `        .${F('also')} { ownerCityRefs.${F('update')}(it) }  ${C('// only the changed column is written')}`,
  `}`,
].join('\n');
const SQL_UPDATE = [
  `${QK('SELECT')} o.id, o.first_name, o.last_name, o.address, o.telephone, o.city_id`,
  `${QK('FROM')} owner o`,
  `${QK('WHERE')} o.id = ${QQ('?')}`,
  ``,
  `${QK('UPDATE')} owner`,
  `${QK('SET')} telephone = ${QQ('?')}`,
  `${QK('WHERE')} id = ${QQ('?')}`,
].join('\n');
const CODE_UPDATE_JDBC = [
  `connection.${F('setAutoCommit')}(${K('false')});`,
  `${T('String')} phone;`,
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(`,
  `        ${S('"SELECT id, first_name, last_name, address, telephone FROM owner WHERE id = ?"')})) {`,
  `    ps.${F('setLong')}(${N('1')}, id);`,
  `    ${K('var')} rs = ps.${F('executeQuery')}(); rs.${F('next')}();`,
  `    phone = ${T('Params')}.${F('toggleTelephone')}(rs.${F('getString')}(${N('5')}));`,
  `    owner = ${K('new')} ${T('Owner')}(rs.${F('getLong')}(${N('1')}), ..., phone, ${K('null')});`,
  `}`,
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(${S('"UPDATE owner SET telephone = ? WHERE id = ?"')})) {`,
  `    ps.${F('setString')}(${N('1')}, phone); ps.${F('setLong')}(${N('2')}, id); ps.${F('executeUpdate')}();`,
  `}`,
  `connection.${F('commit')}();`,
].join('\n');
const CODE_UPDATE_HIBERNATE = [
  `${A('@Entity')}`,
  `${A('@DynamicUpdate')}  ${C('// write only the changed columns')}`,
  `${K('class')} ${T('Owner')} {`,
  `    ${A('@Id')} ${A('@GeneratedValue')}(strategy = SEQUENCE) ${T('Long')} id;`,
  `    ${T('String')} firstName;`,
  `    ${T('String')} lastName;`,
  `    ${T('String')} address;`,
  `    ${T('String')} telephone;`,
  `    ${A('@ManyToOne')}(fetch = LAZY) ${T('City')} city;  ${C('// lazy: city not read')}`,
  `    ${A('@OneToMany')}(mappedBy = ${S('"owner"')}, cascade = ${T('PERSIST')}) ${T('List')}&lt;${T('Pet')}&gt; pets = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  ``,
  `    ${K('public')} ${T('String')} ${F('getTelephone')}() { ${K('return')} telephone; }`,
  `    ${K('public')} void ${F('setTelephone')}(${T('String')} telephone) { ${K('this')}.telephone = telephone; }`,
  `    ${C('// constructors and the other accessors are left out here')}`,
  `}`,
  ``,
  `sessionFactory.${F('fromTransaction')}(session -> {`,
  `    ${T('Owner')} owner = session.${F('find')}(${T('Owner')}.${K('class')}, id);`,
  `    owner.${F('setTelephone')}(${T('Params')}.${F('toggleTelephone')}(owner.${F('getTelephone')}()));`,
  `    ${K('return')} owner;  ${C('// dirty-checking flushes only telephone')}`,
  `});`,
].join('\n');
const CODE_UPDATE_JOOQ = [
  `${K('return')} ctx.${F('transactionResult')}(tx -> {`,
  `    ${K('var')} record = tx.${F('dsl')}().${F('fetchOne')}(${T('OWNER')}, ${T('OWNER')}.ID.${F('eq')}(id));`,
  `    record.${F('setTelephone')}(${T('Params')}.${F('toggleTelephone')}(record.${F('getTelephone')}()));`,
  `    record.${F('store')}();  ${C('// UpdatableRecord.store() updates only the changed field')}`,
  `    ${K('return')} record.${F('getId')}();`,
  `});`,
].join('\n');
const CODE_UPDATE_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    ${K('val')} row = ${T('Owners')}.${F('selectAll')}().${F('where')} { ${T('Owners')}.id ${F('eq')} id }.${F('single')}()`,
  `    ${K('val')} phone = ${T('Params')}.${F('toggleTelephone')}(row[${T('Owners')}.telephone])`,
  `    ${T('Owners')}.${F('update')}({ ${T('Owners')}.id ${F('eq')} id }) { it[${T('Owners')}.telephone] = phone }`,
  `}`,
].join('\n');
const CODE_UPDATE_EXPOSED_DAO = [
  `${F('transaction')}(database) {`,
  `    ${K('val')} dao = ${T('OwnerDao')}.${F('findById')}(id) ?: ${F('error')}(${S('"owner not found"')})`,
  `    dao.telephone = ${T('Params')}.${F('toggleTelephone')}(dao.telephone)  ${C('// dirty tracking flushes only telephone')}`,
  `}`,
].join('\n');
const CODE_UPDATE_JIMMER = [
  `${K('return')} sqlClient.${F('transaction')}(() -> {`,
  `    ${T('Owner')} owner = sqlClient.${F('findById')}(${T('Owner')}.${K('class')}, id);`,
  `    ${K('return')} sqlClient.${F('saveCommand')}(${T('Immutables')}.${F('createOwner')}(draft -> {`,
  `        draft.${F('setId')}(id);`,
  `        draft.${F('setTelephone')}(${T('Params')}.${F('toggleTelephone')}(owner.${F('telephone')}()));  ${C('// the save writes what is set')}`,
  `    })).${F('setMode')}(${T('SaveMode')}.UPDATE_ONLY).${F('execute')}().${F('getModifiedEntity')}();`,
  `});`,
].join('\n');


const CODE_GRAPH_STORM = [
  `${C('// The view: an owner with its city and its pets. PetView shows a pet the same way.')}`,
  `${A('@ProjectionOf')}(${T('Owner')}::${K('class')})`,
  `${K('data class')} ${T('OwnerView')}(`,
  `    ${K('val')} id: ${T('Long')},`,
  `    ${K('val')} firstName: ${T('String')},`,
  `    ${K('val')} lastName: ${T('String')},`,
  `    ${K('val')} address: ${T('String')},`,
  `    ${K('val')} telephone: ${T('String')},`,
  `    ${K('val')} city: ${T('City')},`,
  `    ${K('val')} pets: ${T('List')}&lt;${T('PetView')}&gt;,`,
  `) : ${T('Projection')}&lt;${T('Long')}&gt;`,
  ``,
  `${K('val')} result = owners.${F('select')}(${T('OwnerView')}::${K('class')})`,
  `    .${F('where')}(${T('Owner_')}.city.id ${F('eq')} cityId)`,
  `    .${F('orderBy')}(${T('Owner_')}.id)`,
  `    .resultList`,
].join('\n');
const SQL_GRAPH = [
  `${QC('-- 1) the owners with their city')}`,
  `${QK('SELECT')} o.id, o.first_name, o.last_name, o.address, o.telephone, o.city_id, c.name`,
  `${QK('FROM')} owner o`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} o.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} o.id`,
  ``,
  `${QC('-- 2) the pets of all of them')}`,
  `${QK('SELECT')} pv.id, pv.name, pv.birth_date, pv.type_id, pv.owner_id`,
  `${QK('FROM')} pet pv`,
  `${QK('WHERE')} pv.owner_id = ${QK('ANY')}(${QQ('?')})`,
  `${QK('ORDER BY')} pv.id`,
].join('\n');
const SQL_GRAPH_EXPOSED = [
  `${QK('SELECT')} owner.id, owner.first_name, owner.last_name, owner.address, owner.telephone, owner.city_id,`,
  `       city.id, city.name, pet.id, pet.name, pet.birth_date, pet.type_id, pet.owner_id`,
  `${QK('FROM')} owner`,
  `${QK('INNER JOIN')} city ${QK('ON')} city.id = owner.city_id`,
  `${QK('INNER JOIN')} pet ${QK('ON')} owner.id = pet.owner_id`,
  `${QK('WHERE')} owner.city_id = ${QQ('?')}  ${QC('-- one row per pet, grouped in memory')}`,
  `${QK('ORDER BY')} owner.id`,
].join('\n');

const CODE_GRAPH_HIBERNATE = [
  `${T('List')}&lt;${T('Owner')}&gt; owners = sessionFactory.${F('fromSession')}(session -> session`,
  `    .${F('createSelectionQuery')}(`,
  `        ${S('"from Owner o join fetch o.pets join fetch o.city where o.city.id = :cityId order by o.id"')},`,
  `        ${T('Owner')}.${K('class')})`,
  `    .${F('setParameter')}(${S('"cityId"')}, cityId)`,
  `    .${F('getResultList')}());`,
].join('\n');

const CODE_GRAPH_JOOQ = [
  `${T('List')}&lt;${T('OwnerWithPets')}&gt; result = ctx.${F('select')}(`,
  `            OWNER.ID, OWNER.FIRST_NAME, OWNER.LAST_NAME, OWNER.ADDRESS, OWNER.TELEPHONE,`,
  `            CITY.ID, CITY.NAME,`,
  `            ${F('multiset')}(`,
  `                    ${F('select')}(PET.ID, PET.NAME, PET.BIRTH_DATE, PET.TYPE_ID)`,
  `                            .${F('from')}(PET)`,
  `                            .${F('where')}(PET.OWNER_ID.${F('eq')}(OWNER.ID))))`,
  `    .${F('from')}(OWNER)`,
  `    .${F('join')}(CITY).${F('on')}(OWNER.CITY_ID.${F('eq')}(CITY.ID))`,
  `    .${F('where')}(OWNER.CITY_ID.${F('eq')}(cityId))`,
  `    .${F('orderBy')}(OWNER.ID)`,
  `    .${F('fetch')}(record -> {`,
  `        ${T('Owner')} owner = ${K('new')} ${T('Owner')}(record.${F('value1')}(), record.${F('value2')}(), record.${F('value3')}(),`,
  `                record.${F('value4')}(), record.${F('value5')}(), ${K('new')} ${T('City')}(record.${F('value6')}(), record.${F('value7')}()));`,
  `        ${T('List')}&lt;${T('Pet')}&gt; pets = record.${F('value8')}()`,
  `                .${F('map')}(pet -> ${K('new')} ${T('Pet')}(pet.${F('value1')}(), pet.${F('value2')}(), pet.${F('value3')}(), pet.${F('value4')}(), owner));`,
  `        ${K('return')} ${K('new')} ${T('OwnerWithPets')}(owner, pets);`,
  `    });`,
].join('\n');

const CODE_GRAPH_JDBC = [
  `${T('Map')}&lt;${T('Long')}, ${T('OwnerWithPets')}&gt; owners = ${K('new')} ${T('LinkedHashMap')}&lt;&gt;();`,
  `${C('// 1) the owners with their city')}`,
  `${K('while')} (rs.${F('next')}()) {`,
  `    ${T('Owner')} owner = ${K('new')} ${T('Owner')}(rs.${F('getLong')}(${N('1')}), ..., ${K('new')} ${T('City')}(rs.${F('getLong')}(${N('6')}), rs.${F('getString')}(${N('7')})));`,
  `    owners.${F('put')}(owner.${F('id')}(), ${K('new')} ${T('OwnerWithPets')}(owner, ${K('new')} ${T('ArrayList')}&lt;&gt;()));`,
  `}`,
  `${C('// 2) the pets of all of them, in one statement')}`,
  `statement.${F('setArray')}(${N('1')}, connection.${F('createArrayOf')}(${S('"bigint"')}, owners.${F('keySet')}().${F('toArray')}()));`,
  `${K('while')} (rs.${F('next')}()) {`,
  `    ${T('OwnerWithPets')} graph = owners.${F('get')}(rs.${F('getLong')}(${N('5')}));`,
  `    graph.${F('pets')}().${F('add')}(${K('new')} ${T('Pet')}(rs.${F('getLong')}(${N('1')}), ..., graph.${F('owner')}()));`,
  `}`,
].join('\n');
const CODE_GRAPH_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    (${T('Owners')} ${F('innerJoin')} ${T('Cities')} ${F('innerJoin')} ${T('Pets')})`,
  `        .${F('selectAll')}()`,
  `        .${F('where')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `        .${F('orderBy')}(${T('Owners')}.id)`,
  `        .${F('groupBy')} { it[${T('Owners')}.id] }`,
  `        .${F('map')} { (_, rows) ->`,
  `            ${K('val')} owner = rows.${F('first')}().${F('toOwner')}()`,
  `            ${T('OwnerWithPets')}(owner, rows.${F('map')} { it.${F('toPet')}(owner) })`,
  `        }`,
  `}`,
].join('\n');
const CODE_GRAPH_EXPOSED_DAO = [
  `${F('transaction')}(database) {`,
  `    ${T('OwnerDao')}.${F('find')} { ${T('Owners')}.cityId ${F('eq')} cityId }`,
  `        .${F('orderBy')}(${T('Owners')}.id ${K('to')} ${T('SortOrder')}.ASC)`,
  `        .${F('with')}(${T('OwnerDao')}::city, ${T('OwnerDao')}::pets)  ${C('// pets = batched SELECT ... WHERE owner_id IN (...)')}`,
  `        .${F('map')} { dao ->`,
  `            ${K('val')} owner = dao.${F('toOwner')}()`,
  `            ${T('OwnerWithPets')}(owner, dao.pets.${F('map')} { it.${F('toPet')}(owner) })`,
  `        }`,
  `}`,
].join('\n');
const CODE_GRAPH_JIMMER = [
  `${T('OwnerTable')} table = ${T('OwnerTable')}.$;`,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `    .${F('where')}(table.${F('city')}().${F('id')}().${F('eq')}(cityId))`,
  `    .${F('orderBy')}(table.${F('id')}().${F('asc')}())`,
  `    .${F('select')}(table.${F('fetch')}(${T('Fetchers')}.OWNER_FETCHER.${F('allScalarFields')}()`,
  `        .${F('city')}(${T('ReferenceFetchType')}.JOIN_ALWAYS, ${T('Fetchers')}.CITY_FETCHER.${F('allScalarFields')}())`,
  `        .${F('pets')}(${T('Fetchers')}.PET_FETCHER.${F('allScalarFields')}().${F('type')}())))  ${C('// pets = batched WHERE owner_id IN (...)')}`,
  `    .${F('execute')}();`,
].join('\n');
const SQL_GRAPH_HIBERNATE = [
  `${QK('SELECT')}`,
  `       o.id, o.first_name, o.last_name, o.address, o.telephone,`,
  `       p.owner_id, p.id, p.birth_date, p.name, p.type_id, c.id, c.name`,
  `${QK('FROM')} owner o`,
  `${QK('JOIN')} pet  p ${QK('ON')} o.id = p.owner_id`,
  `${QK('JOIN')} city c ${QK('ON')} c.id = o.city_id`,
  `${QK('WHERE')} c.id = ${QQ('?')}  ${QC('-- one row per pet; Hibernate returns each owner once')}`,
  `${QK('ORDER BY')} o.id`,
].join('\n');
const SQL_GRAPH_JOOQ = [
  `${QK('SELECT')} owner.id, owner.first_name, owner.last_name, owner.address, owner.telephone,`,
  `       city.id, city.name,`,
  `       (${QK('SELECT')} jsonb_agg(jsonb_build_array(p.id, p.name, p.birth_date, p.type_id))`,
  `        ${QK('FROM')} pet p ${QK('WHERE')} p.owner_id = owner.id) ${QK('AS')} pets  ${QC('-- correlated MULTISET, no pet join')}`,
  `${QK('FROM')} owner`,
  `${QK('JOIN')} city ${QK('ON')} owner.city_id = city.id`,
  `${QK('WHERE')} owner.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} owner.id`,
].join('\n');
const SQL_GRAPH_EXPOSED_DAO = [
  `${QC('-- 1) main owners query')}`,
  `${QK('SELECT')} owner.id, ..., owner.city_id ${QK('FROM')} owner ${QK('WHERE')} owner.city_id = ${QQ('?')} ${QK('ORDER BY')} owner.id`,
  ``,
  `${QC('-- 2) the city (one per workload call)')}`,
  `${QK('SELECT')} city.id, city.name ${QK('FROM')} city ${QK('WHERE')} city.id = ${QQ('?')}`,
  ``,
  `${QC('-- 3) batched pets (the collection)')}`,
  `${QK('SELECT')} pet.id, pet.name, pet.birth_date, pet.type_id, pet.owner_id`,
  `${QK('FROM')} pet ${QK('WHERE')} pet.owner_id ${QK('IN')} (${QQ('?')}, ${QQ('?')}, ...)`,
].join('\n');
const SQL_GRAPH_JIMMER = [
  `${QC('-- 1) owners with their city')}`,
  `${QK('SELECT')} o.id, o.first_name, o.last_name, o.address, o.telephone, c.id, c.name`,
  `${QK('FROM')} owner o ${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} o.city_id = ${QQ('?')} ${QK('ORDER BY')} o.id`,
  ``,
  `${QC('-- 2) batched pets collection (the OneToMany), chunked into several ANY batches')}`,
  `${QK('SELECT')} p.owner_id, p.id, p.name, p.birth_date, p.type_id`,
  `${QK('FROM')} pet p ${QK('WHERE')} p.owner_id = ${QK('ANY')}(${QQ('?')})`,
].join('\n');


// ---- Many-to-many ----

const CODE_M2M_STORM = [
  `${C('// The coupling table: its primary key is its two foreign keys.')}`,
  `${K('data class')} ${T('VetSpecialtyPk')}(${K('val')} vetId: ${T('Long')}, ${K('val')} specialtyId: ${T('Long')})`,
  ``,
  `${K('data class')} ${T('VetSpecialty')}(`,
  `    ${A('@PK')}(generation = NONE) ${K('val')} id: ${T('VetSpecialtyPk')},`,
  `    ${A('@FK')} ${K('val')} vet: ${T('Ref')}&lt;${T('Vet')}&gt;,`,
  `    ${A('@FK')} ${K('val')} specialty: ${T('Ref')}&lt;${T('Specialty')}&gt;,`,
  `) : ${T('Entity')}&lt;${T('VetSpecialtyPk')}&gt;`,
  ``,
  `${C('// The view: a vet with its specialties, read in the statement of the vets.')}`,
  `${A('@ProjectionOf')}(${T('Vet')}::${K('class')})`,
  `${K('data class')} ${T('VetView')}(`,
  `    ${K('val')} id: ${T('Long')},`,
  `    ${K('val')} firstName: ${T('String')},`,
  `    ${K('val')} lastName: ${T('String')},`,
  `    ${A('@Through')}(${T('VetSpecialty')}::${K('class')}, joined = ${K('true')}) ${K('val')} specialties: ${T('List')}&lt;${T('Specialty')}&gt;,`,
  `) : ${T('Projection')}&lt;${T('Long')}&gt;`,
  ``,
  `${K('val')} result = vets.${F('select')}(${T('VetView')}::${K('class')})`,
  `    .${F('where')}(${T('Vet_')}.city.id ${F('eq')} cityId)`,
  `    .${F('orderBy')}(${T('Vet_')}.id)`,
  `    .resultList`,
].join('\n');
const CODE_M2M_JDBC = [
  `${T('List')}&lt;${T('VetWithSpecialties')}&gt; vets = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  `${T('VetWithSpecialties')} current = ${K('null')};`,
  `${K('while')} (rs.${F('next')}()) {`,
  `    ${K('long')} id = rs.${F('getLong')}(${N('1')});`,
  `    ${K('if')} (current == ${K('null')} || current.${F('vet')}().${F('id')}() != id) {`,
  `        current = ${K('new')} ${T('VetWithSpecialties')}(`,
  `                ${K('new')} ${T('Vet')}(id, rs.${F('getString')}(${N('2')}), rs.${F('getString')}(${N('3')})), ${K('new')} ${T('ArrayList')}&lt;&gt;());`,
  `        vets.${F('add')}(current);`,
  `    }`,
  `    ${C('// A vet without specialties has one row, whose specialty columns are null.')}`,
  `    ${K('long')} specialtyId = rs.${F('getLong')}(${N('4')});`,
  `    ${K('if')} (!rs.${F('wasNull')}()) {`,
  `        current.${F('specialties')}().${F('add')}(${K('new')} ${T('Specialty')}(specialtyId, rs.${F('getString')}(${N('5')})));`,
  `    }`,
  `}`,
].join('\n');
const CODE_M2M_HIBERNATE = [
  `${C('// In Vet:')}`,
  `${A('@ManyToMany')}`,
  `${A('@JoinTable')}(name = ${S('"vet_specialty"')},`,
  `        joinColumns = ${A('@JoinColumn')}(name = ${S('"vet_id"')}),`,
  `        inverseJoinColumns = ${A('@JoinColumn')}(name = ${S('"specialty_id"')}))`,
  `${K('private')} ${T('List')}&lt;${T('Specialty')}&gt; specialties = ${K('new')} ${T('ArrayList')}&lt;&gt;();`,
  ``,
  `${T('List')}&lt;${T('Vet')}&gt; vets = sessionFactory.${F('fromSession')}(session -> session`,
  `    .${F('createSelectionQuery')}(`,
  `        ${S('"from Vet v left join fetch v.specialties where v.city.id = :cityId order by v.id"')},`,
  `        ${T('Vet')}.${K('class')})`,
  `    .${F('setParameter')}(${S('"cityId"')}, cityId)`,
  `    .${F('getResultList')}());`,
].join('\n');
const CODE_M2M_JOOQ = [
  `${T('List')}&lt;${T('VetWithSpecialties')}&gt; result = ctx.${F('select')}(`,
  `            VET.ID, VET.FIRST_NAME, VET.LAST_NAME,`,
  `            ${F('multiset')}(`,
  `                    ${F('select')}(SPECIALTY.ID, SPECIALTY.NAME)`,
  `                            .${F('from')}(VET_SPECIALTY)`,
  `                            .${F('join')}(SPECIALTY).${F('on')}(VET_SPECIALTY.SPECIALTY_ID.${F('eq')}(SPECIALTY.ID))`,
  `                            .${F('where')}(VET_SPECIALTY.VET_ID.${F('eq')}(VET.ID))))`,
  `    .${F('from')}(VET)`,
  `    .${F('where')}(VET.CITY_ID.${F('eq')}(cityId))`,
  `    .${F('orderBy')}(VET.ID)`,
  `    .${F('fetch')}(record -> ${K('new')} ${T('VetWithSpecialties')}(`,
  `            ${K('new')} ${T('Vet')}(record.${F('value1')}(), record.${F('value2')}(), record.${F('value3')}()),`,
  `            record.${F('value4')}().${F('map')}(specialty -> ${K('new')} ${T('Specialty')}(specialty.${F('value1')}(), specialty.${F('value2')}()))));`,
].join('\n');
const CODE_M2M_EXPOSED = [
  `${K('object')} ${T('VetSpecialties')} : ${T('Table')}(${S('"vet_specialty"')}) {`,
  `    ${K('val')} vetId = ${F('long')}(${S('"vet_id"')}).${F('references')}(${T('Vets')}.id)`,
  `    ${K('val')} specialtyId = ${F('long')}(${S('"specialty_id"')}).${F('references')}(${T('Specialties')}.id)`,
  `    ${K('override val')} primaryKey = ${T('PrimaryKey')}(vetId, specialtyId)`,
  `}`,
  ``,
  `${F('transaction')}(database) {`,
  `    (${T('Vets')} ${F('leftJoin')} ${T('VetSpecialties')} ${F('leftJoin')} ${T('Specialties')})`,
  `        .${F('selectAll')}()`,
  `        .${F('where')} { ${T('Vets')}.cityId ${F('eq')} cityId }`,
  `        .${F('orderBy')}(${T('Vets')}.id)`,
  `        .${F('groupBy')} { it[${T('Vets')}.id] }`,
  `        .${F('map')} { (_, rows) ->`,
  `            ${K('val')} vet = rows.${F('first')}().${F('let')} { ${T('Vet')}(it[${T('Vets')}.id], it[${T('Vets')}.firstName], it[${T('Vets')}.lastName]) }`,
  `            ${T('VetWithSpecialties')}(vet, rows.${F('mapNotNull')} { row ->`,
  `                row.${F('getOrNull')}(${T('Specialties')}.id)?.${F('let')} { id -> ${T('Specialty')}(id, row[${T('Specialties')}.name]) }`,
  `            })`,
  `        }`,
  `}`,
].join('\n');
const CODE_M2M_EXPOSED_DAO = [
  `${K('object')} ${T('VetSpecialties')} : ${T('Table')}(${S('"vet_specialty"')}) {`,
  `    ${K('val')} vet = ${F('reference')}(${S('"vet_id"')}, ${T('Vets')})`,
  `    ${K('val')} specialty = ${F('reference')}(${S('"specialty_id"')}, ${T('Specialties')})`,
  `    ${K('override val')} primaryKey = ${T('PrimaryKey')}(vet, specialty)`,
  `}`,
  ``,
  `${C('// In VetDao:')}`,
  `${K('var')} specialties ${K('by')} ${T('SpecialtyDao')} ${F('via')} ${T('VetSpecialties')}`,
  ``,
  `${F('transaction')}(database) {`,
  `    ${T('VetDao')}.${F('find')} { ${T('Vets')}.cityId ${F('eq')} cityId }`,
  `        .${F('orderBy')}(${T('Vets')}.id ${K('to')} ${T('SortOrder')}.ASC)`,
  `        .${F('with')}(${T('VetDao')}::specialties)  ${C('// specialties = one batched SELECT through the join table')}`,
  `        .${F('map')} { dao ->`,
  `            ${T('VetWithSpecialties')}(`,
  `                ${T('Vet')}(dao.id.value, dao.firstName, dao.lastName),`,
  `                dao.specialties.${F('map')} { ${T('Specialty')}(it.id.value, it.name) },`,
  `            )`,
  `        }`,
  `}`,
].join('\n');
const CODE_M2M_KTORM = [
  `${C('// Ktorm has no many-to-many binding, so the join table is a plain table that the query joins itself.')}`,
  `${K('object')} ${T('VetSpecialties')} : ${T('Table')}&lt;${T('Nothing')}&gt;(${S('"vet_specialty"')}) {`,
  `    ${K('val')} vetId = ${F('long')}(${S('"vet_id"')})`,
  `    ${K('val')} specialtyId = ${F('long')}(${S('"specialty_id"')})`,
  `}`,
  ``,
  `database.${F('from')}(${T('Vets')})`,
  `    .${F('leftJoin')}(${T('VetSpecialties')}, on = ${T('VetSpecialties')}.vetId ${F('eq')} ${T('Vets')}.id)`,
  `    .${F('leftJoin')}(${T('Specialties')}, on = ${T('Specialties')}.id ${F('eq')} ${T('VetSpecialties')}.specialtyId)`,
  `    .${F('select')}()`,
  `    .${F('where')} { ${T('Vets')}.cityId ${F('eq')} cityId }`,
  `    .${F('orderBy')}(${T('Vets')}.id.${F('asc')}())`,
  `    .${F('map')} { row -> ${T('Vets')}.${F('createEntity')}(row) ${K('to')} row[${T('Specialties')}.id]?.${F('let')} { ${T('Specialties')}.${F('createEntity')}(row) } }`,
  `    .${F('groupBy')} { (vet, _) -> vet.id }`,
  `    .${F('map')} { (_, rows) -> ${T('VetWithSpecialties')}(rows.${F('first')}().first, rows.${F('mapNotNull')} { it.second }) }`,
].join('\n');
const CODE_M2M_JIMMER = [
  `${C('// In Vet:')}`,
  `${A('@ManyToMany')}`,
  `${A('@JoinTable')}(name = ${S('"vet_specialty"')}, joinColumnName = ${S('"vet_id"')}, inverseJoinColumnName = ${S('"specialty_id"')})`,
  `${T('List')}&lt;${T('Specialty')}&gt; ${F('specialties')}();`,
  ``,
  `${T('VetTable')} table = ${T('VetTable')}.$;`,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `    .${F('where')}(table.${F('city')}().${F('id')}().${F('eq')}(cityId))`,
  `    .${F('orderBy')}(table.${F('id')}().${F('asc')}())`,
  `    .${F('select')}(table.${F('fetch')}(${T('Fetchers')}.VET_FETCHER.${F('allScalarFields')}()`,
  `        .${F('specialties')}(${T('Fetchers')}.SPECIALTY_FETCHER.${F('allScalarFields')}())))  ${C('// specialties = a batched follow-up query')}`,
  `    .${F('execute')}();`,
].join('\n');

const SQL_M2M = [
  `${QK('SELECT')} r.c1, r.c2, r.c3, l1.c1, l1.c2`,
  `${QK('FROM')} (`,
  `    ${QK('SELECT')} v.id ${QK('AS')} c1, v.first_name ${QK('AS')} c2, v.last_name ${QK('AS')} c3, v.id ${QK('AS')} k1`,
  `    ${QK('FROM')} vet v`,
  `    ${QK('WHERE')} v.city_id = ${QQ('?')}`,
  `) r`,
  `${QK('LEFT JOIN')} (`,
  `    ${QK('SELECT')} vs.vet_id ${QK('AS')} k1, vs.specialty_id ${QK('AS')} k2`,
  `    ${QK('FROM')} vet_specialty vs`,
  `) t1 ${QK('ON')} t1.k1 = r.k1  ${QC('-- one row per specialty, and one for a vet without any')}`,
  `${QK('LEFT JOIN')} (`,
  `    ${QK('SELECT')} s.id ${QK('AS')} c1, s.name ${QK('AS')} c2, s.id ${QK('AS')} k1`,
  `    ${QK('FROM')} specialty s`,
  `) l1 ${QK('ON')} l1.k1 = t1.k2`,
  `${QK('ORDER BY')} r.k1, l1.k1`,
].join('\n');
const SQL_M2M_JDBC = [
  `${QK('SELECT')} v.id, v.first_name, v.last_name, s.id, s.name`,
  `${QK('FROM')} vet v`,
  `${QK('LEFT JOIN')} vet_specialty vs ${QK('ON')} vs.vet_id = v.id`,
  `${QK('LEFT JOIN')} specialty s ${QK('ON')} s.id = vs.specialty_id`,
  `${QK('WHERE')} v.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} v.id, s.id`,
].join('\n');
const SQL_M2M_HIBERNATE = [
  `${QK('SELECT')} v.id, v.city_id, v.first_name, v.last_name, vs.vet_id, s.id, s.name`,
  `${QK('FROM')} vet v`,
  `${QK('LEFT JOIN')} vet_specialty vs ${QK('ON')} v.id = vs.vet_id`,
  `${QK('LEFT JOIN')} specialty s ${QK('ON')} s.id = vs.specialty_id`,
  `${QK('WHERE')} v.city_id = ${QQ('?')}  ${QC('-- one row per specialty; Hibernate returns each vet once')}`,
  `${QK('ORDER BY')} v.id`,
].join('\n');
const SQL_M2M_JOOQ = [
  `${QK('SELECT')} vet.id, vet.first_name, vet.last_name,`,
  `       (${QK('SELECT')} coalesce(jsonb_agg(jsonb_build_array(t.v0, t.v1)), jsonb_build_array())`,
  `        ${QK('FROM')} (${QK('SELECT')} specialty.id ${QK('AS')} v0, specialty.name ${QK('AS')} v1`,
  `              ${QK('FROM')} vet_specialty`,
  `              ${QK('JOIN')} specialty ${QK('ON')} vet_specialty.specialty_id = specialty.id`,
  `              ${QK('WHERE')} vet_specialty.vet_id = vet.id) ${QK('AS')} t)  ${QC('-- correlated MULTISET')}`,
  `${QK('FROM')} vet`,
  `${QK('WHERE')} vet.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} vet.id`,
].join('\n');
const SQL_M2M_EXPOSED = [
  `${QK('SELECT')} vet.id, vet.first_name, vet.last_name, vet.city_id,`,
  `       vet_specialty.vet_id, vet_specialty.specialty_id, specialty.id, specialty.name`,
  `${QK('FROM')} vet`,
  `${QK('LEFT JOIN')} vet_specialty ${QK('ON')} vet.id = vet_specialty.vet_id`,
  `${QK('LEFT JOIN')} specialty ${QK('ON')} specialty.id = vet_specialty.specialty_id`,
  `${QK('WHERE')} vet.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} vet.id`,
].join('\n');
const SQL_M2M_EXPOSED_DAO = [
  `${QC('-- 1) the vets')}`,
  `${QK('SELECT')} vet.id, vet.first_name, vet.last_name, vet.city_id`,
  `${QK('FROM')} vet ${QK('WHERE')} vet.city_id = ${QQ('?')} ${QK('ORDER BY')} vet.id`,
  ``,
  `${QC('-- 2) the specialties of all of them, through the join table')}`,
  `${QK('SELECT')} specialty.id, specialty.name, vet_specialty.vet_id, vet_specialty.specialty_id`,
  `${QK('FROM')} specialty`,
  `${QK('INNER JOIN')} vet_specialty ${QK('ON')} vet_specialty.specialty_id = specialty.id`,
  `${QK('WHERE')} vet_specialty.vet_id ${QK('IN')} (${QQ('?')}, ${QQ('?')}, ...)`,
].join('\n');
const SQL_M2M_KTORM = [
  `${QK('SELECT')} *  ${QC('-- the DSL join selects every column of the three tables')}`,
  `${QK('FROM')} vet`,
  `${QK('LEFT JOIN')} vet_specialty ${QK('ON')} vet_specialty.vet_id = vet.id`,
  `${QK('LEFT JOIN')} specialty ${QK('ON')} specialty.id = vet_specialty.specialty_id`,
  `${QK('WHERE')} vet.city_id = ${QQ('?')}`,
  `${QK('ORDER BY')} vet.id`,
].join('\n');
const SQL_M2M_JIMMER = [
  `${QC('-- 1) the vets')}`,
  `${QK('SELECT')} v.id, v.first_name, v.last_name`,
  `${QK('FROM')} vet v ${QK('WHERE')} v.city_id = ${QQ('?')} ${QK('ORDER BY')} v.id`,
  ``,
  `${QC('-- 2) batched specialties (the ManyToMany), chunked into several ANY batches')}`,
  `${QK('SELECT')} vs.vet_id, s.id, s.name`,
  `${QK('FROM')} specialty s`,
  `${QK('INNER JOIN')} vet_specialty vs ${QK('ON')} s.id = vs.specialty_id`,
  `${QK('WHERE')} vs.vet_id = ${QK('ANY')}(${QQ('?')})`,
].join('\n');


// ---- Keyset pagination ----

const CODE_KEYSET = [
  `${C('// The request states the key and the size; the position seeks past the cursor.')}`,
  `${C('// Pet, Owner and City hydrate from one query.')}`,
  `${K('val')} page = pets.${F('scroll')}(${T('Scrollable')}.${F('of')}(${T('Pet_')}.id, PAGE_SIZE).${F('after')}(cursor)).content`,
].join('\n');
const SQL_KEYSET = [
  `${QK('SELECT')} p.id, p.name, p.birth_date, p.type_id, p.owner_id,`,
  `       o.first_name, o.last_name, o.address, o.telephone, o.city_id, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} p.id > ${QQ('?')}`,
  `${QK('ORDER BY')} p.id`,
  `${QK('LIMIT')} 21  ${QC('-- page size + 1 detects a next page; the literal count lets PostgreSQL cache the plan')}`,
].join('\n');
const SQL_KEYSET_PLAIN = [
  `${QK('SELECT')} …  ${QC('-- the same three-table join')}`,
  `${QK('WHERE')} p.id > ${QQ('?')}`,
  `${QK('ORDER BY')} p.id`,
  `${QK('LIMIT')} 20  ${QC('-- inlined literal: PostgreSQL settles on a cached generic plan')}`,
].join('\n');
const SQL_KEYSET_HIBERNATE = [
  `${QK('SELECT')} …  ${QC('-- the same three-table join')}`,
  `${QK('WHERE')} p.id > ${QQ('?')}`,
  `${QK('ORDER BY')} p.id`,
  `${QK('FETCH FIRST')} 20 ${QK('ROWS ONLY')}  ${QC('-- the HQL limit clause renders the constant: cached generic plan')}`,
].join('\n');
const SQL_KEYSET_JOOQ = [
  `${QK('SELECT')} …  ${QC('-- the same three-table join')}`,
  `${QK('WHERE')} p.id > ${QQ('?')}`,
  `${QK('ORDER BY')} p.id`,
  `${QK('FETCH NEXT')} 20 ${QK('ROWS ONLY')}  ${QC('-- DSL.inline renders the constant: cached generic plan')}`,
].join('\n');
const SQL_KEYSET_KTORM = [
  `${QK('SELECT')} …`,
  `${QK('FROM')} pet`,
  `${QK('LEFT JOIN')} owner _ref0 ${QK('ON')} pet.owner_id = _ref0.id  ${QC('-- reference bindings join with LEFT JOIN')}`,
  `${QK('LEFT JOIN')} city _ref1 ${QK('ON')} _ref0.city_id = _ref1.id`,
  `${QK('WHERE')} pet.id > ${QQ('?')}`,
  `${QK('ORDER BY')} pet.id`,
  `${QK('LIMIT')} ${QQ('?')}  ${QC('-- bound page size: replanned on every execution')}`,
].join('\n');
const SQL_KEYSET_EXPOSED_DAO = [
  `${QC('-- 1) one page of pets')}`,
  `${QK('SELECT')} pet.id, pet.name, pet.birth_date, pet.type_id, pet.owner_id`,
  `${QK('FROM')} pet ${QK('WHERE')} pet.id > ${QQ('?')} ${QK('ORDER BY')} pet.id ${QK('LIMIT')} 20`,
  ``,
  `${QC('-- 2) batched owners, 3) batched cities')}`,
  `${QK('SELECT')} … ${QK('FROM')} owner ${QK('WHERE')} owner.id ${QK('IN')} (${QQ('?')}, …)`,
  `${QK('SELECT')} … ${QK('FROM')} city ${QK('WHERE')} city.id ${QK('IN')} (${QQ('?')}, …)`,
].join('\n');
const CODE_KEYSET_JDBC = [
  `${K('try')} (${K('var')} ps = connection.${F('prepareStatement')}(${S('"""')}`,
  `        ${S('SELECT p.id, p.name, … , c.id, c.name FROM pet p')}`,
  `        ${S('JOIN owner o ON p.owner_id = o.id JOIN city c ON o.city_id = c.id')}`,
  `        ${S('WHERE p.id > ? ORDER BY p.id')}`,
  `        ${S('LIMIT %d"""')}.${F('formatted')}(PAGE_SIZE))) {  ${C('// literal LIMIT: PostgreSQL settles on a cached plan')}`,
  `    ps.${F('setLong')}(${N('1')}, cursor);`,
  `    ${C('// execute and map each row into Pet, Owner and City by hand')}`,
  `}`,
].join('\n');
const CODE_KEYSET_HIBERNATE = [
  `${C('// The HQL limit clause inlines the constant page size, so PostgreSQL caches the generic plan;')}`,
  `${C('// setMaxResults would bind it and force a fresh planning pass on every call.')}`,
  `${K('return')} sessionFactory.${F('fromSession')}(session -> session`,
  `        .${F('createSelectionQuery')}(`,
  `                ${S('"from Pet p join fetch p.owner o join fetch o.city where p.id > :cursor order by p.id limit 20"')},`,
  `                ${T('Pet')}.${K('class')})`,
  `        .${F('setParameter')}(${S('"cursor"')}, cursor)`,
  `        .${F('getResultList')}());`,
].join('\n');
const CODE_KEYSET_JOOQ = [
  `${K('return')} ctx.${F('select')}(${T('PET')}.ID, ${T('PET')}.NAME, ${T('PET')}.BIRTH_DATE, ${T('PET')}.TYPE_ID,`,
  `                ${F('row')}(${T('OWNER')}.ID, … , ${F('row')}(${T('CITY')}.ID, ${T('CITY')}.NAME).${F('mapping')}(${T('City')}::new)).${F('mapping')}(${T('Owner')}::new))`,
  `        .${F('from')}(${T('PET')}).${F('join')}(${T('OWNER')}).${F('on')}(…).${F('join')}(${T('CITY')}).${F('on')}(…)`,
  `        .${F('orderBy')}(${T('PET')}.ID).${F('seek')}(cursor)`,
  `        .${F('limit')}(${F('inline')}(PAGE_SIZE))  ${C('// inlined constant: PostgreSQL caches the generic plan')}`,
  `        .${F('fetch')}(${T('Records')}.${F('mapping')}(${T('Pet')}::new));`,
].join('\n');
const CODE_KEYSET_EXPOSED = [
  `${F('transaction')}(database) {`,
  `    (${T('Pets')} ${F('innerJoin')} ${T('Owners')} ${F('innerJoin')} ${T('Cities')})`,
  `        .${F('selectAll')}()`,
  `        .${F('where')} { ${T('Pets')}.id ${F('greater')} cursor }`,
  `        .${F('orderBy')}(${T('Pets')}.id)`,
  `        .${F('limit')}(PAGE_SIZE)`,
  `        .${F('map')} { it.${F('toPet')}() }`,
  `}`,
].join('\n');
const CODE_KEYSET_EXPOSED_DAO = [
  `${F('transaction')}(database) {`,
  `    ${T('PetDao')}.${F('find')} { ${T('Pets')}.id ${F('greater')} cursor }`,
  `        .${F('orderBy')}(${T('Pets')}.id to ${T('SortOrder')}.ASC)`,
  `        .${F('limit')}(PAGE_SIZE)`,
  `        .${F('with')}(${T('PetDao')}::owner, ${T('OwnerDao')}::city)  ${C('// eager-loads in batched queries')}`,
  `        .${F('map')} { it.${F('toPet')}() }`,
  `}`,
].join('\n');
const CODE_KEYSET_KTORM = [
  `database.${F('sequenceOf')}(${T('Pets')})`,
  `    .${F('filter')} { it.id ${F('greater')} cursor }`,
  `    .${F('sortedBy')} { it.id }`,
  `    .${F('take')}(PAGE_SIZE)`,
  `    .${F('toList')}()  ${C('// reference bindings join owner and city')}`,
].join('\n');
const CODE_KEYSET_JIMMER = [
  `${K('static')} ${K('final')} ${T('Fetcher')}&lt;${T('Pet')}&gt; PET_WITH_OWNER = ${T('Fetchers')}.PET_FETCHER.${F('allScalarFields')}().${F('type')}()`,
  `    .${F('owner')}(${T('ReferenceFetchType')}.JOIN_ALWAYS, ${T('Fetchers')}.OWNER_FETCHER.${F('allScalarFields')}()`,
  `        .${F('city')}(${T('ReferenceFetchType')}.JOIN_ALWAYS, ${T('Fetchers')}.CITY_FETCHER.${F('allScalarFields')}()));`,
  ``,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `    .${F('where')}(table.${F('id')}().${F('gt')}(cursor))`,
  `    .${F('orderBy')}(table.${F('id')}().${F('asc')}())`,
  `    .${F('select')}(table.${F('fetch')}(PET_WITH_OWNER))`,
  `    .${F('limit')}(PAGE_SIZE)`,
  `    .${F('execute')}();`,
].join('\n');
const SQL_KEYSET_JIMMER = [
  `${QK('SELECT')} p.id, p.name, p.birth_date, p.type_id,`,
  `       o.id, o.first_name, o.last_name, o.address, o.telephone, c.id, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id  ${QC('-- JOIN_ALWAYS joins the references')}`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} p.id > ${QQ('?')}`,
  `${QK('ORDER BY')} p.id`,
  `${QK('LIMIT')} ${QQ('?')}  ${QC('-- bound page size')}`,
].join('\n');

// ---- Dynamic query ----

const CODE_DYNAMIC = [
  `${K('var')} query = pets.${F('select')}(${T('PetRow')}::${K('class')}) { ${S('"${Pet_.name}, ${Pet_.owner.lastName}, ${Pet_.owner.city.name}"')} }`,
  `    .${F('where')}(${T('Pet_')}.owner.city.id ${F('eq')} filter.cityId)`,
  `${K('if')} (filter.byDate) query = query.${F('where')}(${T('Pet_')}.birthDate ${F('greaterEq')} filter.minBirthDate)`,
  `${K('if')} (filter.byType) query = query.${F('where')}(${T('Pet_')}.type.id ${F('eq')} filter.typeId)`,
  `${K('return')} query.resultList`,
].join('\n');
const SQL_DYNAMIC = [
  `${QK('SELECT')} p.name, o.last_name, c.name`,
  `${QK('FROM')} pet p`,
  `${QK('INNER JOIN')} owner o ${QK('ON')} p.owner_id = o.id`,
  `${QK('INNER JOIN')} city c ${QK('ON')} o.city_id = c.id`,
  `${QK('WHERE')} o.city_id = ${QQ('?')} ${QK('AND')} p.birth_date >= ${QQ('?')} ${QK('AND')} p.type_id = ${QQ('?')}`,
  `${QC('-- the optional predicates appear only when the filter sets them')}`,
].join('\n');
const CODE_DYNAMIC_JDBC = [
  `${K('var')} sql = ${K('new')} ${T('StringBuilder')}(${S('"SELECT p.name, o.last_name, c.name FROM pet p JOIN … WHERE o.city_id = ?"')});`,
  `${K('if')} (filter.${F('byDate')}()) sql.${F('append')}(${S('" AND p.birth_date >= ?"')});`,
  `${K('if')} (filter.${F('byType')}()) sql.${F('append')}(${S('" AND p.type_id = ?"')});`,
  `${C('// bind the parameters in the same order the string grew, then map each row')}`,
].join('\n');
const CODE_DYNAMIC_HIBERNATE = [
  `${K('var')} hql = ${K('new')} ${T('StringBuilder')}(${S('"select p.name, o.lastName, c.name from Pet p join p.owner o join o.city c where o.city.id = :cityId"')});`,
  `${K('if')} (filter.${F('byDate')}()) hql.${F('append')}(${S('" and p.birthDate >= :minDate"')});`,
  `${K('if')} (filter.${F('byType')}()) hql.${F('append')}(${S('" and p.type.id = :typeId"')});`,
  `${C('// create the query, set the parameters that are present, getResultList()')}`,
].join('\n');
const CODE_DYNAMIC_JOOQ = [
  `${T('Condition')} condition = ${T('OWNER')}.CITY_ID.${F('eq')}(filter.${F('cityId')}());`,
  `${K('if')} (filter.${F('byDate')}()) condition = condition.${F('and')}(${T('PET')}.BIRTH_DATE.${F('ge')}(filter.${F('minBirthDate')}()));`,
  `${K('if')} (filter.${F('byType')}()) condition = condition.${F('and')}(${T('PET')}.TYPE_ID.${F('eq')}(filter.${F('typeId')}()));`,
  `${K('return')} ctx.${F('select')}(${T('PET')}.NAME, ${T('OWNER')}.LAST_NAME, ${T('CITY')}.NAME)`,
  `        .${F('from')}(${T('PET')}).${F('join')}(${T('OWNER')}).${F('on')}(…).${F('join')}(${T('CITY')}).${F('on')}(…)`,
  `        .${F('where')}(condition)`,
  `        .${F('fetch')}(${T('Records')}.${F('mapping')}(${T('PetRow')}::new));`,
].join('\n');
const CODE_DYNAMIC_EXPOSED = [
  `${K('val')} query = (${T('Pets')} ${F('innerJoin')} ${T('Owners')} ${F('innerJoin')} ${T('Cities')})`,
  `    .${F('select')}(${T('Pets')}.name, ${T('Owners')}.lastName, ${T('Cities')}.name)`,
  `    .where { ${T('Owners')}.cityId ${F('eq')} filter.cityId }`,
  `${K('if')} (filter.byDate) query.${F('andWhere')} { ${T('Pets')}.birthDate ${F('greaterEq')} filter.minBirthDate }`,
  `${K('if')} (filter.byType) query.${F('andWhere')} { ${T('Pets')}.typeId ${F('eq')} filter.typeId }`,
  `query.${F('map')} { ${T('PetRow')}(it[${T('Pets')}.name], it[${T('Owners')}.lastName], it[${T('Cities')}.name]) }`,
].join('\n');
const CODE_DYNAMIC_EXPOSED_DAO = [
  `${C('// The DAO layer drops to the DSL for flat rows, as DAO applications do;')}`,
  `${C('// the implementation is the one of Exposed.')}`,
].join('\n');
const CODE_DYNAMIC_KTORM = [
  `database.${F('from')}(${T('Pets')}).${F('innerJoin')}(${T('Owners')}, on = …).${F('innerJoin')}(${T('Cities')}, on = …)`,
  `    .${F('select')}(${T('Pets')}.name, ${T('Owners')}.lastName, ${T('Cities')}.name)`,
  `    .${F('whereWithConditions')} {`,
  `        it += ${T('Owners')}.cityId ${F('eq')} filter.cityId`,
  `        ${K('if')} (filter.byDate) it += ${T('Pets')}.birthDate ${F('greaterEq')} filter.minBirthDate`,
  `        ${K('if')} (filter.byType) it += ${T('Pets')}.typeId ${F('eq')} filter.typeId`,
  `    }`,
  `    .${F('map')} { ${T('PetRow')}(it[${T('Pets')}.name]!!, it[${T('Owners')}.lastName]!!, it[${T('Cities')}.name]!!) }`,
].join('\n');
const CODE_DYNAMIC_JIMMER = [
  `${C('// Jimmer ignores null predicates, its idiom for dynamic queries.')}`,
  `${K('return')} sqlClient.${F('createQuery')}(table)`,
  `        .${F('where')}(table.${F('owner')}().${F('city')}().${F('id')}().${F('eq')}(filter.${F('cityId')}()))`,
  `        .${F('where')}(filter.${F('byDate')}() ? table.${F('birthDate')}().${F('ge')}(filter.${F('minBirthDate')}()) : ${K('null')})`,
  `        .${F('where')}(filter.${F('byType')}() ? table.${F('type')}().${F('id')}().${F('eq')}(filter.${F('typeId')}()) : ${K('null')})`,
  `        .${F('select')}(table.${F('name')}(), table.${F('owner')}().${F('lastName')}(), table.${F('owner')}().${F('city')}().${F('name')}())`,
  `        .${F('execute')}();`,
].join('\n');

// ---- Create then amend ----

const CODE_MULTI = [
  `${K('return')} ${F('transactionBlocking')} {`,
  `    ${K('val')} visit = ${T('Visit')}(pet = ${F('refById')}&lt;${T('Pet')}&gt;(petId), visitDate = date, description = text)`,
  `    ${K('val')} id = visits.${F('insertAndFetchId')}(visit)`,
  `    visits.${F('update')}(visit.${F('copy')}(id = id, description = ${S('"${visit.description} (rechecked)"')}))`,
  `    id`,
  `}`,
].join('\n');
const SQL_MULTI = [
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')})`,
  `${QK('RETURNING')} id`,
  ``,
  `${QK('UPDATE')} visit`,
  `${QK('SET')} pet_id = ${QQ('?')}, visit_date = ${QQ('?')}, description = ${QQ('?')}  ${QC('-- the full row: Visit declares no field-level update tracking')}`,
  `${QK('WHERE')} id = ${QQ('?')}`,
].join('\n');
const SQL_MULTI_AMEND = [
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')})  ${QC('-- the generated key comes back through RETURNING')}`,
  ``,
  `${QK('UPDATE')} visit`,
  `${QK('SET')} description = ${QQ('?')}  ${QC('-- only the amended column is written')}`,
  `${QK('WHERE')} id = ${QQ('?')}`,
].join('\n');
const SQL_MULTI_HIBERNATE = [
  `${QK('SELECT')} nextval('visit_seq')  ${QC('-- at most once per 50 inserts: the pooled optimizer allocates client-side')}`,
  ``,
  `${QK('INSERT INTO')} visit (description, pet_id, visit_date, id)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')}, ${QQ('?')})  ${QC('-- id assigned client-side')}`,
  ``,
  `${QK('UPDATE')} visit`,
  `${QK('SET')} description = ${QQ('?')}, pet_id = ${QQ('?')}, visit_date = ${QQ('?')}  ${QC('-- dirty checking writes the full row: Visit has no @DynamicUpdate')}`,
  `${QK('WHERE')} id = ${QQ('?')}`,
].join('\n');
const CODE_MULTI_JDBC = [
  `${K('try')} (${K('var')} insert = connection.${F('prepareStatement')}(`,
  `        ${S('"INSERT INTO visit (pet_id, visit_date, description) VALUES (?, ?, ?)"')},`,
  `        ${T('Statement')}.RETURN_GENERATED_KEYS)) {`,
  `    ${C('// bind, executeUpdate, read the key from getGeneratedKeys()')}`,
  `}`,
  `${K('try')} (${K('var')} update = connection.${F('prepareStatement')}(${S('"UPDATE visit SET description = ? WHERE id = ?"')})) {`,
  `    ${C('// bind the amended description and the key, executeUpdate, commit')}`,
  `}`,
].join('\n');
const CODE_MULTI_HIBERNATE = [
  `${K('return')} sessionFactory.${F('fromTransaction')}(session -> {`,
  `    ${T('Visit')} visit = ${K('new')} ${T('Visit')}(session.${F('getReference')}(${T('Pet')}.${K('class')}, petId), date, text);`,
  `    session.${F('persist')}(visit);`,
  `    session.${F('flush')}();`,
  `    ${C('// the persisted instance is managed; amend it and let dirty checking flush')}`,
  `    visit.${F('setDescription')}(visit.${F('getDescription')}() + ${S('" (rechecked)"')});`,
  `    ${K('return')} visit.${F('getId')}();`,
  `});`,
].join('\n');
const CODE_MULTI_JOOQ = [
  `${T('Long')} id = c.${F('insertInto')}(${T('VISIT')}, ${T('VISIT')}.PET_ID, ${T('VISIT')}.VISIT_DATE, ${T('VISIT')}.DESCRIPTION)`,
  `        .${F('values')}(petId, date, text)`,
  `        .${F('returning')}(${T('VISIT')}.ID).${F('fetchOne')}().${F('getId')}();`,
  `c.${F('update')}(${T('VISIT')})`,
  `        .${F('set')}(${T('VISIT')}.DESCRIPTION, text + ${S('" (rechecked)"')})`,
  `        .${F('where')}(${T('VISIT')}.ID.${F('eq')}(id))`,
  `        .${F('execute')}();`,
].join('\n');
const CODE_MULTI_EXPOSED = [
  `${K('val')} inserted = ${T('Visits')}.${F('insert')} {`,
  `    it[${T('Visits')}.petId] = petId; it[${T('Visits')}.visitDate] = date; it[${T('Visits')}.description] = text`,
  `}`,
  `${K('val')} id = inserted[${T('Visits')}.id]  ${C('// the insert result carries the generated id')}`,
  `${T('Visits')}.${F('update')}({ ${T('Visits')}.id ${F('eq')} id }) { it[${T('Visits')}.description] = ${S('"$text (rechecked)"')} }`,
].join('\n');
const CODE_MULTI_EXPOSED_DAO = [
  `${K('val')} dao = ${T('VisitDao')}.${F('new')} { petId = …; visitDate = date; description = text }`,
  `${K('val')} id = dao.id.value  ${C('// reading the id forces the pending insert to flush')}`,
  `dao.description = dao.description + ${S('" (rechecked)"')}`,
].join('\n');
const CODE_MULTI_KTORM = [
  `${K('val')} visit = ${T('Visit')} { petId = pid; visitDate = date; description = text }`,
  `database.${F('sequenceOf')}(${T('Visits')}).${F('add')}(visit)  ${C('// populates the generated id')}`,
  `visit.description = ${S('"${visit.description} (rechecked)"')}`,
  `visit.${F('flushChanges')}()`,
].join('\n');
const CODE_MULTI_JIMMER = [
  `${K('return')} sqlClient.${F('transaction')}(() -> {`,
  `    ${T('Visit')} saved = sqlClient.${F('saveCommand')}(visit)`,
  `        .${F('setMode')}(${T('SaveMode')}.INSERT_ONLY).${F('execute')}().${F('getModifiedEntity')}();`,
  `    sqlClient.${F('saveCommand')}(${T('Immutables')}.${F('createVisit')}(draft -> {`,
  `        draft.${F('setId')}(saved.${F('id')}());`,
  `        draft.${F('setDescription')}(saved.${F('description')}() + ${S('" (rechecked)"')});`,
  `    })).${F('setMode')}(${T('SaveMode')}.UPDATE_ONLY).${F('execute')}();`,
  `    ${K('return')} saved.${F('id')}();`,
  `});`,
].join('\n');

// ---- Graph insert ----

const CODE_GINSERT = [
  `${K('val')} visits = graphs.${F('map')} { g ->`,
  `    ${K('val')} owner = ${T('Owner')}(firstName = …, lastName = …, address = …, telephone = …,`,
  `                      city = ${T('City')}(id = g.cityId, name = ${S('""')}))`,
  `    ${K('val')} pet = ${T('Pet')}(name = …, birthDate = …, type = ${F('refById')}&lt;${T('PetType')}&gt;(g.typeId), owner = owner)`,
  `    ${T('Visit')}(pet = ${T('Ref')}.${F('of')}(pet), visitDate = …, description = …)`,
  `}`,
  `${C('// Only the visits are passed: the write set discovers the unsaved pets and owners through the')}`,
  `${C('// refs, writes one multi-row statement per type per dependency level and propagates the keys.')}`,
  `${K('return')} ${F('transactionBlocking')} { orm.${F('writeSet')}().${F('insertAndFetchIds')}(visits) }`,
].join('\n');
const SQL_GINSERT = [
  `${QK('INSERT INTO')} owner (first_name, last_name, address, telephone, city_id)`,
  `${QK('VALUES')} (${QQ('?')}, ${QQ('?')}, ${QQ('?')}, ${QQ('?')}, ${QQ('?')}), …  ${QC('-- 20 value rows')}`,
  `${QK('RETURNING')} ${QQ('"id"')}`,
  ``,
  `${QK('INSERT INTO')} pet (name, birth_date, type_id, owner_id) ${QK('VALUES')} …, ${QK('RETURNING')} ${QQ('"id"')}`,
  `${QK('INSERT INTO')} visit (pet_id, visit_date, description) ${QK('VALUES')} …, ${QK('RETURNING')} ${QQ('"id"')}`,
  `${QC('-- no re-read: the workload returns the generated visit ids')}`,
].join('\n');
const CODE_GINSERT_JDBC = [
  `${T('List')}&lt;${T('Long')}&gt; ownerIds = ${F('multiRowInsertReturningKeys')}(connection, ${S('"owner"')}, …);`,
  `${T('List')}&lt;${T('Long')}&gt; petIds   = ${F('multiRowInsertReturningKeys')}(connection, ${S('"pet"')}, …);   ${C('// threads ownerIds')}`,
  `${T('List')}&lt;${T('Long')}&gt; visitIds = ${F('multiRowInsertReturningKeys')}(connection, ${S('"visit"')}, …); ${C('// threads petIds')}`,
  `${C('// each level is one INSERT … VALUES (…),(…) RETURNING id; the caller orders the levels')}`,
].join('\n');
const CODE_GINSERT_HIBERNATE = [
  `${K('for')} (${K('var')} g : graphs) {`,
  `    ${T('Owner')} owner = ${K('new')} ${T('Owner')}(…, session.${F('getReference')}(${T('City')}.${K('class')}, g.${F('cityId')}()));`,
  `    ${T('Pet')} pet = ${K('new')} ${T('Pet')}(…, owner); owner.${F('getPets')}().${F('add')}(pet);`,
  `    ${T('Visit')} visit = ${K('new')} ${T('Visit')}(pet, …); pet.${F('getVisits')}().${F('add')}(visit);`,
  `    ${C('// cascade persist walks owner -> pets -> visits, ordering and batching the inserts')}`,
  `    session.${F('persist')}(owner);`,
  `}`,
  `session.${F('flush')}();`,
].join('\n');
const SQL_GINSERT_HIBERNATE = [
  `${QK('SELECT')} nextval('owner_seq')  ${QC('-- pooled sequences allocate the ids client-side')}`,
  ``,
  `${QK('INSERT INTO')} owner (…, id) ${QK('VALUES')} (${QQ('?')}, …)  ${QC('-- batched x20 per type, ordered by')}`,
  `${QC('-- ORDER_INSERTS: owners, then pets, then visits')}`,
].join('\n');
const CODE_GINSERT_JOOQ = [
  `${T('List')}&lt;${T('Long')}&gt; ownerIds = c.${F('insertInto')}(${T('OWNER')}, ${T('OWNER')}.FIRST_NAME, …)`,
  `        .${F('valuesOfRows')}(graphs.${F('stream')}().${F('map')}(g -> ${F('row')}(…)).${F('toList')}())`,
  `        .${F('returning')}(${T('OWNER')}.ID).${F('fetch')}(${T('OWNER')}.ID);`,
  `${C('// same shape for pets (threading ownerIds) and visits (threading petIds):')}`,
  `${C('// three multi-row INSERT … RETURNING statements, ordered by the caller')}`,
].join('\n');
const CODE_GINSERT_EXPOSED = [
  `${K('val')} ownerIds = ${T('Owners')}.${F('batchInsert')}(graphs, useMultiRowValues = ${K('true')}) { g ->`,
  `    ${K('this')}[${T('Owners')}.firstName] = …; ${K('this')}[${T('Owners')}.cityId] = g.cityId`,
  `}.${F('map')} { it[${T('Owners')}.id] }`,
  `${C('// same shape for pets (threading ownerIds) and visits (threading petIds)')}`,
].join('\n');
const CODE_GINSERT_EXPOSED_DAO = [
  `${C('// Identical to Exposed: three batchInsert calls,')}`,
  `${C('// with the generated keys threaded between the levels.')}`,
].join('\n');
const CODE_GINSERT_KTORM = [
  `${C('// bulkInsertReturning (ktorm-support-postgresql): one multi-row INSERT … RETURNING per level.')}`,
  `${K('val')} ownerIds = database.${F('bulkInsertReturning')}(${T('Owners')}, ${T('Owners')}.id) {`,
  `    ${K('for')} (g ${K('in')} graphs) { ${F('item')} { ${F('set')}(it.firstName, …); ${F('set')}(it.cityId, g.cityId) } }`,
  `}`,
  `${C('// same shape for pets (threading ownerIds) and visits (threading petIds)')}`,
].join('\n');
const SQL_GINSERT_JIMMER = [
  `${QK('INSERT INTO')} owner (…) ${QK('VALUES')} (${QQ('?')}, …) ${QK('RETURNING')} id  ${QC('-- one row per statement,')}`,
  `${QK('INSERT INTO')} pet (…) ${QK('VALUES')} (${QQ('?')}, …) ${QK('RETURNING')} id  ${QC('-- one JDBC batch of 20 per level')}`,
  `${QK('INSERT INTO')} visit (…) ${QK('VALUES')} (${QQ('?')}, …) ${QK('RETURNING')} id`,
].join('\n');
const CODE_GINSERT_JIMMER = [
  `${K('for')} (${K('var')} g : graphs) {`,
  `    ${T('Owner')} owner = ${T('Immutables')}.${F('createOwner')}(draft -> { …; draft.${F('setCity')}(${F('makeIdOnly')}(${T('City')}.${K('class')}, g.${F('cityId')}())); });`,
  `    ${T('Pet')} pet = ${T('Immutables')}.${F('createPet')}(draft -> { …; draft.${F('setOwner')}(owner); });`,
  `    visits.${F('add')}(${T('Immutables')}.${F('createVisit')}(draft -> { draft.${F('setPet')}(pet); … }));`,
  `}`,
  `${C('// one save command: the unsaved owners and pets are written first, one batch per type')}`,
  `sqlClient.${F('saveEntitiesCommand')}(visits)`,
  `    .${F('setMode')}(${T('SaveMode')}.INSERT_ONLY)`,
  `    .${F('setAssociatedModeAll')}(${T('AssociatedSaveMode')}.APPEND)`,
  `    .${F('execute')}();`,
].join('\n');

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
  objectGraph: 'object graph', batchInsert: 'batch insert', updateById: 'update',
  multiStatement: 'multi-stmt', graphInsert: 'graph insert',
};

function lineChartHtml() {
  const W = 1000, H = 470, m = {t: 18, r: 118, b: 54, l: 44};
  const pw = W - m.l - m.r, ph = H - m.t - m.b;
  const yMin = 0.8, yMax = 3.5;
  const y = (v) => m.t + ph - ((Math.min(v, yMax) - yMin) / (yMax - yMin)) * ph;
  const ratio = (w, lib) => w.results[lib][0] / w.results.jdbc[0];
  // The x-axis opens with the primary key lookup, every application's entry point, then sorts
  // the rest by the field's worst multiple so the envelope opens toward the right: the harder
  // the workload, the further the field drifts from JDBC. The three join sizes travel as one
  // family (keyed by the family's worst multiple, ascending row count inside) so the hydration
  // ramp reads as one story and closes the chart. The per-workload cards above follow the same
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
    <svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Each framework's time as a multiple of the JDBC baseline across the twelve workloads">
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
  .bm-card:not(.bm-loc) .bm-note{font-size:10.5px}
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
  .bm-code{margin:12px 0}
  .bm-code .bm-code-body{margin:10px 18px 18px}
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

// One workload: Storm's implementation shows by default; the other six are a
// selector away and the SQL a toggle away, both living in the editor's own
// title bar, so a workload adds a single editor rather than extra panels or
// toggle links. Per-library SQL divergences ride on their variant.
function codeBlock({title, desc, file, storm, others, sql, sqlExtras}) {
  const divergent = new Map(sqlExtras || []);
  const variants = [
    {label: 'Storm', tag: 'Kotlin', code: storm, selected: true},
    ...others.map(({selected, ...v}) => (divergent.has(v.label) ? {...v, sql: divergent.get(v.label)} : v)),
  ];
  return `
  <details class="bm-details bm-code">
    <summary>${title}</summary>
    ${desc ? `<p class="bm-desc">${desc}</p>` : ''}
    <div class="bm-code-body">${editor({file, tag: 'Kotlin', sql, variants})}</div>
  </details>`;
}

function buildBody() {
  const charts = WORKLOADS.map(chartHtml).join('\n');
  return `
${navHtml('benchmarks')}

<div class="pagehero">
  <h1>Concise <span class="ol">by design.</span><br><span class="grad">Fast <span class="ol">by default.</span></span></h1>
  <p class="dek">Across twelve workloads Storm adds less than half the overhead of the next closest framework: 10% over hand-written JDBC on average, against 24%. Storm is in the leading group on eleven of the twelve workloads, and it needs the fewest lines of code for the same work.</p>
  <p class="dek">Eight implementations run against the same database with identical schema, data, and transaction boundaries. Every result includes a real TCP round trip, and the source behind every number is open for inspection.</p>
  <p class="bm-meta">PostgreSQL 17 over TCP · JMH · Storm 1.17.0 · measured 2026-12-24</p>

  <div class="bm-stats">
    <div class="bm-stat"><b>2x</b><span>less overhead than the next closest framework. Storm averages 10% over hand-written JDBC across the twelve workloads, the next closest 24%.</span></div>
    <div class="bm-stat"><b>11 <span class="ol">of 12</span></b><span>workloads on which Storm is in the leading group, within 3% of the fastest framework. No other framework is there on more than five.</span></div>
    <div class="bm-stat"><b>111 <span class="ol">lines</span></b><span>of query code for all twelve workloads, the fewest of the eight implementations. The next needs 125.</span></div>
  </div>
  ${stormFieldHtml('benchmarks')}
</div>

<div class="art art-wide">
  <h2>Performance results</h2>
  <p>The workloads cover common data-access paths: point reads, joined entity hydration, selected columns, keyset pagination, dynamic queries, batch and dependency-ordered writes, change-aware updates and one-to-many object graphs.</p>
  <p>Eight implementations, one database, one discipline: same schema, same data, same transaction boundaries, every score a real network round trip away from PostgreSQL. The chart plots every workload as a multiple of the hand-written JDBC baseline, so each line traces a framework's overhead across the twelve workloads. The chart opens with the primary key lookup and then orders the workloads by how far the field spreads from JDBC, keeping the three join sizes together, so overhead grows to the right and a flat line means the framework does not follow. Lower is faster; the dashed line is JDBC itself.</p>
  ${lineChartHtml()}
  <p class="bm-matrix-read">Storm is in the leading group, within 3% of the fastest framework, on eleven of the twelve workloads. No other framework is there on more than five. On three of them Storm is in front alone: the primary-key lookup, keyset pagination and the ten-row join. One workload clearly goes elsewhere: jOOQ takes the object graph with a single MULTISET JSON aggregate instead of repeated join rows, and Storm needs 30% more time there. Inside a leading group the frameworks are a few percent apart, and their order can change from one run to the next.</p>

  <p class="bm-matrix-read">Storm has no workload where it falls far behind. Its most expensive one, the dynamic query, costs 27% over hand-written JDBC. Every other framework has at least one workload that costs 87% or more, and for five of the six it is close to double or above.</p>

  <p class="bm-matrix-read">Hydration is where the field spreads furthest. On the thousand-row join Storm and Jimmer are level, 19% and 20% behind hand-written JDBC. The other frameworks are between 54% and 180% behind.</p>

  <p class="bm-matrix-read">On the writes the largest differences are in volume: Hibernate needs 1.6x as long as Storm for the batch insert and 1.4x as long for the graph insert.</p>

  <details class="bm-details">
    <summary>Per-workload charts: each framework's distance to the fastest, fork range on hover</summary>
    <p class="bm-desc">Compare within a chart; each chart is a same-session comparison. The percentage is each framework's distance to the fastest; gold marks the leading group, every framework within 3%. Where more than one framework is in it they read level rather than ranked, because the gap between them is smaller than the run-to-run noise. Hover a row for its fork range.</p>
    <div class="bm-grid">
${charts}
    </div>
  </details>

  <details class="bm-details" id="optimizations">
    <summary>Optimizations applied: each library's fastest documented setup</summary>
    <p class="bm-desc">Each library gets the most performant solution its ecosystem documents; every entry is documented, recommended by production guidance for that library, and free of semantic penalty for its workload (the full rules are under Methodology). Storm's row is listed for symmetry: it runs unconfigured, and its fast paths are defaults rather than settings.</p>
    <div class="bm-scroll"><table class="bm-facts">
    <thead><tr><th>Scope</th><th>Optimization</th><th>Effect</th></tr></thead>
    <tbody>
      <tr><td>Everyone</td><td>Sequence-fed primary keys on the insert-target tables</td><td>No library loses JDBC batching to an identity column; Hibernate's pooled generator (<code>allocationSize&nbsp;=&nbsp;50</code>) allocates ids client-side.</td></tr>
      <tr><td>Storm</td><td><code>@DynamicUpdate(FIELD)</code> on a purpose-built update shape</td><td>Writes only the changed column; the shape's lines count toward Storm's query LOC. Storm's only opt-in besides the PostgreSQL dialect module on the classpath; the multi-row RETURNING batches and the literal page size are default behavior.</td></tr>
      <tr><td>Hibernate</td><td><code>@DynamicUpdate</code> on the owner entity</td><td>Writes only the changed column.</td></tr>
      <tr><td>Hibernate</td><td>HQL <code>limit 20</code>, a literal</td><td>PostgreSQL caches the generic plan for the keyset join instead of replanning it on every call.</td></tr>
      <tr><td>jOOQ</td><td><code>limit(inline(20))</code></td><td>The same plan-cache effect on the keyset query.</td></tr>
      <tr><td>Exposed</td><td><code>batchInsert(…, useMultiRowValues&nbsp;=&nbsp;true)</code></td><td>One multi-row <code>INSERT … RETURNING</code> per batch; the default sends one statement per row in a JDBC batch.</td></tr>
      <tr><td>Ktorm</td><td><code>bulkInsertReturning</code> from <code>ktorm-support-postgresql</code></td><td>One multi-row <code>INSERT … RETURNING</code> per batch; core Ktorm would retrieve keys row by row.</td></tr>
      <tr><td>Jimmer</td><td><code>ReferenceFetchType.JOIN_ALWAYS</code> on the owner and city of a fetcher</td><td>The references come with the main query; the default loads each with a separate batched query.</td></tr>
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
      <tr><td>Create then amend</td><td>Storm and Hibernate write the full row, since Visit declares no field-level change tracking; the others write only the amended column.</td><td>Same statement count, wider UPDATE.</td></tr>
      <tr><td>Keyset, Ktorm</td><td><code>take(n)</code> has no literal form, so the page size stays a bind parameter.</td><td>PostgreSQL replans the three-table join on every call, a planning pass the literal-limit implementations skip.</td></tr>
      <tr><td>Joins and keyset, Exposed&nbsp;DAO</td><td>Its eager loading fetches associations in follow-up batched queries.</td><td>Extra round trips by design; query counts are listed with each workload.</td></tr>
      <tr><td>Batch insert, Hibernate</td><td>Ids are allocated client-side from the pooled sequence; no keys are requested from the driver.</td><td>About two <code>nextval</code> calls per hundred rows; the rows go out as one JDBC batch of single-row statements.</td></tr>
    </tbody>
  </table></div>
  </details>

  <h2>Code comparison</h2>
  <p>Numbers without code invite tuned-benchmark suspicion, so the counts below, and the workloads that follow, show exactly what each library runs, trimmed of harness plumbing. The full sources for all eight implementations are in the benchmark repository.</p>
  ${modelLocHtml()}
  ${locHtml()}
  <p class="bm-note">LOC is indicative, not conclusive: twelve workloads over a five-table schema is a small corpus, and a different application profile shifts the counts. It is presented as an illustration of these benchmark implementations, not as a universal measure of framework complexity.</p>

  <h2>Inspect each workload</h2>
  <p>Each workload shows Storm's implementation. Pick another library from the selector to compare it, or toggle <i>Show SQL</i> for the exact statement on the wire.</p>

  ${codeBlock({
    title: 'The model',
    file: 'Entities.kt',
    desc: `Storm's model is plain data classes. Nullability, keys and relations live in the type: <code>@FK val owner: Owner</code> hydrates through a join, <code>Ref&lt;PetType&gt;</code> stays a lazy reference until asked. No proxies, no session lifecycle, nothing to configure. Compare it against the JPA entities, table objects and interfaces the other libraries declare for the same five tables.`,
    storm: CODE_ENTITIES,
    others: [
      {label: 'JDBC', file: 'Models.java', tag: 'Java', code: CODE_MODEL_JDBC, selected: true},
      {label: 'Hibernate', file: 'Entities.java', tag: 'Java', code: CODE_MODEL_HIBERNATE},
      {label: 'Hibernate with Lombok', file: 'Entities.java', tag: 'Java', code: CODE_MODEL_HIBERNATE_LOMBOK},
      {label: 'jOOQ', file: 'Models.java', tag: 'Java', code: CODE_MODEL_JOOQ},
      {label: 'Exposed', file: 'Tables.kt', tag: 'Kotlin', code: CODE_MODEL_EXPOSED},
      {label: 'Exposed DAO', file: 'Entities.kt', tag: 'Kotlin', code: CODE_MODEL_EXPOSED_DAO},
      {label: 'Ktorm', file: 'Tables.kt', tag: 'Kotlin', code: CODE_MODEL_KTORM},
      {label: 'Jimmer', file: 'Entities.java', tag: 'Java', code: CODE_MODEL_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Primary key lookup',
    file: 'singleRowById',
    desc: `Load one visit by its primary key: one query, one row, the purest round-trip test. The pet reference stays lazy for every implementation (a <code>Ref</code> in Storm, a proxy or plain id elsewhere), so no join runs and the wire round trip dominates the score. What separates libraries here is per-call machinery: building the statement, binding one value and mapping one row.`,
    storm: CODE_SINGLE,
    sql: SQL_SINGLE,
    sqlExtras: [['Ktorm', SQL_SINGLE_KTORM]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_SINGLE_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_SINGLE_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_SINGLE_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_SINGLE_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_SINGLE_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_SINGLE_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_SINGLE_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Selected columns',
    file: 'selectedColumns',
    desc: 'A template picks three columns across the graph; the metamodel keeps every path compile-checked.',
    storm: CODE_COLUMNS,
    sql: SQL_COLUMNS,
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_COLUMNS_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_COLUMNS_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_COLUMNS_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_COLUMNS_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_COLUMNS_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_COLUMNS_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_COLUMNS_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Create then amend',
    file: 'multiStatement',
    desc: `One transaction, two dependent statements: insert a visit, then amend it using the generated key. Storm returns the key from the insert and updates a <code>copy</code> of the immutable record; the entity libraries amend a managed instance and let change tracking write it.`,
    storm: CODE_MULTI,
    sql: SQL_MULTI,
    sqlExtras: [['JDBC', SQL_MULTI_AMEND], ['Hibernate', SQL_MULTI_HIBERNATE], ['jOOQ', SQL_MULTI_AMEND], ['Exposed', SQL_MULTI_AMEND], ['Exposed DAO', SQL_MULTI_AMEND], ['Ktorm', SQL_MULTI_AMEND], ['Jimmer', SQL_MULTI_AMEND]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_MULTI_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_MULTI_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_MULTI_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_MULTI_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_MULTI_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_MULTI_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_MULTI_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Read, modify, update',
    file: 'updateById',
    desc: `Storm's regular <code>Owner</code> is an aggregate: reading one loads its city through a join. Every other library declares that association lazy and reads the owner row alone, so to keep the read side of this workload identical for everyone, the benchmark uses a dedicated shape of the same table where city stays a lazy <code>Ref</code>. That shape is one record; declaring it is Storm's equivalent of the <code>FetchType.LAZY</code> the others put on their entities, and its ten lines are counted against Storm in the Queries LOC table above. On the write side, <code>@DynamicUpdate(FIELD)</code> writes only the column that changed. Entities are immutable; an update is a <code>copy</code>.`,
    storm: CODE_UPDATE,
    sql: SQL_UPDATE,
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_UPDATE_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_UPDATE_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_UPDATE_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_UPDATE_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_UPDATE_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_UPDATE_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_UPDATE_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Dynamic query',
    file: 'dynamic',
    desc: `A filtered search assembled at runtime from optional predicates. Storm adds a type-safe <code>where</code> per filter and keeps the result a flat row type. JDBC and Hibernate grow the query string; jOOQ, Exposed, Ktorm and Jimmer compose typed conditions of their own. The SQL carries only the predicates that are active.`,
    storm: CODE_DYNAMIC,
    sql: SQL_DYNAMIC,
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_DYNAMIC_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_DYNAMIC_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_DYNAMIC_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_DYNAMIC_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_DYNAMIC_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_DYNAMIC_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_DYNAMIC_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Graph insert',
    file: 'graphInsert',
    desc: `Twenty owner-to-pet-to-visit graphs written in one transaction, generated keys propagated from parent to child. Storm receives only the visits: the write set discovers the unsaved pets and owners through the refs, orders the dependency levels and writes one multi-row statement per type. The workload returns the generated visit ids, the contract of a create endpoint. Hibernate and Jimmer order the levels too; in the other implementations the caller does.`,
    storm: CODE_GINSERT,
    sql: SQL_GINSERT,
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_GINSERT_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_GINSERT_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_GINSERT_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_GINSERT_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_GINSERT_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_GINSERT_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_GINSERT_JIMMER},
    ],
    sqlExtras: [['Hibernate', SQL_GINSERT_HIBERNATE], ['Jimmer', SQL_GINSERT_JIMMER]],
  })}

  ${codeBlock({
    title: 'Object graph',
    file: 'objectGraph',
    desc: `Load the owners of a city, each with their list of pets. Storm reads a view of the owner that holds the pets as a list: one statement reads the owners with their city, and a second reads the pets of all of them at once. The JDBC baseline does the same by hand. Exposed DAO and Jimmer also load the pets in a follow-up batched query. Exposed and Ktorm run one three-table join and group the rows in memory. jOOQ nests the pets server-side with <code>MULTISET</code>, and Hibernate returns each owner of its <code>join fetch</code> once.`,
    storm: CODE_GRAPH_STORM,
    sql: SQL_GRAPH,
    sqlExtras: [['Hibernate', SQL_GRAPH_HIBERNATE], ['jOOQ', SQL_GRAPH_JOOQ], ['Exposed', SQL_GRAPH_EXPOSED], ['Exposed DAO', SQL_GRAPH_EXPOSED_DAO], ['Ktorm', SQL_GRAPH_KTORM], ['Jimmer', SQL_GRAPH_JIMMER]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_GRAPH_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_GRAPH_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_GRAPH_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_GRAPH_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_GRAPH_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_GRAPH_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_GRAPH_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Many-to-many',
    file: 'manyToMany',
    desc: `Load the fifty vets of a city, each with their list of specialties. A table of its own, <code>vet_specialty</code>, connects the two, and a vet has none to three specialties. Each listing shows how the library maps the relationship, and then the query. In Storm the list of the view goes through that table, and it is read in the statement of the vets because the lists are short and the vets few. Hibernate fetches the collection with a left join. Exposed, Ktorm and the JDBC baseline read one left join over the three tables and group the rows in memory. jOOQ nests the specialties with <code>MULTISET</code>. Exposed DAO and Jimmer load the specialties in a follow-up batched query. This workload has no measurement on this page yet.`,
    storm: CODE_M2M_STORM,
    sql: SQL_M2M,
    sqlExtras: [['JDBC', SQL_M2M_JDBC], ['Hibernate', SQL_M2M_HIBERNATE], ['jOOQ', SQL_M2M_JOOQ], ['Exposed', SQL_M2M_EXPOSED], ['Exposed DAO', SQL_M2M_EXPOSED_DAO], ['Ktorm', SQL_M2M_KTORM], ['Jimmer', SQL_M2M_JIMMER]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_M2M_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_M2M_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_M2M_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_M2M_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_M2M_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_M2M_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_M2M_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Batch insert',
    file: 'batchInsert',
    desc: `Insert one hundred visits in a transaction and return their generated keys. Storm emits a single multi-row <code>INSERT</code> carrying all hundred rows and reads the keys from its <code>RETURNING</code> clause; jOOQ builds the same statement with <code>valuesOfRows</code>, Exposed with the <code>useMultiRowValues</code> option of <code>batchInsert</code>, and Ktorm with <code>bulkInsertReturning</code> from its PostgreSQL support module. Exposed DAO and Jimmer read the keys back from a JDBC batch of single-row statements, and Hibernate assigns its ids client-side from the pooled sequence and batches the same way, asking for no keys back.`,
    storm: CODE_BATCH,
    sql: SQL_BATCH,
    sqlExtras: [['Hibernate', SQL_BATCH_HIBERNATE], ['Exposed DAO', SQL_BATCH_EXPOSED_DAO], ['Jimmer', SQL_BATCH_JIMMER]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_BATCH_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_BATCH_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_BATCH_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_BATCH_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_BATCH_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_BATCH_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_BATCH_JIMMER},
    ],
  })}

  ${codeBlock({
    title: 'Keyset pagination',
    file: 'keyset',
    desc: `One page of twenty rows through seek pagination: filter past the cursor, order by the key, stop after a page. Storm's <code>scroll</code> terminal fetches one extra row to detect whether a next page exists, and inlines the page size as a literal. That literal matters more than it looks: the execution plan is the same either way, but when the page size arrives as a bind parameter PostgreSQL never adopts a cached generic plan and replans the three-table join on every call, which costs about as much as executing it. Every implementation that can express a literal page size does: Storm and JDBC by construction, Exposed's <code>limit</code>, Hibernate's HQL <code>limit</code> clause, jOOQ's <code>DSL.inline</code>. Ktorm's <code>take</code> has no literal form and pays that planning pass, Jimmer's <code>limit</code> binds the page size too, and Exposed DAO loads owner and city in follow-up batched queries, paying round trips instead.`,
    storm: CODE_KEYSET,
    sql: SQL_KEYSET,
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_KEYSET_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_KEYSET_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_KEYSET_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_KEYSET_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_KEYSET_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_KEYSET_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_KEYSET_JIMMER},
    ],
    sqlExtras: [['JDBC', SQL_KEYSET_PLAIN], ['Hibernate', SQL_KEYSET_HIBERNATE], ['jOOQ', SQL_KEYSET_JOOQ], ['Exposed', SQL_KEYSET_PLAIN], ['Exposed DAO', SQL_KEYSET_EXPOSED_DAO], ['Ktorm', SQL_KEYSET_KTORM], ['Jimmer', SQL_KEYSET_JIMMER]],
  })}

  ${codeBlock({
    title: 'Three-table join',
    file: 'joinWithMapping',
    desc: `No fetch joins to spell out and no N+1 to dodge: the entity graph declares what a Pet is, so selecting pets hydrates owner and city from one query. When reading the three sizes, note that the bound range predicate races PostgreSQL's plan-cache decision, which follows the bind values: 10-row spans keep every implementation on per-call custom planning, while 100-row spans sit at the custom-versus-generic cost crossover and can settle either way per statement, which is why the 100-row column carries a plan-regime component on top of framework overhead (a baseline faster at 100 rows than at 10 is the cached-plan signature). The 1,000-row join, where the regimes converge, is the cleanest read of per-row mapping cost.`,
    storm: CODE_JOIN,
    sql: SQL_JOIN,
    sqlExtras: [['Exposed DAO', SQL_JOIN_EXPOSED_DAO], ['Ktorm', SQL_JOIN_KTORM], ['Jimmer', SQL_JOIN_JIMMER]],
    others: [
      {label: 'JDBC', tag: 'Java', code: CODE_JOIN_JDBC, selected: true},
      {label: 'Hibernate', tag: 'Java', code: CODE_JOIN_HIBERNATE},
      {label: 'jOOQ', tag: 'Java', code: CODE_JOIN_JOOQ},
      {label: 'Exposed', tag: 'Kotlin', code: CODE_JOIN_EXPOSED},
      {label: 'Exposed DAO', tag: 'Kotlin', code: CODE_JOIN_EXPOSED_DAO},
      {label: 'Ktorm', tag: 'Kotlin', code: CODE_JOIN_KTORM},
      {label: 'Jimmer', tag: 'Java', code: CODE_JOIN_JIMMER},
    ],
  })}

  <h2>Methodology and reproduction</h2>

  <div class="bm-limits">
    <h3>Scope and limitations</h3>
    <p>These benchmarks measure single-threaded operation latency on PostgreSQL. They do not measure application throughput, connection-pool contention, startup time, memory use, native-image performance or behaviour on other databases.</p>
  </div>

  <p>Every rule below is enforced by the harness code, not just described here.</p>
  <ul>
    <li><b>Real round trips.</b> One tuned PostgreSQL 17 container, reached over TCP. On the published runner the bare <code>SELECT 1</code> baseline measured about 120 µs, and every score includes it. That compresses relative differences; the mapping-heavy workloads are where library differences show.</li>
    <li><b>JMH, properly.</b> Five forks, five 3-second measurement iterations after warmup, single thread: latency, not throughput. Each figure is the median of the five forks, with the fork range, fastest to slowest, in brackets alongside. The median is robust to a fork drawing an unlucky GC, scheduling or JIT profile, and does not reward implementations whose forks vary more; the raw per-fork data is committed with each run, so any other estimator can be recomputed from the same artifacts. Sanity checks run every workload once per trial and verify row counts before anything is timed.</li>
    <li><b>Same work for everyone.</b> Identical schema and data, identical transaction boundaries on writes, and update values derived from the value just read, so change-detecting libraries can never silently skip a write. On the update workload every implementation reads a lazy association shape and issues a single UPDATE.</li>
    <li><b>The fastest documented setup for everyone.</b> Each library runs the most performant solution its ecosystem documents: its own modules and configuration are allowed, the benchmark code stays within its API, and the JDBC driver and database run stock for everyone, so the suite measures the ORM rather than driver tuning. Every optimization must be documented, recommended by production guidance, and free of semantic penalty for its workload; best practice takes precedence over raw speed. Each application is tracked in <a href="#optimizations">the optimizations table</a>.</li>
    <li><b>Extra shapes count as query code.</b> A library may define a purpose-built entity shape for a workload on top of its regular entity for that type, held to the same bar as any optimization: documented features, recommended practice, no semantic penalty. Because such a shape exists to speed a query, its lines count toward the query comparison rather than the model comparison.</li>
    <li><b>Rows are the unit of comparison.</b> Libraries within one chart ran in the same session under the same conditions. Comparing across charts, or treating values as absolute costs, carries environment drift that comparing within a chart does not.</li>
  </ul>

  <p>Versions: Storm 1.17.0, Hibernate 7.4.18, jOOQ 3.21.10, Exposed 1.6.2, Ktorm 4.2.1, Jimmer 0.12.6, PostgreSQL 17, JDK 21.</p>

  <h3>Reproducing these numbers</h3>
  <p>The published figures come from the repository's <code>benchmark</code> GitHub Actions workflow on a GitHub-hosted dedicated runner (dedicated, 4 vCPU, 16 GB, Ubuntu 26.04), which builds Storm from source at the commit stated with each run, executes the full suite against PostgreSQL 17 in Docker, and uploads the results as an artifact. The raw per-fork JMH data, the merged tables and a metadata file recording the exact versions, runner and JMH configuration are committed under <code>results/</code> in the repository, so every published number can be recomputed from its artifacts. The figures on this page are those of <a class="tlink" href="https://github.com/storm-orm/storm-benchmarks/tree/main/results/2026-12-24" target="_blank" rel="noopener">the run of 2026-12-24</a>.</p>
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
