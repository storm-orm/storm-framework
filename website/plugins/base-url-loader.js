/**
 * Webpack loader behind plugins/base-url.js: prefixes the root-absolute URLs in
 * a source file with the site's base path.
 */
module.exports = function baseUrlLoader(source) {
  const {prefix} = this.getOptions();
  return source
    // href="/docs/x", src='/img/x.png', also inside HTML written as a string
    // (href=\"/docs/x\"). A protocol-relative URL (//host) is left alone.
    .replace(/\b(href|src|poster|action)=(\\?["'`])\/(?!\/)/g, `$1=$2${prefix}/`)
    // url(/img/x.svg) in CSS written as a string.
    .replace(/\burl\((\\?["']?)\/(?!\/)/g, `url($1${prefix}/`);
};
