import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';
import {editor, K, T, A, P} from '../../components/tutorial/tutorialTheme';

const TITLE = 'A first-principles approach to a JVM data layer';
const DESC =
  'Start from the most concise way to work with a database table and follow it ' +
  'to a complete data layer without adding anything. The smallest typed shape ' +
  'ends up carrying your data and serving as the contract for querying the ' +
  'relation graph.';
const SLUG = 'data-layer-first-principles';
const DATE = '2025-09-30';

const CODE_CITY = [
  K('data class '), T('City'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('country: '), T('String'), P('\n'),
  P(') : '), T('Entity'), P('<'), T('Int'), P('>'),
].join('');

const CODE_USER = [
  K('data class '), T('User'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), A('@FK'), P(' '), K('val '), P('city: '), T('City'), P('\n'),
  P(') : '), T('Entity'), P('<'), T('Int'), P('>'),
].join('');

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>A first-principles approach</div>
  <h1>A first-principles approach to <span class="grad">your data layer</span></h1>
  <p class="dek">Start with the least code you can write to work with a database table, and see how far it gets you without adding anything. Further than you might expect: that one small definition ends up covering most of a data layer.</p>
  <div class="meta"><span>September 30, 2025</span><span>Design</span><span>4 min read</span></div>

  <h2>The simplest thing you can write</h2>
  <p>The database owns the data model. The application needs a concise, typed way to work with it, and the least you can write to make a row usable in code is its shape: a named, typed set of fields. In a modern JVM language that is a record or a data class.</p>
  ${editor({file: 'City.kt', tag: 'Kotlin', code: CODE_CITY})}
  <p>Table and column names come from convention. <code>Entity</code> marks the class as a table ST/ORM can read and write, and Kotlin nullability says which values may be absent. That is all of it. The principle is to keep it this small, with no lifecycle, behavior or framework state attached, and the rest of this post is what happens when you stick to that.</p>

  <h2>It is already a carrier</h2>
  <p>A plain data class is also a good way to move data around. Nothing is attached to it, so it can travel from the repository through your services and controllers to a serializer, or across threads, without changing. You do not need a separate DTO for that, because what you loaded is already what you pass on.</p>

  <h2>It also describes the queries</h2>
  <p>A relationship can be part of that shape too. If a user always needs its city, the field is typed as <code>City</code>; if the load should be deferred, it is typed as <code>Ref&lt;City&gt;</code>.</p>
  ${editor({file: 'User.kt', tag: 'Kotlin', code: CODE_USER})}
  <p>Once relationships are part of the shape, the same definition tells ST/ORM how to query along them. It generates a metamodel from the entity, so <code>users.findAll(User_.city.name eq "Sunnyvale")</code> goes from a user to its city in one type-checked line. The join comes from the relationship, so you do not write it at each call site.</p>

  <h2>What you get for keeping it small</h2>
  <p>In many stacks these are separate pieces: a class for the data, a DTO to pass it around, and query code that knows the joins, all kept in sync by hand. Here one small class does those jobs, and it can only do so because nothing else was added to it.</p>

  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="/docs/first-query" class="btn">See the one-line queries</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
