import React from 'react';
import {
  TutorialPage, navHtml, FOOT_HTML, editor,
  K, T, S, C, F, N, A, P, QK, QQ, QC, javaSnippet,
} from '../../components/tutorial/tutorialTheme';
import JAVA from '../../../../storm-java/src/test/java/st/orm/tutorial/projections/Projections.java?raw';

// Tutorial: Projection, a read-only type over a database view, an entity in
// another shape or a SQL query. Custom per-query result shapes are covered in the
// query-results and sql-templates tutorials instead.

// Examples of other libraries in Java. They are not compiled with the Storm examples.
const JAVA_JPA_IMMUTABLE = `// An entity over a view, read-only through a Hibernate annotation
@Entity
@Immutable
@Table(name = "owner_address_view")
class OwnerAddressView {
    @Id Integer id;
    String fullName = "";
    String address = "";
    String city = "";
    // getters
}`;


const TITLE = 'Projections: Your Data in the Shape a Read Needs';
const DESC =
  'A Storm projection is a read-only type over a database view, an entity or a ' +
  'SQL query, with typed predicates and lists of children. In JPA the ' +
  'same job falls to Hibernate annotations on entities and Spring Data projections.';

const CODE_JPA_IMMUTABLE = [
  C('// An entity over a view, read-only through a Hibernate annotation\n'),
  A('@Entity'), P('\n'),
  A('@Immutable'), P('\n'),
  A('@Table'), P('(name = '), S('"owner_address_view"'), P(')\n'),
  K('class '), T('OwnerAddressView'), P('(\n'),
  P('    '), A('@Id'), P(' '), K('var '), P('id: '), T('Int'), P('? = '), K('null'), P(',\n'),
  P('    '), K('var '), P('fullName: '), T('String'), P(' = '), S('""'), P(',\n'),
  P('    '), K('var '), P('address: '), T('String'), P(' = '), S('""'), P(',\n'),
  P('    '), K('var '), P('city: '), T('String'), P(' = '), S('""'), P(',\n'),
  P(')'),
].join('');

const CODE_STORM_SUBSET = [
  C('// Three columns of the Owner entity, read-only\n'),
  A('@ProjectionOf'), P('('), T('Owner'), P('::'), K('class'), P(')\n'),
  K('data class '), T('OwnerSummary'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('firstName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('lastName: '), T('String'), P(',\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>'),
].join('');

const CODE_STORM_VIEW = [
  C('// The class name maps to the view: OwnerAddressView -> owner_address_view\n'),
  K('data class '), T('OwnerAddressView'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('fullName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('address: '), T('String'), P(',\n'),
  P('    '), K('val '), P('city: '), T('String'), P(',\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  K('val '), P('inMadison = orm.'), F('projection'), P('('), T('OwnerAddressView'), P('::'), K('class'), P(')\n'),
  P('    .'), F('findAll'), P('('), T('OwnerAddressView_'), P('.city '), K('eq'), P(' '), S('"Madison"'), P(')'),
].join('');

const SQL_STORM_VIEW = [
  QK('SELECT'), ' oav.id, oav.full_name, oav.address, oav.city\n',
  QK('FROM'), ' owner_address_view oav\n',
  QK('WHERE'), ' oav.city = ', QQ('?'),
].join('');

const CODE_STORM_QUERY = [
  C('// From the projection, with its own fields\n'),
  K('val '), P('summaries = orm.'), F('projection'), P('('), T('OwnerSummary'), P('::'), K('class'), P(')\n\n'),
  K('val '), P('all = summaries.'), F('findAll'), P('()\n'),
  K('val '), P('smiths = summaries.'), F('findAll'), P('('), T('OwnerSummary_'), P('.lastName '), K('eq'), P(' '), S('"Smith"'), P(')\n\n'),
  C('// From the entity, with every field of Owner\n'),
  K('val '), P('inMadison = orm.'), F('entity'), P('('), T('Owner'), P('::'), K('class'), P(').'), F('select'), P('('), T('OwnerSummary'), P('::'), K('class'), P(')\n'),
  P('    .'), F('where'), P('('), T('Owner_'), P('.city '), K('eq'), P(' '), S('"Madison"'), P(')\n'),
  P('    .resultList'),
].join('');

const SQL_STORM_QUERY = [
  QC('-- all: the projection\'s columns only'), '\n',
  QK('SELECT'), ' os.id, os.first_name, os.last_name\n',
  QK('FROM'), ' owner os\n\n',
  QC('-- smiths'), '\n',
  QK('SELECT'), ' os.id, os.first_name, os.last_name\n',
  QK('FROM'), ' owner os\n',
  QK('WHERE'), ' os.last_name = ', QQ('?'), '\n\n',
  QC('-- inMadison'), '\n',
  QK('SELECT'), ' o.id, o.first_name, o.last_name\n',
  QK('FROM'), ' owner o\n',
  QK('WHERE'), ' o.city = ', QQ('?'),
].join('');

const CODE_STORM_NESTED = [
  A('@ProjectionOf'), P('('), T('Pet'), P('::'), K('class'), P(')\n'),
  K('data class '), T('PetWithOwner'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('owner: '), T('OwnerSummary'), P(',   '), C('// a projection inside a projection\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  C('// The predicate follows the path to the owner\n'),
  K('val '), P('smithsPets = orm.'), F('projection'), P('('), T('PetWithOwner'), P('::'), K('class'), P(')\n'),
  P('    .'), F('findAll'), P('('), T('PetWithOwner_'), P('.owner.lastName '), K('eq'), P(' '), S('"Smith"'), P(')'),
].join('');

const SQL_STORM_NESTED = [
  QC('-- the nested projection is joined into the same statement'), '\n',
  QK('SELECT'), ' pwo.id, pwo.name, pwo.owner_id, os.first_name, os.last_name\n',
  QK('FROM'), ' pet pwo\n',
  QK('INNER JOIN'), ' owner os ', QK('ON'), ' pwo.owner_id = os.id\n',
  QK('WHERE'), ' os.last_name = ', QQ('?'),
].join('');

const CODE_STORM_ROW = [
  C('// One flat row, with columns of the owner\n'),
  A('@ProjectionOf'), P('('), T('Pet'), P('::'), K('class'), P(')\n'),
  K('data class '), T('PetRow'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), A('@Projected'), P('('), S('"owner.lastName"'), P(') '), K('val '), P('ownerLastName: '), T('String'), P(',\n'),
  P('    '), A('@Projected'), P('('), S('"owner.city"'), P(') '), K('val '), P('ownerCity: '), T('String'), P(',\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  K('val '), P('rows = orm.'), F('projection'), P('('), T('PetRow'), P('::'), K('class'), P(').'), F('findAll'), P('('), T('PetRow_'), P('.ownerLastName '), K('eq'), P(' '), S('"Smith"'), P(')'),
].join('');

const SQL_STORM_ROW = [
  QC('-- the owner is joined for its two columns alone'), '\n',
  QK('SELECT'), ' p.id, p.name, o.last_name, o.city\n',
  QK('FROM'), ' pet p\n',
  QK('INNER JOIN'), ' owner o ', QK('ON'), ' p.owner_id = o.id\n',
  QK('WHERE'), ' o.last_name = ', QQ('?'),
].join('');

const CODE_STORM_LIST = [
  A('@ProjectionOf'), P('('), T('Owner'), P('::'), K('class'), P(')\n'),
  K('data class '), T('OwnerView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('lastName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('pets: '), T('List'), P('<'), T('PetView'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  A('@ProjectionOf'), P('('), T('Pet'), P('::'), K('class'), P(')\n'),
  K('data class '), T('PetView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('owner: '), T('Ref'), P('<'), T('Owner'), P('>,   '), C('// the key of the owner, without a join\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  K('val '), P('owners = orm.'), F('projection'), P('('), T('OwnerView'), P('::'), K('class'), P(').'), F('findAll'), P('()'),
].join('');

const SQL_STORM_LIST = [
  QC('-- one statement for the owners, one for the pets of all of them'), '\n',
  QK('SELECT'), ' ov.id, ov.last_name\n',
  QK('FROM'), ' owner ov\n\n',
  QK('SELECT'), ' pv.id, pv.name, pv.owner_id\n',
  QK('FROM'), ' pet pv\n',
  QK('WHERE'), ' pv.owner_id ', QK('IN'), ' (', QQ('?'), ', ', QQ('?'), ', ', QQ('?'), ')\n',
  QK('ORDER BY'), ' pv.id',
].join('');

const CODE_STORM_PQ = [
  A('@ProjectionQuery'), P('('), S('"""\n    SELECT o.id, o.first_name, o.last_name, COUNT(p.id) AS pet_count\n    FROM owner o\n    LEFT JOIN pet p ON p.owner_id = o.id\n    GROUP BY o.id, o.first_name, o.last_name\n"""'), P(')\n'),
  K('data class '), T('OwnerWithPetCount'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('firstName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('lastName: '), T('String'), P(',\n'),
  P('    '), K('val '), P('petCount: '), T('Int'), P(',\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  C('// A typed predicate on the aggregate\n'),
  K('val '), P('ownersWithThreePets = orm.'), F('projection'), P('('), T('OwnerWithPetCount'), P('::'), K('class'), P(')\n'),
  P('    .'), F('findAll'), P('('), T('OwnerWithPetCount_'), P('.petCount '), K('greaterEq'), P(' '), N('3'), P(')'),
].join('');

const SQL_STORM_PQ = [
  QC('-- the projection query is the derived table; the predicate applies on top'), '\n',
  QK('SELECT'), ' owpc.id, owpc.first_name, owpc.last_name, owpc.pet_count\n',
  QK('FROM'), ' (\n',
  '    ', QK('SELECT'), ' o.id, o.first_name, o.last_name, ', QK('COUNT'), '(p.id) ', QK('AS'), ' pet_count\n',
  '    ', QK('FROM'), ' owner o\n',
  '    ', QK('LEFT JOIN'), ' pet p ', QK('ON'), ' p.owner_id = o.id\n',
  '    ', QK('GROUP BY'), ' o.id, o.first_name, o.last_name\n',
  ') owpc\n',
  QK('WHERE'), ' owpc.pet_count >= ', QQ('?'),
].join('');

const BODY = `
${navHtml('tutorials')}

<div class="art">
  <div class="crumbs"><a href="/tutorials/">Tutorials</a><span class="sep">/</span>Projections</div>
  <h1>Projections: your data in <span class="grad">the shape a read needs</span></h1>
  <p class="dek">An entity maps a table. A Storm projection is read-only: it maps a database view, or it reads an entity in another shape, with some of the columns, related records and lists of children. It can read a SQL query as well.</p>
  <div class="meta"><span>Series · JPA to Storm</span><span>6 min read</span><span class="only-kotlin">Kotlin</span><span class="only-java">Java</span></div>

  <h2><span class="hno">01</span>The task</h2>
  <p>A reporting screen reads a database view the DBA maintains. An owners list reads three columns of a wide <code>owner</code> table. An owner page shows the names of the pets. A dashboard lists owners with their number of pets. None of them writes.</p>

  <h2><span class="hno">02</span>The JPA way</h2>
  <p>JPA's mapped type is the entity, and an entity is read-write. Hibernate's <code>@Immutable</code> marks one read-only, which is the usual mapping for a view:</p>
  ${editor({file: 'OwnerAddressView.kt', tag: 'Kotlin · JPA', code: CODE_JPA_IMMUTABLE,
    java: {file: 'OwnerAddressView.java', tag: 'Java · JPA', source: JAVA_JPA_IMMUTABLE}})}
  <p><code>@Immutable</code> is Hibernate's, not JPA's. Hibernate does not write changes to such an entity, and its instances are still managed by the persistence context. A Spring Data repository over it offers <code>save()</code> unless you declare a narrower one with only the find methods. For a subset of a table, Spring Data's interface and class projections shape the result of a repository method. For a type backed by SQL, Hibernate has <code>@Subselect</code>.</p>

  <h2><span class="hno">03</span>The Storm way: a view</h2>
  <p>Storm has a type for it. An <code>Entity</code> maps a table, and is there to read and to write. A <code>Projection</code> is read-only, and maps a view the same way:</p>
  ${editor({file: 'OwnerAddressView.kt', tag: 'Kotlin · Storm', code: CODE_STORM_VIEW, sql: SQL_STORM_VIEW,
    java: {file: 'OwnerAddressView.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'view') + '\n\n' + javaSnippet(JAVA, 'view-query')}})}
  <p>The repository of a projection has the read API of an entity's repository and no <code>insert</code>, <code>update</code> or <code>remove</code>, so a write does not compile. A view with another name than the class takes <code>@DbTable</code>: see <a class="tlink" href="/docs/projections#mapping-to-custom-tables">Mapping to Custom Tables</a>.</p>

  <h2><span class="hno">04</span>Another shape of an entity</h2>
  <p>A view has to be created in the database, and kept in step with its tables. To read an entity in another shape, you do not need one. A projection with <code>@ProjectionOf</code> names the entity and the fields to read, and nothing is created in the database:</p>
  ${editor({file: 'OwnerSummary.kt', tag: 'Kotlin · Storm', code: CODE_STORM_SUBSET,
    java: {file: 'OwnerSummary.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'subset')}})}
  <p><code>@ProjectionOf</code> names the entity, and the mapping stays there. The table, the column names, the converters and the keys come from <code>Owner</code>, so a renamed column is changed in one place and <code>@PK</code> and <code>@FK</code> are not repeated. A component that <code>Owner</code> does not have is a compile error.</p>
  <p>A projection is still a second type for the same table. Start with the entity, and add a projection where a read needs another shape, or where the width of the entity shows in the slow statement log or the performance log.</p>
  <p>A query can start from the projection, which is the shortest form and takes the fields the projection has. Start from the entity where a condition needs a column that the projection leaves out, such as the city here:</p>
  ${editor({file: 'OwnerService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_QUERY, sql: SQL_STORM_QUERY,
    java: {file: 'OwnerService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'query')}})}
  <p>The results are immutable <span class="only-kotlin">data classes</span><span class="only-java">records</span>, not proxies, and <code>OwnerSummary_.lastName</code> is a path in the generated metamodel. In an application, the queries of an owner fit in one <code>OwnerRepository</code>, whichever type they return. See <a class="tlink" href="/docs/projections#in-the-repository-of-the-entity">In the Repository of the Entity</a>.</p>

  <h2><span class="hno">05</span>Relationships and lists</h2>
  <p>Each projection chooses how it reads a foreign key: as the whole entity, as a narrower projection, or as a <code>Ref</code> that holds the key alone. Here a pet brings the three columns of <code>OwnerSummary</code>. Storm joins them into the same statement, and a predicate follows the path:</p>
  ${editor({file: 'PetWithOwner.kt', tag: 'Kotlin · Storm', code: CODE_STORM_NESTED, sql: SQL_STORM_NESTED,
    java: {file: 'PetWithOwner.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'nested') + '\n\n' + javaSnippet(JAVA, 'nested-query')}})}
  <p>Within one query, equal owner rows hydrate into one <code>OwnerSummary</code> instance, so a thousand pets of fifty owners hold fifty owner objects. The <a class="tlink" href="/tutorials/n-plus-one">N+1 tutorial</a> shows the same sharing for entities.</p>
  <p><code>PetWithOwner</code> suits code that treats the owner as one thing. A line of a table on a screen, or of an export, needs a flat row. <code>@Projected</code> names the path to a column of a related row, the same path a query takes on the metamodel:</p>
  ${editor({file: 'PetRow.kt', tag: 'Kotlin · Storm', code: CODE_STORM_ROW, sql: SQL_STORM_ROW,
    java: {file: 'PetRow.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'row') + '\n\n' + javaSnippet(JAVA, 'row-query')}})}
  <p>A path that leads nowhere, or to another type, is an error at compile time or at startup, so a renamed field is found before a query runs. See <a class="tlink" href="/docs/projections#columns-of-other-tables">Columns of Other Tables</a>.</p>
  <p>A <code>List</code> holds the rows that refer to the projection, connected by the foreign key that <code>Pet</code> declares. The owner holds the pets as a list, and a pet holds its owner as a <code>Ref</code>, so the owner is not read again for every pet:</p>
  ${editor({file: 'OwnerView.kt', tag: 'Kotlin · Storm', code: CODE_STORM_LIST, sql: SQL_STORM_LIST,
    java: {file: 'OwnerView.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'list') + '\n\n' + javaSnippet(JAVA, 'list-use')}})}
  <p>An owner without pets has an empty list, and the number of statements does not grow with the number of owners. The same <code>PetView</code> serves a page about one pet, which knows the owner by the <code>Ref</code>. Where the element does not refer back, as the roles of a user, the list holds the entity: <code>List&lt;Role&gt;</code>. The next tutorial, <a class="tlink" href="/tutorials/mapped-collections">one-to-many and many-to-many</a>, says which type to choose for each relationship, and compares this with <code>@OneToMany</code>.</p>
  <p>A few reusable classes go a long way: the entity for every write and most reads, and at most one projection per entity, such as <code>OwnerView</code>, with the lists that nearly every reader needs. Name another projection after what it adds, as in <code>PetWithOwner</code>, and add it only when a read shows the need. See <a class="tlink" href="/docs/projections#one-projection-per-entity">One Projection per Entity</a>.</p>

  <h2><span class="hno">06</span>SQL of your own</h2>
  <p><code>@ProjectionQuery</code> backs a projection with SQL of its own. Storm reads that SQL as a derived table, so a typed predicate applies to its columns, the aggregate included. At startup the database checks the SQL, and Storm checks that it returns a column for each field:</p>
  ${editor({file: 'OwnerWithPetCount.kt', tag: 'Kotlin · Storm', code: CODE_STORM_PQ, sql: SQL_STORM_PQ,
    java: {file: 'OwnerWithPetCount.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'projection-query') + '\n\n' + javaSnippet(JAVA, 'projection-query-use')}})}
  <div class="note">For a computed result that serves one query, a plain <span class="only-kotlin">data class</span><span class="only-java">record</span> is enough: see <a href="/tutorials/query-results">Typed query results</a> for mapping by position, and <a href="/tutorials/sql-templates">SQL templates</a> for shapes inside full SQL.</div>

  <h2><span class="hno">07</span>Side by side</h2>
  <table class="cmp">
    <tr><th></th><th>JPA with Hibernate</th><th>Storm</th></tr>
    <tr><td>Read-only type</td><td>An entity with Hibernate's <code>@Immutable</code></td><td><code>Projection</code>: its repository has no write methods</td></tr>
    <tr><td>Database view</td><td>An entity mapped over the view</td><td>A projection named after the view</td></tr>
    <tr><td>Subset of a table</td><td>An interface or class projection per repository method</td><td>A projection with <code>@ProjectionOf</code></td></tr>
    <tr><td>Columns of several tables in one row</td><td>A constructor expression in JPQL, or an interface projection</td><td><code>@Projected</code> with the path to the column</td></tr>
    <tr><td>A row with its children</td><td>The entity with its collection, or a DTO filled in code</td><td>A projection with a <code>List</code></td></tr>
    <tr><td>A type backed by SQL</td><td>Hibernate's <code>@Subselect</code></td><td><code>@ProjectionQuery</code>, checked at startup and filtered as a derived table</td></tr>
    <tr><td>Instances</td><td>Managed entities, or projection proxies</td><td>Immutable <span class="only-kotlin">data classes</span><span class="only-java">records</span></td></tr>
  </table>

  <h2><span class="hno">08</span>Keep going</h2>
  <p>The reference documentation covers the mechanics in depth:</p>
  <div class="refs">
    <a href="/docs/projections">Projections</a>
    <a href="/docs/repositories">Repositories</a>
    <a href="/docs/serialization">Serialization</a>
    <a href="/docs/metamodel">Metamodel</a>
  </div>
  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="https://github.com/storm-orm/storm-framework" target="_blank" rel="noopener" class="btn">Star on GitHub</a>
  </div>
</div>

${FOOT_HTML}
`;

export default function ProjectionsTutorial() {
  return <TutorialPage title={TITLE} description={DESC} slug="projections" body={BODY} />;
}
