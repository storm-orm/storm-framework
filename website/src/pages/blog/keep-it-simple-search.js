import React from 'react';
import {BlogPage} from '../../components/blog/blogTheme';
import {editor, K, T, F, N, P} from '../../components/tutorial/tutorialTheme';

const TITLE = 'K.I.S.S.: keep it simple, search';
const DESC =
  'You remember two things about a movie: Sergio Leone directed it, and the ' +
  'word ugly is somewhere in the title. You type ugly leone and find it. How ' +
  'much code should that take? One line, on the database you already have.';
const SLUG = 'keep-it-simple-search';
const DATE = '2026-10-20';

const CODE_SEARCH = [
  K('val '), P('movies = orm.'), F('entity'), P('<'), T('Movie'), P('>()\n'),
  P('    .'), F('select'), P('()\n'),
  P('    .'), F('where'), P('('), F('search'), P('(input, '), T('Movie_'), P('.title, '), T('Movie_'), P('.director.name))\n'),
  P('    .'), F('resultList'),
].join('');

const CODE_COMBINED = [
  K('val '), P('movies = orm.'), F('entity'), P('<'), T('Movie'), P('>()\n'),
  P('    .'), F('select'), P('()\n'),
  P('    .'), F('where'), P('('), F('search'), P('(input, '), T('Movie_'), P('.title, '), T('Movie_'), P('.director.name) '),
  K('and'), P(' ('), T('Movie_'), P('.year '), K('gt'), P(' '), N('1960'), P('))\n'),
  P('    .'), F('orderByDescending'), P('('), T('Movie_'), P('.year)\n'),
  P('    .'), F('resultList'),
].join('');


const BODY = `
<div class="art">
  <div class="crumbs"><a href="/blog/">Blog</a><span class="sep">/</span>K.I.S.S.</div>
  <h1><span class="grad">K.I.S.S.</span></h1>
  <div class="meta"><span>October 20, 2026</span><span>Feature</span><span>4 min read</span></div>

  <p>You remember two things about a movie. Sergio Leone directed it, and the word <em>ugly</em> was somewhere in the title.</p>
  <p>You type <code>ugly leone</code> into the search box and find <em>The Good, the Bad and the Ugly</em>.</p>
  <p>How much code should that take?</p>

  <h2>Simple requirement, several classes</h2>
  <p>As part of our hiring process, we ask every developer to build a small movie site using public IMDb data. The search requirement fits in one sentence.</p>
  <div class="note">Let users search for movies by title or director.</div>
  <p>Most candidates picked familiar Java tools and built a search box that worked well. What surprised us was how much code it took. In some cases, the search alone took several classes.</p>
  <p>Take those two words, <code>ugly leone</code>. If you look for the full input in the title, you get nothing. The same goes for the director's name. Even splitting the input into words won't help if you expect both words to appear in the same field.</p>
  <p>The query has to answer yes to both questions.</p>
  <ul>
    <li>Does <code>ugly</code> appear in the title or the director's name?</li>
    <li>Does <code>leone</code> appear in the title or the director's name?</li>
  </ul>
  <p>Join the two groups with <code>AND</code> and you have four <code>LIKE</code> conditions for a two-word search. Add a third word and you're up to six. You also need to join the director table, handle upper and lower case, and bind each search term to the query.</p>
  <p>Then someone types <code>"the good" leone</code>. Now the first two words need to stay together. Or they type <code>50%</code>, and suddenly you need to remember that <code>%</code> has a special meaning in SQL.</p>
  <p>That says more about the tools than about the candidates. The tools they used could build each part of the query, but they left it to every developer to put the pieces together. Swap movies and directors for orders and customers, and you're writing the same code all over again.</p>

  <h2>One line for search</h2>
  <p>Keep it simple, stupid. We usually take that as advice for the person writing the application. We think it starts with those of us building the tools, too.</p>
  <p>So we added <code>search</code> to ST/ORM. Here's the movie query in Kotlin.</p>
  ${editor({file: 'MovieSearch.kt', tag: 'Kotlin · ST/ORM', code: CODE_SEARCH})}
  <p>The <code>where</code> line tells you what the search box does. You pass in exactly what the user typed and choose which fields to search. ST/ORM follows <code>Movie_.director.name</code> and adds the join for you.</p>
  <p>Every word has to match somewhere, and each word can match a different field. A match can start anywhere in the text, so even <code>ugl leo</code> will find our movie.</p>
  <p>The same line handles the little details, too.</p>
  <ul>
    <li><code>UGLY</code> and <code>ugly</code> give you the same results.</li>
    <li>Quotes keep words together, so <code>"the good"</code> matches that exact phrase.</li>
    <li><code>%</code> and <code>_</code> count as ordinary characters. Searching for <code>50%</code> won't match <code>500</code>.</li>
    <li>Clearing the search box removes the search filter. Any other filters still apply.</li>
  </ul>
  <p>ST/ORM builds the groups of <code>LIKE</code> conditions and passes the search terms to the database as parameters. You can use the same <code>search</code> call on every database ST/ORM supports.</p>

  <h2>Filters and sorting</h2>
  <p>Suppose you only want movies released after 1960, with the newest first. Since <code>search</code> is a regular query condition (a predicate), you can combine it with the filters and sorting you already use.</p>
  ${editor({file: 'MovieSearch.kt', tag: 'Kotlin · ST/ORM', code: CODE_COMBINED})}
  <p>What if you want the best match first? Say you search for <code>Alien</code>. You'd probably expect <em>Alien</em> to come before <em>Alien 3</em>, even though <em>Alien 3</em> is newer.</p>
  <p>Today, <code>search</code> decides which rows match. You choose the order. We're working on ranking results by relevance next.</p>

  <h2>Do you need a search engine?</h2>
  <p>For this movie site, we'd start with the database we already have.</p>
  <p>A dedicated search engine like Elasticsearch or OpenSearch can be worth running if you need typo tolerance, advanced ranking, or search across large amounts of text. It also gives you a second system to run and a second copy of your data to keep in sync.</p>
  <p>As the movie table grows, one thing to watch is how quickly the database can find a few letters in the middle of a title. A regular B-tree index usually won't help with that. On PostgreSQL, a trigram index can speed up those searches without changing the query.</p>

  <h2>Keep it simple, search</h2>
  <p>Imagine you're the next developer to work on the movie site. Someone asks whether users can search by director. You open the movie query and see <code>Movie_.director.name</code> right next to <code>Movie_.title</code>. There's your answer.</p>
  <p>That's what we want application code to tell you. The work of handling quotes, escaping wildcards and building the query belongs in the framework, where we can write it once and test it in one place.</p>
  <p>If you can say it in one sentence, you should be able to write it in one line.</p>

  <div class="cta">
    <a href="/docs/search" class="btn primary">Read the search docs →</a>
    <a href="/blog/" class="btn">More from the blog</a>
  </div>
</div>`;

export default function Page() {
  return <BlogPage title={TITLE} description={DESC} slug={SLUG} dateISO={DATE} body={BODY} />;
}
