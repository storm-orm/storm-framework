import {themes as prismThemes} from 'prism-react-renderer';
import type {Config} from '@docusaurus/types';
import type * as Preset from '@docusaurus/preset-classic';

const stormVersion = require('./plugins/read-storm-version');
const remarkStormVersion = require('./plugins/remark-storm-version');
const staticVersionReplace = require('./plugins/static-version-replace');
const exampleReadmes = require('./plugins/example-readmes');
const versionedDocsCanonical = require('./plugins/versioned-docs-canonical');
const baseUrlPlugin = require('./plugins/base-url');
const javaSnippetsPlugin = require('./plugins/java-snippets');

// The path the site is served under: `/` for the released site, `/next/` for
// the staged build of `main` that is published beside it.
const baseUrl = process.env.STORM_SITE_BASE_URL ?? '/';
const staged = baseUrl !== '/';
const latestVersion = require('./versions.json')[0];

// The canonical repository. Every "GitHub" affordance on the site points here
// (see also src/components/tutorial/tutorialTheme.js); the organization's
// repository list is a different destination and is only linked where that
// breadth is the point.
const GITHUB_REPO = 'https://github.com/storm-orm/storm-framework';

// The community server. A permanent invite (no expiry, no use limit): Discord's
// default invites lapse after seven days, and a dead invite in the site footer
// would go unnoticed for a long time.
const DISCORD = 'https://discord.gg/SgQpcweUJD';

// The address that reaches the engineers behind Storm directly. Security and
// conduct reports have their own address, dev@orm.st.
const CONTACT_EMAIL = 'hello@orm.st';

// The pages of the Agentic Coding section of the docs sidebar (see
// sidebars.ts), in any docs version: the "AI" navbar item is active on these.
const AGENTIC_DOCS = '^/docs/(?:next/|\\d+\\.\\d+\\.\\d+/)?(?:ai|ai-reference|database-and-mcp)/?$';

// Syntax colors for the docs code blocks: the same token palette as the
// hand-highlighted blocks on the hand-built pages (ROOT_CSS in
// src/components/tutorial/tutorialTheme.js), so a snippet reads the same on
// both sides of the site. The comment gray clears 4.5:1 on the panel fill.
const stormPrismTheme = {
  plain: {color: '#d2dadf', backgroundColor: '#10171c'},
  styles: [
    {types: ['comment', 'prolog', 'doctype', 'cdata'], style: {color: '#73838e'}},
    {types: ['keyword', 'boolean', 'atrule', 'tag', 'selector'], style: {color: '#ffc94d'}},
    {types: ['string', 'char', 'attr-value', 'inserted'], style: {color: '#b4dd7f'}},
    {types: ['number', 'constant', 'symbol', 'deleted'], style: {color: '#f28b82'}},
    {types: ['function'], style: {color: '#f5a877'}},
    {types: ['class-name', 'builtin', 'namespace'], style: {color: '#74d0f1'}},
    {types: ['annotation', 'attr-name', 'decorator'], style: {color: '#8fe3c9'}},
    {types: ['punctuation', 'operator'], style: {color: '#a9b5bc'}},
  ],
};

const config: Config = {
  title: 'Storm Framework',
  tagline: 'A modern ORM for Kotlin 2.0+ and Java 21+: immutable entities, type-safe queries and explicit database access',
  // The logo on a square of the page ground, so it holds on light and dark
  // tab bars alike.
  favicon: 'img/storm-icon.png',
  headTags: [
    {tagName: 'link', attributes: {rel: 'apple-touch-icon', href: `${baseUrl}img/storm-icon.png`}},
  ],

  // Load the site's type pair (IBM Plex Sans + JetBrains Mono) on the docs
  // pages too, so the Docusaurus-chrome theme matches the custom pages (see
  // custom.css).
  stylesheets: [
    'https://fonts.googleapis.com/css2?family=Big+Shoulders:opsz,wght@10..72,700..900&family=IBM+Plex+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap',
  ],

  url: 'https://orm.st',
  baseUrl,
  // The staged site is for review, not for search engines.
  noIndex: staged,

  organizationName: 'storm-orm',
  projectName: 'storm-framework',

  onBrokenLinks: 'throw',

  // Exposed to client-side page components (e.g. the hand-built /quickstart
  // page) so install snippets can render the resolved release version. The
  // static-version-replace plugin only rewrites static files, not src/pages
  // output, so pages read the version from here instead of @@STORM_VERSION@@.
  customFields: {
    stormVersion,
  },

  i18n: {
    defaultLocale: 'en',
    locales: ['en'],
  },

  plugins: [
    baseUrlPlugin,
    javaSnippetsPlugin,
    [staticVersionReplace, { version: stormVersion }],
    // Documentation search. The index is built from the docs at build time and
    // shipped as a static asset, so search works offline and sends nothing to a
    // third party — no hosted service, no crawler, no API key to rotate.
    // Only the current docs version is indexed: the older snapshots would
    // multiply every hit by ~14 near-identical copies.
    [
      require.resolve('@easyops-cn/docusaurus-search-local'),
      {
        indexDocs: true,
        // The blog and the marketing pages are hand-built React pages served
        // outside the Docusaurus chrome, so they carry no search bar; indexing
        // them would build an index nothing can query.
        indexBlog: false,
        indexPages: false,
        docsRouteBasePath: '/docs',
        // Content dirs, used only to compute the index's content hash so a docs
        // edit busts the cached index. Both halves of the docs tree count: the
        // `current` version (../docs) and the released snapshots.
        docsDir: ['../docs', 'versioned_docs'],
        // The index is fetched with a content hash in the query, so a stale
        // index can never be served from cache after a docs change.
        hashed: true,
        // Programming docs need their stop words: "as", "in", "not" and "for"
        // are all meaningful query terms here.
        removeDefaultStopWordFilter: true,
        searchResultLimits: 8,
        searchResultContextMaxLength: 60,
        highlightSearchTermsOnTargetPage: true,
        // One index per docs version, so a search made while reading 1.13.1
        // returns 1.13.1 pages rather than every snapshot at once. Old
        // snapshots are excluded: they are near-identical copies that would
        // multiply every hit by ~14 and bloat the build for no gain.
        ignoreFiles: [/^\/docs\/\d+\.\d+\.\d+\//],
      },
    ],
    // Point versioned and `next` docs canonicals at the current /docs/ page so
    // old snapshots do not compete with the live docs (see the plugin).
    versionedDocsCanonical,
    // Renders the example-project READMEs inline at /examples/<slug>,
    // fetched from GitHub at build time (see plugins/example-readmes.js).
    exampleReadmes,
    // Redirect the old root-level doc URLs (which used to serve at `/`) to their
    // new `/docs/...` homes, so existing links, bookmarks, and SEO keep working
    // now that the landing page owns `/`.
    [
      '@docusaurus/plugin-client-redirects',
      {
        createRedirects(existingPath: string) {
          // Every doc now lives under `/docs/`; map `/docs/x` <- `/x`.
          // The docs index (`/docs/`) is intentionally NOT redirected from `/`,
          // because `/` is the landing page.
          if (existingPath.startsWith('/docs/')) {
            const rest = existingPath.slice('/docs/'.length);
            // Do not shadow real top-level pages that live under src/pages
            // (e.g. /comparison, /quickstart) with a /docs redirect.
            const reserved = new Set(['comparison', 'quickstart']);
            if (rest && !reserved.has(rest)) return ['/' + rest];
          }
          return undefined;
        },
      },
    ],
    // Privacy-friendly analytics (Plausible). Injects the site-specific
    // loader plus the init snippet into <head> on every page.
    function plausibleAnalyticsPlugin() {
      return {
        name: 'plausible-analytics',
        injectHtmlTags() {
          // A visit to the staged site is not a visit to orm.st.
          if (staged) return {};
          return {
            headTags: [
              {
                tagName: 'script',
                attributes: {
                  async: true,
                  src: 'https://plausible.io/js/pa-tkVl2-A9dQBBULkKCv59f.js',
                },
              },
              {
                tagName: 'script',
                innerHTML:
                  "window.plausible=window.plausible||function(){(plausible.q=plausible.q||[]).push(arguments)},plausible.init=plausible.init||function(i){plausible.o=i||{}};plausible.init()",
              },
            ],
          };
        },
      };
    },
  ],

  presets: [
    [
      'classic',
      {
        docs: {
          path: '../docs',
          // Docs are namespaced under `/docs` so the landing page
          // (src/pages/index.js) owns `/`. Keep this as `/docs`: reverting to `/`
          // would let the docs reclaim the homepage and hide the landing.
          // Doc versioning (`docusaurus docs:version`) only writes to
          // versioned_docs/ — it never touches src/pages — so the front page
          // is safe across doc generation.
          routeBasePath: '/docs',
          sidebarPath: './sidebars.ts',
          // The staged site carries the unreleased docs and the latest release
          // to compare them with; the older snapshots are on the released site.
          ...(staged && {onlyIncludeVersions: ['current', latestVersion]}),
          versions: {
            current: {
              label: 'Next',
              path: 'next',
            },
          },
          // "Edit this page" must land on a file that exists. The string form
          // appends the doc path to the docs plugin's `path`, which produced
          // `docs/../docs/<file>` for the current version and, worse,
          // `docs/versioned_docs/version-X/<file>` for released ones — a path
          // that is not in the repository at all (the snapshots live under
          // website/versioned_docs), so every edit link on the live /docs/*
          // pages opened GitHub's "create a new file" screen.
          //
          // Every version therefore points at the living source in docs/.
          // Released snapshots are frozen by policy: a correction belongs in
          // the current docs and ships with the next release, so sending an
          // editor to the snapshot would be wrong even if the path resolved.
          editUrl: ({docPath}) =>
            `${GITHUB_REPO}/edit/main/docs/${docPath}`,
          beforeDefaultRemarkPlugins: [
            [remarkStormVersion, { version: stormVersion }],
          ],
        },
        sitemap: {
          // Only advertise the current (latest) docs version to crawlers.
          // Old numbered versions and the unreleased `/docs/next` dev docs are
          // near-duplicate content that splits ranking signal across ~10 copies
          // of each page. They stay reachable via the version dropdown; we just
          // keep them out of the sitemap so Google consolidates on the canonical
          // (unversioned) `/docs/*` pages.
          createSitemapItems: async (params) => {
            const {defaultCreateSitemapItems, ...rest} = params;
            const items = await defaultCreateSitemapItems(rest);
            const filtered = items.filter(
              (item) =>
                !item.url.includes('/docs/next') &&
                !/\/docs\/\d+\.\d+\.\d+(\/|$)/.test(item.url),
            );
            // The AI-facing docs indexes are static files, so they are not in
            // the route table the sitemap is built from; add them explicitly.
            filtered.push(
              {url: 'https://orm.st/llms.txt', changefreq: 'weekly', priority: 0.5},
              {url: 'https://orm.st/llms-full.txt', changefreq: 'weekly', priority: 0.5},
            );
            return filtered;
          },
        },
        blog: false,
        theme: {
          customCss: './src/css/custom.css',
        },
      } satisfies Preset.Options,
    ],
  ],

  // One Kotlin/Java choice for the whole site: the language switches and ?lang= links.
  clientModules: [require.resolve('./src/clientModules/languageChoice.js')],

  themeConfig: {
    // TODO(campaign): replace with a purpose-built 1200x630 social card.
    // The card a link to any page of the site unfurls with. Its source, and
    // the command that renders it, is scripts/social-card.html.
    image: 'img/social-card.png',
    navbar: {
      // src/theme/Logo draws the slash of the title in the accent.
      title: 'ST/ORM',
      logo: {
        alt: 'Storm',
        src: 'img/storm-logo.png',
      },
      // The same bar as on the hand-built pages (navHtml in
      // src/components/tutorial/tutorialTheme.js): the same links in the same
      // order, ending in the "Get started" button. The docs add the version
      // menu and the search box before the button.
      items: [
        // "Documentation" is active on every docs page, and "AI" on the pages
        // of the Agentic Coding section, which are docs pages too. On those
        // the two would both carry the active underline; custom.css gives it
        // to "AI" alone there, by these two class names.
        {
          to: '/docs/ai',
          label: 'AI',
          position: 'right',
          className: 'navbar-agentic',
          activeBaseRegex: AGENTIC_DOCS,
        },
        {
          to: '/tutorials/',
          label: 'Tutorials',
          position: 'right',
        },
        {
          to: '/examples/',
          label: 'Examples',
          position: 'right',
        },
        {
          to: '/comparison',
          label: 'Comparison',
          position: 'right',
        },
        {
          to: '/benchmarks',
          label: 'Benchmarks',
          position: 'right',
        },
        {
          to: '/blog/',
          label: 'Blog',
          position: 'right',
        },
        {
          type: 'docSidebar',
          sidebarId: 'docs',
          position: 'right',
          label: 'Documentation',
          className: 'navbar-docs',
        },
        {
          href: GITHUB_REPO,
          label: 'GitHub',
          position: 'right',
        },
        {
          // The Kotlin/Java choice, wired by src/clientModules/languageChoice.js.
          type: 'html',
          position: 'right',
          value: '<div class="lang" data-lang-switch role="group" aria-label="Language"><button type="button" class="lg" data-lang="kotlin" aria-pressed="true">Kotlin</button><button type="button" class="lg" data-lang="java" aria-pressed="false">Java</button></div>',
        },
        {
          type: 'docsVersionDropdown',
          position: 'right',
        },
        {
          type: 'search',
          position: 'right',
        },
        {
          to: '/quickstart',
          label: 'Get started',
          position: 'right',
          className: 'navbar-cta',
        },
      ],
    },
    footer: {
      style: 'dark',
      links: [
        {
          title: 'Learn',
          items: [
            {label: 'Quickstart', to: '/quickstart'},
            {label: 'Agentic coding', to: '/docs/ai'},
            {label: 'Installation', to: '/docs/installation'},
            {label: 'Entities', to: '/docs/entities'},
            {label: 'Queries', to: '/docs/queries'},
            {label: 'Tutorials', to: '/tutorials/'},
            {label: 'Example Projects', to: '/examples/'},
          ],
        },
        {
          title: 'Evaluate',
          items: [
            {label: 'Comparison', to: '/comparison'},
            {label: 'Benchmarks', to: '/benchmarks'},
            {label: 'What Storm does not do', to: '/docs/#what-storm-does-not-do'},
            {label: 'Releases', href: `${GITHUB_REPO}/releases`},
            {label: 'Changelog', href: `${GITHUB_REPO}/blob/main/CHANGELOG.md`},
            {label: 'Maven Central', href: 'https://central.sonatype.com/namespace/st.orm'},
          ],
        },
        {
          title: 'Project',
          items: [
            {label: 'GitHub', href: GITHUB_REPO},
            {label: 'Discord', href: DISCORD},
            {label: 'Issues', href: `${GITHUB_REPO}/issues`},
            {label: 'Discussions', href: `${GITHUB_REPO}/discussions`},
            {label: 'Email the engineers', href: `mailto:${CONTACT_EMAIL}`},
            {label: 'Contributing', href: `${GITHUB_REPO}/blob/main/CONTRIBUTING.md`},
            {label: 'Security policy', href: `${GITHUB_REPO}/blob/main/SECURITY.md`},
            {label: 'Apache 2.0 license', href: `${GITHUB_REPO}/blob/main/LICENSE.txt`},
          ],
        },
        {
          title: 'More',
          items: [
            {label: 'Blog', to: '/blog/'},
            {label: 'Home', to: '/'},
          ],
        },
      ],
      copyright: `Copyright © ${new Date().getFullYear()} Storm Contributors.`,
    },
    prism: {
      theme: prismThemes.github,
      darkTheme: stormPrismTheme,
      additionalLanguages: ['java', 'kotlin', 'groovy'],
    },
    colorMode: {
      defaultMode: 'dark',
      disableSwitch: true,
      respectPrefersColorScheme: false,
    },
  } satisfies Preset.ThemeConfig,
};

export default config;
