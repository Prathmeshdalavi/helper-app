// Reads the Maven (Surefire) XML reports, publishes the exact counts, and fails unless every test in
// the source tree actually ran. A green build with skipped or undiscovered tests is not a pass.
//
//   node scripts/ci/test-report.mjs            (after "mvnw verify"; run from anywhere)
//
// In GitHub Actions the counts go to the job summary and, as a notice annotation, to the run page.
import { appendFileSync, existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const backend = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'backend');
const sources = join(backend, 'src', 'test', 'java');
const reports = join(backend, 'target', 'surefire-reports');

const walk = (dir) => readdirSync(dir, { withFileTypes: true })
  .flatMap((e) => (e.isDirectory() ? walk(join(dir, e.name)) : [join(dir, e.name)]));

// What must run: every class that declares a test, with at least as many results as declarations.
const expected = new Map();
for (const file of walk(sources).filter((f) => f.endsWith('.java'))) {
  const declared = (readFileSync(file, 'utf8').match(/^\s*@(Test|ParameterizedTest|RepeatedTest)\b/gm) ?? []).length;
  if (declared) expected.set(relative(sources, file).slice(0, -5).split(sep).join('.'), declared);
}

const classes = new Map();
const broken = [];
let java = 'unknown';
const files = existsSync(reports) ? readdirSync(reports).filter((f) => /^TEST-.*\.xml$/.test(f)) : [];
for (const name of files) {
  const xml = readFileSync(join(reports, name), 'utf8');
  const suite = xml.match(/<testsuite\b[^>]*>/)[0];
  const attribute = (key) => suite.match(new RegExp(`\\s${key}="([^"]*)"`))?.[1] ?? '0';
  // Nested classes report as Outer$Inner and count for the outer one.
  const id = attribute('name').split('$')[0];
  const row = classes.get(id) ?? { tests: 0, failures: 0, errors: 0, skipped: 0 };
  for (const key of Object.keys(row)) row[key] += Number(attribute(key));
  classes.set(id, row);
  // The failing test and exception type only: the full output stays in the uploaded reports.
  for (const chunk of xml.split('<testcase ').slice(1)) {
    const kind = chunk.match(/<(?:failure|error) [^>]*?type="([^"]*)"/)?.[1];
    if (kind) broken.push(`${id}.${chunk.match(/^name="([^"]*)"/)?.[1]}: ${kind}`);
  }
  java = xml.match(/<property name="java.version" value="([^"]*)"/)?.[1] ?? java;
}

const total = { tests: 0, failures: 0, errors: 0, skipped: 0 };
for (const row of classes.values()) for (const key of Object.keys(total)) total[key] += row[key];
const passed = total.tests - total.failures - total.errors - total.skipped;

const problems = [];
// CI names the Java version it meant to use, so a wrong JDK cannot pass unnoticed.
if (process.env.EXPECT_JAVA && java.split('.')[0] !== process.env.EXPECT_JAVA) {
  problems.push(`Tests ran on Java ${java}, expected ${process.env.EXPECT_JAVA}.`);
}
if (!expected.size) problems.push('No tests were found in the source tree.');
for (const [id, declared] of expected) {
  const row = classes.get(id);
  if (!row) problems.push(`${id} did not run (no report).`);
  else if (row.tests - row.skipped < declared) {
    problems.push(`${id} ran ${row.tests - row.skipped} of ${declared} declared tests.`);
  }
}
if (total.skipped) problems.push(`${total.skipped} tests were skipped.`);
if (total.failures || total.errors) problems.push(`${total.failures} failures and ${total.errors} errors.`);

const line = `Java ${java}: ${total.tests} tests, ${passed} passed, ${total.failures} failed, `
  + `${total.errors} errors, ${total.skipped} skipped, ${classes.size} of ${expected.size} test classes`;
console.log(line);
problems.forEach((p) => console.log(`  PROBLEM: ${p}`));
broken.forEach((b) => console.log(`  FAILED: ${b}`));

if (process.env.GITHUB_STEP_SUMMARY) {
  const rows = [...classes].sort().map(([id, r]) =>
    `| ${id.replace('com.helper_backend.', '')} | ${r.tests} | ${r.failures} | ${r.errors} | ${r.skipped} |`);
  appendFileSync(process.env.GITHUB_STEP_SUMMARY, [
    '## Backend tests', '',
    `Java ${java}`, '',
    '| Total | Passed | Failed | Errors | Skipped |', '|---|---|---|---|---|',
    `| ${total.tests} | ${passed} | ${total.failures} | ${total.errors} | ${total.skipped} |`, '',
    problems.length ? `**Gate failed:**\n${problems.map((p) => `- ${p}`).join('\n')}` : '**Gate passed:** every declared test ran.',
    '', '<details><summary>By class</summary>', '',
    '| Class | Tests | Failed | Errors | Skipped |', '|---|---|---|---|---|', ...rows, '', '</details>', '',
  ].join('\n'));
  broken.forEach((b) => console.log(`::error title=Failed test::${b}`));
  console.log(`::${problems.length ? 'error' : 'notice'} title=Test counts::${line}`);
}
process.exit(problems.length ? 1 : 0);
