import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';

const TITLE = 'Dirty checking without proxies';
const DESC =
  'You do not need bytecode enhancement or a session-bound proxy to know ' +
  'what changed on an entity. The value before and the value after are ' +
  'enough, and this is how ST/ORM uses them.';
const SLUG = 'dirty-checking-without-proxies';
const DATE = '2026-03-17';

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>Dirty checking without proxies</div>
  <h1>Dirty checking <span class="grad">without proxies</span></h1>
  <p class="dek">A traditional ORM skips the entities you did not change, and can limit an UPDATE to the columns you did. People often assume an ORM built on immutable values has to give that up. ST/ORM does not.</p>
  <div class="meta"><span>March 17, 2026</span><span>Internals</span><span>4 min read</span></div>

  <h2>How the classic approach works</h2>
  <p>Hibernate has two ways to know what changed. By default it keeps a snapshot of every managed entity it loads and, at flush time, compares the current state with that snapshot to build the UPDATE. With bytecode enhancement, setters record which fields were touched instead. Either way the session has to own your objects, because the tracking is part of the managed lifecycle. The same ownership is behind detached-state bugs and <a class="tlink" href="/blog/lazyinitializationexception">proxies that outlive their session</a> come from.</p>

  <h2>How ST/ORM does it</h2>
  <p>ST/ORM compares the entity you write with the entity you read in the same transaction. If they match, it skips the UPDATE. If they differ, the default mode writes the row and field mode writes only the columns that changed. No proxy or bytecode enhancement is involved, and no session keeps a snapshot of your objects. The value observed at read time belongs to the transaction and is discarded when it ends. You read a <code>User</code>, produce an updated copy and save it, and ST/ORM works out the difference.</p>
  <p>Immutability makes this cheap. You change an entity by copying it, so the version you read and the version you save are two separate values, which is exactly what a diff needs. If you save the value you read without changing it, it is the same object, so a reference comparison settles it before any field is looked at, and nothing is written. When there is a change, ST/ORM compares the fields through the <a class="tlink" href="/blog/static-metamodel">generated metamodel</a> rather than by reflection.</p>

  <h2>What changes for you</h2>
  <p>Unchanged rows are still skipped, and field mode still writes only the changed columns. What goes away is the lifecycle: change detection needs two values, not an entity kept inside a session. Outside a transaction an entity is plain data. Nothing tracks it, and nothing will flush it.</p>

  <div class="cta">
    <a href="/docs/dirty-checking" class="btn primary">How dirty checking works →</a>
    <a href="/blog/entities-should-be-values" class="btn">Entities should be values</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
