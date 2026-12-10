// Pictures of the pages with the seeded test data, for review. Run with: SCREENSHOTS=1
import { test } from "@playwright/test";
import { open, signIn } from "./support/app";

const PAGES: [string, string][] = [
  ["dashboard", "/"], ["customers", "/customers"], ["workers", "/workers"], ["verification", "/verification"],
  ["bookings", "/bookings"], ["operations", "/operations"], ["zones", "/zones"], ["safety", "/safety"],
  ["support", "/support"], ["finance", "/finance"], ["pricing", "/pricing"], ["reports", "/reports"],
  ["services", "/services"], ["offers", "/offers"], ["notifications", "/notifications"], ["settings", "/settings"],
  ["approvals", "/approvals"], ["admins", "/admins"], ["audit", "/audit"], ["account", "/account"],
];

test.skip(!process.env.SCREENSHOTS, "only when pictures are wanted");

test("take screenshots", async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 1366, height: 860 } });
  const page = await context.newPage();
  const save = (name: string) => page.screenshot({ path: `docs/screenshots/${name}.png`, fullPage: true });
  await page.goto("/");
  await save("login");
  await signIn(page, "SUPER_ADMIN");
  for (const [name, path] of PAGES) {
    await open(page, path);
    await page.waitForLoadState("networkidle");
    await page.waitForTimeout(700);
    await save(name);
  }
  for (const [name, list, link] of [
    ["customer-profile", "/customers", "Asha Rao"],
    ["worker-profile", "/workers", "Meena Devi"],
    ["booking-detail", "/bookings", "HC1001"],
  ]) {
    await open(page, list);
    await page.getByRole("link", { name: link }).click();
    await page.waitForLoadState("networkidle");
    await page.waitForTimeout(700);
    await save(name);
  }
  await page.setViewportSize({ width: 390, height: 844 });
  for (const [name, path] of [["mobile-dashboard", "/"], ["mobile-bookings", "/bookings"]]) {
    await open(page, path);
    await page.waitForLoadState("networkidle");
    await page.waitForTimeout(700);
    await save(name);
  }
  await context.close();
});
