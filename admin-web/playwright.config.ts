import { defineConfig, devices } from "@playwright/test";

// Needs a local backend on a throwaway database that e2e/seed.mjs has filled; see e2e/README.md.
// Uses the Edge already on the machine unless E2E_BROWSER names another installed channel.
// E2E_BASE_URL points the same tests at an already running dashboard, such as the nginx image.
const running = process.env.E2E_BASE_URL;

export default defineConfig({
  testDir: "./e2e",
  testMatch: "*.spec.ts",
  workers: 1,
  fullyParallel: false,
  timeout: 120_000,
  expect: { timeout: 15_000 },
  reporter: [["list"]],
  use: {
    ...devices["Desktop Chrome"],
    channel: process.env.E2E_BROWSER ?? "msedge",
    baseURL: running ?? "http://localhost:4173",
    viewport: { width: 1366, height: 860 },
    // Off: the trace recorder reads blob: pictures from inside the page, which the Content Security Policy
    // rightly blocks and the tests then report. Turn it on with --trace on when debugging.
    trace: "off",
  },
  webServer: running
    ? undefined
    : {
        command: "npm run build && npm run preview",
        url: "http://localhost:4173",
        timeout: 240_000,
        reuseExistingServer: false,
        env: { API_PROXY_TARGET: new URL(process.env.E2E_API ?? "http://127.0.0.1:8090/api/v1").origin },
      },
});
