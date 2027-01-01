import React, {useEffect} from 'react';
import Head from '@docusaurus/Head';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import {
  TUT_CSS,
  navHtml,
  FOOT_HTML,
  editor,
  clonebar,
  wireSqlToggles,
  KOTLIN_VARIANTS,
  DATABASE_VARIANTS,
  DISCORD,
  K, T, S, C, F, N, A, P, QK, QQ, QC,
} from '../components/tutorial/tutorialTheme';

// The 5-minute quickstart. Built in the landing/tutorial style (see
// tutorialTheme.js) rather than as a docs page so it deploys live immediately
// and is the target of every "Get started" button on the site. It follows the
// site's Kotlin/Java choice (src/clientModules/languageChoice.js).
// The page offers the two routes the homepage leads with: a coding agent set up
// through the Storm CLI (`init` for a project, `demo` for an empty directory),
// then the numbered walkthrough by hand, which is also exactly the code the
// agent writes. The install snippet renders the resolved release version, read
// from siteConfig.customFields.stormVersion (docusaurus.config.ts).

const TITLE = 'Quickstart · Zero to Storm in five minutes';
const DESC =
  'Set up Storm, define two linked entities as plain Kotlin data classes, and ' +
  'query across the relation in one type-safe line. The whole path from empty ' +
  'project to first query, with the SQL it generates.';

// The command bars carry no margin of their own.
const AGENT_PATH_CSS = `
  .storm-tut .agentpath .clonebar{margin:14px 0 0}
`;

function buildBody(version) {
  // One install snippet per supported Kotlin line (KOTLIN_VARIANTS in the
  // shared theme), switchable in the editor title bar. The Storm plugin applies
  // its bundled KSP itself, so only the Kotlin-paired lines declare KSP.
  const installFor = ({kotlin, ksp, kspRequired}) =>
    C('// build.gradle.kts\n') +
    F('plugins') + P(' {\n') +
    P('    ') + F('kotlin') + P('(') + S('"jvm"') + P(') version ') + S(`"${kotlin}"`) + P('\n') +
    (kspRequired
      ? P('    ') + F('id') + P('(') + S('"com.google.devtools.ksp"') + P(') version ') + S(`"${ksp}"`) + P('\n')
      : '') +
    P('    ') + F('id') + P('(') + S('"st.orm"') + P(') version ') + S(`"${version}"`) + P('\n') +
    P('}\n\n') +
    F('dependencies') + P(' {\n') +
    P('    ') + F('runtimeOnly') + P('(') + S('"st.orm:storm-h2"') + P(')          ') + C('// zero-setup in-memory database\n') +
    P('    ') + F('runtimeOnly') + P('(') + S('"com.h2database:h2:2.3.232"') + P(')\n') +
    P('}');

  const entity =
    C('// Entities.kt: plain data classes. This is the whole data layer.\n') +
    K('data class ') + T('Director') + P('(\n') +
    P('    ') + A('@PK') + P(' ') + K('val ') + P('id: ') + T('Int') + P(' = ') + N('0') + P(',\n') +
    P('    ') + K('val ') + P('name: ') + T('String') + P(',\n') +
    P(') : ') + T('Entity') + P('<') + T('Int') + P('>\n\n') +
    C('// A relation is a @FK field typed as the entity it points to.\n') +
    K('data class ') + T('Movie') + P('(\n') +
    P('    ') + A('@PK') + P(' ') + K('val ') + P('id: ') + T('Int') + P(' = ') + N('0') + P(',\n') +
    P('    ') + K('val ') + P('title: ') + T('String') + P(',\n') +
    P('    ') + K('val ') + P('releaseYear: ') + T('Int') + P(',\n') +
    P('    ') + K('val ') + P('rating: ') + T('Double') + P(',\n') +
    P('    ') + A('@FK') + P(' ') + K('val ') + P('director: ') + T('Director') + P(',\n') +
    P(') : ') + T('Entity') + P('<') + T('Int') + P('>');

  // One DDL script per supported database (DATABASE_VARIANTS in the shared
  // theme), switchable in the editor title bar.
  const schemaFor = ({idType, idClause, strType, strLen, intType, dblType, inlineFk}) => {
    const strCol = (n) =>
      strLen ? T(strType) + P('(') + N(String(n)) + P(')') : T(strType);
    const fkLines = inlineFk
      ? P('    director_id  ') + T(idType) + P(' ') + K('NOT NULL REFERENCES') + P(' director(id)\n')
      : P('    director_id  ') + T(idType) + P(' ') + K('NOT NULL') + P(',\n') +
        P('    ') + K('FOREIGN KEY') + P(' (director_id) ') + K('REFERENCES') + P(' director(id)\n');
    return (
      C('-- create the tables with your migration tool, or run this once\n') +
      K('CREATE TABLE ') + P('director (\n') +
      P('    id    ') + T(idType) + P(' ') + K(idClause) + P(',\n') +
      P('    name  ') + strCol(100) + P(' ') + K('NOT NULL') + P('\n') +
      P(');\n\n') +
      K('CREATE TABLE ') + P('movie (\n') +
      P('    id           ') + T(idType) + P(' ') + K(idClause) + P(',\n') +
      P('    title        ') + strCol(200) + P(' ') + K('NOT NULL') + P(',\n') +
      P('    release_year ') + T(intType) + P(' ') + K('NOT NULL') + P(',\n') +
      P('    rating       ') + T(dblType) + P(' ') + K('NOT NULL') + P(',\n') +
      fkLines +
      P(');')
    );
  };


  const query =
    C('// Open an ORM on any JDBC DataSource. Thread-safe; create it once.\n') +
    K('val ') + P('orm = dataSource.orm\n\n') +
    C('// Insert returns a copy with the generated id.\n') +
    K('val ') + P('nolan = orm ') + K('insert ') + T('Director') + P('(name = ') + S('"Christopher Nolan"') + P(')\n') +
    K('val ') + P('villeneuve = orm ') + K('insert ') + T('Director') + P('(name = ') + S('"Denis Villeneuve"') + P(')\n\n') +
    P('orm ') + K('insert ') + T('Movie') + P('(title = ') + S('"Interstellar"') + P(', releaseYear = ') + N('2014') + P(', rating = ') + N('8.7') + P(', director = nolan)\n') +
    P('orm ') + K('insert ') + T('Movie') + P('(title = ') + S('"Oppenheimer"') + P(', releaseYear = ') + N('2023') + P(', rating = ') + N('8.3') + P(', director = nolan)\n') +
    P('orm ') + K('insert ') + T('Movie') + P('(title = ') + S('"Dune: Part Two"') + P(', releaseYear = ') + N('2024') + P(', rating = ') + N('8.5') + P(', director = villeneuve)\n\n') +
    C('// A repository for Movie: every CRUD method included, nothing to implement.\n') +
    K('val ') + P('movies = orm.') + F('entity') + P('<') + T('Movie') + P('>()\n\n') +
    C('// One type-safe line across the relation. Movie_ is generated at compile time,\n') +
    C('// so a typo in the path fails to compile.\n') +
    K('val ') + P('byChris = movies.') + F('findAll') + P('(Movie_.director.name ') + K('like') + P(' ') + S('"Chris%"') + P(')\n\n') +
    C('// The director is loaded in the same query: no proxies, no N+1.\n') +
    K('val ') + P('director = byChris.first().director.name');

  const querySql =
    QC('-- orm insert Movie(...)\n') +
    QK('INSERT INTO') + ' movie (title, release_year, rating, director_id) ' + QK('VALUES') + ' (' + QQ('?') + ', ' + QQ('?') + ', ' + QQ('?') + ', ' + QQ('?') + ')\n\n' +
    QC('-- movies.findAll(Movie_.director.name like "Chris%")\n') +
    QC('-- one statement, join included: the whole graph, no N+1\n') +
    QK('SELECT') + ' m.id, m.title, m.release_year, m.rating, d.id, d.name\n' +
    QK('FROM') + ' movie m\n' +
    QK('INNER JOIN') + ' director d ' + QK('ON') + ' m.director_id = d.id\n' +
    QK('WHERE') + ' d.name ' + QK('LIKE') + ' ' + QQ('?');

  // The same three steps in Java. The Storm Gradle plugin gives a Java project
  // storm-java, the metamodel processor and the Java compiler plugin.
  const installJava =
    C('// build.gradle.kts\n') +
    F('plugins') + P(' {\n') +
    P('    ') + F('java') + P('\n') +
    P('    ') + F('id') + P('(') + S('"st.orm"') + P(') version ') + S(`"${version}"`) + P('\n') +
    P('}\n\n') +
    F('java') + P(' {\n') +
    P('    toolchain { languageVersion = ') + T('JavaLanguageVersion') + P('.') + F('of') + P('(') + N('21') + P(') }\n') +
    P('}\n\n') +
    F('dependencies') + P(' {\n') +
    P('    ') + F('runtimeOnly') + P('(') + S('"st.orm:storm-h2"') + P(')          ') + C('// zero-setup in-memory database\n') +
    P('    ') + F('runtimeOnly') + P('(') + S('"com.h2database:h2:2.3.232"') + P(')\n') +
    P('}');

  const entityJava =
    C('// Entities.java: plain records. This is the whole data layer.\n') +
    K('record ') + T('Director') + P('(\n') +
    P('    ') + A('@PK') + P(' ') + T('Integer') + P(' id,\n') +
    P('    ') + T('String') + P(' name\n') +
    P(') ') + K('implements ') + T('Entity') + P('<') + T('Integer') + P('> {}\n\n') +
    C('// A relation is a @FK field typed as the entity it points to.\n') +
    K('record ') + T('Movie') + P('(\n') +
    P('    ') + A('@PK') + P(' ') + T('Integer') + P(' id,\n') +
    P('    ') + T('String') + P(' title,\n') +
    P('    ') + K('int') + P(' releaseYear,\n') +
    P('    ') + K('double') + P(' rating,\n') +
    P('    ') + A('@FK') + P(' ') + T('Director') + P(' director\n') +
    P(') ') + K('implements ') + T('Entity') + P('<') + T('Integer') + P('> {}');

  const queryJava =
    C('// Open an ORM on any JDBC DataSource. Thread-safe; create it once.\n') +
    K('var ') + P('orm = ') + T('ORMTemplate') + P('.') + F('of') + P('(dataSource);\n\n') +
    C('// A repository per entity: every CRUD method included, nothing to implement.\n') +
    K('var ') + P('directors = orm.') + F('entity') + P('(') + T('Director') + P('.') + K('class') + P(');\n') +
    K('var ') + P('movies = orm.') + F('entity') + P('(') + T('Movie') + P('.') + K('class') + P(');\n\n') +
    C('// insertAndFetch returns the record with its generated id. The generated\n') +
    C('// builder leaves the id out; the database assigns it.\n') +
    K('var ') + P('nolan = directors.') + F('insertAndFetch') + P('(') + T('Director_') + P('.') + F('builder') + P('().') + F('name') + P('(') + S('"Christopher Nolan"') + P(').') + F('build') + P('()));\n') +
    K('var ') + P('villeneuve = directors.') + F('insertAndFetch') + P('(') + T('Director_') + P('.') + F('builder') + P('().') + F('name') + P('(') + S('"Denis Villeneuve"') + P(').') + F('build') + P('()));\n\n') +
    P('movies.') + F('insert') + P('(') + T('Movie_') + P('.') + F('builder') + P('()\n') +
    P('    .') + F('title') + P('(') + S('"Interstellar"') + P(').') + F('releaseYear') + P('(') + N('2014') + P(').') + F('rating') + P('(') + N('8.7') + P(').') + F('director') + P('(nolan)\n') +
    P('    .') + F('build') + P('()));\n') +
    P('movies.') + F('insert') + P('(') + T('Movie_') + P('.') + F('builder') + P('()\n') +
    P('    .') + F('title') + P('(') + S('"Oppenheimer"') + P(').') + F('releaseYear') + P('(') + N('2023') + P(').') + F('rating') + P('(') + N('8.3') + P(').') + F('director') + P('(nolan)\n') +
    P('    .') + F('build') + P('()));\n') +
    P('movies.') + F('insert') + P('(') + T('Movie_') + P('.') + F('builder') + P('()\n') +
    P('    .') + F('title') + P('(') + S('"Dune: Part Two"') + P(').') + F('releaseYear') + P('(') + N('2024') + P(').') + F('rating') + P('(') + N('8.5') + P(').') + F('director') + P('(villeneuve)\n') +
    P('    .') + F('build') + P('()));\n\n') +
    C('// One type-safe line across the relation. Movie_ is generated at compile time,\n') +
    C('// so a typo in the path fails to compile.\n') +
    K('var ') + P('byChris = movies.') + F('findAll') + P('(') + F('where') + P('(Movie_.director.name, ') + T('LIKE') + P(', ') + S('"Chris%"') + P('));\n\n') +
    C('// The director is loaded in the same query: no proxies, no N+1.\n') +
    K('var ') + P('director = byChris.') + F('getFirst') + P('().') + F('director') + P('().') + F('name') + P('();');

  const querySqlJava = querySql
    .replace('-- orm insert Movie(...)', '-- movies.insert(Movie_.builder()...build())')
    .replace('-- movies.findAll(Movie_.director.name like "Chris%")', '-- movies.findAll(where(Movie_.director.name, LIKE, "Chris%"))');

  return `
${navHtml('')}

<div class="art">
  <div class="crumbs"><a href="/">Home</a><span class="sep">/</span>Quickstart</div>
  <h1>Zero to Storm<br><span class="grad"><span class="ol">in</span> 5 minutes.</span></h1>
  <p class="dek">Install Storm, define two linked entities as plain <span class="only-kotlin">data classes</span><span class="only-java">records</span>, and query across the relation in one type-safe line. No persistence context and no proxies. Hand the path to your coding agent, or take it by hand: both end at the same code.</p>
  <div class="meta"><span class="only-kotlin">Kotlin</span><span class="only-java">Java</span><span>~5 min</span><span>JDK 21+</span></div>

  <div class="agentpath">
  <h2>With a coding agent</h2>
  <p>The Storm CLI gives your agent Storm's rules and skills, for Claude Code, Cursor, GitHub Copilot, Windsurf and Codex, and optionally a schema-aware MCP server. That server runs on your machine and is read-only: the agent sees your schema, never your credentials, and sees data only if you allow it. The CLI needs Node.js 18 or later.</p>
  <p><b>Adding Storm to a project?</b> Run <code>init</code> from its root, then ask your agent for the steps below:</p>
  ${clonebar('npx @storm-orm/cli init')}
  <ul>
    <li><i>"Add Storm to this project with the Gradle plugin and an in-memory H2 database."</i></li>
    <li><i>"Create Director and Movie entities, where each movie has one director, and their tables."</i></li>
    <li><i>"Find the movies by a director's name, and show me the SQL it runs."</i></li>
  </ul>
  <p><b>Starting from an empty directory?</b> <code>demo</code> creates a Kotlin project and has your agent build a small web application on Storm.</p>
  ${clonebar('npx @storm-orm/cli demo')}
  <p>The agent checks its own work: <code>validateSchema()</code> confirms the entities match the database, and <code>SqlCapture</code> shows the SQL a query really runs. The steps below are the same path by hand, and exactly the code your agent writes, so they are worth a read either way: it is the code you will review. More in the <a class="tlink" href="/docs/ai">agentic coding guide</a>.</p>
  </div>

  <h2><span class="hno">1</span>Set up</h2>
  <p>Apply the Storm Gradle plugin. It imports the BOM and wires the core dependencies, the metamodel processor, and the <span class="only-kotlin">Kotlin</span><span class="only-java">Java</span> compiler plugin, so all that is left for a runnable project is an in-memory H2 database.</p>
  <div class="only-kotlin">${editor({
    file: 'build.gradle.kts',
    tag: 'Gradle · Kotlin DSL',
    copy: true,
    variants: KOTLIN_VARIANTS.map((v) => ({label: v.label, code: installFor(v), selected: v.selected})),
  })}</div>
  <div class="only-java">${editor({file: 'build.gradle.kts', tag: 'Gradle · Java', code: installJava, copy: true})}</div>
  <p>The plugin generates the type-safe metamodel (<code>Movie_</code>) through <span class="only-kotlin">KSP</span><span class="only-java">an annotation processor</span> and makes SQL templates injection-safe by default through the compiler plugin, with no extra dependencies to declare. On a real database, swap <code>storm-h2</code> for your dialect and add its JDBC driver. See the <a class="tlink" href="/docs/installation">installation guide</a> for all options.</p>
  <p>Starting a project rather than reading along? A <a class="tlink" href="/templates/">starter template</a> is this build file with an application already around it: two entities and their migration, a repository query, a service, two endpoints and their tests, on Ktor or Spring Boot, in Kotlin or Java. Press <b>Use this template</b> on GitHub and it runs on H2 before you change a line.</p>

  <h2><span class="hno">2</span>Define two linked entities</h2>
  <p>Entities are plain immutable <span class="only-kotlin">data classes</span><span class="only-java">records</span> that implement <code>Entity&lt;ID&gt;</code>. Field names map to columns automatically (camelCase to snake_case), and a relation is just a <code>@FK</code> field typed as the entity it points to. There is no base class to extend and no generated draft type to route through: the classes you write are the objects you get back.</p>
  <div class="only-kotlin">${editor({file: 'Entities.kt', tag: 'Kotlin', code: entity, copy: true})}</div>
  <div class="only-java">${editor({file: 'Entities.java', tag: 'Java', code: entityJava, copy: true})}</div>
  <p>Storm maps to an existing schema rather than creating one, so define the tables with your migration tool (Flyway, Liquibase) or a one-off DDL script; pick your database in the block below. Storm can verify at startup that your entities match it with <code>validateSchema()</code>.</p>
  ${editor({
    file: 'schema.sql',
    tag: 'SQL',
    copy: true,
    variants: DATABASE_VARIANTS.map((d) => ({label: d.label, code: schemaFor(d), selected: d.selected})),
  })}

  <h2><span class="hno">3</span>Query across the relation</h2>
  <p>Open an <code>ORMTemplate</code> on your <code>DataSource</code>, insert a few records, and filter movies by their director's name in one type-safe line. Toggle <b>Show SQL</b> to see exactly what Storm runs: a single statement with the join included, fully parameterized, no N+1.</p>
  <div class="only-kotlin">${editor({file: 'Main.kt', tag: 'Kotlin', code: query, sql: querySql, copy: true})}</div>
  <div class="only-java">${editor({file: 'Main.java', tag: 'Java', code: queryJava, sql: querySqlJava, copy: true})}</div>
  <p>That is the core loop. Insert, <code>findById</code>, <code>update</code>, and <code>remove</code> all come for free on the repository; add your own one-line queries whenever you need them.</p>

  <h2><span class="hno">4</span>Where to next</h2>
  <p>You have the whole shape of Storm in three steps. From here:</p>
  <div class="refs">
    <a href="/docs/ai">Agentic coding</a>
    <a href="/tutorials/build-a-rest-api">Build a REST API from scratch</a>
    <a href="/docs/first-query">First Query</a>
    <a href="/docs/entities">Entities</a>
    <a href="/docs/projections">Projections</a>
    <a href="/templates/">Starter templates</a>
    <a href="/examples/">Example apps</a>
    <a href="/comparison">How Storm compares</a>
  </div>

  <div class="cta">
    <a href="/tutorials/build-a-rest-api" class="btn primary">Build a real app →</a>
    <p class="starline">Something not work, or not make sense? Tell us on <a href="${DISCORD}" target="_blank" rel="noopener" class="grad star">Discord</a>.</p>
  </div>
</div>

${FOOT_HTML}
`;
}

export default function Quickstart() {
  const {siteConfig} = useDocusaurusContext();
  const version = siteConfig.customFields?.stormVersion || '0.0.0';
  useEffect(() => wireSqlToggles(), []);
  const url = 'https://orm.st/quickstart';
  return (
    <>
      <Head>
        <html lang="en" />
        <title>{TITLE}</title>
        <meta name="description" content={DESC} />
        <link rel="canonical" href={url} />
        <meta property="og:type" content="article" />
        <meta property="og:title" content={TITLE} />
        <meta property="og:description" content={DESC} />
        <meta name="twitter:title" content={TITLE} />
        <meta name="twitter:description" content={DESC} />
        <script type="application/ld+json">
          {JSON.stringify({
            '@context': 'https://schema.org',
            '@type': 'HowTo',
            name: 'Get started with Storm: your first query in five minutes',
            description: DESC,
            url,
            step: [
              {'@type': 'HowToStep', name: 'Set up', text: 'Use the Storm CLI, or add the Storm BOM and Kotlin modules to your build.'},
              {'@type': 'HowToStep', name: 'Define an entity', text: 'Write a plain Kotlin data class that implements Entity<ID>.'},
              {'@type': 'HowToStep', name: 'Run a query', text: 'Open an ORMTemplate on a DataSource and run a type-safe query.'},
            ],
          })}
        </script>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          href="https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap"
          rel="stylesheet"
        />
      </Head>
      <style dangerouslySetInnerHTML={{__html: TUT_CSS + AGENT_PATH_CSS}} />
      <div className="storm-tut" dangerouslySetInnerHTML={{__html: buildBody(version)}} />
    </>
  );
}
