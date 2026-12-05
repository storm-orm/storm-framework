import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = "Why shouldn't we use an ORM? The case for visible SQL";
const DESC =
  'The strongest arguments against ORMs turn out to be arguments against ORMs ' +
  'that hide SQL. Remove the concealment and most of the case goes with it, ' +
  'which leaves room for a third option.';
const SLUG = 'should-you-use-an-orm';
const DATE = '2026-06-09';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>Why shouldn't we use an ORM?</div>
  <h1>Why <span class="grad">shouldn't</span> we use an ORM?</h1>
  <p class="dek">People who ask this usually have a reason, often a production incident. Listen to their complaints, though, and very few are about mapping rows to types. Most are about everything else the ORM does.</p>
  <div class="meta"><span>June 9, 2026</span><span>Opinion</span><span>5 min read</span></div>

  <h2>The strongest case against ORMs</h2>
  <p>ORMs hide the query, so you cannot see what runs against your database. They make performance opaque, so an <a class="tlink" href="/blog/n-plus-one-query-problem">N+1</a> or a missing index shows up in production instead of in review. In the JPA world they often put JPQL or a criteria API between you and the SQL you already know, and that layer leaves you on your own once you need something it cannot express. They also tie your objects to a session lifecycle, which is where <a class="tlink" href="/blog/lazyinitializationexception">a family of runtime errors</a> comes from.</p>
  <p>All of these are real. If that were the whole story, the answer would be simple: drop the ORM and write SQL by hand.</p>

  <h2>What the complaints have in common</h2>
  <p>None of them is about mapping. Nobody writes an angry post about connecting a record to a table, binding a parameter safely or turning a row into a typed value. That part is useful and stays out of the way. The complaints are about what you cannot see: the query, the state, and a lifecycle you have to track in your head.</p>
  <p>Mapping does not require hiding anything. The two came bundled for historical reasons, and an ORM can keep the convenience of mapping while leaving the SQL and the state in view.</p>
  <p>That does not make the ORMs that hide things bad. We <a class="tlink" href="/blog/why-we-built-storm">reached for Hibernate by default for years</a>, and liked it. Hidden machinery is convenient until you need to see what it is doing, and in our experience that moment tends to come in production.</p>

  <h2>A third option</h2>
  <p>ST/ORM keeps the mapping and leaves out the concealment. It maps rows to <a class="tlink" href="/blog/entities-should-be-values">plain values</a>, and conventions keep the mapping concise, so you are not hand-writing result mapping or annotating every column. The SQL stays in view. A type-safe DSL handles the boring, high-volume queries, and real SQL templates handle the ones where SQL should stay SQL, with type-checked column references and parameters bound automatically. There is no JPQL to learn and there are no proxies.</p>
  <p>So our answer to the question in the title: do not use the kind of ORM that hides your SQL and your state behind a lifecycle you cannot see. We built ST/ORM because we wanted the other kind.</p>

  <div class="cta">
    <a href="/docs/sql-templates" class="btn primary">See SQL templates →</a>
    <a href="/blog/stop-hiding-my-sql" class="btn">Stop hiding my SQL</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
