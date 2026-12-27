import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';
import {editor, highlightJava, P} from '../../components/tutorial/tutorialTheme';

const TITLE = 'ST/ORM 1.17: the Java release';
const DESC =
  'ST/ORM started with a Java feature, string templates, and then Java ' +
  'withdrew it. Since then the Java API needed JDK 21 exactly and a preview ' +
  'flag. With 1.17 that is over: Java is supported in full, on JDK 21 and later.';
const SLUG = 'the-java-release';
const DATE = '2026-12-27';

const CODE_ORM = highlightJava([
  'var user = users.getById(1);',
  'var city = user.city();   // loaded in the same statement',
  '',
  'List<User> admins = users.select()',
  '    .where(User_.role, EQUALS, adminRole)',
  '    .orderBy(User_.name)',
  '    .getResultList();',
].join('\n'));

const CODE_AGGREGATE = highlightJava([
  'record CityCount(City city, long count) {}',
  '',
  'List<CityCount> busy = orm.entity(User.class)',
  '    .select(CityCount.class, sql("${City.class}, COUNT(*)"))',
  '    .groupBy(User_.city)',
  '    .having(sql("COUNT(*) > ${minimum}"))',
  '    .getResultList();',
].join('\n'));

const CODE_TEMPLATE = highlightJava([
  'import static st.orm.template.Templates.sql;',
  '',
  'List<User> users = orm.query(sql("""',
  '        SELECT ${User.class}',
  '        FROM ${User.class}',
  '        WHERE ${User_.email} = ${email}"""))',
  '    .getResultList(User.class);',
].join('\n'));

const CODE_ERROR = P([
  'UserRepository.java:42: error: cannot find symbol',
  '        WHERE ${User_.email} = ${emial}"""))',
  '                                 ^',
  '  symbol:   variable emial',
].join('\n'));

const CODE_PLAIN = highlightJava([
  'import static st.orm.template.Templates.template;',
  '',
  'List<User> users = orm.query(template("""',
  '        SELECT \\0',
  '        FROM \\0',
  '        WHERE \\0 = \\0""", User.class, User.class, User_.email, email))',
  '    .getResultList(User.class);',
].join('\n'));

const CODE_FUTURE_TEMPLATE = highlightJava([
  '// Today.',
  'List<User> users = orm.query(sql("""',
  '        SELECT ${User.class}',
  '        FROM ${User.class}',
  '        WHERE ${User_.email} = ${email}"""))',
  '    .getResultList(User.class);',
  '',
  '// With string templates in the language.',
  'List<User> users = orm.query("""',
  '        SELECT \\{User.class}',
  '        FROM \\{User.class}',
  '        WHERE \\{User_.email} = \\{email}""")',
  '    .getResultList(User.class);',
].join('\n'));

const CODE_FUTURE_COPY = highlightJava([
  '// Today.',
  'var updated = User_.builder(user).email("new@example.com").build();',
  '',
  '// With derived record creation.',
  'var updated = user with { email = "new@example.com"; };',
].join('\n'));

const CODE_BUILDER = highlightJava([
  'var created = User_.builder().email("alice@example.com").name("Alice").city(city).build();',
  '',
  'var updated = User_.builder(user).email("new@example.com").build();',
].join('\n'));

const CODE_PREDICATE = highlightJava([
  'import static st.orm.template.Predicates.where;',
  '',
  'var admins = where(User_.city, EQUALS, city)',
  '        .and(where(User_.role, EQUALS, adminRole));',
  '',
  'List<User> found = users.findAll(admins);',
  'long count = users.count(admins);',
  '',
  'List<User> page = users.select()',
  '    .where(admins)',
  '    .orderBy(User_.name)',
  '    .limit(20)',
  '    .getResultList();',
].join('\n'));

const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>The Java release</div>
  <h1>The <span class="grad">Java</span> release</h1>
  <div class="meta"><span>December 27, 2026</span><span>Release</span><span>7 min read</span></div>

  <p>ST/ORM started with a Java feature. When string templates arrived as a preview in JDK 21, we saw how SQL could be written in Java: as real SQL with typed values in it, where the library decides what happens with each value. We built our template engine on that idea.</p>
  <p>Then Java withdrew string templates to redesign them. Our Java API stayed on the preview, and that had consequences for every Java project that used ST/ORM.</p>
  <ul>
    <li>The project had to compile and run on JDK 21 exactly. A preview class file only loads on the JDK version that compiled it.</li>
    <li>The compiler, the tests and the application all needed <code>--enable-preview</code>.</li>
    <li>A team that had moved to JDK 25 could not use the Java API at all.</li>
  </ul>
  <p>Our documentation said what would change this.</p>
  <div class="note">If the JDK reintroduces string templates as a stable feature, the Java API moves front and center alongside Kotlin: same first-class status, no preview flags, no version pin.</div>
  <p>So the plan was to wait for the JDK. String templates have not come back yet, and there is no date for them. With 1.17 we stop waiting.</p>

  <h2>What the ORM is built on</h2>
  <p>SQL templates are the foundation of ST/ORM. The repositories and the query builder are built on top of them, and the same template engine produces the SQL for both. This is why the whole Java API was tied to the preview, and not only the part where you write SQL yourself.</p>
  <p>It does not mean that you write templates all day. In most code you use the ORM part of ST/ORM: you define records, call a repository and build a query with the metamodel. We expect that this covers most of what an application needs.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_ORM})}
  <p>There is no SQL in this code and no template. ST/ORM writes the statements.</p>

  <h2>SQL templates on the Java you have</h2>
  <p>When you do write SQL yourself, a Java template in 1.17 goes inside <code>sql(...)</code>.</p>
  ${editor({file: 'UserRepository.java', tag: 'Java · ST/ORM', code: CODE_TEMPLATE})}
  <p>A string literal inside <code>sql(...)</code> is SQL text, and a <code>\${...}</code> in that text is a value. <code>User.class</code> expands to the columns in the <code>SELECT</code> and to the table in the <code>FROM</code>. <code>User_.email</code> becomes a column name, and <code>email</code> becomes a bind variable. A value is never written into the SQL text, so a template is safe from SQL injection.</p>
  <p>Java does not know <code>\${</code>, so a compiler plugin does this work. It rewrites every <code>sql(...)</code> call when the file is compiled, before the compiler resolves any names. The expression inside <code>\${...}</code> is then compiled like any other Java expression. If you make a typo, you get a normal compile error that points into the string.</p>
  ${editor({file: 'console', tag: 'javac', code: CODE_ERROR})}
  <p>The plugin also reads the SQL around the values. A value inside quotes, like <code>'\${email}'</code>, does not compile, because the database would read it as text. In a complete query, a parenthesis, a quote or a comment that you forget to close is a compile error too. Kotlin has the same checks.</p>
  <p>Nothing is left that needs a flag at runtime. The Java API is published as <code>storm-java</code>, and it builds and runs on JDK 21 and on every later version.</p>

  <h2>Where a template is useful</h2>
  <p>A template is for the part of a query that the query builder cannot express, such as a SQL function or an aggregate. You do not have to write the whole query as SQL for that. A template can be one expression inside a query that is otherwise built in code.</p>
  ${editor({file: 'UserRepository.java', tag: 'Java · ST/ORM', code: CODE_AGGREGATE})}
  <p>Here the <code>SELECT</code> expression and the <code>HAVING</code> condition are templates. The grouping and the mapping of the result into <code>CityCount</code> are still done by ST/ORM. A query that the builder cannot compose at all, for example one with a window function, is written as one template, like the query in the previous section.</p>

  <h2>Setting it up</h2>
  <p>The compiler plugin goes on the annotation processor path, next to the metamodel processor. The ST/ORM Gradle plugin adds it for you. With Maven it is a block in the compiler configuration that you copy from the <a class="tlink" href="/docs/installation">installation page</a>. The plugin works on the syntax tree of the compiler, so the compiler runs in its own JVM with five <code>--add-exports</code> options. These options are for the compiler only. Tests and the application run without them.</p>
  <p>A template is a normal Java string, so it works in every IDE, and when you make a typo the compiler shows you where.</p>
  <p>A build that cannot run a compiler plugin writes the template with <code>template(...)</code>. The SQL text has a <code>\\0</code> at the place of each value, and the values follow in the same order.</p>
  ${editor({file: 'UserRepository.java', tag: 'Java · ST/ORM', code: CODE_PLAIN})}
  <p>The values are handled in the same way as in <code>sql(...)</code>.</p>

  <h2>Still built for string templates</h2>
  <p><code>sql(...)</code> is how a template is written until Java has a syntax for it. The model below it did not change. A template is a value that holds text fragments and values, and the library that receives it decides what to do with each value. This is the model of Java's own string templates.</p>
  <p>When Java delivers the feature, ST/ORM will accept the language's template wherever it accepts a <code>sql(...)</code> template today. <code>sql(...)</code> keeps working next to it, so a code base can move one template at a time.</p>
  <p>This is how the query from above will look then.</p>
  ${editor({file: 'UserRepository.java', tag: 'Java · ST/ORM', code: CODE_FUTURE_TEMPLATE})}
  <p>The second form assumes that a template is passed to a method as it is, without a processor such as <code>RAW.</code> in front of it. The final syntax is for the Java designers to decide. The fragments and the values will be the same in any case, and so will the SQL.</p>
  <p>We write <code>\${</code> where the Java designers chose <code>\\{</code>. This is not a preference of ours. Today's compiler rejects <code>\\{</code> as an illegal escape sequence before a plugin gets to see the file, so <code>\${</code> is the form that compiles on every supported Java version. The documentation has <a class="tlink" href="/docs/string-templates#built-for-java-string-templates">the full comparison</a>.</p>

  <h2>The rest of the API</h2>
  <p>Templates were the largest difference between the two languages. There were smaller ones, and 1.17 closes those as well.</p>
  <p>A Kotlin data class has <code>copy()</code>, and a Java record has nothing like it. The metamodel processor now generates a builder for every record. <code>User_.builder()</code> creates a record and leaves out a primary key that the database generates. <code>User_.builder(user)</code> copies a record with some components changed. You do not need Lombok for either.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_BUILDER})}
  <p>For this, too, Java has proposed a language feature. Derived record creation (<a class="tlink" href="https://openjdk.org/jeps/468">JEP 468</a>) copies a record with some components changed, in the language itself. ST/ORM reads and writes a record however it was created, so nothing has to change in ST/ORM for this. Once the feature is in a released JDK, a copy needs no builder anymore.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_FUTURE_COPY})}
  <p>The builder stays for creating a record.</p>
  <p>A predicate is a value in Java now. You can store it, reuse it and combine it with <code>and</code> and <code>or</code>. The repository methods accept it, and so does the query builder.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_PREDICATE})}
  <p>The query builder also builds its own subqueries with <code>whereExists</code> and <code>whereNotExists</code>, and every package of Java sources is null-marked with JSpecify.</p>
  <p>The two APIs are not identical, and we do not try to make them identical. Java writes <code>where(User_.city, EQUALS, city)</code> where Kotlin writes <code>User_.city eq city</code>. Kotlin returns a <code>Flow</code> where Java returns a <code>Stream</code>. What Kotlin gets from the language itself, such as coroutines, has no Java counterpart. Everything else works in both languages, and the documentation lists <a class="tlink" href="/docs/api-java#differences-from-the-kotlin-api">every difference in one table</a>.</p>

  <h2>Documentation in your language</h2>
  <p>The website has one switch for Kotlin and Java, and every page follows it: the home page, the documentation and the tutorials. You pick Java once and you read Java everywhere.</p>
  <p>The Java code in the tutorials comes from source files that are compiled together with the tests of <code>storm-java</code>. An example that no longer compiles breaks our build before it reaches the website.</p>

  <h2>Upgrading from 1.16</h2>
  <ul>
    <li>Depend on <code>storm-java</code>. The old <code>storm-java21</code> coordinate relocates to it, so an existing build keeps resolving.</li>
    <li>Remove <code>--enable-preview</code> from the compiler, the tests and the application.</li>
    <li>Add the compiler plugin. With the Gradle plugin this happens by itself.</li>
    <li>Rewrite each template from <code>RAW."... \\{email}"</code> to <code>sql("... \${email}")</code>.</li>
  </ul>
  <p>After that the JDK version is your own choice again, as long as it is 21 or later.</p>
  <p>The release also has breaking changes that touch Kotlin code. For example, <code>TemplateString</code> is now named <code>Template</code> in both languages. The <a class="tlink" href="https://github.com/storm-orm/storm-framework/blob/main/CHANGELOG.md">changelog</a> has the full list.</p>

  <h2>Look again</h2>
  <p>If you looked at ST/ORM from Java before and stopped at the preview flag, this is a good moment to look again.</p>

  <div class="cta">
    <a href="/quickstart" class="btn primary">Get started →</a>
    <a href="/docs/string-templates#java" class="btn">String templates in Java</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
