import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE =
  "LazyInitializationException: what it means, and why value entities can't throw it";
const DESC =
  'LazyInitializationException is one of the most common Hibernate errors. It does ' +
  'not point at a bug in your code: a lazy association was resolved after its ' +
  'session closed. Value-based entities have no such association and cannot throw it.';
const SLUG = 'lazyinitializationexception';
const DATE = '2025-11-25';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>LazyInitializationException</div>
  <h1><span class="grad">LazyInitializationException</span>, and what it's telling you</h1>
  <p class="dek">Use Hibernate long enough and you will see this one. It is worth understanding, because it does not point at a mistake in your code. Hibernate throws it while doing exactly what it was designed to do.</p>
  <div class="meta"><span>November 25, 2025</span><span>Hibernate</span><span>4 min read</span></div>

  <h2>Where you meet it</h2>
  <p>You load an entity in a service method and pass it up to a controller or a template, where something touches a lazy relationship. Out comes LazyInitializationException: could not initialize proxy, no Session. The usual fixes are open-session-in-view, a JOIN FETCH, or mapping to a DTO before you leave the transaction. Each of them works. None of them tells you why the error happened.</p>

  <h2>Where it comes from</h2>
  <p>A lazy association holds no data yet. The proxy standing in for the related object keeps a reference to the session that loaded its owner, and the first time you touch the proxy, it uses that session to run the query. If the session has closed by then, there is nothing to run the query on, and the proxy throws. Each workaround moves that query relative to the session: open-session-in-view keeps the session open longer, a fetch join loads the data earlier, and a DTO copies it out before the session ends. None of them fixes a bug, because there was no bug. They arrange your code around how the session works.</p>

  <h2>Data cannot throw it</h2>
  <p>ST/ORM makes a different choice, the one behind <a class="tlink" href="/blog/entities-should-be-values">treating entities as plain data</a>. An entity is a value, complete when you receive it. A field typed as its entity was loaded in the same query, through a join. A field you want to defer is a <code>Ref</code>, which holds the foreign key and nothing else, and it loads when your code calls <code>fetch()</code>. There are no proxies, and an entity never belongs to a session it could outlive. Return it from a service, serialize it, cache it or pass it to another thread: no code path is left that throws a LazyInitializationException.</p>

  <h2>What it costs</h2>
  <p>You give up transparent lazy loading. A related row that was not joined is loaded by a call you write, not by touching a getter. In return, this error and the workarounds for it are gone from your codebase.</p>

  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
