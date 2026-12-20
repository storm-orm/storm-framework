import React, {useEffect} from 'react';
import Head from '@docusaurus/Head';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import {ROOT_CSS} from '../components/tutorial/tutorialTheme';
import {stormFieldHtml, useStormField} from '../components/storm/stormField';
import {WORKLOADS} from '../components/benchmarks/workloads';

// The Storm landing page. The markup/CSS/JS are kept close to the hand-built
// design (landing-drafts/2-live.html) and mounted here so it serves at `/`, in
// front of the docs (which now live under `/docs`). The <style> is rendered
// inside the component so it only applies while this page is mounted and never
// leaks into the docs theme.
//
// Motion budget: the page carries two automatic animations. The editor types
// its first snippet once on mount, and the storm field behind the page moves
// slowly and faintly (see src/components/storm/stormField.js for its own
// budget). The headline is static, the benchmark comparison changes only when
// the visitor picks a framework, and nothing else loops. Under
// `prefers-reduced-motion: reduce` every element renders in its finished state
// instead of a slower animation.

const GH = 'https://github.com/storm-orm/storm-framework';

// The community server. A permanent invite (no expiry, no use limit): Discord's
// default invites lapse after seven days, and a dead invite on the site would
// go unnoticed for a long time. Kept out of the production
// evaluation section by design — that block answers "can I adopt this?" with
// facts a reader can check, and a chat link is a different kind of claim.
const DISCORD = 'https://discord.gg/SgQpcweUJD';

// The address that reaches the engineers behind Storm directly. Security and
// conduct reports have their own address, dev@orm.st.
const CONTACT_EMAIL = 'hello@orm.st';

// The CLI commands. The hero's terminal scene runs `init` through npx, so a
// visitor can copy one line without installing anything; the agentic coding
// section installs the CLI once and then uses the `storm` commands.
const CLI_INIT = 'npx @storm-orm/cli init';
const CLI_INSTALL = 'npm install -g @storm-orm/cli';

const CSS = `
  ${ROOT_CSS}
  .storm-home a{color:inherit;text-decoration:none}
  .storm-home *{box-sizing:border-box}
  .storm-home .wrap{max-width:1120px;margin:0 auto;padding:0 24px}
  /* One focus ring for every interactive control on the page: links, buttons,
     the scene tabs and the benchmark chips. Keyboard-only (:focus-visible), so
     it never fires on a mouse click. */
  .storm-home a:focus-visible,.storm-home button:focus-visible,.storm-home [tabindex]:focus-visible,
  .storm-home .nav-toggle-cb:focus-visible + .nav-toggle{outline:2px solid var(--accent);outline-offset:3px}

  .storm-home nav{position:sticky;top:0;z-index:20;background:var(--bg);border-bottom:1px solid var(--border)}
  .storm-home .nav{display:flex;align-items:center;justify-content:space-between;height:58px}
  .storm-home .brand{flex:none;white-space:nowrap;display:flex;align-items:center;gap:10px;font-family:var(--display);font-size:22px;font-weight:900;letter-spacing:.02em}
  .storm-home .logo{height:26px;width:auto;display:block;position:relative;top:-1px}
  /* The language of the examples, next to the wordmark: a pair of buttons, one
     pressed. Until the visitor has chosen, an accent outline and marker show
     that there is a choice to make. */
  .storm-home .lang{position:relative;display:inline-flex;margin-left:4px;border:1px solid var(--border);font-family:var(--mono);font-size:11px;font-weight:400;letter-spacing:.02em;text-transform:none}
  .storm-home .lang .lg{white-space:nowrap;font:inherit;color:var(--faint);background:transparent;border:0;border-radius:0;padding:5px 9px;cursor:pointer;transition:color .12s,background-color .12s}
  .storm-home .lang .lg + .lg{border-left:1px solid var(--border)}
  .storm-home .lang .lg:hover{color:var(--accent)}
  .storm-home .lang .lg[aria-pressed="true"]{color:var(--bg);background:var(--accent)}
  .storm-home .lang .lg[aria-pressed="true"]:hover{color:var(--bg)}
  /* Before the choice: no language is filled in, and the switch asks for one. */
  .storm-home .lang.undecided{border-color:var(--accent)}
  .storm-home .lang.undecided .lg[aria-pressed="true"]{color:var(--text);background:transparent}
  .storm-home .lang.undecided::after{content:"";position:absolute;top:-4px;right:-4px;width:7px;height:7px;background:var(--accent)}
  .storm-home .lang.undecided::before{content:"↑ choose your language";position:absolute;top:calc(100% + 9px);left:-1px;white-space:nowrap;padding:3px 8px;font-weight:500;color:var(--bg);background:var(--accent)}
  /* Content written for one language. Kotlin is what the page holds until Java is chosen. */
  .storm-home:not(.lang-java) .only-java{display:none}
  .storm-home.lang-java .only-kotlin{display:none}
  .storm-home .nav-links{display:flex;align-items:center;gap:24px;font-size:14px;font-weight:500;color:var(--muted)}
  .storm-home .nav-links a{white-space:nowrap}
  .storm-home .nav-links a:hover{color:var(--text)}
  .storm-home .nav-toggle{display:none}
  /* Off entirely above the breakpoint, where the links are always visible and a
     toggle would only add a dead tab stop. */
  .storm-home .nav-toggle-cb{display:none}
  .storm-home .btn{display:inline-flex;align-items:center;gap:8px;height:40px;padding:0 18px;font-size:14.5px;
    font-weight:600;color:var(--text);border:1px solid var(--border);background:var(--bg);transition:background .12s,color .12s,border-color .12s;cursor:pointer}
  .storm-home .btn:hover{border-color:var(--accent);color:var(--accent)}
  .storm-home .btn.primary{background:var(--accent);color:var(--accent-ink);border-color:var(--accent)}
  .storm-home .btn.primary:hover{background:var(--text);border-color:var(--text);color:var(--accent-ink)}
  .storm-home .btn.go{height:46px;padding:0 24px;font-size:15.5px}

  .storm-home header{padding:54px 0 34px;position:relative}
  .storm-home header .wrap{position:relative;z-index:1}
  /* Static two-line headline at poster scale, in capitals of the display face.
     The whole proposition is on screen at once rather than swapping, so nothing
     above the fold moves on a timer and the line the visitor started reading
     is still there when they finish. The first line is the claim, the second
     the product, in the accent. The face is condensed: at 104px the longer
     line still leaves the right third of the lane to the low of the storm
     field (stormField.js), which is anchored to this header. */
  /* The lines are led wide enough for the slash of the name, which is taller
     than the capitals, to clear the line above it. The negative margin takes
     back the leading above the first line and below the last. */
  .storm-home h1{font-family:var(--display);font-size:clamp(46px,8.6vw,104px);line-height:1.05;letter-spacing:.005em;font-weight:900;text-transform:uppercase;margin:-.085em 0}
  .storm-home h1 .hline{display:block}
  .storm-home .grad{color:var(--accent)}
  /* Small capitals for the few places a label is needed: the name of a
     control, the head of a column. Set in the sans, not the mono, which is
     kept for code, commands and readings. */
  .storm-home .label{font-size:11.5px;font-weight:600;letter-spacing:.09em;text-transform:uppercase;color:var(--muted)}

  /* The benchmark readout. A row of plain text tabs picks the library to
     compare against; the pressed one is underlined in the accent, the same
     mark the navigation uses for the current page. */
  .storm-home section.bench{padding:64px 0 0}
  .storm-home .vs-chips{display:flex;align-items:baseline;flex-wrap:wrap;gap:6px 22px;margin-bottom:10px}
  .storm-home .vs-label{margin-right:6px}
  .storm-home .vs-chips button{font:inherit;font-size:14.5px;font-weight:500;color:var(--muted);background:none;border:0;border-radius:0;
    padding:6px 0;cursor:pointer;box-shadow:inset 0 -2px 0 transparent;transition:color .12s}
  .storm-home .vs-chips button:hover{color:var(--text)}
  .storm-home .vs-chips button[aria-pressed="true"]{color:var(--text);box-shadow:inset 0 -2px 0 var(--accent)}
  .storm-home .vs-bench{margin-left:auto;font-size:14.5px;font-weight:600;color:var(--accent);white-space:nowrap}
  .storm-home .vs-bench:hover{text-decoration:underline;text-underline-offset:4px}
  /* The three results are rows of one table, not three cards: the figure, what
     it counts, and the figure drawn to scale. Columns are deliberately
     unequal; the reading is the first thing the eye should land on.
     Reserved height: the rows carry captions of different lengths, and the
     visitor switches between them in place. Without a floor the table would
     resize under the pointer as the copy changes. */
  .storm-home .readout{border-top:1px solid var(--border)}
  .storm-home .bback{display:grid;grid-template-columns:minmax(0,4fr) minmax(0,5fr) minmax(0,3fr);gap:12px 48px;align-items:center;
    min-height:124px;padding:20px 0;border-bottom:1px solid var(--border)}
  .storm-home .bnum{font-family:var(--display);font-size:clamp(52px,6.4vw,76px);font-weight:900;line-height:.86;text-transform:uppercase;color:var(--accent);white-space:nowrap}
  /* A figure is set in two ways at once: the number filled, the words around
     it in outline (see .ol in the shared styles), here in the figure's own
     colour. */
  .storm-home .bnum .ol{-webkit-text-stroke-color:var(--accent)}
  /* The first result leads: its figure at poster scale with its caption under
     it, and beside them the twelve workloads plotted. */
  .storm-home .bback.lead{grid-template-columns:minmax(0,1fr) minmax(0,1fr);grid-template-rows:auto 1fr;gap:20px 56px;align-items:start;padding:34px 0 30px}
  .storm-home .bback.lead .bnum{font-size:clamp(76px,13.4vw,158px)}
  /* Words ahead of the number ("Within 12%") stand over it as a smaller line,
     so the number keeps its place and its size in every comparison. */
  .storm-home .bback.lead .bnum .pre{display:block;font-size:.38em;line-height:1;margin-bottom:.1em}
  .storm-home .bback.lead .bmeter{grid-column:2;grid-row:1 / span 2}
  /* The plot. One row per workload, ordered by Storm's own cost, and across
     it the time an operation takes as a multiple of hand-written JDBC. Two
     traces run down the rows: Storm's in the accent, the other library's in
     grey, and the ground between them is hatched wherever Storm is the
     faster. The key stands over the names, in the corner the scale leaves
     free. Positions are percentages of the plot, so it keeps its shape at
     any width while the type stays its size. */
  .storm-home .trace{--trow:25px;display:grid;grid-template-columns:max-content minmax(0,1fr);gap:0 18px;font-size:12.5px;line-height:1;color:var(--muted)}
  .storm-home .tkeys{display:flex;gap:16px;height:24px;color:var(--text);font-weight:500;white-space:nowrap}
  .storm-home .tkey{display:inline-flex;align-items:center;gap:7px;height:12.5px}
  .storm-home .tkey .tdot{position:static;margin:0;flex:none}
  .storm-home .tkey[hidden]{display:none}
  .storm-home .taxis{position:relative;height:24px}
  .storm-home .taxis span{position:absolute;top:0;transform:translateX(-50%);font-variant-numeric:tabular-nums;white-space:nowrap}
  .storm-home .taxis span:first-child{color:var(--text);font-weight:600}
  .storm-home .taxis span:last-child{transform:translateX(-100%)}
  .storm-home .tnames{display:flex;flex-direction:column}
  .storm-home .tnames span{height:var(--trow);line-height:var(--trow);white-space:nowrap}
  .storm-home .tplot{position:relative;height:calc(var(--trow) * 12);
    background:linear-gradient(to bottom,transparent calc(50% - .5px),var(--border-soft) calc(50% - .5px) calc(50% + .5px),transparent calc(50% + .5px)) 0 0/100% var(--trow)}
  .storm-home .tgrid{position:absolute;top:-6px;bottom:0;width:1px;background:var(--border-soft)}
  .storm-home .tgrid.base{background:var(--faint)}
  .storm-home .tlayer,.storm-home .tlead,.storm-home .tplot svg{position:absolute;inset:0;width:100%;height:100%}
  .storm-home .tlayer[hidden]{display:none}
  .storm-home .tlead{background:repeating-linear-gradient(117deg,transparent 0 5px,var(--faint) 5px 6px)}
  .storm-home .tplot svg{overflow:visible}
  .storm-home .tplot polyline{fill:none;stroke:var(--muted);stroke-width:1.5;vector-effect:non-scaling-stroke;stroke-linejoin:round}
  .storm-home .tplot .tus polyline{stroke:var(--accent);stroke-width:2.5}
  .storm-home .tdot{position:absolute;width:9px;height:9px;margin:-4.5px 0 0 -4.5px;border-radius:50%;background:var(--bg);border:1.5px solid var(--muted)}
  .storm-home .tdot.us{background:var(--accent);border-color:var(--accent)}
  .storm-home .tfoot{grid-column:1 / -1;margin-top:14px;line-height:1.4}
  .storm-home .bcopy h3{margin:0 0 5px;font-size:17px;font-weight:600;letter-spacing:-.005em}
  .storm-home .bcopy p{margin:0;color:var(--body);font-size:14.5px;line-height:1.55;text-wrap:pretty}
  /* A saving drawn ("78% fewer lines"): two bars to one scale, the other
     library's at full length and Storm's at what is left. A figure that is
     not a saving is not drawn. */
  .storm-home .meter.bars{display:grid;grid-template-columns:auto 1fr;gap:5px 12px;align-items:center}
  .storm-home .meter.bars b{font-size:11px;font-weight:500;color:var(--muted)}
  .storm-home .meter.bars i{display:block;height:7px;background:var(--faint)}
  .storm-home .meter.bars i.us{background:var(--accent)}
  @media(max-width:820px){
    .storm-home .bback,.storm-home .bback.lead{grid-template-columns:1fr;grid-template-rows:auto;min-height:0;gap:12px}
    .storm-home .bmeter{max-width:320px}
    .storm-home .bback.lead .bmeter{grid-column:1;grid-row:auto;max-width:none;margin-top:14px}
    .storm-home .trace{--trow:22px;gap:0 12px;font-size:11.5px}
    .storm-home .vs-bench{margin-left:0;flex-basis:100%}
  }
  @media(max-width:600px){
    /* Tighten the fold: campaign traffic is ~100% mobile and the hero CTA must
       be tappable without scrolling, so shrink the header spacing and sub copy
       and stack the buttons full-width. */
    .storm-home h1{font-size:clamp(34px,10.2vw,52px)}
    .storm-home header{padding:30px 0 26px}
    .storm-home .sub{font-size:15.5px;margin-top:18px}
    .storm-home .sub-lead{font-size:16.5px;margin-top:16px}
    .storm-home .hero-cta{margin-top:20px}
    .storm-home .hero-cta .btn{flex:1 1 100%;justify-content:center;height:44px}
    .storm-home .stage{margin-top:36px}
  }
  .storm-home .sub{max-width:600px;margin:24px 0 0;color:var(--body);font-size:17.5px;line-height:1.62;text-wrap:pretty}
  /* Three tiers under the headline: what it is called (h1), what category it is
     in (.sub-lead), then what makes it different (.sub). The lead sits a shade
     brighter than the detail so the break reads as hierarchy rather than as a
     paragraph that happens to be short. */
  .storm-home .sub-lead{color:var(--text);font-size:19px;margin-top:24px}
  .storm-home .sub-lead + .sub{margin-top:10px}
  .storm-home .sub a{color:var(--text);text-decoration:underline;text-decoration-color:var(--accent);text-underline-offset:3px}
  .storm-home .sub a:hover{color:var(--accent)}
  .storm-home .cta{display:flex;gap:12px;margin-top:32px;flex-wrap:wrap}
  /* Hero CTA: the primary conversion action, kept high so it sits above the
     fold on phones. */
  .storm-home .hero-cta{margin-top:28px}
  /* The copyable command chip, used in the agentic coding section.
     The check mark replaces the copy icon for a moment after a copy. */
  .storm-home .clichip{display:inline-flex;align-items:center;gap:10px;height:38px;padding:0 12px;border-radius:0;cursor:pointer;
    font-family:var(--mono);font-size:13px;color:var(--text);border:1px solid var(--border);background:var(--statusbg);transition:border-color .12s}
  .storm-home .clichip:hover{border-color:var(--accent)}
  .storm-home .clichip code{font-family:inherit;font-size:inherit;background:none;border:0;padding:0;color:inherit;white-space:nowrap}
  .storm-home .clichip .dollar{color:var(--accent)}
  .storm-home .clichip .ico{width:14px;height:14px;flex:none;color:var(--muted);margin-left:auto}
  .storm-home .clichip .ico-check{display:none;color:var(--green)}
  .storm-home .clichip.on{border-color:var(--green)}
  .storm-home .clichip.on .ico-copy{display:none}
  .storm-home .clichip.on .ico-check{display:inline-block}

  /* The demo. On the left an index of the seven examples, set like the
     contents of a manual: a number and a name each, in the display face. On
     the right the selected example, its top edge on the line of the index's
     top rule. The yellow square marks the selected entry in the index and the
     file in the title bar: the same mark at both ends of the connection. The
     index has a heading that says what the whole block is, set at the height
     of the example's title bar so the two read as one header line. */
  .storm-home .stage{display:grid;grid-template-columns:212px minmax(0,1fr);gap:0 44px;align-items:start;margin:58px 0 0}
  .storm-home .glance{display:flex;align-items:center;height:45px;margin:0;border-top:1px solid var(--border);
    font-family:var(--sans);font-size:11.5px;font-weight:600;line-height:1;letter-spacing:.09em;text-transform:uppercase;color:var(--text)}
  .storm-home .scenes{display:flex;flex-direction:column;border-top:1px solid var(--border)}
  .storm-home .scenes .s{display:flex;align-items:baseline;gap:14px;appearance:none;background:none;border:0;border-bottom:1px solid var(--border);border-radius:0;
    padding:10px 0 9px;text-align:left;cursor:pointer;color:var(--muted);
    font-family:var(--display);font-size:24px;font-weight:800;line-height:1.05;letter-spacing:.012em;text-transform:uppercase;transition:color .12s}
  .storm-home .scenes .sn{font-family:var(--mono);font-size:11px;font-weight:500;letter-spacing:0;color:var(--faint);font-variant-numeric:tabular-nums;position:relative;top:-3px}
  .storm-home .scenes .s::after{content:"";width:8px;height:8px;margin-left:auto;align-self:center;background:transparent}
  .storm-home .scenes .s:hover{color:var(--text)}
  .storm-home .scenes .s[aria-selected="true"]{color:var(--text)}
  .storm-home .scenes .s[aria-selected="true"] .sn{color:var(--accent)}
  .storm-home .scenes .s[aria-selected="true"]::after{background:var(--accent)}
  .storm-home .editor{border:1px solid var(--border);overflow:hidden;background:var(--panel)}
  .storm-home .ebar{display:flex;align-items:center;gap:8px;height:44px;padding:0 14px 0 18px;border-bottom:1px solid var(--border-soft);background:var(--panel-2)}
  .storm-home .fname{display:inline-flex;align-items:center;font-family:var(--mono);font-size:12.5px;color:var(--muted)}
  .storm-home .fname::before{content:"";width:8px;height:8px;background:var(--accent);margin-right:10px;flex:none}
  /* Copy control for the terminal scene. */
  .storm-home .sqlbtn{margin-left:auto;display:inline-flex;align-items:center;gap:7px;font-size:12.5px;font-weight:500;
    color:var(--muted);background:transparent;border:1px solid var(--border);border-radius:0;padding:4px 10px;cursor:pointer;transition:color .12s,border-color .12s;user-select:none}
  .storm-home .sqlbtn:hover{color:var(--accent);border-color:var(--accent)}
  .storm-home .sqlbtn .ico{width:13px;height:13px;opacity:.9}
  .storm-home .clicopy.on{color:var(--green);border-color:var(--green)}
  /* The SQL bar: the foot of the code block on every example that runs a
     query. It opens the statements the code above produces, in place. A full
     row rather than a button in a corner, because showing what runs is the
     point of the product. */
  .storm-home .sqlbar{display:flex;align-items:center;gap:10px;width:100%;height:42px;padding:0 18px;border:0;border-top:1px solid var(--border-soft);border-radius:0;
    background:var(--statusbg);font:inherit;font-size:13.5px;font-weight:500;color:var(--body);text-align:left;cursor:pointer;transition:color .12s}
  .storm-home .sqlbar:hover{color:var(--accent)}
  .storm-home .sqlbar .ar{font-family:var(--mono);color:var(--accent)}
  .storm-home .sqlbar:focus-visible{outline-offset:-2px}
  .storm-home .sqlconsole{display:none;border-top:1px solid var(--border-soft);background:var(--statusbg)}
  .storm-home .editor.show-sql .sqlconsole{display:block}
  /* Solid background required on the horizontal scroller: on iOS Safari an
     overflow-x:auto element gets its own compositing layer, and a transparent
     one paints the scrolled-in region black instead of showing the ancestor
     background. Match .sqlconsole so it's visually identical. */
  .storm-home #sqlpanel{margin:0;padding:14px 18px 18px;font-family:var(--mono);font-size:12.5px;line-height:1.75;white-space:pre;overflow-x:auto;color:var(--plain);background:var(--statusbg)}
  .storm-home .sqlk{color:var(--accent)}
  .storm-home .sqlq{color:var(--str)}
  .storm-home .sqlc{color:var(--com)}

  /* The floor matches the tallest snippet (16 lines), so the block is the same
     height from first paint through every example the visitor opens: the
     typewriter never grows the box and nothing below it moves. */
  .storm-home .codearea{display:flex;min-height:450px;background:var(--panel)}
  /* Opaque background (see #sqlpanel note): the horizontal scroller must paint
     its own background or iOS renders the off-screen columns black. */
  .storm-home #code{margin:0;padding:20px 22px 14px;font-family:var(--mono);font-size:13.5px;line-height:26px;white-space:pre;overflow-x:auto;flex:1;background:var(--panel)}
  /* Docusaurus styles bare <pre> with a light code-block background (and rounded box) in
     light color mode; neutralize it so the landing editor keeps its dark chrome regardless
     of the active Docusaurus theme. */
  .storm-home pre{background:transparent;border:0;border-radius:0;box-shadow:none}
  /* The principles example is not code: twelve terms with a line each, set as
     a plain three-column list under hairlines. */
  .storm-home #benefits{display:none}
  .storm-home .codearea.show-benefits #code{display:none}
  .storm-home .codearea.show-benefits #benefits{display:grid;flex:1}
  .storm-home .bgrid{grid-template-columns:repeat(3,1fr);gap:0 28px;padding:10px 22px 16px;align-content:start}
  .storm-home .bcell{padding:12px 0 13px;border-bottom:1px solid var(--border-soft);opacity:0;transition:opacity .3s ease}
  .storm-home .bcell.in{opacity:1}
  .storm-home .bcell .bt{display:block;font-size:14.5px;font-weight:600;color:var(--text);margin-bottom:3px}
  .storm-home .bcell .bd{display:block;font-size:13px;line-height:1.5;color:var(--body)}
  .storm-home .cursor{display:inline-block;width:8px;height:1.05em;background:var(--accent);vertical-align:text-bottom;
    margin-bottom:1px;animation:storm-blink 1s steps(2,start) infinite}
  @keyframes storm-blink{50%{opacity:0}}
  /* Without room for two columns the index lies across the top as a wrapping
     row, the selected entry underlined. */
  @media(max-width:920px){
    .storm-home .stage{grid-template-columns:1fr}
    .storm-home .glance{height:auto;border-top:0;margin-bottom:10px}
    .storm-home .scenes{flex-direction:row;flex-wrap:wrap;gap:2px 22px;border-top:0;margin-bottom:22px}
    .storm-home .scenes .s{border-bottom:0;padding:5px 0;gap:8px;font-size:21px;box-shadow:inset 0 -2px 0 transparent}
    .storm-home .scenes .s::after{content:none}
    .storm-home .scenes .s[aria-selected="true"]{box-shadow:inset 0 -2px 0 var(--accent)}
  }

  .storm-home .code-k{color:var(--kw)}.storm-home .code-t{color:var(--type)}.storm-home .code-s{color:var(--str)}.storm-home .code-c{color:var(--com)}
  .storm-home .code-f{color:var(--fn)}.storm-home .code-n{color:var(--num)}.storm-home .code-a{color:var(--anno)}.storm-home .code-pl{color:var(--plain)}.storm-home .code-m{color:var(--muted)}

  /* Sections do not share one rhythm. The space before a section says how
     far it stands from the one above: the readout follows the demo closely,
     the two arguments of the page (agentic coding, production) each open
     after a long pause. */
  .storm-home h2{font-family:var(--display);font-size:clamp(38px,5.2vw,60px);line-height:.94;letter-spacing:.005em;font-weight:900;text-transform:uppercase;margin:0;text-wrap:balance}
  .storm-home h2 .hline{display:block}
  .storm-home .lede{color:var(--body);font-size:17px;line-height:1.62;margin:22px 0 0;max-width:62ch;text-wrap:pretty}

  /* Agentic coding. Two unequal columns on one grid: the claim and its
     argument on the left, the three reasons as a plain ruled list on the
     right. No cards, no icons: three sentences do not need a container each.
     The agent setup below continues on the same two columns. */
  .storm-home section.agents{padding:132px 0 104px}
  .storm-home .split,.storm-home .agentkit{display:grid;grid-template-columns:minmax(0,11fr) minmax(0,9fr);gap:40px 72px;align-items:start}
  .storm-home .points{border-top:1px solid var(--border)}
  .storm-home .point{padding:20px 0 22px;border-bottom:1px solid var(--border)}
  .storm-home .point h3{margin:0 0 6px;font-size:18px;font-weight:600;letter-spacing:-.005em}
  .storm-home .point p{margin:0;color:var(--body);font-size:15px;line-height:1.62;text-wrap:pretty}
  /* On the split the first rule of the list aligns with the cap height of the
     headline beside it, not with the top of its line box. */
  @media(min-width:921px){.storm-home .points{margin-top:7px}}
  /* The plate between the argument and the setup: the statement one call
     runs, drawn. Its lines stand down the left edge in the order they are
     written, and under each clause that names a table the rule the line
     stands on sweeps out to that table and on to the head of the plate. It
     is a drawing for a wide page; below the two-column layout it is left out
     and the three points above carry the argument alone. */
  .storm-home .plate{margin-top:76px}
  .storm-home .plate svg{display:block;width:100%;height:auto;overflow:visible}
  .storm-home .plate text{font-family:var(--mono);font-size:12.5px;fill:var(--body)}
  .storm-home .plate .pk{fill:var(--accent)}
  .storm-home .plate .pq{fill:var(--str)}
  .storm-home .plate .pcall{font-size:13.5px;fill:var(--text)}
  .storm-home .plate .pname{font-family:var(--display);font-size:25px;font-weight:800;letter-spacing:.012em;fill:var(--text)}
  .storm-home .plate .pline{font-family:var(--display);font-size:46px;font-weight:900;letter-spacing:.005em;fill:var(--text);text-anchor:end}
  .storm-home .plate .pline.ol{fill:none;stroke:var(--text);stroke-width:1.5px}
  .storm-home .plate path{fill:none;stroke:var(--border);stroke-width:1.25}
  .storm-home .plate path.reach{stroke:var(--muted);stroke-width:1.5}
  .storm-home .plate .prule{stroke:var(--border);stroke-width:1}
  .storm-home .plate .pmark{fill:var(--accent)}
  @media(max-width:920px){.storm-home .plate{display:none}}
  .storm-home .agentkit{margin-top:76px}
  .storm-home .agentkit h3{margin:0 0 10px;font-size:22px;font-weight:600;letter-spacing:-.01em}
  .storm-home .agentkit p{margin:0;color:var(--body);font-size:15px;line-height:1.65;max-width:58ch;text-wrap:pretty}
  .storm-home .agentkit p code{font-family:var(--mono);font-size:13px;color:var(--text)}
  .storm-home .agentkit .akcopy a{display:inline-block;margin-top:18px;margin-right:22px;color:var(--accent);font-size:14.5px;font-weight:600}
  .storm-home .agentkit .akcopy a:hover{text-decoration:underline;text-underline-offset:4px}
  /* The MCP server's guarantees as a plain checked list. */
  .storm-home .aksafe{display:flex;flex-wrap:wrap;gap:6px 22px;margin-top:16px}
  .storm-home .aksafe span{display:inline-flex;align-items:baseline;gap:8px;font-size:14px;font-weight:500;color:var(--text)}
  .storm-home .aksafe span::before{content:"✓";color:var(--green)}
  .storm-home .akcmds{display:flex;flex-direction:column;gap:16px}
  .storm-home .akcmd .clichip{width:100%}
  .storm-home .aknote{display:block;margin-top:7px;color:var(--muted);font-size:13.5px;line-height:1.5}
  .storm-home .aknote code,.storm-home .akreq code{font-family:var(--mono);font-size:12px;color:var(--text);background:none;border:0;padding:0;white-space:nowrap}
  .storm-home .agentkit .akreq{margin:0;color:var(--muted);font-size:13px}
  @media(max-width:920px){
    .storm-home .split,.storm-home .agentkit{grid-template-columns:1fr}
    .storm-home section.agents{padding:88px 0 72px}
    .storm-home .agentkit{margin-top:56px}
  }

  /* Supported databases and integrations, printed on the storm board
     (.storm-board in custom.css): the names set large and divided by slashes,
     a statement of scope at poster scale and not a wall of badges. The two
     groups share the column of labels, so the names start at the same place
     in both, and only space divides them. The labels are in the face and the
     weight of the names, at about half their size.

     On a wide page the groups stand in the column of content, well inside
     the sheet. On a narrower one the sheet is hardly wider than that column,
     so the groups keep their own distance from its sides (--inset) and stand
     a little inside the column.

     Every name carries the slash in front of it, in a box of one width, and
     the row starts that width to the left of where it is cut off. So the
     slash of the first name of a line falls outside, and a line neither
     starts nor ends with one however the names wrap.

     The slashes are painted on the bare wood by hand. Paint on OSB is never
     even: it is lighter on a pale strand and deeper in a gap, so the row is
     laid over the sheet as hard light, which lets the strands under a slash
     shade it and leaves the black of the names black. And a brush on rough
     wood leaves an uneven edge and skips a fibre here and there, which is what
     the filters do (PAINT_FILTERS below). */
  .storm-home .strip{--label:clamp(17px,2vw,23px);position:relative;display:grid;grid-template-columns:calc(var(--label) * 7.5) 1fr;gap:10px 32px;align-items:center;max-width:none;padding:clamp(22px,2.4vw,32px) max(calc(50% - 536px),calc(var(--edge) + var(--inset))) 0}
  .storm-home .strip + .strip{padding-top:clamp(36px,5.4vw,72px);padding-bottom:clamp(38px,4.8vw,62px)}
  .storm-home .db-label{font-family:var(--display);font-size:var(--label);font-weight:900;line-height:1;letter-spacing:.035em;text-transform:uppercase;white-space:nowrap}
  .storm-home .dbs{--slash:1.04em;display:flex;flex-wrap:wrap;gap:2px 0;margin-left:calc(-1 * var(--slash));clip-path:inset(-.2em -1em -.2em var(--slash));mix-blend-mode:hard-light;
    font-family:var(--display);font-size:clamp(26px,3.6vw,42px);font-weight:900;line-height:1;text-transform:uppercase}
  .storm-home .dbs span::before{content:"/";content:"/" / "";display:inline-block;width:var(--slash);text-align:center;color:#ffc50a;filter:url(#paint-1)}
  .storm-home .dbs span:nth-child(3n)::before{filter:url(#paint-2)}
  .storm-home .dbs span:nth-child(3n + 1)::before{filter:url(#paint-3)}
  @media(max-width:600px){
    .storm-home .strip{grid-template-columns:1fr;gap:8px}
  }

  /* Production evaluation: the closing section answers "can I adopt this?"
     rather than restating the pitch. It is set as the specification table of a
     technical manual: one row per fact, the name of the fact in the first
     column, its source in the last. The first three rows carry a value in the
     display face; the three after them are prose. */
  .storm-home section.adopt{padding:112px 0 96px}
  .storm-home .facts{margin-top:44px;border-top:1px solid var(--border)}
  .storm-home .fact,.storm-home .srow{display:grid;grid-template-columns:minmax(0,190px) minmax(0,1fr) minmax(0,210px);gap:6px 40px;align-items:center;
    padding:19px 0 20px;border-bottom:1px solid var(--border)}
  .storm-home .fact{grid-template-columns:minmax(0,190px) minmax(0,170px) minmax(0,1fr) minmax(0,210px)}
  .storm-home .fact .flabel,.storm-home .srow h3{margin:0;font-size:15px;font-weight:600;letter-spacing:0;color:var(--text)}
  .storm-home .fact .fval{font-family:var(--display);font-size:38px;font-weight:900;line-height:.9;text-transform:uppercase;color:var(--text);white-space:nowrap}
  .storm-home .fact .fnote,.storm-home .srow p{margin:0;color:var(--body);font-size:14.5px;line-height:1.6;text-wrap:pretty}
  .storm-home .fact .fnote code{font-family:var(--mono);font-size:12.5px;color:var(--text);background:none;border:0;padding:0}
  /* A row naming two integrations links to both; the links stack in the last
     column while the prose beside them spans both lines. A single link spans
     both as well, so it centres on the row like the rest. */
  .storm-home .srow h3,.storm-home .srow p,.storm-home .srow a:only-of-type{grid-row:1 / span 2}
  .storm-home .fact .flink,.storm-home .srow a{grid-column:-2 / -1;color:var(--accent);font-size:14.5px;font-weight:600}
  .storm-home .fact .flink:hover,.storm-home .srow a:hover{text-decoration:underline;text-underline-offset:4px}
  @media(max-width:820px){
    .storm-home .fact,.storm-home .srow{grid-template-columns:1fr;gap:6px}
    .storm-home .srow h3,.storm-home .srow p,.storm-home .srow a:only-of-type{grid-row:auto}
    .storm-home .fact .flink,.storm-home .srow a{grid-column:1}
    .storm-home .fact .fval{margin:4px 0 2px}
  }
  /* Direct contact with the engineers behind Storm: questions from teams
     evaluating it, and word from teams already using it. Unframed: the
     headline and the address are enough to set it apart. */
  .storm-home .contact{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:0 48px;align-items:end;margin-top:88px}
  .storm-home .contact h3{font-family:var(--display);font-size:clamp(30px,3.8vw,42px);font-weight:900;line-height:.96;text-transform:uppercase;margin:0 0 14px;text-wrap:balance}
  .storm-home .contact p{margin:0;color:var(--body);font-size:15.5px;line-height:1.62;max-width:62ch}
  .storm-home .contact p + p{margin-top:8px}
  .storm-home .contact .btn{grid-column:2;grid-row:1 / span 3;height:46px;padding:0 22px}
  .storm-home .contact .btn .ico{width:15px;height:15px}
  @media(max-width:760px){
    .storm-home .contact{grid-template-columns:1fr;margin-top:64px}
    .storm-home .contact .btn{grid-column:1;grid-row:auto;justify-self:start;margin-top:22px}
  }
  /* Where to verify each claim: a line of plain links divided by slashes. */
  .storm-home .verify{display:flex;flex-wrap:wrap;align-items:baseline;gap:8px 28px;margin-top:64px;padding-top:20px;border-top:1px solid var(--border)}
  .storm-home .verify .vlinks{display:flex;flex-wrap:wrap;gap:4px 0}
  .storm-home .verify .vlinks a{font-size:14.5px;color:var(--body);transition:color .12s}
  .storm-home .verify .vlinks a:not(:last-child)::after{content:"/";display:inline-block;color:var(--faint);margin:0 12px}
  .storm-home .verify .vlinks a:hover{color:var(--accent)}

  /* The footer is a hairline, set in from the edges, and the wordmark. It
     repeats no navigation: the bar at the top stays in view. */
  .storm-home footer::before{content:"";display:block;height:1px;margin:0 3.8vw;background:var(--border)}
  .storm-home footer .bigmark{margin-top:52px}
  /* Narrow screens: the row of links gives way to the hamburger menu where it
     stops fitting beside the brand, which is well above the phone breakpoint. */
  @media(max-width:1000px){
    /* The menu is CSS-only (a checkbox drives the drop-down), so the checkbox is
       the control a keyboard reaches: clipped to 1px rather than display:none,
       which would take it out of the tab order and leave the mobile menu
       keyboard-unreachable. Clicks land on the label, which forwards them. */
    .storm-home .nav-toggle-cb{display:block;position:absolute;width:1px;height:1px;margin:0;padding:0;opacity:0;pointer-events:none}
    .storm-home .nav-toggle{display:flex;flex-direction:column;justify-content:center;gap:5px;width:40px;height:38px;padding:9px 8px;cursor:pointer;border:1px solid var(--border);background:transparent}
    .storm-home .nav-toggle span{display:block;height:2px;width:100%;background:var(--text);transition:transform .2s,opacity .2s}
    .storm-home .nav-toggle-cb:checked ~ .nav-toggle span:nth-child(1){transform:translateY(7px) rotate(45deg)}
    .storm-home .nav-toggle-cb:checked ~ .nav-toggle span:nth-child(2){opacity:0}
    .storm-home .nav-toggle-cb:checked ~ .nav-toggle span:nth-child(3){transform:translateY(-7px) rotate(-45deg)}
    .storm-home .nav-links{position:absolute;top:100%;left:0;right:0;flex-direction:column;align-items:stretch;gap:0;background:var(--bg);border-bottom:1px solid var(--border);padding:8px 0;display:none}
    .storm-home .nav-toggle-cb:checked ~ .nav-links{display:flex}
    .storm-home .nav-links a{padding:13px 24px;font-size:14px}
    .storm-home .nav-links a.btn{margin:10px 24px 6px;justify-content:center}
  }
  @media(max-width:760px){
    .storm-home .bgrid{grid-template-columns:repeat(2,1fr)}
    /* Wrapped code is taller than the desktop floor and every scene wraps to a
       different height, so the reserved height is released here. */
    .storm-home .codearea{min-height:0}
    /* On phones the editor wraps long lines instead of scrolling them. iOS
       Safari desyncs the painted content of a composited overflow-x scroller
       whose DOM is mutated per frame by the typewriter (stale tiles render at
       an old scroll offset; #188 and #189 attacked paint and scroll position
       and neither cured it). No scroller, no bug. */
    .storm-home #code{white-space:pre-wrap;overflow-wrap:break-word;overflow-x:visible;font-size:12.5px;line-height:22px;padding:18px 16px}
    .storm-home #sqlpanel{white-space:pre-wrap;overflow-wrap:break-word;overflow-x:visible}
  }
  /* Reduced motion: the page must arrive finished, not slowed down. This
     retires the caret blink, the tile reveal and the status fade so every
     element renders in its end state. */
  @media(prefers-reduced-motion:reduce){
    .storm-home .cursor{animation:none}
    .storm-home .bcell,.storm-home .btn{transition:none}
  }
`;

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
// For attribute values: esc() covers text content, an attribute also needs its
// quotes escaped so a value can never close the attribute it sits in.
const escAttr = (s) => esc(s).replace(/"/g, '&quot;').replace(/'/g, '&#39;');

// A "$ <command>" chip that copies the command on click. The whole chip is the
// button, so the target is large on phones and a keyboard reaches it directly.
const cliChip = (command) =>
  `<button type="button" class="clichip" data-copy="${escAttr(command)}" aria-label="Copy command: ${escAttr(command)}">` +
  `<span class="dollar" aria-hidden="true">$</span><code>${esc(command)}</code>` +
  `<svg class="ico ico-copy" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg>` +
  `<svg class="ico ico-check" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M20 6 9 17l-5-5"/></svg>` +
  `</button>`;

const K = (x) => ({x, c: 'code-k'}),
  T = (x) => ({x, c: 'code-t'}),
  S = (x) => ({x, c: 'code-s'}),
  C = (x) => ({x, c: 'code-c'}),
  F = (x) => ({x, c: 'code-f'}),
  N = (x) => ({x, c: 'code-n'}),
  A = (x) => ({x, c: 'code-a'}),
  P = (x) => ({x, c: 'code-pl'});

const SCENES = [
  // The first scene is the Storm CLI, so the one animation above the fold
  // shows how to start. The prompts, files and closing line follow what
  // `storm init` prints for Claude Code, Kotlin and a PostgreSQL connection
  // with data access left at its default (off), in a project that already has
  // a CLAUDE.md: the CLI adds its marked block and leaves the rest as it was.
  // `typed` marks the end of the command: it types, the output then appears
  // line by line, as a terminal prints it.
  { name:'Agent setup', file:'Terminal', copy:CLI_INIT, typed:CLI_INIT.length + 2,
    caption:"up and running with your agent in one minute",
    code:[
      A("$ "),P(CLI_INIT+"\n"),
      S("✔ "),P("Which AI tools do you use? "),A("Claude Code\n"),
      S("✔ "),P("Which language(s) does this project use? "),A("Kotlin\n"),
      S("✔ "),P("Connect to a local database? "),A("Yes"),C(" · PostgreSQL\n"),
      S("✔ "),P("Allow AI tools to query data? (read-only SELECT) "),A("No\n\n"),
      A("  Created:\n"),
      P("    + .claude/skills/storm-entity-kotlin/SKILL.md"),C("  + 11 more skills\n"),
      P("    + .mcp.json"),C("  local, read-only, schema only\n"),
      A("  Updated:\n"),
      P("    ~ CLAUDE.md"),C("  Storm block added, your own content kept\n\n"),
      S("  You're all set!") ],
    java:{ code:[
      A("$ "),P(CLI_INIT+"\n"),
      S("✔ "),P("Which AI tools do you use? "),A("Claude Code\n"),
      S("✔ "),P("Which language(s) does this project use? "),A("Java\n"),
      S("✔ "),P("Connect to a local database? "),A("Yes"),C(" · PostgreSQL\n"),
      S("✔ "),P("Allow AI tools to query data? (read-only SELECT) "),A("No\n\n"),
      A("  Created:\n"),
      P("    + .claude/skills/storm-entity-java/SKILL.md"),C("  + 11 more skills\n"),
      P("    + .mcp.json"),C("  local, read-only, schema only\n"),
      A("  Updated:\n"),
      P("    ~ CLAUDE.md"),C("  Storm block added, your own content kept\n\n"),
      S("  You're all set!") ] } },
  { name:'Entities', file:'Entities.kt',
    caption:"the most concise way to define your entities",
    code:[ C("// Entities are immutable, and the only place you describe your schema.\n"),
      K("data class "),T("Country"),P("("),A("@PK"),P(" "),K("val "),P("id: "),T("Int"),P(" = "),N("0"),P(", "),K("val "),P("name: "),T("String"),P(") : "),T("Entity"),P("<"),T("Int"),P(">\n\n"),
      K("data class "),T("City"),P("(\n"),
      P("    "),A("@PK"),P(" "),K("val "),P("id: "),T("Int"),P(" = "),N("0"),P(",\n"),
      P("    "),K("val "),P("name: "),T("String"),P(",\n"),
      P("    "),K("val "),P("population: "),T("Int"),P(",\n"),
      P("    "),A("@FK"),P(" "),K("val "),P("country: "),T("Country"),P("\n"),
      P(") : "),T("Entity"),P("<"),T("Int"),P(">\n\n"),
      K("data class "),T("Owner"),P("(\n"),
      P("    "),A("@PK"),P(" "),K("val "),P("id: "),T("Int"),P(" = "),N("0"),P(",\n"),
      P("    "),K("val "),P("firstName: "),T("String"),P(",\n"),
      P("    "),K("val "),P("lastName: "),T("String"),P(",\n"),
      P("    "),A("@FK"),P(" "),K("val "),P("city: "),T("City"),P("   "),C("// foreign entities are available in queries and results\n"),
      P(") : "),T("Entity"),P("<"),T("Int"),P(">") ],
    java:{ file:'Entities.java', code:[ C("// Entities are immutable, and the only place you describe your schema.\n"),
      K("record "),T("Country"),P("("),A("@PK"),P(" "),T("Integer"),P(" id, "),T("String"),P(" name) "),K("implements "),T("Entity"),P("<"),T("Integer"),P("> {}\n\n"),
      K("record "),T("City"),P("(\n"),
      P("    "),A("@PK"),P(" "),T("Integer"),P(" id,\n"),
      P("    "),T("String"),P(" name,\n"),
      P("    "),K("int"),P(" population,\n"),
      P("    "),A("@FK"),P(" "),T("Country"),P(" country\n"),
      P(") "),K("implements "),T("Entity"),P("<"),T("Integer"),P("> {}\n\n"),
      K("record "),T("Owner"),P("(\n"),
      P("    "),A("@PK"),P(" "),T("Integer"),P(" id,\n"),
      P("    "),T("String"),P(" firstName,\n"),
      P("    "),T("String"),P(" lastName,\n"),
      P("    "),A("@FK"),P(" "),T("City"),P(" city   "),C("// foreign entities are available in queries and results\n"),
      P(") "),K("implements "),T("Entity"),P("<"),T("Integer"),P("> {}") ] } },

  { name:'Query', file:'OwnerService.kt',
    caption:"one-line queries to get all the data you need · no N+1",
    code:[ C("// Queries are type-safe, and load an entity with its relations in one statement.\n"),
      K("val "),P("owner = owners."),F("getById"),P("("),N("1"),P(")\n"),
      K("val "),P("cityName = owner.city.name"),P("   "),C('// already loaded: no N+1, no lazy-init\n\n'),
      C("// Filter across the graph with the generated metamodel.\n"),
      K("val "),P("sunnyvale = owners."),F("findAll"),P("(Owner_.city.name "),K("eq "),S('"Sunnyvale"'),P(")") ],
    java:{ file:'OwnerService.java', code:[ C("// Queries are type-safe, and load an entity with its relations in one statement.\n"),
      K("var "),P("owner = owners."),F("getById"),P("("),N("1"),P(");\n"),
      K("var "),P("cityName = owner."),F("city"),P("()."),F("name"),P("();"),P("   "),C('// already loaded: no N+1, no lazy-init\n\n'),
      C("// Filter across the graph with the generated metamodel.\n"),
      K("var "),P("sunnyvale = owners."),F("findAll"),P("("),F("where"),P("(Owner_.city.name, "),T("EQUALS"),P(", "),S('"Sunnyvale"'),P("));") ] } },

  { name:'Repository', file:'OwnerRepository.kt',
    caption:"your own type-safe queries · CRUD inherited",
    code:[ C("// Repositories are interfaces with CRUD built in, and your own queries are plain methods.\n"),
      K("interface "),T("OwnerRepository"),P(" : "),T("EntityRepository"),P("<"),T("Owner"),P(", "),T("Int"),P("> {\n\n"),
      P("    "),C("// Returns List<Owner>, each with its City loaded in the same query.\n"),
      P("    "),K("fun "),F("findByLastName"),P("(lastName: "),T("String"),P(") = "),F("findAll"),P("(Owner_.lastName "),K("eq "),P("lastName)\n\n"),
      P("    "),C("// Returns List<Owner> of one country, ordered and limited. Pass the entity itself.\n"),
      P("    "),K("fun "),F("findByCountry"),P("(country: "),T("Country"),P(", limit: "),T("Int"),P(") =\n"),
      P("        "),F("select"),P("()\n"),
      P("            ."),F("where"),P("(Owner_.city.country "),K("eq "),P("country)\n"),
      P("            ."),F("orderBy"),P("(Owner_.lastName, Owner_.firstName)\n"),
      P("            ."),F("limit"),P("(limit)\n"),
      P("            .resultList\n"),
      P("}") ],
    java:{ file:'OwnerRepository.java', code:[ C("// Repositories are interfaces with CRUD built in, and your own queries are plain methods.\n"),
      K("interface "),T("OwnerRepository"),P(" "),K("extends "),T("EntityRepository"),P("<"),T("Owner"),P(", "),T("Integer"),P("> {\n\n"),
      P("    "),C("// Each Owner comes with its City loaded in the same query.\n"),
      P("    "),K("default "),T("List"),P("<"),T("Owner"),P("> "),F("findByLastName"),P("("),T("String"),P(" lastName) {\n"),
      P("        "),K("return "),F("findAllBy"),P("(Owner_.lastName, lastName);\n"),
      P("    }\n\n"),
      P("    "),C("// The owners of one country, ordered and limited. Pass the entity itself.\n"),
      P("    "),K("default "),T("List"),P("<"),T("Owner"),P("> "),F("findByCountry"),P("("),T("Country"),P(" country, "),K("int"),P(" limit) {\n"),
      P("        "),K("return "),F("select"),P("()\n"),
      P("            ."),F("where"),P("(Owner_.city.country, "),T("EQUALS"),P(", country)\n"),
      P("            ."),F("orderBy"),P("(Owner_.lastName, Owner_.firstName)\n"),
      P("            ."),F("limit"),P("(limit)\n"),
      P("            ."),F("getResultList"),P("();\n"),
      P("    }\n"),
      P("}") ] } },

  { name:'Transactions', file:'Transactions.kt',
    caption:"full control with programmatic tx · Spring's declarative tx also supported",
    code:[ C("// Transactions are ordinary blocks of code, and every read and write inside one is explicit.\n"),
      F("transaction"),P(" {\n"),
      P("    "),K("val "),P("usa = orm."),F("get"),P("(Country_.name "),K("eq "),S('"United States"'),P(")\n"),
      P("    "),K("val "),P("city = orm "),K("insert "),T("City"),P("(name = "),S('"Sunnyvale"'),P(", population = "),N("161_884"),P(", country = usa)\n"),
      P("    orm "),K("insert "),T("Owner"),P("(firstName = "),S('"Bob"'),P(", lastName = "),S('"Lee"'),P(", city = city)\n"),
      P("}\n"),
      P("\n"),
      C("// Full control when you need it: propagation, isolation, timeout, plus post-tx hooks.\n"),
      F("transaction"),P("(propagation = "),T("REQUIRES_NEW"),P(", isolation = "),T("REPEATABLE_READ"),P(", timeoutSeconds = "),N("5"),P(") {\n"),
      P("    "),K("val "),P("city = orm."),F("get"),P("(City_.name "),K("eq "),S('"Sunnyvale"'),P(")\n"),
      P("    "),K("val "),P("owner = orm "),K("insert "),T("Owner"),P("(firstName = "),S('"Alice"'),P(", lastName = "),S('"Chen"'),P(", city = city)\n"),
      P("\n"),
      P("    "),F("onCommit"),P(" { events."),F("publish"),P("("),T("OwnerCreated"),P("(owner)) }"),P("   "),C("// runs only after successful commit\n"),
      P("}") ],
    java:{ file:'Transactions.java', code:[ C("// Transactions are ordinary blocks of code, and every read and write inside one is explicit.\n"),
      F("transaction"),P("(tx -> {\n"),
      P("    "),K("var "),P("usa = countries."),F("getBy"),P("(Country_.name, "),S('"United States"'),P(");\n"),
      P("    "),K("var "),P("city = cities."),F("insertAndFetch"),P("("),T("City_"),P("."),F("builder"),P("()\n"),
      P("        ."),F("name"),P("("),S('"Sunnyvale"'),P(")."),F("population"),P("("),N("161_884"),P(")."),F("country"),P("(usa)."),F("build"),P("());\n"),
      P("    "),K("return "),P("owners."),F("insertAndFetchId"),P("("),T("Owner_"),P("."),F("builder"),P("()\n"),
      P("        ."),F("firstName"),P("("),S('"Bob"'),P(")."),F("lastName"),P("("),S('"Lee"'),P(")."),F("city"),P("(city)."),F("build"),P("());\n"),
      P("});\n"),
      P("\n"),
      C("// Full control when you need it: propagation, isolation, timeout, plus post-tx hooks.\n"),
      K("var "),P("options = "),T("TransactionOptions"),P("."),F("defaults"),P("()\n"),
      P("    ."),F("withPropagation"),P("("),T("REQUIRES_NEW"),P(")."),F("withIsolation"),P("("),T("REPEATABLE_READ"),P(")."),F("withTimeoutSeconds"),P("("),N("5"),P(");\n"),
      F("transaction"),P("(options, tx -> {\n"),
      P("    "),K("var "),P("city = cities."),F("getBy"),P("(City_.name, "),S('"Sunnyvale"'),P(");\n"),
      P("    "),K("var "),P("ownerId = owners."),F("insertAndFetchId"),P("("),T("Owner_"),P("."),F("builder"),P("()\n"),
      P("        ."),F("firstName"),P("("),S('"Alice"'),P(")."),F("lastName"),P("("),S('"Chen"'),P(")."),F("city"),P("(city)."),F("build"),P("());\n"),
      P("\n"),
      P("    "),C("// runs only after successful commit\n"),
      P("    tx."),F("onCommit"),P("(() -> events."),F("publish"),P("("),K("new "),T("OwnerCreated"),P("(ownerId)));\n"),
      P("    "),K("return "),P("ownerId;\n"),
      P("});") ] } },

  { name:'SQL', file:'CityService.kt',
    caption:"full SQL when you want it, never locked in",
    code:[ C("// SQL templates are full SQL, and stay type-safe: tables and columns come from your model.\n"),
      K("data class "),T("RankedCity"),P("("),K("val "),P("name: "),T("String"),P(", "),K("val "),P("rank: "),T("Long"),P(")\n\n"),
      K("val "),P("ranked = orm."),F("query"),P(" { "),S('"""'),P("\n"),
      P("    "),K("SELECT "),T("${City_.name}"),P(", RANK() "),K("OVER"),P(" ("),K("ORDER BY "),T("${City_.population}"),P(" "),K("DESC"),P(")\n"),
      P("    "),K("FROM "),T("${City::class}"),P("\n"),
      P("    "),K("WHERE "),T("${City_.population}"),P(" > "),T("$minimum"),P("   "),C("-- typed columns · bound value\n"),
      S('"""'),P(" }."),F("resultList"),P("<"),T("RankedCity"),P(">()") ],
    java:{ file:'CityService.java', code:[ C("// SQL templates are full SQL, and stay type-safe: tables and columns come from your model.\n"),
      K("record "),T("RankedCity"),P("("),T("String"),P(" name, "),K("long"),P(" rank) {}\n\n"),
      K("var "),P("ranked = orm."),F("query"),P("("),F("sql"),P("("),S('"""'),P("\n"),
      P("        "),K("SELECT "),T("${City_.name}"),P(", RANK() "),K("OVER"),P(" ("),K("ORDER BY "),T("${City_.population}"),P(" "),K("DESC"),P(")\n"),
      P("        "),K("FROM "),T("${City.class}"),P("\n"),
      P("        "),K("WHERE "),T("${City_.population}"),P(" > "),T("${minimum}"),S('"""'),P("))   "),C("// typed columns · bound value\n"),
      P("    ."),F("getResultList"),P("("),T("RankedCity"),P("."),K("class"),P(");") ] } },

  { name:'Principles', file:'Core Principles',
    caption:"the core principles",
    grid:[
      { t:"Enjoyable", d:"Write code that's a pleasure to read and maintain." },
      { t:"Minimalist", d:"Concise entities and one-line queries. No ceremony." },
      { t:"Modern", d:"Keeps pace with modern language features, e.g. coroutine-aware tx.", java:"Keeps pace with modern language features, e.g. records and sealed types." },
      { t:"Predictable", d:"All database calls are explicit. No surprises like hidden N+1 queries." },
      { t:"Type-Safe", d:"Columns and types verified at compile time." },
      { t:"Secure", d:"Interpolated values become bind variables, preventing SQL injection." },
      { t:"Immutable", d:"Plain data classes and records, safe to share." },
      { t:"Stateless", d:"No session, flush, or transaction-bound proxies." },
      { t:"Portable", d:"Database specifics offered in a portable way, across all major databases." },
      { t:"Flexible", d:"From a simple DSL to full SQL templates when you need them." },
      { t:"Fast", d:"Optimized for performance, e.g. generated code instead of reflection." },
      { t:"Efficient", d:"Low memory footprint, no heavyweight runtime, no external dependencies." },
    ] },
];

// The statement every query for an Owner starts with: the owner and the graph
// behind its foreign keys, city and country, in one SELECT. A foreign key
// appears as its own column (o.city_id) followed by the columns of the row it
// points to, which is how Storm lists them.
const OWNER_GRAPH =
  '<span class="sqlk">SELECT</span> o.id, o.first_name, o.last_name, o.city_id, c.name, c.population, c.country_id, co.name\n'+
  '<span class="sqlk">FROM</span> owner o\n'+
  '<span class="sqlk">INNER JOIN</span> city c <span class="sqlk">ON</span> o.city_id = c.id\n'+
  '<span class="sqlk">INNER JOIN</span> country co <span class="sqlk">ON</span> c.country_id = co.id\n';

// Generated SQL per scene (index-aligned with SCENES). Shown by the bar under the code.
const SQL = [
  null, // cli: no query, so the SQL bar is hidden for this scene
  null, // entities: no query, so the SQL bar is hidden for this scene

  '<span class="sqlc">-- getById(1): one statement loads the owner, its city and the city\'s country</span>\n'+
  OWNER_GRAPH+
  '<span class="sqlk">WHERE</span> o.id = <span class="sqlq">?</span>\n\n'+
  '<span class="sqlc">-- findAll(Owner_.city.name eq "Sunnyvale")</span>\n'+
  OWNER_GRAPH+
  '<span class="sqlk">WHERE</span> c.name = <span class="sqlq">?</span>',

  '<span class="sqlc">-- findByLastName(lastName)</span>\n'+
  OWNER_GRAPH+
  '<span class="sqlk">WHERE</span> o.last_name = <span class="sqlq">?</span>\n\n'+
  '<span class="sqlc">-- findByCountry(country, 10): the entity is compared by its key</span>\n'+
  OWNER_GRAPH+
  '<span class="sqlk">WHERE</span> c.country_id = <span class="sqlq">?</span>\n'+
  '<span class="sqlk">ORDER BY</span> o.last_name, o.first_name\n'+
  '<span class="sqlk">LIMIT</span> 10',

  '<span class="sqlc">-- the second block reads the city and inserts the owner in one configured transaction:</span>\n'+
  '<span class="sqlc">-- transaction(REQUIRES_NEW, REPEATABLE_READ, timeoutSeconds = 5)</span>\n'+
  '<span class="sqlk">SET TRANSACTION ISOLATION LEVEL REPEATABLE READ</span>\n'+
  '<span class="sqlk">BEGIN</span>\n'+
  '<span class="sqlk">SELECT</span> c.id, c.name, c.population, c.country_id, co.name\n'+
  '<span class="sqlk">FROM</span> city c\n'+
  '<span class="sqlk">INNER JOIN</span> country co <span class="sqlk">ON</span> c.country_id = co.id\n'+
  '<span class="sqlk">WHERE</span> c.name = <span class="sqlq">?</span>\n'+
  '<span class="sqlk">INSERT INTO</span> owner (first_name, last_name, city_id) <span class="sqlk">VALUES</span> (<span class="sqlq">?</span>, <span class="sqlq">?</span>, <span class="sqlq">?</span>)\n'+
  '<span class="sqlk">COMMIT</span>\n'+
  '<span class="sqlc">-- onCommit hook runs here, only after COMMIT succeeds</span>',

  '<span class="sqlc">-- typed columns resolve to the city alias · $minimum becomes ?</span>\n'+
  '<span class="sqlk">SELECT</span> c.name, <span class="sqlk">RANK</span>() <span class="sqlk">OVER</span> (<span class="sqlk">ORDER BY</span> c.population <span class="sqlk">DESC</span>)\n'+
  '<span class="sqlk">FROM</span> city c\n'+
  '<span class="sqlk">WHERE</span> c.population > <span class="sqlq">?</span>',
];

// Storm-vs-X figures from the published 5-fork benchmark run, median fork, with
// differences within 3% reported as level rather than ranked. Every figure comes
// from that one run: a score only means anything against the others measured
// beside it, so nothing here is carried over from an earlier table, and a
// workload another framework takes is named rather than averaged away. Hibernate is the default because it is the framework most visitors
// are coming from; the rest are one click away. Nothing here changes on a timer.
const VS = {
  hibernate: {
    label: 'Hibernate',
    speed: ['11 of 12', 'workloads faster than Hibernate', 'Level on the dynamic query; Storm is behind on none of the twelve, and leads by up to 1.5x.'],
    entities: ['78%', 'fewer entity lines', 'The five-table model: 31 lines in Storm, 141 in Hibernate.'],
    queries: ['14%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 188 in Hibernate, with no query strings.'],
  },
  jooq: {
    label: 'jOOQ',
    speed: ['10 of 12', 'workloads faster than jOOQ', 'jOOQ takes only the object graph, with a clever JSON-aggregate query; Storm leads the other ten, including all four writes.'],
    entities: ['31 lines', 'instead of manual mapping', 'jOOQ maps results by hand into DTOs; Storm turns one 31-line model into typed rows everywhere.'],
    queries: ['17%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 194 in jOOQ, no hand-written row mapping.'],
  },
  exposed: {
    label: 'Exposed',
    speed: ['10 of 12', 'workloads faster than Exposed', 'Level on the other two; Storm is behind on none of the twelve, and leads by up to 1.9x.'],
    entities: ['47%', 'fewer entity lines', 'The five-table model: 31 lines in Storm, 58 lines of Exposed table objects and data classes.'],
    queries: ['16%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 191 in Exposed, no hand-written row mapping.'],
  },
  exposedDao: {
    label: 'Exposed DAO',
    speed: ['12 of 12', 'workloads faster than Exposed DAO', 'Faster on all twelve workloads, from 5% to more than 2x ahead.'],
    entities: ['58%', 'fewer entity lines', 'One data class per table in Storm; Exposed DAO needs the table object, the DAO class and a DTO.'],
    queries: ['15%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 190 in Exposed DAO.'],
  },
  ktorm: {
    label: 'Ktorm',
    speed: ['10 of 12', 'workloads faster than Ktorm', 'Level on the other two, the graph insert among them; Storm is behind on none of the twelve, and leads by up to 2.2x.'],
    entities: ['48%', 'fewer entity lines', 'The five-table model: 31 lines in Storm, 60 lines of Ktorm tables and entity interfaces.'],
    queries: ['9%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 177 in Ktorm.'],
  },
  jimmer: {
    label: 'Jimmer',
    speed: ['9 of 12', 'workloads faster than Jimmer', 'Level on two; Jimmer takes the ten-row join by 3%, and Storm leads by up to 1.8x elsewhere.'],
    entities: ['46%', 'fewer entity lines', 'The five-table model: 31 lines of data classes in Storm, 57 lines of interfaces in Jimmer.'],
    queries: ['40%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 270 in Jimmer.'],
  },
  jdbc: {
    label: 'JDBC',
    speed: ['Within 12%', 'of hand-written JDBC speed', 'averaged across the twelve workloads, and 32% on its most expensive one; the next-closest framework averages 25%, and its most expensive workload costs 92%. The trade: typed entities and compile-checked queries instead of strings and hand-mapped rows.'],
    entities: ['31 lines', 'instead of manual mapping', 'JDBC has no entities: every row stays untyped until you map it by hand.'],
    queries: ['59%', 'fewer query lines', 'All twelve workloads: 161 lines in Storm, 395 of hand-written JDBC and mapping.'],
  },
};
// A saving drawn as a meter (see .meter in the CSS): Storm's bar at the
// remaining share of the other library's, which is exact.
function meter(figure, label) {
  const saving = /^(\d+)%$/.exec(figure);
  if (saving) {
    return `<div class="meter bars" aria-hidden="true">` +
      `<b>${esc(label)}</b><i style="width:100%"></i>` +
      `<b>Storm</b><i class="us" style="width:${100 - Number(saving[1])}%"></i></div>`;
  }
  return `<div class="meter" aria-hidden="true"></div>`;
}

// What a brush does to a slash painted on rough wood (.dbs in the CSS): the
// edge is pushed about by a pixel or so, and specks of the wood are left bare.
// Three of them, each with its own unevenness, so that no two slashes next to
// each other are alike.
const PAINT_FILTERS = `<svg width="0" height="0" aria-hidden="true" focusable="false" style="position:absolute">${
  [[7, 3], [19, 11], [31, 23]].map(([edge, specks], index) =>
    `<filter id="paint-${index + 1}" x="-20%" y="-10%" width="140%" height="120%" color-interpolation-filters="sRGB">`
    + `<feTurbulence type="fractalNoise" baseFrequency=".22 .09" numOctaves="2" seed="${edge}" result="edge"/>`
    + `<feDisplacementMap in="SourceGraphic" in2="edge" scale="1.9" xChannelSelector="R" yChannelSelector="G" result="brushed"/>`
    + `<feTurbulence type="fractalNoise" baseFrequency=".5 .16" numOctaves="2" seed="${specks}"/>`
    + `<feColorMatrix type="matrix" values="0 0 0 0 0  0 0 0 0 0  0 0 0 0 0  9 0 0 0 -2.3"/>`
    + `<feComposite in="brushed" operator="in"/></filter>`).join('')
}</svg>`;

// The plate in the agent section (see .plate in the CSS): the statement behind
// finding the owners in Sunnyvale, the one OWNER_GRAPH and the
// Query example show, set down the left edge line by line. Each clause that
// names a table stands on a quarter ellipse centred on the head rule; the
// ellipse runs out to the table it reaches, drawn strong that far and faint
// from there up to the rule.
const PLATE = {width: 1120, height: 366, head: 60};
const PLATE_REACH = [
  {across: 468, down: 96, at: 300, table: 'Owner', clause: '<tspan class="pk">FROM</tspan> owner o'},
  {across: 774, down: 166, at: 560, table: 'City', clause: '<tspan class="pk">INNER JOIN</tspan> city c <tspan class="pk">ON</tspan> o.city_id = c.id'},
  {across: 1080, down: 236, at: 840, table: 'Country', clause: '<tspan class="pk">INNER JOIN</tspan> country co <tspan class="pk">ON</tspan> c.country_id = co.id'},
];
function plateHtml() {
  const {width, height, head} = PLATE;
  // Points of a quarter ellipse between two angles, 90 degrees being its foot
  // on the left edge and 0 its end on the head rule.
  const arc = ({across, down}, from, to) => {
    const points = [];
    for (let step = 0; step <= 48; step++) {
      const angle = from + (to - from) * (step / 48);
      points.push(`${(across * Math.cos(angle)).toFixed(1)} ${(head + down * Math.sin(angle)).toFixed(1)}`);
    }
    return 'M' + points.join('L');
  };
  const reaches = PLATE_REACH.map((reach, index) => {
    const angle = Math.acos(reach.at / reach.across);
    const y = head + reach.down * Math.sin(angle);
    return `<path class="reach" id="plate-reach-${index}" d="${arc(reach, Math.PI / 2, angle)}"/>` +
      `<path d="${arc(reach, angle, 0)}"/>` +
      `<text dy="-8"><textPath href="#plate-reach-${index}">${reach.clause}</textPath></text>` +
      `<circle class="pmark" cx="${reach.at}" cy="${y.toFixed(1)}" r="5.5"/>` +
      `<text class="pname" x="${reach.at + 13}" y="${(y + 31).toFixed(1)}">${reach.table.toUpperCase()}</text>`;
  }).join('');
  const foot = head + PLATE_REACH[PLATE_REACH.length - 1].down;
  return `<div class="plate"><svg viewBox="0 0 ${width} ${height}" role="img" ` +
    `aria-label="Finding the owners in Sunnyvale runs one SELECT statement. Its FROM clause reaches the owner table, its first INNER JOIN the city table and its second INNER JOIN the country table.">` +
    `<rect class="pmark" x="0" y="8" width="8" height="8"/>` +
    `<text class="pcall only-kotlin" x="18" y="17">owners.findAll(Owner_.city.name eq <tspan class="pq">"Sunnyvale"</tspan>)</text>` +
    `<text class="pcall only-java" x="18" y="17">owners.findAll(where(Owner_.city.name, EQUALS, <tspan class="pq">"Sunnyvale"</tspan>))</text>` +
    `<text x="0" y="45"><tspan class="pk">SELECT</tspan> o.id, o.first_name, o.last_name, o.city_id, c.name, c.population, c.country_id, co.name</text>` +
    `<line class="prule" x1="0" y1="${head}" x2="${width}" y2="${head}"/>` +
    reaches +
    `<text x="0" y="${foot + 30}"><tspan class="pk">WHERE</tspan> c.name = <tspan class="pq">?</tspan></text>` +
    `<text class="pline" x="${width}" y="${height - 50}">ONE CALL.</text>` +
    `<text class="pline ol" x="${width}" y="${height - 6}">ONE STATEMENT.</text>` +
    `</svg></div>`;
}

const VS_ORDER = ['hibernate', 'jooq', 'exposed', 'exposedDao', 'ktorm', 'jimmer', 'jdbc'];
const VS_DEFAULT = 'hibernate';

// A benchmark figure as markup: its number filled, the words around it in
// outline ("11" filled and "of 12" in outline, "Within" in outline and "12%"
// filled). See .bnum .ol in the CSS.
function figureHtml(figure) {
  const [, before, number, after] = /^(\D*)(\d+%?)(.*)$/.exec(figure);
  const outline = (text, place) => (text.trim() ? `<span class="ol${place}">${esc(text)}</span>` : '');
  return outline(before, ' pre') + esc(number) + outline(after, '');
}

// The plot beside the first figure (see .trace in the CSS). It reads the same
// results the benchmarks page tabulates: the median time per operation of each
// workload, here as a multiple of the hand-written JDBC time for that workload.
// The workloads run top to bottom from Storm's smallest multiple to its
// largest, in one order for every comparison, so Storm's trace stays where it
// is while the other library's changes.
// The scale is logarithmic, as suits a multiple: twice as slow is the same
// distance anywhere on it, and the stretch just above JDBC, where most of the
// results lie, gets the room.
const TRACE_MIN = 0.75, TRACE_MAX = 3;
const TRACE_TICKS = [1, 1.5, 2, 3];
const multiple = (workload, library) => workload.results[library][0] / workload.results.jdbc[0];
const TRACE_ROWS = [...WORKLOADS].sort((a, b) => multiple(a, 'storm') - multiple(b, 'storm'));
const traceX = (value) => (Math.log(value / TRACE_MIN) / Math.log(TRACE_MAX / TRACE_MIN)) * 100;
const tracePoints = (library) =>
  TRACE_ROWS.map((workload, row) => [traceX(multiple(workload, library)), ((row + 0.5) / TRACE_ROWS.length) * 100]);
const traceLine = (points) =>
  `<polyline points="${points.map(([x, y]) => `${x.toFixed(2)},${y.toFixed(2)}`).join(' ')}"/>`;
const traceDots = (points, kind) =>
  points.map(([x, y]) => `<i class="tdot ${kind}" style="left:${x.toFixed(2)}%;top:${y.toFixed(2)}%"></i>`).join('');
// The ground where the other library is the slower one, as a polygon: down
// whichever trace lies further right, with the point where the two cross
// added, and back up Storm's. Where Storm is the slower one both ways run
// along Storm's trace, so nothing is enclosed there.
function traceLead(storm, other) {
  const down = [];
  for (let row = 0; row < storm.length; row++) {
    const lead = other[row][0] - storm[row][0];
    down.push(lead > 0 ? other[row] : storm[row]);
    if (row + 1 === storm.length) break;
    const next = other[row + 1][0] - storm[row + 1][0];
    if ((lead > 0) !== (next > 0)) {
      const along = lead / (lead - next);
      down.push([
        storm[row][0] + (storm[row + 1][0] - storm[row][0]) * along,
        storm[row][1] + (storm[row + 1][1] - storm[row][1]) * along,
      ]);
    }
  }
  return [...down, ...[...storm].reverse()].map(([x, y]) => `${x.toFixed(2)}% ${y.toFixed(2)}%`).join(',');
}
const traceLabel = (key) =>
  'Median time per operation on each of the twelve workloads, as a multiple of hand-written JDBC: Storm' +
  (key === 'jdbc' ? '.' : ` against ${VS[key].label}.`);
function traceHtml(selected) {
  const storm = tracePoints('storm');
  const layers = VS_ORDER.filter((key) => key !== 'jdbc').map((key) => {
    const other = tracePoints(key);
    return `<div class="tlayer" data-trace="${key}"${key === selected ? '' : ' hidden'}>` +
      `<div class="tlead" style="clip-path:polygon(${traceLead(storm, other)})"></div>` +
      `<svg viewBox="0 0 100 100" preserveAspectRatio="none">${traceLine(other)}</svg>` +
      traceDots(other, 'other') + `</div>`;
  }).join('');
  const ticks = TRACE_TICKS.map((tick) =>
    `<span style="left:${traceX(tick).toFixed(2)}%">${tick === 1 ? 'JDBC' : tick + '×'}</span>`).join('');
  const grid = TRACE_TICKS.map((tick) =>
    `<i class="tgrid${tick === 1 ? ' base' : ''}" style="left:${traceX(tick).toFixed(2)}%"></i>`).join('');
  return `<div class="trace" role="img" aria-label="${escAttr(traceLabel(selected))}">` +
    `<div class="tkeys" aria-hidden="true"><span class="tkey"><i class="tdot us"></i>Storm</span>` +
    `<span class="tkey tother"${selected === 'jdbc' ? ' hidden' : ''}><i class="tdot other"></i><span class="tname">${esc(VS[selected === 'jdbc' ? VS_DEFAULT : selected].label)}</span></span></div>` +
    `<div class="taxis" aria-hidden="true">${ticks}</div>` +
    `<div class="tnames" aria-hidden="true">${TRACE_ROWS.map((workload) => `<span>${esc(workload.title)}</span>`).join('')}</div>` +
    `<div class="tplot" aria-hidden="true">${grid}${layers}` +
    `<svg class="tus" viewBox="0 0 100 100" preserveAspectRatio="none">${traceLine(storm)}</svg>${traceDots(storm, 'us')}</div>` +
    `<div class="tfoot" aria-hidden="true">Time per operation as a multiple of hand-written JDBC. Further left is faster.</div>` +
    `</div>`;
}

function buildBody(version) {
  const chips = VS_ORDER.map(
    (key) =>
      `<button type="button" data-vs="${key}" aria-pressed="${key === VS_DEFAULT}">${esc(VS[key].label)}</button>`
  ).join('');

  // The index is rendered here rather than built by the effect, so the control
  // exists on first paint. Each entry carries its number: the scenes build on
  // one another in this order (set the agent up, define entities, query them).
  // A scene's caption, the one line on what it shows, is the entry's tooltip.
  const tabs = SCENES.map(
    (s, i) =>
      `<button type="button" class="s" role="tab" id="stab-${i}" aria-controls="scene-panel"` +
      ` aria-selected="${i === 0}" tabindex="${i === 0 ? 0 : -1}" title="${escAttr(s.caption)}">` +
      `<span class="sn" aria-hidden="true">0${i + 1}</span>${esc(s.name)}</button>`
  ).join('');

  const d = VS[VS_DEFAULT];
  const card = (slot) =>
    `<div class="bcard"><div class="bback${slot === 'speed' ? ' lead' : ''}" data-slot="${slot}">` +
    `<div class="bnum">${figureHtml(d[slot][0])}</div>` +
    `<div class="bcopy"><h3>${esc(d[slot][1])}</h3>` +
    `<p><span class="btext">${esc(d[slot][2])}</span></p></div>` +
    `<div class="bmeter">${slot === 'speed' ? traceHtml(VS_DEFAULT) : meter(d[slot][0], d.label)}</div>` +
    `</div></div>`;

  return `
<nav><div class="wrap nav">
  <div class="brand"><img class="logo" src="/img/storm-logo.png" alt="Storm" /><span>ST<span class="mark-slash">/</span>ORM</span><div class="lang undecided" id="lang" role="group" aria-label="Language of this page"><button type="button" class="lg" data-lang="kotlin" aria-pressed="true">Kotlin</button><button type="button" class="lg" data-lang="java" aria-pressed="false">Java</button></div></div>
  <input type="checkbox" id="storm-nav-toggle" class="nav-toggle-cb" aria-label="Toggle navigation menu" />
  <label for="storm-nav-toggle" class="nav-toggle" aria-hidden="true"><span></span><span></span><span></span></label>
  <div class="nav-links">
    <a href="/docs/ai">AI</a>
    <a href="/tutorials/">Tutorials</a>
    <a href="/examples/">Examples</a>
    <a href="/comparison">Comparison</a>
    <a href="/benchmarks">Benchmarks</a>
    <a href="/blog/">Blog</a>
    <a href="/docs/">Documentation</a>
    <a class="gh" href="${GH}" target="_blank" rel="noopener">GitHub</a>
    <a href="/quickstart" class="btn primary" style="height:36px">Get started</a>
  </div>
</div></nav>

<header>
${stormFieldHtml('home')}
<div class="wrap">
  <h1>
    <span class="hline">Radically Simple. Fast.</span>
    <span class="hline">ST<span class="mark-slash mark-slash--wood">/</span>ORM <span class="ol only-kotlin">for Kotlin.</span><span class="ol only-java">for Java.</span></span>
  </h1>
  <p class="sub sub-lead">A modern alternative to Hibernate, built for agentic coding and performance.</p>
  <p class="sub" style="max-width:700px">Your <span class="only-kotlin">data class</span><span class="only-java">record</span> is the type-safe model. Your agent gets the exact details it needs to act on, and your queries generally run faster than with any other ORM.</p>
  <div class="cta hero-cta">
    <a href="/quickstart" class="btn primary go">Try it in 5 minutes →</a>
    <a href="/comparison" class="btn">Compare with your ORM</a>
  </div>

  <div class="stage">
    <div class="index">
      <h2 class="glance" id="glance">Storm at a glance</h2>
      <div class="scenes" id="scenes" role="tablist" aria-labelledby="glance" aria-orientation="vertical">${tabs}</div>
    </div>
    <div class="exhibit">
      <div class="editor">
        <div class="ebar">
          <span class="fname" id="fname">${esc(SCENES[0].file)}</span>
          <button type="button" class="sqlbtn clicopy" id="copybtn" data-copy="${escAttr(CLI_INIT)}" aria-label="Copy command: ${escAttr(CLI_INIT)}"><svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg><span class="cptext">Copy command</span></button>
        </div>
        <div class="codearea" id="scene-panel" role="tabpanel" aria-labelledby="stab-0" tabindex="0">
          <pre id="code"></pre>
          <div id="benefits" class="bgrid"></div>
        </div>
        <button type="button" class="sqlbar" id="sqlbtn" aria-expanded="false" aria-controls="sqlpanel" style="display:none"><span class="ar" aria-hidden="true">↳</span><span id="sqlbtntext">Show the SQL this runs</span></button>
        <div class="sqlconsole">
          <pre id="sqlpanel"></pre>
        </div>
      </div>
    </div>
  </div>
</div></header>

<section class="bench"><div class="wrap">
  <div class="vs-chips" role="group" aria-labelledby="vs-label"><span class="vs-label label" id="vs-label">Benchmark against</span>${chips}<a class="vs-bench" href="/benchmarks">See the benchmarks →</a></div>
  <div class="readout" aria-live="polite">
    ${card('speed')}
    ${card('entities')}
    ${card('queries')}
  </div>
</div></section>

<section class="agents" id="agents"><div class="wrap">
  <div class="split">
  <div class="split-head">
  <h2><span class="hline">Good for your agent.</span> <span class="hline ol">Good for you.</span></h2>
  <p class="lede">A coding agent is only as right as what it can read. In Storm every detail lives in the model: your <span class="only-kotlin">data classes</span><span class="only-java">records</span> define the tables, keys and relations, and the queries follow from them. Underneath is a thin layer over JDBC, so nothing sits between the model and the database. The agent reads the model and has everything it needs, and the code it reads is exactly what runs.</p>
  </div>
  <div class="points">
    <div class="point">
      <h3>What you see is what runs</h3>
      <p>No proxies, no lazy loading, no persistence context, no flush. An entity is a value, and every database call is a visible line of code. Nothing happens that the agent cannot see.</p>
    </div>
    <div class="point">
      <h3>All in one place</h3>
      <p>One <span class="only-kotlin">data class</span><span class="only-java">record</span> is the table, its keys and its relations. No second table definition beside it, and no session state deciding at runtime what a field holds. The agent reads one file and has the full picture.</p>
    </div>
    <div class="point">
      <h3>Queries come from the domain</h3>
      <p>Your entities already give you one-line, type-safe queries across relations, with the whole graph loaded in one statement. Less for the agent to write, and fewer joins and mappings to get wrong.</p>
    </div>
  </div>
  </div>
  ${plateHtml()}
  <div class="agentkit">
    <div class="akcopy">
      <h3>Set up your agent in one minute</h3>
      <p>The Storm CLI installs rules and skills for Claude Code, Cursor, GitHub Copilot, Windsurf and Codex, plus an optional MCP server that runs on your machine and is read-only. The agent sees your schema, never your credentials, and sees data only if you allow it. The agent then checks its own work: <code>validateSchema()</code> proves the entities match the database, and <code>SqlCapture</code> shows the SQL a query really runs.</p>
      <div class="aksafe"><span>Runs locally</span><span>Read-only</span><span>Schema only by default</span><span>Credentials never reach the AI</span></div>
      <a href="/docs/ai">Agentic coding guide →</a>
      <a href="/docs/database-and-mcp#security">How access is secured →</a>
    </div>
    <div class="akcmds">
      <div class="akcmd">${cliChip(CLI_INSTALL)}<span class="aknote">Install the Storm CLI once.</span></div>
      <div class="akcmd">${cliChip('storm init')}<span class="aknote">In your project: rules, skills and schema access for your agent. Run <code>storm update</code> later to refresh them.</span></div>
      <div class="akcmd">${cliChip('storm demo')}<span class="aknote">In an empty directory: your agent builds a demo app on Storm.</span></div>
      <p class="akreq">Needs Node.js 18 or later.</p>
    </div>
  </div>
</div></section>

<div class="storm-board">
  ${PAINT_FILTERS}
  <i class="sheet" aria-hidden="true"><i class="under"></i><i class="face"></i></i>
  <i class="nail nail--left" aria-hidden="true"></i>
  <i class="nail nail--right" aria-hidden="true"></i>
  <div class="wrap strip">
    <div class="db-label">Optimized for</div>
    <div class="dbs">
      <span>PostgreSQL</span><span>MySQL</span><span>MariaDB</span><span>Oracle</span><span>SQL&nbsp;Server</span><span>SQLite</span><span>H2</span>
    </div>
  </div>
  <div class="wrap strip">
    <div class="db-label">Integrates with</div>
    <div class="dbs">
      <span class="only-kotlin">Ktor</span><span>Spring&nbsp;Boot</span><span>GraalVM</span>
    </div>
  </div>
</div>

<section class="adopt"><div class="wrap">
  <h2>Evaluating Storm for production</h2>
  <p class="lede">Storm is developed and maintained as an independent open-source project. Applications built with Storm have been running in commercial production since May 2024, supporting services delivered to some of the world’s largest technology companies.</p>

  <div class="facts">
    <div class="fact">
      <div class="flabel">Current release</div>
      <div class="fval">${esc(version)}</div>
      <div class="fnote">Published to Maven Central as <code>st.orm:storm-bom</code>.</div>
      <a class="flink" href="https://central.sonatype.com/artifact/st.orm/storm-bom" target="_blank" rel="noopener">View on Maven Central →</a>
    </div>
    <div class="fact">
      <div class="flabel">License</div>
      <div class="fval">Apache 2.0</div>
      <div class="fnote">One license for the whole framework, database dialects included. No commercial tier and no separate terms per database.</div>
      <a class="flink" href="${GH}/blob/main/LICENSE.txt" target="_blank" rel="noopener">Read the license →</a>
    </div>
    <div class="fact">
      <div class="flabel">Java</div>
      <div class="fval">21+</div>
      <div class="fnote">Entities are records. Runs on JDK 21 or later.</div>
    </div>
    <div class="fact">
      <div class="flabel">Kotlin</div>
      <div class="fval">2.0+</div>
      <div class="fnote">Entities are data classes. Runs on any JVM 21 or later.</div>
    </div>
  </div>

  <div class="scope">
    <div class="srow">
      <h3>Databases</h3>
      <p>Dialect modules for PostgreSQL, MySQL, MariaDB, Oracle, SQL Server, SQLite and H2, each with its own upsert, paging and identity handling. Any other JDBC database runs on the generic dialect.</p>
      <a href="/docs/dialects">Dialect support →</a>
    </div>
    <div class="srow">
      <h3>Integrations</h3>
      <p class="only-kotlin">Ktor (plugin, coroutine-native transactions), Spring Boot 3 and 4 (starter, auto-configuration, repository scanning, test slices), GraalVM native images, Micrometer metrics, Jackson and kotlinx.serialization.</p>
      <p class="only-java">Spring Boot 3 and 4 (starter, auto-configuration, repository scanning, test slices), GraalVM native images, Micrometer metrics and Jackson.</p>
      <a class="only-kotlin" href="/docs/ktor-integration">Ktor integration →</a>
      <a href="/docs/spring-integration">Spring integration →</a>
    </div>
    <div class="srow">
      <h3>Questions and feedback</h3>
      <p>Ask in Discord for a quick answer, or open a discussion when it is worth keeping searchable. Feedback on the docs and the quickstart is especially welcome.</p>
      <a href="${DISCORD}" target="_blank" rel="noopener">Join the Discord →</a>
      <a href="${GH}/discussions" target="_blank" rel="noopener">Discussions →</a>
    </div>
  </div>

  <div class="contact" id="contact">
    <h3>Talk to the engineers behind Storm</h3>
    <p>Evaluating Storm for your team or project, stuck on a mapping, or missing a feature? Write to us directly.</p>
    <p>Already using Storm? Tell us what you built, and we will gladly list your company or project on this site.</p>
    <a class="btn primary" href="mailto:${CONTACT_EMAIL}"><svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="3" y="5" width="18" height="14" rx="2"/><path d="m3 7 9 6 9-6"/></svg>${CONTACT_EMAIL}</a>
  </div>

  <div class="verify">
    <div class="vlabel label">Check it yourself</div>
    <div class="vlinks">
      <a href="${GH}/releases" target="_blank" rel="noopener">Releases</a>
      <a href="${GH}/blob/main/CHANGELOG.md" target="_blank" rel="noopener">Changelog</a>
      <a href="${GH}/issues" target="_blank" rel="noopener">Open issues</a>
      <a href="${GH}/discussions" target="_blank" rel="noopener">Discussions</a>
      <a href="https://github.com/storm-orm/storm-benchmarks" target="_blank" rel="noopener">Benchmark sources</a>
      <a href="https://central.sonatype.com/namespace/st.orm" target="_blank" rel="noopener">Maven Central</a>
      <a href="${GH}/blob/main/SECURITY.md" target="_blank" rel="noopener">Security policy</a>
      <a href="${GH}/blob/main/CONTRIBUTING.md" target="_blank" rel="noopener">Contributing</a>
    </div>
  </div>
</div></section>

<footer>
<div class="bigmark" aria-hidden="true">ST<span class="mark-slash">/</span>ORM</div></footer>
`;
}

const TITLE = 'ST/ORM · The type-safe Kotlin ORM and Java ORM';
const DESC =
  'Storm is a type-safe, SQL-first ORM for Kotlin and Java, built for agentic coding and performance. ' +
  'Immutable entities, one-line queries checked at compile time, no proxies, no N+1. ' +
  'Try it in 5 minutes.';

export default function Home() {
  const {siteConfig} = useDocusaurusContext();
  const version = siteConfig.customFields?.stormVersion || '0.0.0';
  useStormField();

  useEffect(() => {
    // ---- benchmark comparison: manual selection only, Hibernate by default ----
    const vsCards = [...document.querySelectorAll('.storm-home .bcard')];
    const vsChips = [...document.querySelectorAll('.storm-home .vs-chips button')];
    function applyVs(key) {
      vsChips.forEach((chip) =>
        chip.setAttribute('aria-pressed', chip.dataset.vs === key ? 'true' : 'false')
      );
      const data = VS[key];
      vsCards.forEach((card) => {
        const back = card.querySelector('.bback');
        const [num, cap, text] = data[back.dataset.slot];
        back.querySelector('.bnum').innerHTML = figureHtml(num);
        if (back.dataset.slot === 'speed') {
          // The plot is drawn once with every comparison in it; show this one.
          back.querySelectorAll('.tlayer').forEach((layer) => { layer.hidden = layer.dataset.trace !== key; });
          back.querySelector('.trace').setAttribute('aria-label', traceLabel(key));
          back.querySelector('.tother').hidden = key === 'jdbc';
          if (key !== 'jdbc') back.querySelector('.tname').textContent = data.label;
        } else {
          back.querySelector('.bmeter').innerHTML = meter(num, data.label);
        }
        back.querySelector('h3').textContent = cap;
        back.querySelector('.btext').textContent = text;
      });
    }
    const vsChipHandlers = vsChips.map((chip) => {
      const onChipClick = () => applyVs(chip.dataset.vs);
      chip.addEventListener('click', onChipClick);
      return [chip, onChipClick];
    });

    // ---- CLI command chips: copy on click, check mark for a moment ----
    const cliTimers = new Map();
    const cliHandlers = [...document.querySelectorAll('.storm-home .clichip, .storm-home .clicopy')].map((chip) => {
      const label = chip.querySelector('.cptext');
      const onCopy = () => {
        const text = chip.dataset.copy;
        // The Clipboard API needs a secure context; fall back to a throwaway
        // textarea so copy also works on plain-http previews (e.g. LAN).
        if (navigator.clipboard && window.isSecureContext) {
          navigator.clipboard.writeText(text);
        } else {
          const ta = document.createElement('textarea');
          ta.value = text;
          document.body.appendChild(ta);
          ta.select();
          document.execCommand('copy');
          ta.remove();
        }
        // Counted as a Plausible custom event, so the dashboard shows how many
        // visitors take the CLI route and which command they pick.
        if (typeof window.plausible === 'function') {
          window.plausible('Copy CLI command', {props: {command: text}});
        }
        chip.classList.add('on');
        if (label) label.textContent = 'Copied';
        clearTimeout(cliTimers.get(chip));
        cliTimers.set(chip, setTimeout(() => {
          chip.classList.remove('on');
          if (label) label.textContent = 'Copy command';
        }, 1600));
      };
      chip.addEventListener('click', onCopy);
      return [chip, onCopy];
    });

    const codeEl=document.getElementById('code'),
          fnameEl=document.getElementById('fname'), scenesEl=document.getElementById('scenes'),
          benefitsEl=document.getElementById('benefits'), codeareaEl=document.getElementById('scene-panel');
    if(!codeEl) return;

    // ---- the SQL bar: reveals the generated SQL for the current scene ----
    const copyBtn=document.getElementById('copybtn');
    const editorEl=document.querySelector('.storm-home .editor'), sqlBtn=document.getElementById('sqlbtn'),
          sqlBtnText=document.getElementById('sqlbtntext'), sqlPanel=document.getElementById('sqlpanel');
    const SQL_SHOW='Show the SQL this runs', SQL_HIDE='Hide the SQL';
    let showSql=false, curIdx=0;

    // ---- the language of the snippets ----
    // Kotlin unless the visitor chose Java. The choice is kept under the key the
    // documentation's Kotlin/Java tabs use, so both follow one choice, and a link
    // can set it with ?lang=java or ?lang=kotlin.
    const LANG_KEY='docusaurus.tab.language';
    const langButtons=[...document.querySelectorAll('.storm-home #lang .lg')];
    const knownLang=(value)=>value==='java'||value==='kotlin'?value:null;
    const langEl=document.querySelector('.storm-home #lang');
    // `decided` is whether the visitor has chosen. Until then the switch is marked.
    let lang='kotlin', decided=false;
    try{
      const asked=knownLang(new URLSearchParams(window.location.search).get('lang'));
      if(asked) window.localStorage.setItem(LANG_KEY,asked);
      const chosen=asked||knownLang(window.localStorage.getItem(LANG_KEY));
      decided=chosen!==null;
      lang=chosen||'kotlin';
    }catch(e){ /* storage is unavailable: Kotlin for this visit */ }
    const homeEl=document.querySelector('.storm-home');
    const showLang=()=>{
      langButtons.forEach(b=>b.setAttribute('aria-pressed',b.dataset.lang===lang?'true':'false'));
      if(langEl) langEl.classList.toggle('undecided',!decided);
      // The text written for one language follows the choice (.only-kotlin, .only-java).
      if(homeEl) homeEl.classList.toggle('lang-java',lang==='java');
      // The rest of the site reads the choice from the root element (src/clientModules/languageChoice.js).
      const root=document.documentElement;
      root.dataset.lang=lang;
      if(decided) root.dataset.langChosen='true'; else delete root.dataset.langChosen;
    };
    showLang();
    // A scene in the chosen language: its Java form where it has one.
    const sceneOf=(idx)=>{ const sc=SCENES[idx]; return lang==='java'&&sc.java?{...sc,...sc.java}:sc; };
    // The comments in the SQL panel quote the snippet, so they follow its language.
    const SQL_JAVA=[
      ['findAll(Owner_.city.name eq "Sunnyvale")','findAll(where(Owner_.city.name, EQUALS, "Sunnyvale"))'],
      ['transaction(REQUIRES_NEW, REPEATABLE_READ, timeoutSeconds = 5)','transaction(options, ...) with REQUIRES_NEW, REPEATABLE_READ and a timeout of 5 seconds'],
      ['$minimum becomes ?','${minimum} becomes ?'],
    ];
    const sqlOf=(idx)=>{
      let sql=SQL[idx];
      if(sql&&lang==='java') for(const [kotlin,java] of SQL_JAVA) sql=sql.replace(kotlin,java);
      return sql;
    };
    function renderSql(){ sqlPanel.innerHTML=sqlOf(curIdx)||'<span class="sqlc">-- no query</span>'; sqlPanel.scrollLeft=0; }
    function onSqlClick(){
      showSql=!showSql;
      editorEl.classList.toggle('show-sql',showSql);
      sqlBtn.setAttribute('aria-expanded',showSql?'true':'false');
      sqlBtnText.textContent=showSql?SQL_HIDE:SQL_SHOW;
      if(showSql) renderSql();
    }
    sqlBtn.addEventListener('click',onSqlClick);

    // ---- scene tabs ----
    const tabs=[...scenesEl.querySelectorAll('[role="tab"]')];

    const fullText=(t)=>t.map(x=>x.x).join('');
    function render(tokens,n,cursor){
      let out='',count=0,done=false;
      for(const tk of tokens){
        if(done)break;
        const len=tk.x.length;
        if(count+len<=n){out+='<span class="'+tk.c+'">'+esc(tk.x)+'</span>';count+=len;}
        else{const rem=n-count;if(rem>0)out+='<span class="'+tk.c+'">'+esc(tk.x.slice(0,rem))+'</span>';done=true;}
      }
      if(cursor)out+='<span class="cursor"></span>';
      return out;
    }

    const reduce=window.matchMedia&&window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    // `gen` invalidates an in-flight animation when the visitor picks another
    // scene (or the page unmounts) mid-type.
    let timer=null, gen=0;
    const wait=(ms)=>new Promise(res=>{const g=gen;timer=setTimeout(()=>{if(g===gen)res();},ms);});

    // Length-independent write driven by rAF, so a tab click fills the snippet
    // in a fixed time regardless of how long it is.
    function typeFast(tokens,text,duration){
      return new Promise(resolve=>{
        const g=gen, start=performance.now();
        (function frame(now){
          if(g!==gen){resolve();return;}
          const t=Math.min(1,(now-start)/duration);
          codeEl.innerHTML=render(tokens,Math.round(t*text.length),true);
          if(t<1) requestAnimationFrame(frame); else resolve();
        })(performance.now());
      });
    }

    // Renders one scene and stops there. Nothing schedules a successor: the
    // editor holds the finished snippet until the visitor opens another tab.
    async function play(idx,{fast=false, animate=true}={}){
      const myGen=++gen;
      clearTimeout(timer);
      const sc=sceneOf(idx);
      curIdx=idx;
      const hasSql=!!SQL[idx];
      sqlBtn.style.display=hasSql?'':'none';
      if(copyBtn){
        copyBtn.style.display=sc.copy?'':'none';
        if(sc.copy){ copyBtn.dataset.copy=sc.copy; copyBtn.setAttribute('aria-label','Copy command: '+sc.copy); }
      }
      sqlBtn.setAttribute('aria-expanded',hasSql&&showSql?'true':'false');
      sqlBtnText.textContent=showSql?SQL_HIDE:SQL_SHOW;
      editorEl.classList.toggle('show-sql',hasSql&&showSql);
      if(hasSql&&showSql) renderSql();
      tabs.forEach((t,i)=>{
        t.setAttribute('aria-selected',i===idx?'true':'false');
        t.tabIndex=i===idx?0:-1;
      });
      codeareaEl.setAttribute('aria-labelledby','stab-'+idx);
      fnameEl.textContent=sc.file;

      // Principles scene: render the grid of tiles instead of typed code.
      if(sc.grid){
        codeareaEl.classList.add('show-benefits');
        benefitsEl.innerHTML=sc.grid.map(b=>'<div class="bcell"><span class="bt">'+esc(b.t)+'</span><span class="bd">'+esc(lang==='java'&&b.java?b.java:b.d)+'</span></div>').join('');
        const cells=[...benefitsEl.children];
        if(reduce||!animate){
          cells.forEach(c=>c.classList.add('in'));
        } else {
          // Reveal the tiles one by one, top-left to bottom-right (DOM order = row-major).
          for(const cell of cells){
            if(myGen!==gen) return;
            cell.classList.add('in');
            await wait(70);
          }
        }
        return;
      }
      codeareaEl.classList.remove('show-benefits');

      const text=fullText(sc.code);
      // Rewind the horizontal scroller before writing. Desktop resets it for
      // free (the near-empty first render collapses scrollWidth, clamping
      // scrollLeft to 0), but iOS Safari keeps the stale offset when content
      // shrinks, so one touch pan (even an accidental diagonal swipe while
      // scrolling the page) would leave every later scene with the start of
      // each line cut off.
      codeEl.scrollLeft=0;

      // Reduced motion (and any non-animated switch) lands on the finished
      // snippet immediately: complete content, not a slower animation.
      if(reduce||!animate){
        codeEl.innerHTML=render(sc.code,text.length,false);
        return;
      }

      if(fast){
        await typeFast(sc.code,text,500);
      } else {
        // Keystroke rhythm, paced so the snippet is finished and readable in
        // roughly four seconds. It plays once per visit, so the visitor should
        // not be waiting on it to find out what the page is showing them.
        for(let n=0;n<=text.length;n++){
          // A terminal scene types its command, then prints the output a
          // whole line at a time.
          if(sc.typed!=null&&n>sc.typed){
            const nl=text.indexOf('\n',n);
            n=nl<0?text.length:nl+1;
          }
          codeEl.innerHTML=render(sc.code,n,true);
          if(myGen!==gen) return;
          const ch=text[n-1];
          let d=6+Math.random()*10;
          // Output pacing: a beat after the command while it "runs", then a
          // line every third of a second, so the run reads as a live terminal
          // rather than a flash of text.
          if(sc.typed!=null&&n===sc.typed)d=800;
          else if(sc.typed!=null&&n>sc.typed)d=320;
          else if(ch==='\n')d=55; else if(ch===' ')d=4; else if('(){}.,'.includes(ch))d=22;
          await wait(d);
        }
      }
      if(myGen!==gen) return;
      codeEl.innerHTML=render(sc.code,text.length,false);
      codeEl.scrollLeft=0; // settle the finished snippet at its line starts
    }

    // Roving tabindex: the arrow keys (and Home/End) move between tabs and open
    // the one that lands, which is what the tabs pattern expects. Both pairs of
    // arrows work, because the index is a column on wide screens and a row on
    // narrow ones.
    function selectTab(i,{focus=false}={}){
      play(i,{fast:true});
      if(focus) tabs[i].focus();
    }
    const langHandlers = langButtons.map((button) => {
      const onClick = () => {
        // Pressing the language that is already shown is a choice too.
        const changed = button.dataset.lang !== lang;
        lang = button.dataset.lang;
        decided = true;
        try { window.localStorage.setItem(LANG_KEY, lang); } catch (e) { /* the choice lasts for this visit */ }
        showLang();
        if (changed) play(curIdx, {fast: true});
      };
      button.addEventListener('click', onClick);
      return [button, onClick];
    });
    const tabHandlers = tabs.map((tab, i) => {
      const onClick = () => selectTab(i);
      const onKey = (e) => {
        const last = tabs.length - 1;
        let next = null;
        if (e.key === 'ArrowRight' || e.key === 'ArrowDown') next = i === last ? 0 : i + 1;
        else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') next = i === 0 ? last : i - 1;
        else if (e.key === 'Home') next = 0;
        else if (e.key === 'End') next = last;
        if (next === null) return;
        e.preventDefault();
        selectTab(next, {focus: true});
      };
      tab.addEventListener('click', onClick);
      tab.addEventListener('keydown', onKey);
      return [tab, onClick, onKey];
    });

    // The one automatic animation on the page: the first snippet types itself
    // once, then the editor rests. Under reduced motion it is simply there.
    play(0);

    // Stop any in-flight animation and undo DOM mutations when the page unmounts.
    return () => {
      gen++;
      clearTimeout(timer);
      vsChipHandlers.forEach(([chip, handler]) => chip.removeEventListener('click', handler));
      cliHandlers.forEach(([chip, handler]) => chip.removeEventListener('click', handler));
      cliTimers.forEach((t) => clearTimeout(t));
      tabHandlers.forEach(([tab, onClick, onKey]) => {
        tab.removeEventListener('click', onClick);
        tab.removeEventListener('keydown', onKey);
      });
      langHandlers.forEach(([button, onClick]) => button.removeEventListener('click', onClick));
      if(langEl) langEl.classList.add('undecided');
      if(homeEl) homeEl.classList.remove('lang-java');
      if(sqlBtn) sqlBtn.removeEventListener('click',onSqlClick);
    };
  }, []);

  return (
    <>
      <Head>
        <html lang="en" />
        <title>{TITLE}</title>
        <meta name="description" content={DESC} />
        <link rel="canonical" href="https://orm.st/" />
        <meta
          name="keywords"
          content="Kotlin ORM, Java ORM, type-safe ORM, SQL-first ORM, Kotlin database library, Java database library, Hibernate alternative, JPA alternative, Exposed alternative, ORM for AI coding agents, agentic coding, MCP database server, Storm ORM"
        />
        {/* Open Graph / Twitter: default og:title is just the site name
            ("Storm Framework") and og:description is absent, so set the
            keyword-rich title + description used when the page is shared. */}
        <meta property="og:type" content="website" />
        <meta property="og:url" content="https://orm.st/" />
        <meta property="og:title" content={TITLE} />
        <meta property="og:description" content={DESC} />
        <meta name="twitter:title" content={TITLE} />
        <meta name="twitter:description" content={DESC} />
        {/* Structured data so search engines can identify Storm as a
            developer tool for Kotlin/Java and consolidate it with its GitHub
            and Maven Central listings (helps knowledge-graph + rich results). */}
        <script type="application/ld+json">
          {JSON.stringify({
            '@context': 'https://schema.org',
            '@type': 'SoftwareApplication',
            name: 'Storm',
            alternateName: ['Storm ORM', 'Storm Kotlin ORM', 'Storm Java ORM'],
            applicationCategory: 'DeveloperApplication',
            operatingSystem: 'JVM (Kotlin, Java)',
            softwareVersion: version,
            license: 'https://www.apache.org/licenses/LICENSE-2.0',
            description:
              'Storm is a type-safe, SQL-first ORM for Kotlin and Java. Define concise, immutable entities as data classes or records and write one-line queries. Nested predicates and entity graphs compile to a single efficient query, eliminating accidental hidden N+1 queries. Drop to full SQL templates whenever you want; never locked in.',
            featureList: [
              'Direct database control: every query explicit, no hidden N+1',
              'Stateless, immutable records: no proxies, no flush, no hidden state',
              'Type-safe and injection-safe: compile-time column and type checks, automatic bind parameters',
              'One-line queries with an optional full SQL template engine',
              'Works with PostgreSQL, MySQL, MariaDB, Oracle, SQL Server, SQLite and H2',
              'Integrates with Spring Boot 3.x/4.x and Ktor',
              'Built for agentic coding: one CLI command installs rules, skills and a schema-aware MCP server for Claude Code, Cursor, GitHub Copilot, Windsurf and Codex',
            ],
            url: 'https://orm.st',
            sameAs: [
              GH,
              'https://central.sonatype.com/namespace/st.orm',
            ],
            offers: {'@type': 'Offer', price: '0', priceCurrency: 'USD'},
            author: {
              '@type': 'Organization',
              name: 'Storm',
              url: 'https://github.com/storm-orm',
            },
          })}
        </script>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          href="https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap"
          rel="stylesheet"
        />
      </Head>
      <style dangerouslySetInnerHTML={{__html: CSS}} />
      <div className="storm-home" dangerouslySetInnerHTML={{__html: buildBody(version)}} />
    </>
  );
}
