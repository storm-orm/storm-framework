import React, {useEffect} from 'react';
import Head from '@docusaurus/Head';
import {stormFieldHtml, useStormField} from '../components/storm/stormField';
import {comparisonCss, libraryTabs, modelsHtml, queriesHtml, VS_DEFAULT, wireComparison} from '../components/benchmarks/comparisonView';
import {STATEMENTS} from '../components/benchmarks/statements';
import {TUT_CSS, navHtml, FOOT_HTML, wireSqlToggles} from '../components/tutorial/tutorialTheme';

// The comparison page at /comparison, in the landing/tutorial style. A
// scannable companion to the in-depth docs/comparison.md: a decision matrix,
// the eight tables and eleven queries of the benchmark suite in Storm and in the
// library a visitor picks, and a compact card per framework, each linking to
// the full docs pairing. Jimmer has a card but no matrix column: the matrix stays at
// the mainstream decision set for readability, while the card and its docs
// pairing cover the closest peer in the place that can express the real
// difference (how a type and a query are written). Kept fair per the project's competitor-copy rule:
// only differences that are real and that the rival does not already cover
// are called out.

const CSS = `
  ${TUT_CSS}
  ${comparisonCss('.storm-tut')}
  .storm-tut .sidebyside{max-width:1080px;margin:0 auto;padding:14px 24px 0;scroll-margin-top:58px}
  .storm-tut .sidebyside .vs-chips + .models{margin-top:40px}
  .storm-tut .sidebyside .queries{scroll-margin-top:78px}
  .storm-tut .sidebyside h2{font-family:inherit;font-size:25px;line-height:inherit;letter-spacing:-.015em;font-weight:700;text-transform:none}
  .storm-tut .sidebyside button:focus-visible,.storm-tut .sidebyside select:focus-visible{outline:2px solid var(--accent);outline-offset:3px}
`;

const TITLE = 'Comparison · ST/ORM vs JPA, jOOQ, Exposed, Jimmer';
const DESC =
  'How Storm compares to Hibernate/JPA, Spring Data, jOOQ, Exposed, Ktorm, ' +
  'MyBatis, and Jimmer. A decision matrix, the same tables and queries side by side in code, and a short take on each, with ' +
  'links to the full comparison.';

// One card per framework, in the same order and format for all of them.
const FRAMEWORKS = [
  {
    name: 'JPA / Hibernate',
    slug: 'storm-vs-jpahibernate',
    desc: 'The default for Java persistence. Storm trades managed entities, proxies, and lazy loading for immutable records and explicit loading in one query. Hibernate remains the better call if you rely on second-level caching or deep inheritance hierarchies.',
    chips: ['Java + Kotlin', 'Mutable, managed'],
  },
  {
    name: 'Spring Data JPA',
    slug: 'storm-vs-spring-data-jpa',
    desc: 'Repositories over JPA, with queries derived from method names. Storm keeps the repository convenience but writes explicit query bodies over stateless entities. Stay with it if you like derived queries and are invested in JPA.',
    chips: ['Java + Kotlin', 'Derived queries'],
  },
  {
    name: 'jOOQ',
    slug: 'storm-vs-jooq',
    desc: 'A type-safe SQL DSL generated from your schema. jOOQ excels at complex SQL; Storm is more concise for entity work, deriving joins from @FK. jOOQ is open source for open-source databases and commercial for others, such as Oracle and SQL Server.',
    chips: ['Java + Kotlin', 'SQL-shaped DSL'],
  },
  {
    name: 'Jimmer',
    slug: 'storm-vs-jimmer',
    desc: 'The closest peer: a modern, immutable, stateless Kotlin and Java ORM that also prevents N+1. Storm uses plain data classes and one-line queries, and joins foreign keys by default. Jimmer uses interface entities and object fetchers, which make it the better call for GraphQL-style object shaping.',
    chips: ['Java + Kotlin', 'Immutable'],
  },
  {
    name: 'MyBatis',
    slug: 'storm-vs-mybatis',
    desc: 'A SQL mapper: you write every statement, Storm infers the common ones from entities and lets you drop to SQL templates for the rest. MyBatis fits better when the work is stored procedures, or SQL that has to live outside the code.',
    chips: ['Java + Kotlin', 'Hand-written SQL'],
  },
  {
    name: 'Exposed',
    slug: 'storm-vs-exposed',
    desc: 'JetBrains’ Kotlin framework, defining tables as DSL objects. Storm declares the model once as annotated data classes and supports all seven Spring-style transaction propagation modes without requiring Spring. Exposed is the better call if you need R2DBC or its built-in schema and migration tooling.',
    chips: ['Kotlin only', 'DSL tables'],
  },
  {
    name: 'Ktorm',
    slug: 'storm-vs-ktorm',
    desc: 'A lightweight Kotlin ORM built on mutable entity interfaces and DSL tables, with a sequence API that joins references automatically. Storm uses immutable data classes and reads lists of children through projections. Ktorm is the better call if you want to query tables like Kotlin collections.',
    chips: ['Kotlin only', 'Mutable interfaces'],
  },
];

function buildBody() {
  // The matrix is six columns wide, so on a phone it has to scroll sideways
  // rather than squeeze. The wrapper is the scroller and carries the card
  // chrome; it is focusable and labelled, because a scrollable region a
  // keyboard cannot reach is a region a keyboard user cannot read.
  // The line counts are those of the entities in the side-by-side below.
  const matrix = `
<div class="cmp-scroll" tabindex="0" role="region" aria-label="Framework comparison matrix">
<table class="cmp cmp-brand">
  <thead><tr>
    <th>Feature</th><th>Storm</th><th>JPA / Hibernate</th><th>jOOQ</th><th>Exposed</th><th>Ktorm</th>
  </tr></thead>
  <tbody>
    <tr><td>Entity model</td><td>Immutable data class (4 to 8 lines)</td><td>Mutable class (10 to 36 lines in Java, 8 to 18 in Kotlin)</td><td>Generated from schema</td><td>DSL table object (+ optional DAO)</td><td>Mutable interface (+ DSL table)</td></tr>
    <tr><td>Immutable entities</td><td>Yes</td><td>No</td><td>Optional: generated POJOs</td><td>DSL · read-only entities in the DAO</td><td>Data classes, without references</td></tr>
    <tr><td>Type-safe queries</td><td>Yes</td><td>Criteria API · HQL checked by Hibernate Processor</td><td>Yes</td><td>Yes</td><td>Yes</td></tr>
    <tr><td>N+1 handling</td><td>Single-query entity graph</td><td>Opt-in: fetch join, entity graph, batch fetching</td><td>Manual</td><td>Joins (DSL) · eager loading (DAO)</td><td>References joined automatically · collections manual</td></tr>
    <tr><td>Parents with lists of children</td><td>A projection of the entity with a List</td><td>Fetch join or batch fetching on a mapped collection</td><td>multiset</td><td>Eager loading (DAO)</td><td>Manual</td></tr>
    <tr><td>Query across relations</td><td>One line: joins and mapping derived from @FK</td><td>HQL and JPQL paths, or Criteria builders</td><td>Implicit path joins + multiset</td><td>Joins on the foreign key, manual row mapping</td><td>Reference tables (sequences) · manual joins (DSL)</td></tr>
    <tr><td>Session state</td><td>No session, no flush · entity cache per transaction</td><td>Persistence context, flush, dirty checking</td><td>None · records track their changes</td><td>DSL none · DAO transaction-bound</td><td>Per-entity change tracking</td></tr>
    <tr><td>Deferred loading</td><td>Explicit Ref&lt;T&gt;</td><td>Proxies, session-bound</td><td>Not applicable</td><td>DAO lazy, transaction-bound</td><td>None: references are joined</td></tr>
    <tr><td>Standalone transactions</td><td>Propagation, isolation, timeout, retries, commit hooks</td><td>EntityTransaction, timeout · JTA/Spring for propagation</td><td>Lambda API, nested</td><td>Nested or independent, isolation, retries, commit hooks</td><td>Lambda API</td></tr>
    <tr><td>Columns an update writes</td><td>The changed ones</td><td>All, or the changed ones with @DynamicUpdate</td><td>The assigned ones</td><td>The assigned ones (DSL) · the changed ones (DAO)</td><td>The changed or the assigned ones</td></tr>
    <tr><td>Row mapping</td><td>Compile-time generated, reflection-free</td><td>Reflection / bytecode</td><td>Generated records</td><td>Manual (DSL) · property delegates (DAO)</td><td>Dynamic proxies</td></tr>
    <tr><td>GraalVM native images</td><td>Native support for Spring and Ktor</td><td>Via Spring Boot AOT or Quarkus</td><td>Reflection config for generated records</td><td>Via the Spring Boot integration</td><td>Manual configuration</td></tr>
    <tr><td>Full SQL escape hatch</td><td>SQL templates, checked at compile time</td><td>Native queries</td><td>It is SQL</td><td>Raw exec()</td><td>Raw JDBC</td></tr>
    <tr><td>Languages</td><td>Kotlin + Java</td><td>Kotlin + Java</td><td>Kotlin + Java</td><td>Kotlin only</td><td>Kotlin only</td></tr>
    <tr><td>License</td><td>Apache 2.0</td><td>Apache 2.0</td><td>Apache 2.0 · commercial for Oracle, SQL Server and others</td><td>Apache 2.0</td><td>Apache 2.0</td></tr>
  </tbody>
</table>
</div>`;

  return `
${navHtml('comparison')}

<div class="pagehero">
  <h1>Your options.<br><span class="grad">Side <span class="ol">by</span> side.</span></h1>
  <p class="dek">There is no universally best data framework. Storm is built for teams, and the coding agents working alongside them, who want explicit, predictable database access with concise, immutable models. Here is where it sits next to the alternatives, and where each of them is the better call.</p>
  ${stormFieldHtml('comparison')}
</div>

<div class="art art-wide">
  <h2>At a glance</h2>
  <p>Decision-relevant differences across the most common choices. This page compares the designs and the code; the measured numbers of that code are on the <a class="tlink" href="/benchmarks">benchmarks page</a>.</p>
  ${matrix}
</div>

<div class="sidebyside" id="side-by-side">
  <div class="vs-chips" role="group" aria-labelledby="vs-label"><span class="vs-label label" id="vs-label">Storm next to</span>${libraryTabs(VS_DEFAULT)}</div>
  ${modelsHtml(VS_DEFAULT)}
  ${queriesHtml(VS_DEFAULT)}
</div>

<div class="art art-wide">
  <h2>When an agent writes the code</h2>
  <p>Three rows of the table matter most once a coding agent writes the code: <b>Entity model</b>, <b>Session state</b> and <b>Query across relations</b>. With one definition per table and no session, what the agent reads is what runs, and one-line queries leave it fewer joins and mappings to get wrong. Setting an agent up is one command, covered in the <a class="tlink" href="/docs/ai">agentic coding guide</a>.</p>

  <h2>Framework by framework</h2>
  <p>A short take on each, including where the other framework is the better call. Every entry links to the full pairing in the docs, with feature tables and code.</p>
  <div class="cards">
    ${FRAMEWORKS.map((f) => `
    <a class="tcard" href="/docs/comparison#${f.slug}">
      <div class="tt">Storm vs ${f.name}<span class="arrow">→</span></div>
      <div class="td">${f.desc}</div>
      <div class="tm">${f.chips.map((c) => `<span>${c}</span>`).join('')}</div>
    </a>`).join('')}
  </div>

  <div class="cta">
    <a href="/quickstart" class="btn primary">Try Storm →</a>
    <a href="/benchmarks" class="btn">See the benchmarks</a>
    <a href="/docs/comparison" class="btn">Full comparison</a>
  </div>
</div>

${FOOT_HTML}
`;
}

export default function Comparison() {
  useStormField();
  useEffect(() => wireSqlToggles(), []);
  useEffect(() => wireComparison(undefined, STATEMENTS), []);
  const url = 'https://orm.st/comparison';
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
        <meta name="twitter:title" content={TITLE} />
        <meta name="twitter:description" content={DESC} />
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          href="https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap"
          rel="stylesheet"
        />
      </Head>
      <style dangerouslySetInnerHTML={{__html: CSS}} />
      <div className="storm-tut" dangerouslySetInnerHTML={{__html: buildBody()}} />
    </>
  );
}
