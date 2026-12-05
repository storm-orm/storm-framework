import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = 'Entities are just data: immutable records, not managed objects';
const DESC =
  'In ST/ORM an entity is a plain record, an immutable value with no session ' +
  'and no hidden state. This post covers what that gives you across an ' +
  'application, and how dirty checking and lazy loading still work.';
const SLUG = 'entities-should-be-values';
const DATE = '2025-10-28';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>Entities are just data</div>
  <h1>Entities are just <span class="grad">data</span></h1>
  <p class="dek">In <a class="tlink" href="/blog/why-we-built-storm">the story of how ST/ORM came to be</a>, we kept saying that an entity is a plain record. It sounds like a small detail, but most of the design depends on it.</p>
  <div class="meta"><span>October 28, 2025</span><span>Design</span><span>4 min read</span></div>

  <h2>A value, not an object</h2>
  <p>A Java record or an immutable Kotlin data class is a value. Two of them with the same fields are equal, and there is no identity beyond those fields. You can copy one, put it in a set, hand it to another thread or give it to a serializer, and nothing breaks, because there is no hidden state and no lifecycle to get wrong. What you see in the source is all there is at runtime. An entity in ST/ORM is exactly that, the same plain shape we start from in <a class="tlink" href="/blog/data-layer-first-principles">a first-principles look at the data layer</a>.</p>

  <h2>The words you stop needing</h2>
  <p>A managed entity comes with its own vocabulary: attached, detached, persistence context, flush, merge, cascade. These words describe the machinery that follows a mutable object through a session so the framework can work out what changed and when to write it. None of them is about your data. Once the entity is a value, most of that machinery has nothing to hold on to, and the words disappear from the codebase.</p>

  <h2>What that lets you do</h2>
  <p>With no session or persistence state inside, an entity can go anywhere: from the repository to a service, into a controller, across a coroutine boundary and back. A service that returns one is not also returning a dependency on an open session, and since there is no session to outlive, the error a managed model throws after its session closes cannot happen. You can cache an entity because it will not change underneath you, and serialize it because it is nothing but its fields.</p>

  <h2>What you do not give up</h2>
  <p>Two questions usually follow: what about dirty checking, and what about lazy loading? You keep both. To change an entity you make a copy with the new values. ST/ORM compares it with the value it read in the same transaction and skips the UPDATE when nothing changed, with no proxy involved, and in field mode it writes only the columns that differ. To defer a load, you declare the field as a <code>Ref</code> and fetch it with a call you write yourself. The difference from a managed model is that both happen where you can see them.</p>

  <p>So the database owns the data model, and the application works with plain typed values. You can pass them around, test them and cache them without asking which session they belong to.</p>

  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
