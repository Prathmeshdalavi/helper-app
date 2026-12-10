import { expect, test } from "@playwright/test";
import { open, signIn, watchFailures } from "./support/app";
import { ROLES } from "./support/env.mjs";

// What each role should find in the sidebar. Written out here on purpose, so that a change in the
// permission rules on either side shows up as a failure.
const MENU: Record<string, [string, string, string[]]> = {
  Dashboard: ["/", "Dashboard", ["OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"]],
  Customers: ["/customers", "Customers", ["OPERATIONS", "SUPPORT", "AUDITOR"]],
  Workers: ["/workers", "Workers", ["OPERATIONS", "VERIFICATION", "FINANCE", "AUDITOR"]],
  Verification: ["/verification", "Verification", ["VERIFICATION"]],
  Bookings: ["/bookings", "Bookings", ["OPERATIONS", "SUPPORT", "FINANCE", "AUDITOR"]],
  "Leave and shifts": ["/operations", "Leave and shifts", ["OPERATIONS", "AUDITOR"]],
  "Cities and zones": ["/zones", "Cities and zones", ["OPERATIONS", "FINANCE", "MARKETING", "AUDITOR"]],
  Safety: ["/safety", "Safety", ["OPERATIONS", "SUPPORT"]],
  Support: ["/support", "Support", ["SUPPORT"]],
  "Payments and payouts": ["/finance", "Payments and payouts", ["FINANCE", "AUDITOR"]],
  "Pricing and revenue": ["/pricing", "Pricing and revenue", ["FINANCE", "OPERATIONS", "MARKETING", "AUDITOR"]],
  Reports: ["/reports", "Reports", ["FINANCE", "AUDITOR"]],
  Services: ["/services", "Services", ["OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"]],
  Offers: ["/offers", "Offers", ["FINANCE", "OPERATIONS", "MARKETING", "AUDITOR"]],
  Notifications: ["/notifications", "Notifications", ["OPERATIONS", "MARKETING", "AUDITOR"]],
  "Business settings": ["/settings", "Business settings", ["OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"]],
  Approvals: ["/approvals", "Approvals", ["OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"]],
  "Admin accounts": ["/admins", "Admin accounts", ["AUDITOR"]],
  "Activity log": ["/audit", "Activity log", ["AUDITOR"]],
  "My account": ["/account", "My account", ["OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"]],
};

for (const role of ROLES) {
  test(`${role} sees its own pages, each loads, and the rest are refused`, async ({ page }) => {
    const failures = watchFailures(page);
    await signIn(page, role);
    const allowed = Object.entries(MENU).filter(([, [, , roles]]) => role === "SUPER_ADMIN" || roles.includes(role));

    const shown = await page.locator("nav[aria-label=Main] [role=menuitem]").allInnerTexts();
    expect(shown.map((t) => t.trim()).sort()).toEqual(allowed.map(([name]) => name).sort());

    for (const [name, [, title]] of allowed) {
      await page.getByRole("menuitem", { name, exact: true }).click();
      await expect(page.getByRole("heading", { level: 3, name: title })).toBeVisible();
      await page.waitForLoadState("networkidle");
      await expect(page.getByText("Could not load")).toHaveCount(0);
      await expect(page.locator(".ant-result-403, .ant-result-error")).toHaveCount(0);
    }

    for (const [, [path]] of Object.entries(MENU).filter(([name]) => !allowed.some(([a]) => a === name))) {
      await open(page, path);
      await expect(page.getByText("Your role cannot open this page.")).toBeVisible();
    }
    expect(failures).toEqual([]);
  });
}
