import React from 'react';
import {
  TutorialPage, navHtml, FOOT_HTML, editor,
  K, T, S, C, F, N, A, P, QK, QQ, QC, javaSnippet,
} from '../../components/tutorial/tutorialTheme';
import JAVA from '../../../../storm-java/src/test/java/st/orm/tutorial/results/QueryResults.java?raw';

// Tutorial: typed results for a query that computes something, JPA vs Storm. A
// computed result is a plain data class mapped by position. The columns of an
// entity in another shape are a projection, with a tutorial of their own:
// projections.js.

// Examples of other libraries in Java. They are not compiled with the Storm examples.
const JAVA_JPA_CONSTRUCTOR = `record CityCount(String city, long owners) {}

interface OwnerRepository extends JpaRepository<Owner, Integer> {

    // A JPQL constructor expression names the class in the query
    @Query("""
        SELECT new com.acme.owners.CityCount(c.name, COUNT(o))
        FROM Owner o JOIN o.address.city c
        WHERE c.name LIKE :prefix
        GROUP BY c.name""")
    List<CityCount> countByCity(String prefix);
}`;

const JAVA_JPA_INTERFACE = `// Interface-based projection: Spring Data implements it with a proxy
interface VisitCount {
    String getPetName();
    long getVisits();
}

interface PetRepository extends JpaRepository<Pet, Integer> {

    // The aliases match the properties of the interface
    @Query(nativeQuery = true, value = """
        SELECT p.name AS petName, COUNT(v.id) AS visits
        FROM pet p
        JOIN visit v ON v.pet_id = p.id
        WHERE v.visit_date >= :since
        GROUP BY p.name""")
    List<VisitCount> countVisits(LocalDate since);
}`;

const TITLE = 'Typed Query Results: JPA vs Storm';
const DESC =
  'A count per city is not a part of any entity. Spring Data JPA takes such a result ' +
  'with an interface projection or a constructor expression. In Storm, any data class ' +
  'whose constructor matches the selected columns takes it.';

const CODE_JPA_CONSTRUCTOR = [
  K('data class '), T('CityCount'), P('('), K('val '), P('city: '), T('String'), P(', '), K('val '), P('owners: '), T('Long'), P(')\n\n'),
  K('interface '), T('OwnerRepository'), P(' : '), T('JpaRepository'), P('<'), T('Owner'), P(', '), T('Int'), P('> {\n\n'),
  C('    // A JPQL constructor expression names the class in the query\n'),
  P('    '), A('@Query'), P('('), S('"""\n'),
  S('        SELECT new com.acme.owners.CityCount(c.name, COUNT(o))\n'),
  S('        FROM Owner o JOIN o.address.city c\n'),
  S('        WHERE c.name LIKE :prefix\n'),
  S('        GROUP BY c.name"""'), P(')\n'),
  P('    '), K('fun '), F('countByCity'), P('(prefix: '), T('String'), P('): '), T('List'), P('<'), T('CityCount'), P('>\n'),
  P('}'),
].join('');

const CODE_JPA_INTERFACE = [
  C('// Interface-based projection: Spring Data implements it with a proxy\n'),
  K('interface '), T('VisitCount'), P(' {\n'),
  P('    '), K('val '), P('petName: '), T('String'), P('\n'),
  P('    '), K('val '), P('visits: '), T('Long'), P('\n'),
  P('}\n\n'),
  K('interface '), T('PetRepository'), P(' : '), T('JpaRepository'), P('<'), T('Pet'), P(', '), T('Int'), P('> {\n\n'),
  C('    // The aliases match the properties of the interface\n'),
  P('    '), A('@Query'), P('(nativeQuery = '), K('true'), P(', value = '), S('"""\n'),
  S('        SELECT p.name AS petName, COUNT(v.id) AS visits\n'),
  S('        FROM pet p\n'),
  S('        JOIN visit v ON v.pet_id = p.id\n'),
  S('        WHERE v.visit_date >= :since\n'),
  S('        GROUP BY p.name"""'), P(')\n'),
  P('    '), K('fun '), F('countVisits'), P('(since: '), T('LocalDate'), P('): '), T('List'), P('<'), T('VisitCount'), P('>\n'),
  P('}'),
].join('');

const CODE_STORM_BUILDER = [
  K('data class '), T('CityCount'), P('('), K('val '), P('city: '), T('City'), P(', '), K('val '), P('count: '), T('Long'), P(')\n\n'),
  K('val '), P('counts = orm.'), F('entity'), P('('), T('Owner'), P('::'), K('class'), P(')\n'),
  P('    .'), F('select'), P('('), T('CityCount'), P('::'), K('class'), P(') { '), S('"${City::class}, COUNT(*)"'), P(' }\n'),
  P('    .'), F('where'), P('('), T('Owner_'), P('.address.city.name '), K('like'), P(' '), S('"S%"'), P(')\n'),
  P('    .'), F('groupBy'), P('('), T('Owner_'), P('.address.city)\n'),
  P('    .resultList'),
].join('');

const SQL_STORM_BUILDER = [
  QC('-- the select clause is the template; the rest comes from the builder'), '\n',
  QK('SELECT'), ' c.id, c.name, c.population, ', QK('COUNT'), '(*)\n',
  QK('FROM'), ' owner o\n',
  QK('INNER JOIN'), ' city c ', QK('ON'), ' o.city_id = c.id\n',
  QK('WHERE'), ' c.name ', QK('LIKE'), ' ', QQ('?'), '\n',
  QK('GROUP BY'), ' c.id',
].join('');

const CODE_STORM_AGGREGATE = [
  K('data class '), T('VisitCount'), P('('), K('val '), P('petName: '), T('String'), P(', '), K('val '), P('visits: '), T('Long'), P(')\n\n'),
  K('val '), P('counts = orm.'), F('query'), P(' { '), S('"""'), P('\n'),
  P('    '), K('SELECT'), P(' p.name, COUNT(v.id)\n'),
  P('    '), K('FROM'), P(' pet p\n'),
  P('    '), K('JOIN'), P(' visit v '), K('ON'), P(' v.pet_id = p.id\n'),
  P('    '), K('WHERE'), P(' v.visit_date >= '), T('$since'), P('\n'),
  P('    '), K('GROUP BY'), P(' p.name\n'),
  S('"""'), P(' }.'), F('resultList'), P('<'), T('VisitCount'), P('>()'),
].join('');

const SQL_STORM_AGGREGATE = [
  QC('-- $since is a bind parameter'), '\n',
  QK('SELECT'), ' p.name, ', QK('COUNT'), '(v.id)\n',
  QK('FROM'), ' pet p\n',
  QK('JOIN'), ' visit v ', QK('ON'), ' v.pet_id = p.id\n',
  QK('WHERE'), ' v.visit_date >= ', QQ('?'), '\n',
  QK('GROUP BY'), ' p.name',
].join('');

const BODY = `
${navHtml('tutorials')}

<div class="art">
  <div class="crumbs"><a href="/tutorials/">Tutorials</a><span class="sep">/</span>Query results</div>
  <h1>Typed query results <span class="grad">without an entity</span></h1>
  <p class="dek">A report needs an aggregate, and an aggregate is not a part of any entity. Spring Data JPA shapes such a result with an interface projection or a constructor expression; in Storm any <span class="only-kotlin">data class</span><span class="only-java">record</span> with a matching constructor takes it.</p>
  <div class="meta"><span>Series · JPA to Storm</span><span>5 min read</span><span class="only-kotlin">Kotlin</span><span class="only-java">Java</span></div>

  <h2><span class="hno">01</span>The task</h2>
  <p>One report counts the owners per city, and another counts the visits per pet. Each wants a typed result without a mapping layer of its own.</p>
  <div class="note">An owners list with three of the columns, or an owner with a list of the pets, is a part of <code>Owner</code> in another shape. That is a projection, and the <a href="/tutorials/projections">projections tutorial</a> shows it.</div>

  <h2><span class="hno">02</span>The JPA way</h2>
  <p>Spring Data JPA offers two routes. A class, built by a JPQL constructor expression:</p>
  ${editor({file: 'OwnerRepository.kt', tag: 'Kotlin · JPA', code: CODE_JPA_CONSTRUCTOR,
    java: {file: 'OwnerRepository.java', tag: 'Java · JPA', source: JAVA_JPA_CONSTRUCTOR}})}
  <p>And an interface projection, which Spring Data implements with a proxy. It also takes the rows of a native query:</p>
  ${editor({file: 'PetRepository.kt', tag: 'Kotlin · JPA', code: CODE_JPA_INTERFACE,
    java: {file: 'PetRepository.java', tag: 'Java · JPA', source: JAVA_JPA_INTERFACE}})}
  <p>Both work. The query is JPQL against the entities, or SQL whose rows map onto the interface by column alias.</p>

  <h2><span class="hno">03</span>The Storm way</h2>
  <p>The result type is a plain <span class="only-kotlin">data class</span><span class="only-java">record</span> whose constructor matches the selected columns by position. The query builder takes it with a select clause of your own, and the filter and grouping stay metamodel paths:</p>
  ${editor({file: 'ReportService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_BUILDER, sql: SQL_STORM_BUILDER,
    java: {file: 'ReportService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'builder') + '\n\n' + javaSnippet(JAVA, 'builder-use')}})}
  <p>The result is a list of immutable <code>CityCount</code> values, ready to serialize. <code>groupBy</code> takes the relationship and groups by the city's key, in the form each database accepts: <code>GROUP BY c.id</code> here, the full column list on SQL Server and Oracle.</p>
  <p>Full SQL maps the same way. A SQL template maps its rows by position too, onto a class defined next to the query. Interpolated values become bind parameters, so a filter value never ends up in the SQL text:</p>
  ${editor({file: 'ReportService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_AGGREGATE, sql: SQL_STORM_AGGREGATE,
    java: {file: 'VisitService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'aggregate') + '\n\n' + javaSnippet(JAVA, 'aggregate-use')}})}
  <p>The class and the query live and go together. Templates can also expand an entity into its columns and joins; the <a class="tlink" href="/tutorials/sql-templates">SQL templates tutorial</a> shows how.</p>

  <h2><span class="hno">04</span>When the result is reused</h2>
  <p>A result that several places read is a type of its own. A <code>Projection</code> with <code>@ProjectionQuery</code> holds the SQL and has a repository, so a typed predicate applies to its columns, the aggregate included. See <a class="tlink" href="/tutorials/projections">Projections</a>.</p>

  <h2><span class="hno">05</span>Side by side</h2>
  <table class="cmp">
    <tr><th></th><th>Spring Data JPA</th><th>Storm</th></tr>
    <tr><td>Computed result</td><td>A JPQL constructor expression, or a projection over a native query</td><td>A <span class="only-kotlin">data class</span><span class="only-java">record</span> with a matching constructor</td></tr>
    <tr><td>Mapping</td><td>By constructor arguments in JPQL, or by column alias</td><td>By column position</td></tr>
    <tr><td>Query language</td><td>JPQL against the entities, or native SQL</td><td>The query builder with your select clause, or SQL templates</td></tr>
    <tr><td>A result that several places read</td><td>An entity over a view, or Hibernate's <code>@Subselect</code></td><td>A <code>Projection</code> with <code>@ProjectionQuery</code></td></tr>
  </table>

  <h2><span class="hno">06</span>Keep going</h2>
  <p>The reference documentation covers the mechanics in depth:</p>
  <div class="refs">
    <a href="/docs/hydration">Hydration</a>
    <a href="/docs/sql-templates">SQL Templates</a>
    <a href="/docs/projections">Projections</a>
    <a href="/docs/security">Security</a>
  </div>
  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="https://github.com/storm-orm/storm-framework" target="_blank" rel="noopener" class="btn">Star on GitHub</a>
  </div>
</div>

${FOOT_HTML}
`;

export default function QueryResultsTutorial() {
  return <TutorialPage title={TITLE} description={DESC} slug="query-results" body={BODY} />;
}
