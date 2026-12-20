/**
 * Docusaurus plugin that lets a page import a Java source file as text, by adding `?raw` to the import:
 *
 *   import pagination from '../../../../storm-java/src/test/java/st/orm/tutorial/Pagination.java?raw';
 *
 * The Java examples of the tutorials live as compiled test sources of storm-java (st.orm.tutorial), so a snippet
 * that does not compile fails the build. A page takes a snippet out of the file with `javaSnippet` in
 * src/components/tutorial/tutorialTheme.js.
 */
module.exports = function javaSnippetsPlugin() {
  return {
    name: 'java-snippets',
    configureWebpack() {
      return {
        module: {
          rules: [
            {
              test: /\.java$/,
              resourceQuery: /raw/,
              type: 'asset/source',
            },
          ],
        },
      };
    },
  };
};
