// Puts the exact test counts of a CI run in its annotations, so they can be read without the log,
// and fails if anything failed, was flaky, or was left out.
//   node scripts/test-report.mjs unit <vitest.json>
//   node scripts/test-report.mjs browser <playwright.json> <expected skipped>
import { existsSync, readFileSync } from "node:fs";

const [kind, file, allowedSkips = "0"] = process.argv.slice(2);

function fail(message) {
  console.log(`::error title=${kind} tests::${message}`);
  process.exit(1);
}

if (!existsSync(file)) fail("No test report was written");
const report = JSON.parse(readFileSync(file, "utf8"));
const counts =
  kind === "unit"
    ? {
        passed: report.numPassedTests,
        failed: report.numFailedTests + report.numFailedTestSuites,
        skipped: report.numPendingTests + report.numTodoTests,
        flaky: 0,
      }
    : {
        passed: report.stats.expected,
        failed: report.stats.unexpected + report.errors.length,
        skipped: report.stats.skipped,
        flaky: report.stats.flaky,
      };

const line = Object.entries(counts)
  .map(([name, n]) => `${n} ${name}`)
  .join(", ");
console.log(`::notice title=${kind} tests::${line}`);
if (!counts.passed || counts.failed || counts.flaky || counts.skipped !== Number(allowedSkips)) {
  fail(`Expected every test to pass with ${allowedSkips} skipped: ${line}`);
}
