/**
 * Docusaurus plugin that lets the site be served under a base path.
 *
 * Docusaurus applies `baseUrl` to the links it routes itself. The hand-built
 * pages write their links as root-absolute URLs in raw markup (`href="/docs/"`,
 * `src="/img/..."`, `url(/img/...)`), which Docusaurus never sees. With a base
 * path other than `/`, this plugin prefixes those URLs in the source files
 * under src/ before they are compiled, so the server-rendered HTML and the
 * client bundles agree. With the base path `/` it does nothing.
 *
 * Stylesheets are left alone: the CSS pipeline resolves their root-absolute
 * URLs against static/ and emits them under the base path itself.
 *
 * scripts/check-links.mjs --base <path> verifies the result: a link in the
 * built site that leaves the base path fails the check.
 */

const path = require('path');

module.exports = function baseUrlPlugin(context) {
  const {baseUrl} = context.siteConfig;
  return {
    name: 'base-url',
    configureWebpack() {
      if (baseUrl === '/') return {};
      return {
        module: {
          rules: [
            {
              test: /\.(jsx?|tsx?)$/,
              include: path.resolve(context.siteDir, 'src'),
              enforce: 'pre',
              use: [
                {
                  loader: require.resolve('./base-url-loader'),
                  // As a query string, so that the base path is part of the
                  // module's identity: a build cache filled under one base
                  // path is then never read under another.
                  options: `prefix=${baseUrl.replace(/\/$/, '')}`,
                },
              ],
            },
          ],
        },
      };
    },
  };
};
