import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = "Why we didn't choose Exposed for ST/ORM";
const DESC =
  "We build in Kotlin, so why didn't we build ST/ORM on JetBrains Exposed? A " +
  "comparison of Exposed's schema-first design and DAO entities " +
  'with the boundary ST/ORM draws instead.';
const SLUG = 'why-we-didnt-choose-exposed';
const DATE = '2026-04-14';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>Why we didn't choose Exposed</div>
  <h1>Why we didn't choose <span class="grad">Exposed</span></h1>
  <p class="dek">We build in Kotlin, and JetBrains already makes <a class="tlink" href="https://www.jetbrains.com/help/exposed/" target="_blank" rel="noopener">Exposed</a>, a popular Kotlin SQL library. So people ask why we did not build ST/ORM on top of it.</p>
  <div class="meta"><span>April 14, 2026</span><span>Comparison</span><span>4 min read</span></div>

  <h2>A question of boundaries</h2>
  <p>Our reasons have less to do with missing features than with where each library draws its boundary. Exposed gives you a Kotlin way to model and work with a database. ST/ORM starts from the belief that the data model belongs in the database, and concentrates on making that model available to application logic as plain, typed data. The same idea is behind <a class="tlink" href="/blog/why-we-built-storm">why we built ST/ORM</a> in the first place.</p>

  <h2>Exposed starts from the database</h2>
  <p>Exposed's center of gravity is the database itself. With its table DSL you describe a whole schema in Kotlin, including tables, columns, keys and constraints, and drive the database from that description. If what you want is to describe and control a database in idiomatic Kotlin, Exposed does that very well.</p>

  <h2>Exposed aims to be the Kotlin way to talk to SQL</h2>
  <p>Exposed aims to be the complete Kotlin way to talk to a database, and what it optimizes for is defining the schema. Writing an application against that schema every day is a different job, and there the fit was looser for us. The DSL gives you type-safe queries but returns rows, which you then map into your own types. With a handful of tables that is fine. With a few hundred, as we had, it is a lot of mapping to write and keep correct by hand.</p>

  <h2>The DAO API solves part of the mapping problem</h2>
  <p>Exposed does have an answer for the mapping. Its DAO API turns each row into an entity object you work with directly, and for many projects that is enough. What gave us pause was the kind of abstraction it is. A <a class="tlink" href="/blog/three-abstractions">repository</a> abstracts access: it groups the operations for reading and writing a row and gives you back the same plain record. The DAO abstracts representation: it puts a second version of your data on top of the table, a mutable entity bound to a transaction, with lazily loaded references and changes flushed on commit. That is a second model to keep in sync, and it brings back the managed lifecycle we had just spent a rebuild getting away from.</p>

  <h2>ST/ORM draws the boundary differently</h2>
  <p>On the main point we agree with Exposed: the real data model lives in the database, not in your code. Where we differ is that Exposed also gives you the tools to define that model from Kotlin, and we chose not to.</p>
  <p>We take the schema as the database reports it and spend our effort on a narrower goal: making that model available to application code as plain, typed records. These are the same <a class="tlink" href="/blog/entities-should-be-values">values rather than managed objects</a> that shape the rest of ST/ORM, and the choice follows from <a class="tlink" href="/blog/data-layer-first-principles">our first-principles approach to the data layer</a>. The schema itself we leave to the database and your migration tool, and we only deal with the data, as plain records that go into <a class="tlink" href="/blog/stop-hiding-my-sql">real SQL</a> and come back unchanged.</p>

  <h2>Kotlin-first, on the whole JVM</h2>
  <p>We are glad to see Exposed reach 1.0 with real investment from JetBrains behind it. It is their Kotlin-native data library, and it fits where JetBrains is heading: Kotlin everywhere, multiplatform included. ST/ORM is aimed at the enterprise JVM, where Kotlin is a first-class language but not the only one. We are Kotlin-first because Java still lags in a few places that matter for an API like ours, and we keep a Java API that is meant to feel native in Java.</p>

  <h2>A matter of fit</h2>
  <p>None of this is a case against Exposed. Our own transaction API follows the programmatic, coroutine-friendly shape Exposed made popular. If you want to model and control a database in Kotlin, Exposed is a good choice. We wanted the boundary somewhere else, and no existing library drew it there, so we built one.</p>

  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
