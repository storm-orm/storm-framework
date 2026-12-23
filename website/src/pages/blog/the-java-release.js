import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';
import {editor, highlightJava, P} from '../../components/tutorial/tutorialTheme';

const TITLE = 'ST/ORM 1.17: the Java release';
const DESC =
  'ST/ORM started with a Java feature, string templates, and then Java ' +
  'withdrew it. Since then the Java API needed JDK 21 exactly and a preview ' +
  'flag. With 1.17 that is over: Java is supported in full, on JDK 21 and later.';
const SLUG = 'the-java-release';
const DATE = '2027-01-01';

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

const CODE_CONCAT = highlightJava([
  'List<User> found = users.select()',
  '    .where(sql(User_.email + " = " + email))',
  '    .getResultList();',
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
  <div class="meta"><span>January 1, 2027</span><span>Release</span><span>6 min read</span></div>

  <p>ST/ORM started with a Java feature. When string templates arrived as a preview in JDK 21, we saw how SQL could be written in Java: as real SQL with typed values in it, where the library decides what happens with each value. We built our template engine on that idea.</p>
  <p>Then Java withdrew string templates to redesign them. Our Java API stayed on the preview, and that had consequences for every Java project that used ST/ORM.</p>
  <ul>
    <li>The project had to compile and run on JDK 21 exactly. A preview class file only loads on the JDK version that compiled it.</li>
    <li>The compiler, the tests and the application all needed <code>--enable-preview</code>.</li>
    <li>A team that had moved to JDK 25 could not use the Java API at all.</li>
  </ul>
  <p>Kotlin had none of these limits. Over time the difference became visible in other places too. Some documentation pages had only Kotlin examples, and so did the tutorials.</p>
  <p>Our documentation said what would change this.</p>
  <div class="note">If the JDK reintroduces string templates as a stable feature, the Java API moves front and center alongside Kotlin: same first-class status, no preview flags, no version pin.</div>
  <p>So the plan was to wait for the JDK. String templates have not come back yet, and there is no date for them. With 1.17 we stop waiting.</p>

  <h2>SQL templates on the Java you have</h2>
  <p>In 1.17 a Java template is written inside <code>sql(...)</code>.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_TEMPLATE})}
  <p>A string literal inside <code>sql(...)</code> is SQL text, and a <code>\${...}</code> in that text is a value. <code>User.class</code> expands to the columns in the <code>SELECT</code> and to the table in the <code>FROM</code>. <code>User_.email</code> becomes a column name, and <code>email</code> becomes a bind variable. A value is never written into the SQL text, so a template is safe from SQL injection.</p>
  <p>Java does not know <code>\${</code>, so a compiler plugin does this work. It rewrites every <code>sql(...)</code> call when the file is compiled, before the compiler resolves any names. The expression in a hole is then compiled like any other Java expression. If you make a typo, you get a normal compile error that points into the string.</p>
  ${editor({file: 'console', tag: 'javac', code: CODE_ERROR})}
  <p>Nothing is left that needs a flag at runtime. The Java API is published as <code>storm-java</code>, and it builds and runs on JDK 21 and on every later version.</p>

  <h2>What it costs</h2>
  <p>This solution has two costs, and you should know them before you start.</p>
  <p>The first is in the build. The plugin works on the syntax tree of the compiler, and the JDK does not export that. The compiler therefore runs in its own JVM with five <code>--add-exports</code> options. Our Gradle plugin sets this up for you. With Maven it is a block in the compiler configuration that you copy from the <a class="tlink" href="/docs/installation">installation page</a>. The options are for the compiler only. Tests and the application run without them.</p>
  <p>The second is in the IDE. An IDE reads a string literal as text. It does not complete a name inside a hole, and it does not count that name as used. When a class is referenced only from holes, import cleanup removes its import, and the compiler then reports the missing name. For such a value you can write the template with <code>+</code>. Every operand that is not a string literal is a value, exactly like a hole.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_CONCAT})}

  <h2>Still built for string templates</h2>
  <p><code>sql(...)</code> is how a template is written until Java has a syntax for it. The model below it did not change. A template is a value that holds text fragments and values, and the library that receives it decides what to do with each value. This is the model of Java's own string templates.</p>
  <p>When Java delivers the feature, ST/ORM will accept the language's template wherever it accepts a <code>sql(...)</code> template today. <code>sql(...)</code> keeps working next to it, so a code base can move one template at a time.</p>
  <p>We write <code>\${</code> where the Java designers chose <code>\\{</code>. This is not a preference of ours. Today's compiler rejects <code>\\{</code> as an illegal escape sequence before a plugin gets to see the file, so <code>\${</code> is the form that compiles on every supported Java version. The documentation has <a class="tlink" href="/docs/string-templates#built-for-java-string-templates">the full comparison</a>.</p>

  <h2>The rest of the API</h2>
  <p>Templates were the largest difference between the two languages. There were smaller ones, and 1.17 closes those as well.</p>
  <p>A Kotlin data class has <code>copy()</code>, and a Java record has nothing like it. The metamodel processor now generates a builder for every record. <code>User_.builder()</code> creates a record and leaves out a primary key that the database generates. <code>User_.builder(user)</code> copies a record with some components changed. You do not need Lombok for either.</p>
  ${editor({file: 'UserService.java', tag: 'Java · ST/ORM', code: CODE_BUILDER})}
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
    <li>Add the compiler plugin. With our Gradle plugin this happens by itself.</li>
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
