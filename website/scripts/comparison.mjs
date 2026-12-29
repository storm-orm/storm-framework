// Writes src/components/benchmarks/comparison.js: the entity models and the queries of the benchmark
// suite, as the landing page prints them next to each other. Writes statements.js next to it: the SQL
// each library sends for a query, from the files that scripts/statements.sh in the suite writes. The text comes from the files in the
// storm-benchmarks repository and is not edited, so the lines on the page are the lines written there.
//
//   node scripts/comparison.mjs <path to a storm-benchmarks checkout> [commit, HEAD by default]
//
// The suite runs Storm from Kotlin. Its Java form comes from the test sources of storm-java
// (st.orm.tutorial.comparison), where StormQueriesTest runs it. Hibernate, jOOQ, Jimmer and JDBC run
// from Java. Their Kotlin form comes from the kotlin-forms module of the suite, where a test runs it.
//
// The rule for what counts is that of scripts/count_loc.py in the suite: imports, the package,
// comments and blank lines do not. The @Benchmark annotation is left out for every library alike.
import {execFileSync} from 'node:child_process';
import {readFileSync, writeFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';

const [repository, commit = 'HEAD'] = process.argv.slice(2);
if (!repository) {
  console.error('Usage: node scripts/comparison.mjs <path to a storm-benchmarks checkout> [commit]');
  process.exit(1);
}
const git = (...args) => execFileSync('git', ['-C', repository, ...args], {encoding: 'utf8'});
// The committed file, whatever the state of the checkout.
const committed = (path) => git('show', `${commit}:${path}`);
const countLines = (source) =>
  source.split('\n').filter((line) => line.trim() && !line.trim().startsWith('//')).length;

const SUITE = 'https://github.com/storm-orm/storm-benchmarks';
const FRAMEWORK = 'https://github.com/storm-orm/storm-framework';
const JAVA_FORM = 'storm-java/src/test/java/st/orm/tutorial/comparison';
const javaForm = (file) => readFileSync(fileURLToPath(new URL(`../../${JAVA_FORM}/${file}`, import.meta.url)), 'utf8');

const uncommented = (source) =>
  source.replace(/^[ \t]*\/\*[\s\S]*?\*\/[ \t]*\n/gm, '').replace(/^[ \t]*\/\/.*\n/gm, '');
function dedent(source) {
  const lines = source.replace(/\s+$/, '').split('\n');
  const indent = Math.min(...lines.filter((line) => line.trim()).map((line) => line.match(/^ */)[0].length));
  return lines.map((line) => line.slice(indent)).join('\n');
}
function snippet(source, name) {
  const match = source.match(new RegExp(`^[ \\t]*// snippet: ${name}\\n([\\s\\S]*?)^[ \\t]*// end$`, 'm'));
  if (!match) throw new Error(`No snippet named ${name}.`);
  return dedent(match[1]);
}

// ---- the entity models ----
const kotlin = (module, file) => `bench-${module}/src/main/kotlin/st/orm/benchmarks/${module.replace('-', '')}/${file}`;
const java = (module) => (name) => `bench-${module}/src/main/java/st/orm/benchmarks/${module}/${name}.java`;
const kotlinForm = (library, name) => `kotlin-forms/src/main/kotlin/st/orm/benchmarks/forms/${library}/${name}.kt`;
const MODEL_FILES = {
  storm: [kotlin('storm', 'Entities.kt')],
  hibernate: ['City', 'Owner', 'PetType', 'Pet', 'Visit', 'Specialty', 'Vet'].map(java('hibernate')),
  // The Lombok form is compiled in the suite and not measured.
  hibernateLombok: ['City', 'Owner', 'PetType', 'Pet', 'Visit', 'Specialty', 'Vet'].map((name) => java('hibernate')(name).replace('/main/', '/lombok/')),
  exposed: [kotlin('exposed', 'Tables.kt')],
  exposedDao: [kotlin('exposed-dao', 'Entities.kt')],
  ktorm: [kotlin('ktorm', 'Tables.kt')],
  jimmer: ['City', 'Owner', 'PetType', 'Pet', 'Visit', 'Specialty', 'Vet'].map(java('jimmer')),
  hibernateKotlin: [kotlinForm('hibernate', 'Entities')],
  jimmerKotlin: ['City', 'Owner', 'PetType', 'Pet', 'Visit', 'Specialty', 'Vet'].map((name) => kotlinForm('jimmer', name)),
};

const link = (site, path) => ({
  file: path.split('/').pop() + (/\.\w+$/.test(path) ? '' : '/'),
  language: path.includes('/java/') ? 'java' : 'kotlin',
  href: `${site}/${/\.\w+$/.test(path) ? 'blob' : 'tree'}/main/${path}`,
});
const model = (path) => uncommented(committed(path))
  .replace(/^(package|import) .*\n/gm, '').replace(/\n{3,}/g, '\n\n').trim();
const MODELS = Object.fromEntries(Object.entries(MODEL_FILES).map(([library, files]) => [library, {
  ...link(SUITE, files.length === 1 ? files[0] : files[0].replace(/\/[^/]+$/, '')),
  source: files.map(model).join('\n\n'),
}]));
MODELS.stormJava = {...link(FRAMEWORK, `${JAVA_FORM}/Entities.java`), source: snippet(javaForm('Entities.java'), 'model')};

// ---- the queries ----
const WORKLOADS = ['singleRowById', 'joinWithMapping', 'selectedColumns', 'dynamic', 'keyset', 'objectGraph',
  'manyToMany', 'updateById', 'batchInsert', 'multiStatement', 'graphInsert'];
const query = (library, language, name) => {
  const module = {exposedDao: 'exposed-dao'}[library] ?? library;
  const extension = language === 'java' ? 'java' : 'kt';
  return `bench-${module}/src/jmh/${language}/st/orm/benchmarks/${module.replace('-', '')}/${name}Benchmark.${extension}`;
};
const QUERY_FILES = {
  storm: query('storm', 'kotlin', 'Storm'),
  hibernate: query('hibernate', 'java', 'Hibernate'),
  jooq: query('jooq', 'java', 'Jooq'),
  exposed: query('exposed', 'kotlin', 'Exposed'),
  exposedDao: query('exposedDao', 'kotlin', 'ExposedDao'),
  ktorm: query('ktorm', 'kotlin', 'Ktorm'),
  jimmer: query('jimmer', 'java', 'Jimmer'),
  jdbc: query('jdbc', 'java', 'Jdbc'),
  hibernateKotlin: kotlinForm('hibernate', 'HibernateQueries'),
  jooqKotlin: kotlinForm('jooq', 'JooqQueries'),
  jimmerKotlin: kotlinForm('jimmer', 'JimmerQueries'),
  jdbcKotlin: kotlinForm('jdbc', 'JdbcQueries'),
};

// The members of a workload class, each from its first line to the line that closes it. A member is
// indented by four spaces and ends at the next line indented by as much, or by less, that is not the
// tail of its own signature or body.
function members(source) {
  const result = new Map();
  const lines = uncommented(source).split('\n');
  for (let start = 0; start < lines.length; start++) {
    const name = lines[start].match(/^ {4}(?! )(?!@|\}|\))[^=]*?(?:\b([A-Za-z]\w*)\((?!\))|\b([A-Za-z]\w*)\(\)|interface ([A-Z]\w*)|static final .*?\b([A-Z][A-Z_]+) =|private val (\w+) =)/);
    if (!name) continue;
    // A data class has no body to wait for: it ends with its parameters.
    let end = start, depth = 0, opened = /^ *data class /.test(lines[start]);
    for (; end < lines.length; end++) {
      // Text blocks and strings can hold brackets of their own.
      const code = lines[end].replace(/"(?:[^"\\]|\\.)*"/g, '""');
      for (const character of code) {
        if ('({'.includes(character)) depth++;
        if (')}'.includes(character)) depth--;
        if (character === '{') opened = true;
      }
      // A body in braces, or a Kotlin function that is one expression.
      opened ||= /\)[^()]* =(?: \S|$)/.test(code);
      // An expression can go on in a chain of calls on the lines below it.
      if (depth === 0 && (opened || /;\s*$/.test(code)) && !/^ {5}/.test(lines[end + 1] ?? '')) break;
    }
    // The annotations of a row type say what it maps.
    let first = start;
    while (opened && /^ *(?:public )?(?:data class|record) /.test(lines[start]) && /^ {4}@/.test(lines[first - 1] ?? '')) first--;
    const text = lines.slice(first, end + 1).join('\n');
    const key = name[1] ?? name[2] ?? name[3] ?? name[4] ?? name[5];
    const receiver = lines[start].match(/fun (?:<[^>]*> )?([\w<>]+)\.\w+\(/)?.[1];
    // A benchmark method hands its parameters to the query of the same name, which stands under it.
    if (!result.has(key) || WORKLOADS.includes(key)) result.set(receiver ? `${receiver}.${key}` : key, dedent(text));
    start = end;
  }
  return result;
}

// The row a query returns, where the class of the queries declares it. It is printed above the query.
const isRowType = (source) => /^(?:public )?(?:data class|record) /m.test(source);
const mentions = (text, key) => new RegExp(`\\b${key}\\b`).test(text);
const rowTypesOf = (name, all) => [...all.keys()].filter((key) => isRowType(all.get(key)) && mentions(all.get(name), key));

// The methods a query calls in its own class, and those that they call. They are printed under the
// query and counted apart, because more than one query uses them.
function helpersOf(name, all) {
  const found = [];
  const visit = (text) => {
    for (const [key, source] of all) {
      const simple = key.split('.').pop();
      if (key === name || WORKLOADS.includes(simple) || found.includes(key) || isRowType(source)) continue;
      if (mentions(text, simple)) { found.push(key); visit(source); }
    }
  };
  visit(all.get(name));
  return [...all.keys()].filter((key) => found.includes(key));
}

// The queries of a library: `all` holds its members by name. The total counts a member that more than one
// query uses once.
function queriesOf(all) {
  const printed = new Set();
  const print = (sources) => {
    sources.forEach((source) => printed.add(source));
    return sources.join('\n\n');
  };
  const sourcesOf = (keys) => keys.map((key) => all.get(key));
  const sources = Object.fromEntries(WORKLOADS.map((name) => {
    const own = print([...sourcesOf(rowTypesOf(name, all)), all.get(name)]);
    const helpers = print(sourcesOf(helpersOf(name, all)));
    return [name, helpers ? [own, helpers] : [own]];
  }));
  return {sources, total: [...printed].reduce((sum, source) => sum + countLines(source), 0)};
}
const QUERIES = {};
for (const [library, path] of Object.entries(QUERY_FILES)) {
  const all = members(committed(path));
  const missing = WORKLOADS.filter((name) => !all.has(name));
  if (missing.length) throw new Error(`${library} has no ${missing.join(', ')}.`);
  QUERIES[library] = {...link(SUITE, path), ...queriesOf(all)};
}
const javaQueries = javaForm('StormQueries.java');
QUERIES.stormJava = {...link(FRAMEWORK, `${JAVA_FORM}/StormQueries.java`),
  ...queriesOf(new Map(['PetRow', ...WORKLOADS].map((name) => [name, snippet(javaQueries, name)])))};

const out = fileURLToPath(new URL('../src/components/benchmarks/comparison.js', import.meta.url));
writeFileSync(out, `// Written by scripts/comparison.mjs from the storm-benchmarks repository. Do not edit.\n` +
  `export const MODELS = ${JSON.stringify(MODELS, null, 2)};\n\n` +
  `// Per query its own text and, where it has any, the methods it shares with other queries.\n` +
  `export const QUERIES = ${JSON.stringify(QUERIES, null, 2)};\n\n` +
  `// The numbered lines: blank lines and comments do not count.\n` +
  `export const countLines = (source) =>\n` +
  `  source.split('\\n').filter((line) => line.trim() && !line.trim().startsWith('//')).length;\n`);

// ---- the SQL ----
const STATEMENTS = Object.fromEntries(['storm', 'hibernate', 'jooq', 'exposed', 'exposedDao', 'ktorm', 'jimmer', 'jdbc'].map((library) => {
  const parts = committed(`statements/${library.replace('Dao', '-dao')}.sql`).split(/^-- workload: (\w+)\n/m).slice(1);
  const byName = Object.fromEntries(parts.flatMap((name, index) => index % 2 ? [] : [[name, parts[index + 1].trim()]]));
  const missing = WORKLOADS.filter((name) => !byName[name]);
  if (missing.length) throw new Error(`${library} has no SQL for ${missing.join(', ')}.`);
  return [library, Object.fromEntries(WORKLOADS.map((name) => [name, byName[name]]))];
}));
writeFileSync(fileURLToPath(new URL('../src/components/benchmarks/statements.js', import.meta.url)),
  `// Written by scripts/comparison.mjs from the storm-benchmarks repository. Do not edit.\n` +
  `export const STATEMENTS = ${JSON.stringify(STATEMENTS, null, 2)};\n`);

const count = (queries, name) => queries.sources[name].map(countLines).join('+');
console.log(['', 'model', ...WORKLOADS, 'total'].join('\t'));
for (const [library, queries] of Object.entries(QUERIES)) {
  console.log([library, MODELS[library] ? countLines(MODELS[library].source) : '-', ...WORKLOADS.map((name) => count(queries, name)), queries.total].join('\t'));
}
