import React from 'react';
import {
  TutorialPage, navHtml, FOOT_HTML, editor,
  K, T, S, C, F, N, A, P, QK, QQ, QC, javaSnippet,
} from '../../components/tutorial/tutorialTheme';
import JAVA from '../../../../storm-java/src/test/java/st/orm/tutorial/json/JsonColumns.java?raw';

// Tutorial: JSON columns. Storm-way how-to; content verified against
// docs/json.md (@Json fields, complex types, converter selection per field)
// and docs/projections.md (projections with lists).

const TITLE = 'JSON Columns in Relational Entities';
const DESC =
  'Map document-shaped fields inside relational entities with @Json: maps, ' +
  'lists and structured objects are serialized on write and read back typed, ' +
  'and rows with a table of their own are read as a projection with a list.';

const CODE_JSON_BASIC = [
  C('// @Json maps a field onto a JSON column\n'),
  K('data class '), T('Owner'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(' = '), N('0'), P(',\n'),
  P('    '), K('val '), P('firstName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('lastName: '), T('String'), P(',\n'),
  P('    '), A('@Json'), P(' '), K('val '), P('preferences: '), T('Map'), P('<'), T('String'), P(', '), T('String'), P('>,\n'),
  P(') : '), T('Entity'), P('<'), T('Int'), P('>\n\n'),
  C('// Written as JSON, read back as a Map\n'),
  K('val '), P('owner = orm '), K('insert '), T('Owner'), P('(\n'),
  P('    firstName = '), S('"Betty"'), P(',\n'),
  P('    lastName = '), S('"Davis"'), P(',\n'),
  P('    preferences = '), F('mapOf'), P('('), S('"reminders"'), P(' '), K('to'), P(' '), S('"email"'), P(', '), S('"locale"'), P(' '), K('to'), P(' '), S('"en"'), P('),\n'),
  P(')'),
].join('');

const CODE_JSON_COMPLEX = [
  C('// A structured object with a fixed shape and no table of its own\n'),
  A('@Serializable'), P('   '), C('// for kotlinx.serialization; Jackson needs no annotation\n'),
  K('data class '), T('Diet'), P('(\n'),
  P('    '), K('val '), P('food: '), T('String'), P(',\n'),
  P('    '), K('val '), P('gramsPerDay: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('allergies: '), T('List'), P('<'), T('String'), P('>,\n'),
  P(')\n\n'),
  K('data class '), T('Pet'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(' = '), N('0'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), A('@FK'), P(' '), K('val '), P('owner: '), T('Owner'), P(',\n'),
  P('    '), A('@Json'), P(' '), K('val '), P('diet: '), T('Diet'), P(',\n'),
  P(') : '), T('Entity'), P('<'), T('Int'), P('>'),
].join('');

const CODE_ROWS = [
  C('// Owners with their pets, which have a table of their own\n'),
  A('@ProjectionOf'), P('('), T('Owner'), P('::'), K('class'), P(')\n'),
  K('data class '), T('OwnerView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('firstName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('pets: '), T('List'), P('<'), T('PetView'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  C('// The diet is read as it is on Pet, from the JSON column\n'),
  A('@ProjectionOf'), P('('), T('Pet'), P('::'), K('class'), P(')\n'),
  K('data class '), T('PetView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('diet: '), T('Diet'), P(',\n'),
  P('    '), K('val '), P('owner: '), T('Ref'), P('<'), T('Owner'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  K('val '), P('owners = orm.'), F('projection'), P('('), T('OwnerView'), P('::'), K('class'), P(').'), F('findAll'), P('()'),
].join('');

const SQL_ROWS = [
  QC('-- one statement for the owners, one for the pets of all of them'), '\n',
  QK('SELECT'), ' ov.id, ov.first_name\n',
  QK('FROM'), ' owner ov\n\n',
  QK('SELECT'), ' pv.id, pv.name, pv.diet, pv.owner_id\n',
  QK('FROM'), ' pet pv\n',
  QK('WHERE'), ' pv.owner_id ', QK('IN'), ' (', QQ('?'), ', ', QQ('?'), ', ', QQ('?'), ')\n',
  QK('ORDER BY'), ' pv.id',
].join('');

const BODY = `
${navHtml('tutorials')}

<div class="art">
  <div class="crumbs"><a href="/tutorials/">Tutorials</a><span class="sep">/</span>JSON columns</div>
  <h1>JSON columns in <span class="grad">relational entities</span></h1>
  <p class="dek">Some data is document-shaped: preferences, diets, snapshots. Mark the field <code>@Json</code> and Storm writes it to a JSON column and reads it back into the typed field.</p>
  <div class="meta"><span>Series · The Storm way</span><span>4 min read</span><span class="only-kotlin">Kotlin</span><span class="only-java">Java</span></div>

  <h2><span class="hno">01</span>The task</h2>
  <p>Store owner preferences and a pet's diet without a table for each, and read every owner with their pets.</p>

  <h2><span class="hno">02</span>Maps and collections</h2>
  <p>Add the JSON module for your serializer: <code>storm-kotlinx-serialization</code>, or <code>storm-jackson2</code> or <code>storm-jackson3</code>. Storm detects it at runtime. Then annotate the field:</p>
  ${editor({file: 'Owner.kt', tag: 'Kotlin · Storm', code: CODE_JSON_BASIC,
    java: {file: 'Owner.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'basic') + '\n\n' + javaSnippet(JAVA, 'basic-use')}})}
  <p>With kotlinx.serialization and Jackson both on the classpath, the converter is chosen per field: kotlinx.serialization converts a type it has a serializer for, Jackson the rest. Classpath order plays no part.</p>

  <h2><span class="hno">03</span>Structured objects</h2>
  <p>A JSON field can also hold a domain object with a fixed shape that does not need a table of its own. It keeps its type on both ends:</p>
  ${editor({file: 'Pet.kt', tag: 'Kotlin · Storm', code: CODE_JSON_COMPLEX,
    java: {file: 'Pet.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'complex')}})}
  <p>Reading ignores a property the class does not declare. <code>@Json(failOnUnknown = true)</code> refuses such a document instead.</p>

  <h2><span class="hno">04</span>Children are rows, not JSON</h2>
  <p>JSON is for data without a table of its own. Pets have one, so an owner with their pets is not a job for a JSON column or a JSON aggregate. Declare the shape to read as projections, and Storm fills the list from the rows:</p>
  ${editor({file: 'OwnerView.kt', tag: 'Kotlin · Storm', code: CODE_ROWS, sql: SQL_ROWS,
    java: {file: 'OwnerView.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'rows') + '\n\n' + javaSnippet(JAVA, 'rows-use')}})}
  <p>An owner without pets has an empty list, and the number of statements does not grow with the number of owners. The diet needs no <code>@Json</code> here: the projection takes the conversion from <code>Pet</code>. See <a class="tlink" href="/docs/projections#projection-with-lists">One-to-Many and Many-to-Many</a>.</p>
  <p>A JSON aggregate remains useful for values that a query collects across several tables, such as the names of all pets in a city. The <a class="tlink" href="/docs/json#json-aggregation">JSON docs</a> show one.</p>

  <h2><span class="hno">05</span>Keep going</h2>
  <p>The reference documentation covers the mechanics in depth:</p>
  <div class="refs">
    <a href="/docs/json">JSON</a>
    <a href="/docs/projections">Projections</a>
    <a href="/docs/serialization">Serialization</a>
    <a href="/docs/converters">Converters</a>
  </div>
  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="https://github.com/storm-orm/storm-framework" target="_blank" rel="noopener" class="btn">Star on GitHub</a>
  </div>
</div>

${FOOT_HTML}
`;

export default function JsonColumnsTutorial() {
  return <TutorialPage title={TITLE} description={DESC} slug="json-columns" body={BODY} />;
}
