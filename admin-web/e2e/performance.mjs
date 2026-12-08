// Measures how fast a running dashboard loads. Needs the same seeded throwaway backend as the tests:
//   E2E_BASE_URL=http://localhost:8088 node e2e/performance.mjs
// Reports the median of E2E_RUNS (5) cold visits, unthrottled and on a slow phone-like connection.
import { readFileSync } from "node:fs";
import { chromium } from "@playwright/test";
import { emailFor, PASSWORD, sql } from "./support/env.mjs";
import { totp } from "./support/totp.mjs";

const BASE = process.env.E2E_BASE_URL ?? "http://localhost:8088";
const RUNS = Number(process.env.E2E_RUNS ?? 5);
const EMAIL = emailFor("SUPER_ADMIN");
const secret = JSON.parse(readFileSync(new URL("./.state.json", import.meta.url), "utf8")).secrets[EMAIL];

const PROFILES = {
  "no throttling": null,
  // Roughly a weak 4G phone: 1.6 Mbit/s down, 150 ms round trip, processor four times slower.
  "slow connection": { latency: 150, downloadThroughput: 200_000, uploadThroughput: 94_000, cpu: 4 },
};

async function visit(browser, profile) {
  const context = await browser.newContext({ viewport: { width: 1366, height: 860 } });
  const page = await context.newPage();
  const cdp = await context.newCDPSession(page);
  await cdp.send("Network.enable");
  if (profile) {
    const { cpu, ...network } = profile;
    await cdp.send("Network.emulateNetworkConditions", { offline: false, ...network });
    await cdp.send("Emulation.setCPUThrottlingRate", { rate: cpu });
  }
  const types = new Map();
  let bytes = 0;
  cdp.on("Network.responseReceived", (e) => types.set(e.requestId, e.type));
  cdp.on("Network.loadingFinished", (e) => {
    if (["Script", "Stylesheet", "Document"].includes(types.get(e.requestId))) bytes += e.encodedDataLength;
  });
  await page.addInitScript(() => {
    new PerformanceObserver((list) => {
      globalThis.__lcp = list.getEntries().at(-1).startTime;
    }).observe({ type: "largest-contentful-paint", buffered: true });
  });

  sql("DELETE FROM auth_rate_limits");
  sql(`UPDATE admin_accounts SET last_totp_step = NULL WHERE email = '${EMAIL}'`);
  let start = Date.now();
  await page.goto(BASE);
  await page.getByRole("button", { name: "Sign in" }).waitFor();
  const loginReady = Date.now() - start;
  const paint = await page.evaluate(() => ({
    fcp: performance.getEntriesByName("first-contentful-paint")[0]?.startTime ?? 0,
    lcp: globalThis.__lcp ?? 0,
  }));
  const loginKb = bytes / 1024;

  await page.getByLabel("Email").fill(EMAIL);
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
  await page.getByLabel("Six digit code").fill(totp(secret));
  const tiles = page.getByText("Total customers");
  const chart = page.locator(".chart canvas").first();
  start = Date.now();
  await page.getByRole("button", { name: "Verify" }).click();
  await tiles.waitFor();
  const figures = Date.now() - start;
  await chart.waitFor();
  const charts = Date.now() - start;
  const totalKb = bytes / 1024;

  start = Date.now();
  await page.reload();
  await chart.waitFor();
  const reload = Date.now() - start;
  await context.close();
  return {
    "login page usable (ms)": loginReady,
    "first contentful paint (ms)": paint.fcp,
    "largest contentful paint (ms)": paint.lcp,
    "code accepted to figures (ms)": figures,
    "code accepted to charts (ms)": charts,
    "reload to charts, cached files (ms)": reload,
    "downloaded for login page (KB)": loginKb,
    "downloaded up to dashboard (KB)": totalKb,
  };
}

const browser = await chromium.launch({ channel: process.env.E2E_BROWSER ?? "msedge" });
for (const [name, profile] of Object.entries(PROFILES)) {
  const runs = [];
  for (let i = 0; i < RUNS; i++) runs.push(await visit(browser, profile));
  console.log(`\n${name} (median of ${RUNS})`);
  for (const key of Object.keys(runs[0])) {
    const sorted = runs.map((r) => r[key]).sort((a, b) => a - b);
    console.log(`  ${key}: ${Math.round(sorted[Math.floor(sorted.length / 2)])}`);
  }
}
await browser.close();
