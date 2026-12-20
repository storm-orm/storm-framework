import React from 'react';
import Head from '@docusaurus/Head';
import {stormFieldHtml, useStormField} from '../../components/storm/stormField';
import {TUT_CSS, navHtml, FOOT_HTML} from '../../components/tutorial/tutorialTheme';

// The example-projects hub at /examples, rendered in the landing-page style
// (see tutorialTheme.js). Three complete movie-browser applications built on
// the public IMDB dataset: the same app on Ktor and Spring Boot, in Kotlin
// and Java. Each card links to its detail page (README rendered inline by
// the example-readmes plugin, with the clone command and GitHub link).
//
// These are applications to read and run, not to start from: a project begins
// at /templates, where the same stacks are one vertical slice each.
//
// The Ktor GraalVM variant, extended into Moviedome, runs live at moviedome.org, hosted on Freepod. The
// Freepod panel uses their own developer copy (freepod.eu/dev) and their mark
// next to the name set as text, as their own footer shows it.

const LIVE_CSS = `
  .storm-tut .live{max-width:1080px;margin:0 auto;padding:20px 24px 6px;position:relative;z-index:1}
  .storm-tut .live .panel{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:24px;align-items:center;border:1px solid var(--border);padding:20px 22px;background:var(--panel-2)}
  .storm-tut .live .tt{font-size:16.5px;font-weight:650;letter-spacing:-.01em}
  .storm-tut .live .tt .arrow{color:var(--accent);margin-left:8px}
  .storm-tut .live .td,.storm-tut .live p{color:var(--muted);font-size:13.5px;line-height:1.62;margin:8px 0 0}
  .storm-tut .live .td a,.storm-tut .live p a{color:var(--accent)}
  .storm-tut .live a:hover{text-decoration:underline}
  .storm-tut .live .tm{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}
  .storm-tut .live .shot{display:block}
  .storm-tut .live .shot img{display:block;width:100%;height:auto;border:1px solid var(--border-soft);}
  .storm-tut .live .side{display:flex;flex-direction:column;gap:16px}
  .storm-tut .live .tm{font-size:13px;color:var(--muted);gap:0}
  .storm-tut .live .tm span:not(:last-child)::after{content:"/";color:var(--faint);margin:0 8px}
  .storm-tut .live .host{border-top:1px solid var(--border-soft);padding-top:16px}
  .storm-tut .live .brand{display:flex;gap:12px;align-items:center}
  .storm-tut .live .logo{width:32px;height:32px;flex:none}
  .storm-tut .live .eyebrow{font-size:11.5px;font-weight:600;letter-spacing:.09em;text-transform:uppercase;color:var(--muted)}
  .storm-tut .live .name{font-size:15.5px;font-weight:650;letter-spacing:-.01em}
  .storm-tut .live code{font-family:var(--mono);font-size:.9em;background:var(--panel);border:1px solid var(--border-soft);padding:1px 6px;color:var(--plain);white-space:nowrap}
  @media (max-width:760px){
    .storm-tut .live .panel{grid-template-columns:1fr;gap:18px}
  }
`;

const TITLE = 'ST/ORM Example Projects · Complete applications built with Storm';
const DESC =
  'Complete example applications built with Storm ORM: a movie browser on ' +
  'the public IMDB dataset, implemented on Spring Boot 4 and Ktor, in Kotlin ' +
  'and Java. Clone one, run it, and read idiomatic Storm in a real project; ' +
  'to begin a project of your own, start from a template instead.';

const BODY = `
${navHtml('examples')}

<div class="pagehero">
  <h1>Real applications,<br><span class="grad"><span class="ol">built with</span> Storm.</span></h1>
  <p class="sub">The same movie browser on the public IMDB dataset, built on Ktor and Spring Boot, in Kotlin and Java, with GraalVM native-image variants. The Ktor native image, extended into Moviedome, runs live at <a href="https://moviedome.org">moviedome.org</a>. Each one shows idiomatic Storm at the scale of a real application. Clone one and run it with Docker and Gradle. Beginning a project of your own? Start from a <a href="/templates/">template</a>: the same stacks, one vertical slice each, with nothing to delete first.</p>
  ${stormFieldHtml('examples')}
</div>

<div class="shead" id="live"><span class="mark">//</span>Try it live<span class="sdesc">The Ktor GraalVM example, extended into Moviedome and running in production on the public IMDb and TMDB datasets.</span></div>
<div class="live">
  <div class="panel">
    <div class="side">
      <div class="app">
        <div class="tt"><a href="https://moviedome.org">moviedome.org<span class="arrow">↗</span></a></div>
        <div class="td">Moviedome started as the <a href="/examples/kotlin-ktor-graalvm/">Ktor GraalVM example</a> and grew into a free movie site, built to showcase the power of Storm: recommendations for tonight, what plays in cinemas, movie nights with friends, and a community around it. It runs in production on the public IMDb and TMDB datasets, and every page is a Storm query against PostgreSQL, served by a native binary.</div>
        <div class="tm"><span>Kotlin</span><span>Ktor 3</span><span>GraalVM</span><span>PostgreSQL</span></div>
      </div>
      <div class="host">
        <div class="brand"><img class="logo" src="/img/partners/freepod.svg" alt="Freepod logo" width="32" height="32" /><div><div class="eyebrow">Hosted on</div><div class="name">Freepod</div></div></div>
        <p>Agentic and artisanal hosting in the EU. Deploy your own app with one command, <code>freepod deploy</code>, by hand or with your coding agent: any stack, with Postgres, object storage and sign-in built in. <a href="https://freepod.eu/dev">Freepod for developers →</a></p>
      </div>
    </div>
    <a class="shot" href="https://moviedome.org"><img src="/img/examples/moviedome.jpg" alt="The Moviedome home page: a featured movie and suggestions for what to watch tonight" width="960" height="607" loading="lazy" /></a>
  </div>
</div>

<div class="shead" id="projects"><span class="mark">//</span>Example projects<span class="sdesc">Server-rendered movie browsers: entities, repositories, projections, pagination, transactions, and tests in a working application. Written to be read, not to be started from.</span></div>
<div class="cards">
  <a class="tcard only-kotlin" href="/examples/kotlin-ktor/">
    <div class="tt">Storm Movies · Kotlin + Ktor<span class="arrow">→</span></div>
    <div class="td">A server-rendered movie browser on Ktor 3 with the Storm plugin: automatic repository registration, service wiring with ktor-server-di, coroutine-native transactions, kotlinx.serialization for the JSON APIs, and Playwright-driven interface tests.</div>
    <div class="tm"><span>Kotlin</span><span>Ktor 3</span><span>PostgreSQL</span></div>
  </a>
  <a class="tcard only-kotlin" href="/examples/kotlin-spring-boot/">
    <div class="tt">Storm Movies · Kotlin + Spring Boot 4<span class="arrow">→</span></div>
    <div class="td">The same movie browser on Spring Boot 4 with immutable data-class entities, metamodel-based queries, coroutine-native transactions, and schema validation. PostgreSQL with Flyway migrations; repository tests on H2 with storm-test.</div>
    <div class="tm"><span>Kotlin</span><span>Spring Boot 4</span><span>PostgreSQL</span></div>
  </a>
  <a class="tcard only-java" href="/examples/java-spring-boot/">
    <div class="tt">Storm Movies · Java + Spring Boot 4<span class="arrow">→</span></div>
    <div class="td">The Java flavor on Java 21: immutable record entities, metamodel-based queries, Spring-managed transactions, and schema validation. No JPA, no proxies, no persistence context.</div>
    <div class="tm"><span>Java 21</span><span>Spring Boot 4</span><span>PostgreSQL</span></div>
  </a>
</div>

<div class="shead" id="graalvm"><span class="mark">//</span>GraalVM native images<span class="sdesc">The same applications compiled to native binaries: sub-second startup, the data layer registered by Storm itself, verified by the same Playwright suites.</span></div>
<div class="cards">
  <a class="tcard only-kotlin" href="/examples/kotlin-ktor-graalvm/">
    <div class="tt">Storm Movies · Ktor · GraalVM<span class="arrow">→</span></div>
    <div class="td">The Ktor movie browser as a native image: storm-core ships a GraalVM feature that registers entities and repositories from the compile-time type index, so the data layer needs no native configuration at all. Extended into Moviedome, running live at moviedome.org.</div>
    <div class="tm"><span>Kotlin</span><span>Ktor 3</span><span>GraalVM</span><span>PostgreSQL</span><span>Live</span></div>
  </a>
  <a class="tcard only-kotlin" href="/examples/kotlin-spring-boot-graalvm/">
    <div class="tt">Storm Movies · Kotlin + Spring Boot 4 · GraalVM<span class="arrow">→</span></div>
    <div class="td">The Spring Boot movie browser as a native image: entities and scanned repositories registered automatically through Storm's Spring AOT hints, startup around a quarter of a second, and the full Playwright suite running against the native binary.</div>
    <div class="tm"><span>Kotlin</span><span>Spring Boot 4</span><span>GraalVM</span><span>PostgreSQL</span></div>
  </a>
  <a class="tcard only-java" href="/examples/java-spring-boot-graalvm/">
    <div class="tt">Storm Movies · Java + Spring Boot 4 · GraalVM<span class="arrow">→</span></div>
    <div class="td">The Java movie browser as a native image: entities, scanned repositories and the result records its queries select into registered by Storm, startup in about a quarter of a second, and one small class for the hints the web stack needs.</div>
    <div class="tm"><span>Java 21</span><span>Spring Boot 4</span><span>GraalVM</span><span>PostgreSQL</span></div>
  </a>
</div>

<div class="shead" id="templates"><span class="mark">//</span>Starting a project?<span class="sdesc">An example is an application to read. A template is what your own project begins as.</span></div>
<div class="cards">
  <a class="tcard" href="/templates/">
    <div class="tt">Starter templates<span class="arrow">→</span></div>
    <div class="td">The same stacks at their smallest: two entities, one repository query, one service, two endpoints and their tests, around three hundred lines. Each is a GitHub template that runs on H2 the moment you clone it.</div>
  </a>
</div>

${FOOT_HTML}
`;

export default function Examples() {
  useStormField();
  return (
    <>
      <Head>
        <html lang="en" />
        <title>{TITLE}</title>
        <meta name="description" content={DESC} />
        <link rel="canonical" href="https://orm.st/examples/" />
        <meta property="og:type" content="website" />
        <meta property="og:title" content={TITLE} />
        <meta property="og:description" content={DESC} />
        <meta name="twitter:title" content={TITLE} />
        <meta name="twitter:description" content={DESC} />
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          href="https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap"
          rel="stylesheet"
        />
      </Head>
      <style dangerouslySetInnerHTML={{__html: TUT_CSS + LIVE_CSS}} />
      <div className="storm-tut" dangerouslySetInnerHTML={{__html: BODY}} />
    </>
  );
}
