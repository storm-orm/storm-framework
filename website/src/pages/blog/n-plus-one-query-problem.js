import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = 'The N+1 query problem in ORMs, and loading you can see';
const DESC =
  'The N+1 query problem keeps returning as long as the fix is a fetch clause ' +
  'someone has to remember. ST/ORM makes loading a decision you can see in the ' +
  'type and in the source.';
const SLUG = 'n-plus-one-query-problem';
const DATE = '2025-12-16';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>The N+1 problem</div>
  <h1>The N+1 problem, and <span class="grad">loading you can see</span></h1>
  <p class="dek">Most teams that fight N+1 queries have fixed them before, often in the same codebase. They come back because the queries are hidden by default, and the fix only holds while someone remembers to apply it.</p>
  <div class="meta"><span>December 16, 2025</span><span>Hibernate</span><span>4 min read</span></div>

  <h2>The problem that keeps coming back</h2>
  <p>Say you render fifty users, each with the name of their city, and the users live in fifty different cities. With the city mapped lazily, as most guides advise, the list query fetches the users and every first read of <code>user.city.name</code> runs its own select. One query becomes fifty-one. Leave the mapping at JPA's default, which is eager for a many-to-one, and the same selects run right after the list query instead. Either way nothing fails and the compiler has nothing to say, so you find out from the query log or from latency in production.</p>
  <p>The fix is a <code>JOIN FETCH</code> or an entity graph, and both work. A few weeks later someone writes a query for a new screen, leaves out the fetch clause, and you are back where you started.</p>

  <h2>Why it keeps returning</h2>
  <p>The fix lives in the wrong place. The mapping says how a relation loads, each query can override that, and the compiler checks neither. Every new query is one more place to forget the override, and forgetting it is silent.</p>

  <h2>Put the loading decision in the type</h2>
  <p>ST/ORM moves the decision out of the query and into the entity, where it becomes part of the type. It is the same idea that keeps <a class="tlink" href="/blog/entities-should-be-values">entities plain data</a>. A foreign key written as its entity, <code>@FK val city: City</code>, is always loaded with the row through a join. That field has no lazy variant, so there is no fetch clause to forget, and every query gets the city.</p>
  <p>When you do want to defer the load, the type says so: <code>@FK val city: Ref&lt;City&gt;</code>. ST/ORM then reads only the foreign key, and the city loads when your code calls <code>fetch()</code>. A loop that fetches per row has its extra queries right there in the source, where a reviewer can see them, instead of inside a getter.</p>
  <p>The other direction is a type too. A city has users, but the <code>City</code> entity has no list of them, because most reads of a city do not need it. A screen that shows both declares a projection of the city with <code>val users: List&lt;UserView&gt;</code>. ST/ORM then runs one statement for the cities and one for the users of all of them. The types you read decide how many statements a call takes, not the number of rows.</p>

  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
