import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = 'The static metamodel behind ST/ORM: type-safe queries without reflection';
const DESC =
  'ST/ORM generates a static metamodel from each entity at compile time. ' +
  'Column and path references become type-checked, and queries and hydration ' +
  'run on generated code instead of reflection.';
const SLUG = 'static-metamodel';
const DATE = '2026-03-03';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>The static metamodel</div>
  <h1>The static <span class="grad">metamodel</span></h1>
  <p class="dek">With KSP or the annotation processor in your build, every entity gets a metamodel class generated at compile time. It is a small class, and it is where both the type safety and much of the speed of ST/ORM come from.</p>
  <div class="meta"><span>March 3, 2026</span><span>Internals</span><span>4 min read</span></div>

  <h2>A generated metamodel class</h2>
  <p>For an entity like <code>City</code>, the build generates <code>City_</code>, and you never edit it. It holds a typed handle for each field and each relationship, so every column and path you can reach from a city has a name the compiler knows. The metamodel does not define your data model. The entity does that, and the metamodel is regenerated whenever the entity changes.</p>

  <h2>Type-checked references</h2>
  <p>Because the handles are ordinary typed code, the compiler checks every reference a query is built from. In <code>User_.city.name eq "Sunnyvale"</code> the path is one the compiler knows, where a string would only match a column by luck. Rename a field, break a path or compare against the wrong type, and the build fails instead of a request in production. The same metamodel lets <a class="tlink" href="/blog/data-layer-first-principles">a query follow a relationship across the graph</a>, and keeps <a class="tlink" href="/blog/stop-hiding-my-sql">SQL templates checked</a> against real fields and types.</p>

  <h2>Generated paths, not reflection</h2>
  <p>The other half is what the runtime no longer has to do. Many ORMs find your fields by reflection while the program runs: they ask the class what it has, then read and write through reflective handles. That works, but it is slower than plain field access, and it turns some mistakes into errors on the first request that reaches the path. With a generated metamodel the paths are known ahead of time, and reading or writing a field is a direct call into generated code.</p>

  <h2>Where it pays off: hydration</h2>
  <p>Hydration, turning a result row into an entity, is where this shows most, because it runs for every row of every query. For a generated type, hydration is generated code too: each column goes through a known path into the right constructor argument, and nothing asks the class at runtime what to do. A type without a generated metamodel, such as an ad-hoc result class, still works. ST/ORM then builds it through its constructor by reflection.</p>

  <h2>Generated once, used twice</h2>
  <p>Type safety and speed both come from generating the model's shape once, at compile time. The compiler checks your queries against it, and at runtime hydration and change detection read through it instead of looking fields up by reflection.</p>

  <div class="cta">
    <a href="/docs/metamodel" class="btn primary">The metamodel →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
