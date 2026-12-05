import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';
import {editor, K, T, S, C, F, P} from '../../components/tutorial/tutorialTheme';

const TITLE = 'Stop hiding my SQL: why ORM queries should stay visible';
const DESC =
  'SQL is the interface every relational database and every backend engineer ' +
  'already share. An ORM should make it type-safe and leave it in place, ' +
  'without a second query language on top.';
const SLUG = 'stop-hiding-my-sql';
const DATE = '2026-01-20';

const CODE_SQL_TEMPLATE = [
  C('// Only RANK() OVER is raw SQL; the columns and table are typed\n'),
  K('data class '), T('RankedCity'), P('('), K('val '), P('name: '), T('String'), P(', '), K('val '), P('rank: '), T('Long'), P(')\n\n'),
  K('val '), P('ranked = orm.'), F('query'), P(' { '), S('"""'), P('\n'),
  P('    '), K('SELECT'), P(' '), T('\${City_.name}'), P(', '), K('RANK'), P('() '), K('OVER'), P(' ('), K('ORDER BY'), P(' '), T('\${City_.population}'), P(' '), K('DESC'), P(')\n'),
  P('    '), K('FROM'), P(' '), T('\${City::class}'), P('\n'),
  P('    '), K('WHERE'), P(' '), T('\${City_.country}'), P(' = '), T('\$country'), P('\n'),
  S('"""'), P(' }.'), F('resultList'), P('<'), T('RankedCity'), P('>()'),
].join('');

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>Stop hiding my SQL</div>
  <h1><span class="grad">Stop hiding</span> my SQL</h1>
  <p class="dek">At some point a good ORM came to mean one that hides SQL. We think that is worth questioning, because SQL was rarely what caused the pain.</p>
  <div class="meta"><span>January 20, 2026</span><span>SQL</span><span>4 min read</span></div>

  <h2>The second query language problem</h2>
  <p>To hide SQL, an ORM has to give you something else to write: JPQL, a criteria builder, or a fluent DSL that models joins and predicates as method calls. A DSL is a good thing to have, and ST/ORM has one too. The trouble starts when the DSL is the only safe path and SQL is the unsafe escape hatch, because every DSL runs out somewhere. A window function, a recursive CTE or a database feature it never modeled sends you to a native query, and you are back to SQL in a raw string with no type checking.</p>

  <h2>SQL was never the weak point</h2>
  <p>SQL is declarative, portable enough for real work, and nearly every backend engineer knows it. It has outlived most of the tools built to replace it. What made hand-written database code fragile was the code around the SQL: column names as strings no compiler checks, parameters concatenated by hand, result sets mapped by index one line at a time, and mappings that drift when the query changes. Fix that code, and the SQL can stay.</p>

  <h2>Type the SQL, do not bury it</h2>
  <p>ST/ORM's SQL templates, the piece that <a class="tlink" href="/blog/why-we-built-storm">started the whole project</a>, let you write real SQL with type-safe interpolation and automatic result mapping. Column references go through the generated metamodel, so a renamed field, a broken path, or a wrong type fails at compile time instead of at runtime. Interpolated values become bind parameters and are never concatenated into the SQL text. Results map to plain data classes and records. Here is a window function written as a template:</p>
  ${editor({file: 'ReportService.kt', tag: 'Kotlin · ST/ORM', code: CODE_SQL_TEMPLATE})}
  <p>For routine queries there is the DSL, so a find-by-id needs no SQL at all. Use the DSL for those and a template when SQL says it more clearly. Neither is a fallback for the other.</p>

  <div class="cta">
    <a href="/docs/sql-templates" class="btn primary">SQL templates →</a>
    <a href="/docs/metamodel" class="btn">The metamodel</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
