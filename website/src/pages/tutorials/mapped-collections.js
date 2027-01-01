import React from 'react';
import {
  TutorialPage, navHtml, FOOT_HTML, editor, glance,
  K, T, S, C, F, N, A, P, QK, QQ, QC, javaSnippet,
} from '../../components/tutorial/tutorialTheme';
import JAVA from '../../../../storm-java/src/test/java/st/orm/tutorial/collections/MappedCollections.java?raw';

// Tutorial: one-to-many and many-to-many. JPA maps both as collections on the
// entity (@OneToMany, @ManyToMany). Storm reads them as a list in a projection,
// and queries the child side for one parent. Patterns match docs/relationships.md
// and docs/projections.md.

// Examples of other libraries in Java. They are not compiled with the Storm examples.
const JAVA_JPA_COLLECTIONS = `@Entity
class Owner {
    @Id @GeneratedValue Integer id;
    String name = "";

    @OneToMany(mappedBy = "owner")
    List<Pet> pets = new ArrayList<>();
}

@Entity
class User {
    @Id @GeneratedValue Integer id;
    String name = "";

    @ManyToMany
    @JoinTable(name = "user_role")
    Set<Role> roles = new HashSet<>();
}

// Navigation is a property access
var pets = owner.getPets();
var roles = user.getRoles();`;


const TITLE = 'One-to-Many and Many-to-Many: JPA vs Storm';
const DESC =
  '@OneToMany and @ManyToMany put a collection on the entity. In Storm the list ' +
  'belongs to the read: a projection holds the children of all its parents, and a ' +
  'query takes the children of one parent with a filter, an order and a limit.';

const CODE_JPA_COLLECTIONS = [
  A('@Entity'), P('\n'),
  K('class '), T('Owner'), P('(\n'),
  P('    '), A('@Id'), P(' '), A('@GeneratedValue'), P(' '), K('var '), P('id: '), T('Int'), P('? = '), K('null'), P(',\n'),
  P('    '), K('var '), P('name: '), T('String'), P(' = '), S('""'), P(',\n\n'),
  P('    '), A('@OneToMany'), P('(mappedBy = '), S('"owner"'), P(')\n'),
  P('    '), K('var '), P('pets: '), T('MutableList'), P('<'), T('Pet'), P('> = '), F('mutableListOf'), P('(),\n'),
  P(')\n\n'),
  A('@Entity'), P('\n'),
  K('class '), T('User'), P('(\n'),
  P('    '), A('@Id'), P(' '), A('@GeneratedValue'), P(' '), K('var '), P('id: '), T('Int'), P('? = '), K('null'), P(',\n'),
  P('    '), K('var '), P('name: '), T('String'), P(' = '), S('""'), P(',\n\n'),
  P('    '), A('@ManyToMany'), P('\n'),
  P('    '), A('@JoinTable'), P('(name = '), S('"user_role"'), P(')\n'),
  P('    '), K('var '), P('roles: '), T('MutableSet'), P('<'), T('Role'), P('> = '), F('mutableSetOf'), P('(),\n'),
  P(')\n\n'),
  C('// Navigation is a property access\n'),
  K('val '), P('pets = owner.pets\n'),
  K('val '), P('roles = user.roles'),
].join('');

const CODE_STORM_OWNERS_WITH_PETS = [
  C('// The many side owns the relation, as it does in the schema\n'),
  K('data class '), T('Pet'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('id: '), T('Int'), P(' = '), N('0'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), A('@FK'), P(' '), K('val '), P('owner: '), T('Owner'), P(',\n'),
  P(') : '), T('Entity'), P('<'), T('Int'), P('>\n\n'),
  C('// An owner with the pets, for every read that shows them\n'),
  A('@ProjectionOf'), P('('), T('Owner'), P('::'), K('class'), P(')\n'),
  K('data class '), T('OwnerView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('pets: '), T('List'), P('<'), T('PetView'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  C('// A pet, which knows its owner by the key\n'),
  A('@ProjectionOf'), P('('), T('Pet'), P('::'), K('class'), P(')\n'),
  K('data class '), T('PetView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('owner: '), T('Ref'), P('<'), T('Owner'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  C('// Every owner, with the pets or with an empty list\n'),
  K('val '), P('owners = orm.'), F('projection'), P('('), T('OwnerView'), P('::'), K('class'), P(').'), F('findAll'), P('()'),
].join('');

const SQL_STORM_OWNERS_WITH_PETS = [
  QC('-- one statement for the owners, one for the pets of all of them'), '\n',
  QK('SELECT'), ' ov.id, ov.name\n',
  QK('FROM'), ' owner ov\n\n',
  QK('SELECT'), ' pv.id, pv.name, pv.owner_id\n',
  QK('FROM'), ' pet pv\n',
  QK('WHERE'), ' pv.owner_id ', QK('IN'), ' (', QQ('?'), ', ', QQ('?'), ', ', QQ('?'), ')\n',
  QK('ORDER BY'), ' pv.id',
].join('');

const CODE_STORM_JOIN_ENTITY = [
  C('// The join table is a real entity with a composite key\n'),
  K('data class '), T('UserRolePk'), P('('), K('val '), P('userId: '), T('Int'), P(', '), K('val '), P('roleId: '), T('Int'), P(')\n\n'),
  K('data class '), T('UserRole'), P('(\n'),
  P('    '), A('@PK'), P(' '), K('val '), P('userRolePk: '), T('UserRolePk'), P(',\n'),
  P('    '), A('@FK'), P(' '), K('val '), P('user: '), T('User'), P(',\n'),
  P('    '), A('@FK'), P(' '), K('val '), P('role: '), T('Role'), P(',\n'),
  P(') : '), T('Entity'), P('<'), T('UserRolePk'), P('> {\n'),
  C('    // Takes the two entities, and derives the key from them\n'),
  P('    '), K('constructor'), P('(user: '), T('User'), P(', role: '), T('Role'), P(') : '), K('this'), P('('), T('UserRolePk'), P('(user.id, role.id), user, role)\n'),
  P('}\n\n'),
].join('');

const CODE_STORM_LINK_PET = [
  C('// Create the link: insert the pet with its owner\n'),
  K('val '), P('pet = orm '), K('insert '), T('Pet'), P('(name = '), S('"Rex"'), P(', owner = owner)\n\n'),
  C('// Change the link: update the pet with another owner\n'),
  P('orm '), K('update '), P('pet.'), F('copy'), P('(owner = newOwner)'),
].join('');

const CODE_STORM_LINK_ROLE = [
  C('// Create the link: insert a row of the join entity\n'),
  P('orm '), K('insert '), T('UserRole'), P('(user, role)\n\n'),
  C('// Remove the link: the user and the role stay\n'),
  P('orm '), K('remove '), T('UserRole'), P('(user, role)\n\n'),
  C('// A new user with two roles, in one call: the user is inserted first\n'),
  K('val '), P('alice = '), T('User'), P('(name = '), S('"Alice"'), P(')\n'),
  P('orm.'), F('writeSet'), P('().'), F('insert'), P('('), T('UserRole'), P('(alice, admin), '), T('UserRole'), P('(alice, editor))'),
].join('');

const SQL_STORM_LINK_ROLE = [
  QC('-- the last call: one batch per table'), '\n',
  QK('INSERT INTO'), ' "user" (name) ', QK('VALUES'), ' (', QQ('?'), ')\n\n',
  QK('INSERT INTO'), ' user_role (user_id, role_id) ', QK('VALUES'), ' (', QQ('?'), ', ', QQ('?'), ')',
].join('');

const CODE_STORM_PETS_OF_OWNER = [
  C('// The pets of one owner: one line, loaded when you ask\n'),
  K('val '), P('pets = orm.'), F('findAll'), P('('), T('Pet_'), P('.owner '), K('eq'), P(' owner)\n\n'),
  C('// The association is a query, so it takes an order and a limit\n'),
  K('val '), P('firstTen = orm.'), F('entity'), P('('), T('Pet'), P('::'), K('class'), P(').'), F('select'), P('()\n'),
  P('    .'), F('where'), P('('), T('Pet_'), P('.owner '), K('eq'), P(' owner)\n'),
  P('    .'), F('orderBy'), P('('), T('Pet_'), P('.name)\n'),
  P('    .'), F('limit'), P('('), N('10'), P(')\n'),
  P('    .resultList\n\n'),
  C('// The pets of these owners as entities, grouped per owner\n'),
  K('val '), P('petsByOwner: '), T('Map'), P('<'), T('Owner'), P(', '), T('List'), P('<'), T('Pet'), P('>> = orm.'), F('entity'), P('('), T('Pet'), P('::'), K('class'), P(').'), F('select'), P('()\n'),
  P('    .'), F('where'), P('('), T('Pet_'), P('.owner '), K('inList'), P(' owners)\n'),
  P('    .'), F('resultGroupedBy'), P('('), T('Pet_'), P('.owner)'),
].join('');

const CODE_STORM_ROLES_OF_USER = [
  C('// Roles of a user, through the join entity ...\n'),
  K('val '), P('roles = orm.'), F('findAll'), P('('), T('UserRole_'), P('.user '), K('eq'), P(' user).'), F('map'), P(' { it.role }\n\n'),
  C('// ... or Role filtered by the join table, which adds no rows\n'),
  K('val '), P('sameRoles = orm.'), F('entity'), P('('), T('Role'), P('::'), K('class'), P(').'), F('select'), P('()\n'),
  P('    .'), F('semiJoin'), P('<'), T('UserRole'), P('>().'), F('on'), P('<'), T('Role'), P('>()\n'),
  P('    .'), F('where'), P('('), T('UserRole_'), P('.user '), K('eq'), P(' user)\n'),
  P('    .resultList'),
].join('');

const SQL_STORM_ROLES_OF_USER = [
  QC('-- the second form: the roles only, the user row is not read'), '\n',
  QK('SELECT'), ' r.id, r.name\n',
  QK('FROM'), ' role r\n',
  QK('WHERE EXISTS'), ' (', QK('SELECT'), ' 1 ', QK('FROM'), ' user_role ur\n',
  '    ', QK('WHERE'), ' ur.role_id = r.id ', QK('AND'), ' ur.user_id = ', QQ('?'), ')',
].join('');

const CODE_STORM_USERS_WITH_ROLES = [
  C('// The list holds the roles, which Storm reads through the join entity\n'),
  A('@ProjectionOf'), P('('), T('User'), P('::'), K('class'), P(')\n'),
  K('data class '), T('UserView'), P('(\n'),
  P('    '), K('val '), P('id: '), T('Int'), P(',\n'),
  P('    '), K('val '), P('name: '), T('String'), P(',\n'),
  P('    '), K('val '), P('roles: '), T('List'), P('<'), T('Role'), P('>,\n'),
  P(') : '), T('Projection'), P('<'), T('Int'), P('>\n\n'),
  K('val '), P('users = orm.'), F('projection'), P('('), T('UserView'), P('::'), K('class'), P(').'), F('findAll'), P('()'),
].join('');

const SQL_STORM_USERS_WITH_ROLES = [
  QC('-- the roles of all users, through the join table'), '\n',
  QK('SELECT'), ' uv.id, uv.name\n',
  QK('FROM'), ' "user" uv\n\n',
  QK('SELECT'), ' r.id, r.name, ur.user_id\n',
  QK('FROM'), ' role r\n',
  QK('INNER JOIN'), ' user_role ur ', QK('ON'), ' ur.role_id = r.id\n',
  QK('WHERE'), ' ur.user_id ', QK('IN'), ' (', QQ('?'), ', ', QQ('?'), ')\n',
  QK('ORDER BY'), ' r.id',
].join('');

const BODY = `
${navHtml('tutorials')}

<div class="art">
  <div class="crumbs"><a href="/tutorials/">Tutorials</a><span class="sep">/</span>One-to-many and many-to-many</div>
  <h1>One-to-many and <span class="grad">many-to-many</span></h1>
  <p class="dek">JPA puts the collection on the entity and loads it on first access. In Storm the list belongs to the read that needs it, and the children of all parents come in one statement.</p>
  <div class="meta"><span>Series · JPA to Storm</span><span>10 min read</span><span class="only-kotlin">Kotlin</span><span class="only-java">Java</span></div>
  ${glance({
    left: {label: 'JPA, on the entity', code: [A('@OneToMany'), P('(mappedBy = '), S('"owner"'), P(')\n'),
      '<span class="only-kotlin">', K('var '), P('pets: '), T('MutableList'), P('<'), T('Pet'), P('>'), '</span>',
      '<span class="only-java">', T('List'), P('<'), T('Pet'), P('> pets'), '</span>'].join('')},
    right: {label: 'Storm, on a projection', code: ['<span class="only-kotlin">', K('val '), P('pets: '), T('List'), P('<'), T('PetView'), P('>'), '</span>',
      '<span class="only-java">', T('List'), P('<'), T('PetView'), P('> pets'), '</span>'].join('')},
  })}

  <h2><span class="hno">01</span>The task</h2>
  <p>An owner has pets; a user has roles through a join table. List all owners with their pets, and all users with their roles. Then show the pets of one owner, ten at a time.</p>

  <h2><span class="hno">02</span>The JPA way</h2>
  <p>JPA maps both associations onto the entity, and afterwards navigation is just <span class="only-kotlin">Kotlin</span><span class="only-java">Java</span>:</p>
  ${editor({file: 'Entities.kt', tag: 'Kotlin · JPA', code: CODE_JPA_COLLECTIONS,
    java: {file: 'Entities.java', tag: 'Java · JPA', source: JAVA_JPA_COLLECTIONS}})}
  <p>There is no query in the calling code, and that is convenient. The costs come from one fact: <code>owner.pets</code> is an unbounded query behind a property. It runs on first access, once per owner, so a loop over owners is an N+1 unless batch fetching or a fetch join covers it. It loads the whole collection: showing ten of two thousand pets loads two thousand. The list is a lazy collection bound to the session, and touched for the first time outside it, it throws <code>LazyInitializationException</code>. Once the association has to be filtered, sorted or paged, you write <code>petRepository.findByOwner(owner, pageable)</code>, and the mapped collection no longer serves that read. On the write side, cascade types and orphan removal decide what a change to the collection means.</p>

  <h2><span class="hno">03</span>The Storm way: one-to-many</h2>
  <p>A Storm entity describes a table, so it holds no collections. The foreign key lives where the schema has it, on <code>Pet</code>.</p>
  <p>A <a class="tlink" href="/docs/projections">projection</a> of the entity describes what a read returns. It names the entity and the fields to read, and takes the table, the columns and the relations from the entity. It is read-only, and it can hold a list of the rows that refer to it. Nothing is created in the database. The <a class="tlink" href="/tutorials/projections">tutorial on projections</a> starts from the beginning.</p>
  <p>Here <code>OwnerView</code> is an owner with the pets. The owner holds the pets as a list, and a pet holds its owner as a <a class="tlink" href="/docs/refs"><code>Ref</code></a>, which is the key and no join:</p>
  ${editor({file: 'OwnerView.kt', tag: 'Kotlin · Storm', code: CODE_STORM_OWNERS_WITH_PETS, sql: SQL_STORM_OWNERS_WITH_PETS,
    java: {file: 'OwnerView.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'one-to-many') + '\n\n' + javaSnippet(JAVA, 'owners-with-pets') + '\n\n' + javaSnippet(JAVA, 'owners-with-pets-use')}})}
  <p>There is no <code>mappedBy</code>: the list is connected by the foreign key that <code>Pet</code> declares. A field that the entity does not have is a compile error. The result is complete when the call returns. An owner without pets has an empty list, and a page holds whole owners however many pets they have.</p>
  <p>The types you read decide how many statements a call takes, not the number of rows: one for the owners and one for each list. A list takes one more for each further 1,000 parents. One <code>OwnerView</code> next to <code>Owner</code> serves every screen that shows the pets; <a class="tlink" href="/docs/projections#one-projection-per-entity">One Projection per Entity</a> says when another class is worth it.</p>

  <h2><span class="hno">04</span>The Storm way: many-to-many</h2>
  <p>Storm models the join table as the database has it, an entity with a composite key. The list has the same form as before, and Storm finds the join entity itself, because its primary key is its two foreign keys. A <code>Role</code> does not refer to a user, so this list holds the entity, and no second projection is needed:</p>
  ${editor({file: 'UserView.kt', tag: 'Kotlin · Storm', code: CODE_STORM_JOIN_ENTITY + CODE_STORM_USERS_WITH_ROLES, sql: SQL_STORM_USERS_WITH_ROLES,
    java: {file: 'UserView.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'many-to-many') + '\n\n' + javaSnippet(JAVA, 'users-with-roles') + '\n\n' + javaSnippet(JAVA, 'users-with-roles-use')}})}
  <p>The join entity is more code than <code>@ManyToMany</code> with <code>@JoinTable</code>. In return, a link is a row that you <a class="tlink" href="#creating-links">insert and remove</a>, with no cascade settings involved. And the join table is a type from the start, so when it gets columns such as <code>grantedAt</code> or <code>grantedBy</code>, you add fields to an existing entity. In JPA, that is the point where a <code>@ManyToMany</code> is usually rewritten as an entity of this shape.</p>
  <p>An entity between two tables can also have a key of its own, such as a <code>Review</code> of a product by a user. The list then names it: <code class="only-kotlin">@Projected(through = Review::class)</code><code class="only-java">@Projected(through = Review.class)</code>. See <a class="tlink" href="/docs/many-to-many#another-entity-between-the-two">Many-to-Many</a>.</p>
  <p>A child can have a list of its own, so an owner can bring the pets and each pet its visits. See <a class="tlink" href="/docs/one-to-many">One-to-Many</a> for paging, for sorting or limiting a list, and for reading a list in the statement of its parents.</p>

  <h2 id="creating-links"><span class="hno">05</span>Creating and removing links</h2>
  <p>A list only reads. A link between two rows is always written through one entity: the one that holds the foreign key. That is <code>Pet</code> for the pets of an owner, and <code>UserRole</code> for the roles of a user. A pet names its owner:</p>
  ${editor({file: 'PetService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_LINK_PET,
    java: {file: 'PetService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'link-one-to-many')}})}
  <p>A row of the join entity names both sides, so inserting it gives the user the role, and removing it takes the role away:</p>
  ${editor({file: 'RoleService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_LINK_ROLE, sql: SQL_STORM_LINK_ROLE,
    java: {file: 'RoleService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'link-many-to-many')}})}
  <p><code>UserRole</code> has a constructor that takes the two entities. The key and the foreign keys share their columns, and the constructor derives the one from the other, so the calling code never writes a key. To replace a role, remove one row and insert another: the two foreign keys are the key of the row, so an <code>update</code> with another role writes nothing.</p>
  <p>In the JPA model above, the owning side decides. <code>Owner.pets</code> has a <code>mappedBy</code>, so a pet that is only added to that collection gets no owner in the database. Code sets <code>pet.owner</code> too, and keeps the two in step. In Storm there is one place to write a link, and one call that shows it. See <a class="tlink" href="/docs/relationships#creating-links">Creating and Removing Links</a>.</p>

  <h2><span class="hno">06</span>Which type for which relationship</h2>
  <p>In JPA you decide per association who owns it, how it is fetched and what cascades. In Storm you decide per read what the other row is to this one, and the type follows from that:</p>
  <table class="cmp">
    <tr><th>The other row</th><th>Hold it as</th><th>Example</th></tr>
    <tr><td>Belongs to this one: a child that almost every reader needs</td><td>A list of its projection</td><td><code>pets</code> in <code>OwnerView</code>: <code>List&lt;PetView&gt;</code></td></tr>
    <tr><td>Is the one this row belongs to: the parent</td><td>A <code>Ref</code> to the entity</td><td><code>owner</code> in <code>PetView</code>: <code>Ref&lt;Owner&gt;</code></td></tr>
    <tr><td>Describes this one, and the reader wants to see it</td><td>The entity</td><td>The <code>city</code> of an owner: <code>City</code></td></tr>
    <tr><td>Is on the other side of a join table</td><td>A list of the entity</td><td><code>roles</code> in <code>UserView</code>: <code>List&lt;Role&gt;</code></td></tr>
    <tr><td>Only refers to this one, and there can be many</td><td>Leave it out, and query it</td><td>The owners of a <code>City</code></td></tr>
  </table>
  <p>The <code>Ref</code> makes <code>PetView</code> useful by itself. A page about one pet reads the same class, knows the owner, and can <code>fetch()</code> it. In the list it costs nothing, because the list reads the key of the owner in any case. With the whole <code>Owner</code> there, every pet would read and repeat it. An <code>OwnerView</code> there does not compile: it holds pets, which would hold their owner, and so on.</p>
  <p>A city is not the parent of its owners. For an owner, the city is a property, as the name is. When one screen shows a city with its owners, add a projection for that screen, <code>CityWithOwners</code>, and leave <code>OwnerView</code> as it is. See <a class="tlink" href="/docs/one-to-many#designing-projections-with-lists">Designing Projections with Lists</a>.</p>

  <h2><span class="hno">07</span>The children of one parent</h2>
  <p>A page about one owner that pages through the pets needs a query, not a list. The query is on the child side, and it returns entities that you can change and write back:</p>
  ${editor({file: 'PetService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_PETS_OF_OWNER,
    java: {file: 'PetService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'one-to-many-use') + '\n\n' + javaSnippet(JAVA, 'compose')}})}
  <p>The roles of one user are a query as well, in two forms:</p>
  ${editor({file: 'RoleService.kt', tag: 'Kotlin · Storm', code: CODE_STORM_ROLES_OF_USER, sql: SQL_STORM_ROLES_OF_USER,
    java: {file: 'RoleService.java', tag: 'Java · Storm', source: javaSnippet(JAVA, 'many-to-many-use')}})}
  <p>The second form uses <code>semiJoin</code>: the join table filters the roles and adds no columns, so the query reads roles only, where the first form reads each <code>UserRole</code> with its user and its role. For the roles of a team, <code>UserRole_.user inList members</code>, a join returns a role once per member who holds it, while the semi-join returns each role once and needs no <code>distinct</code>. See <a class="tlink" href="/docs/queries#filtering-by-related-rows">Filtering by Related Rows</a>.</p>

  <h2><span class="hno">08</span>Side by side</h2>
  <table class="cmp">
    <tr><th></th><th>JPA</th><th>Storm</th></tr>
    <tr><td>Where the list lives</td><td>On the entity</td><td>On a projection, for the reads that need it</td></tr>
    <tr><td>Parents with their children</td><td>A fetch join or batch fetching on the collection</td><td>One statement for the parents, one per list</td></tr>
    <tr><td>Back to the parent</td><td>A second association, kept in step with <code>mappedBy</code></td><td><code>Ref&lt;Owner&gt;</code> on the child's projection</td></tr>
    <tr><td>When it loads</td><td>On first access, the whole collection, per owner</td><td>With the parents, complete when the call returns</td></tr>
    <tr><td>Children of one parent</td><td><code>owner.pets</code>, one property</td><td><code>orm.findAll(Pet_.owner eq owner)</code>, one line</td></tr>
    <tr><td>Filter, sort, page</td><td>A separate repository query in practice</td><td>The same query, composed</td></tr>
    <tr><td>Creating a link</td><td>Change the owning side, and keep the collection in step</td><td>Insert the entity that holds the foreign key</td></tr>
    <tr><td>Join table</td><td>Hidden until it needs columns, then refactored</td><td>An entity from day one</td></tr>
    <tr><td>Outside the session</td><td>An untouched lazy collection throws <code>LazyInitializationException</code></td><td>Results are plain values</td></tr>
  </table>
  <p>For a small association that is always read whole and inside the session, JPA's property is the shorter code. A list that several screens show, or that is filtered and paged, is written as a type or a query in either framework.</p>

  <h2><span class="hno">09</span>Keep going</h2>
  <p>The reference documentation covers the mechanics in depth:</p>
  <div class="refs">
    <a href="/docs/one-to-many">One-to-Many</a>
    <a href="/docs/many-to-many">Many-to-Many</a>
    <a href="/docs/relationships#creating-links">Creating and Removing Links</a>
    <a href="/docs/relationships#statements-per-call">Statements per Call</a>
    <a href="/docs/projections">Projections</a>
    <a href="/docs/refs">Refs</a>
    <a href="/docs/queries">Queries</a>
    <a href="/docs/pagination-and-scrolling">Pagination and Scrolling</a>
  </div>
  <div class="cta">
    <a href="/docs/getting-started" class="btn primary">Get started →</a>
    <a href="https://github.com/storm-orm/storm-framework" target="_blank" rel="noopener" class="btn">Star on GitHub</a>
  </div>
</div>

${FOOT_HTML}
`;

export default function MappedCollectionsTutorial() {
  return <TutorialPage title={TITLE} description={DESC} slug="mapped-collections" body={BODY} />;
}
