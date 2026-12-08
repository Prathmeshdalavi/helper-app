import { expect, test } from "@playwright/test";
import { open, signIn } from "./support/app";

const PAGES = [
  "/", "/customers", "/workers", "/bookings", "/finance", "/pricing", "/reports", "/zones", "/offers",
  "/safety", "/support", "/settings", "/approvals", "/admins", "/audit", "/services", "/account",
];
const SIZES = { mobile: { width: 390, height: 844 }, tablet: { width: 820, height: 1180 } };

for (const [name, viewport] of Object.entries(SIZES)) {
  test(`no page scrolls sideways on a ${name} screen, and the menu works`, async ({ browser }) => {
    const context = await browser.newContext({ viewport });
    const page = await context.newPage();
    await signIn(page, "SUPER_ADMIN");
    const wide: string[] = [];
    for (const path of PAGES) {
      await open(page, path);
      await page.waitForLoadState("networkidle");
      // Wide tables scroll inside their own box; the page itself must not.
      const extra = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      if (extra > 1) wide.push(`${path} (+${extra}px)`);
    }
    expect(wide).toEqual([]);

    await page.getByRole("button", { name: "Open menu" }).click();
    await page.getByRole("menuitem", { name: "Customers" }).click();
    await expect(page.getByRole("heading", { name: "Customers" })).toBeVisible();
    await expect(page.getByRole("menuitem", { name: "Customers" })).toBeHidden();
    await context.close();
  });
}

test("the sidebar collapses on a desktop screen", async ({ page }) => {
  await signIn(page, "SUPER_ADMIN");
  const sider = page.locator("aside.sider");
  const before = (await sider.boundingBox())!.width;
  await page.getByRole("button", { name: "Collapse sidebar" }).click();
  await expect.poll(async () => (await sider.boundingBox())!.width).toBeLessThan(before / 2);
});
