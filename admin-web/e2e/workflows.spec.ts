// Changes data, so it expects a freshly seeded database (see README.md).
import { readFileSync } from "node:fs";
import { expect, test, type Browser, type Page } from "@playwright/test";
import { open, signIn, token, watchFailures } from "./support/app";
import { API, sql } from "./support/env.mjs";

const dialog = (page: Page) => page.getByRole("dialog").last();
const confirm = (page: Page) => dialog(page).getByRole("button", { name: "Confirm" }).click();

async function as(browser: Browser, role: string, path: string) {
  const context = await browser.newContext();
  const page = await context.newPage();
  const failures = watchFailures(page);
  await signIn(page, role);
  await open(page, path);
  return { page, failures, close: () => context.close() };
}

test("a money setting needs a second administrator, then takes effect and can be rolled back", async ({ browser }) => {
  const key = "pricing.platform-fee-paise";
  const finance = await as(browser, "FINANCE", "/settings");
  const page = finance.page;
  await page.getByRole("searchbox", { name: "Search settings" }).fill(key);
  await page.getByRole("button", { name: key }).click();
  const drawer = page.getByRole("dialog").first();
  await drawer.getByRole("combobox", { name: "All cities" }).click();
  await page.getByTitle("Mumbai", { exact: true }).click();
  await drawer.getByLabel("New value").fill("1200");
  await drawer.getByLabel("Reason for the change").fill("Browser test change");
  await drawer.getByRole("button", { name: "Preview change" }).click();
  await expect(drawer.getByText("→ 1200 paise (₹12.00)")).toBeVisible();
  await drawer.getByRole("button", { name: "Save draft" }).click();
  await drawer.getByRole("button", { name: "Submit" }).click();
  await confirm(page);
  await expect(drawer.getByText("Needs another administrator")).toBeVisible();
  await expect(drawer.getByRole("button", { name: "Approve" })).toHaveCount(0);

  const owner = await as(browser, "SUPER_ADMIN", "/approvals");
  const row = owner.page.getByRole("row").filter({ hasText: key });
  await row.getByRole("button", { name: "Approve" }).click();
  await dialog(owner.page).getByLabel("Note").fill("Checked");
  await dialog(owner.page).getByRole("button", { name: "Approve" }).click();
  await expect(owner.page.getByText("Approved", { exact: true }).first()).toBeVisible();

  const bearer = { Authorization: `Bearer ${await token("AUDITOR")}` };
  const effective = await fetch(`${API}/admin/config/settings/${key}?city=Mumbai`, { headers: bearer });
  expect(((await effective.json()) as { data: { value: string } }).data.value).toBe("1200");

  await owner.page.getByRole("tab", { name: "In effect" }).click();
  await owner.page.getByRole("row").filter({ hasText: key }).getByRole("button", { name: "Roll back" }).click();
  await dialog(owner.page).getByLabel("Reason").fill("Undo the browser test");
  await dialog(owner.page).getByRole("button", { name: "Create rollback draft" }).click();
  await owner.page.getByRole("tab", { name: "Drafts" }).click();
  await expect(owner.page.getByRole("row").filter({ hasText: "Undo the browser test" })).toBeVisible();

  expect([...finance.failures, ...owner.failures]).toEqual([]);
  await finance.close();
  await owner.close();
});

test("the price preview shows exactly what the pricing API returns", async ({ browser }) => {
  const finance = await as(browser, "FINANCE", "/pricing");
  const page = finance.page;
  await page.getByRole("combobox", { name: "Service" }).click();
  await page.getByTitle("Cleaning", { exact: true }).click();
  const reply = page.waitForResponse("**/api/v1/admin/pricing/preview");
  await page.getByRole("button", { name: "Calculate preview" }).click();
  const { data } = (await (await reply).json()) as { data: { current: Record<string, number> } };

  const rupees = (paise: number) =>
    new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" }).format(paise / 100);
  for (const [line, field] of [
    ["Customer total payable", "customerTotalPaise"],
    ["Worker earnings", "workerEarningsPaise"],
    ["Platform gross revenue", "platformGrossRevenuePaise"],
  ]) {
    await expect(page.getByRole("row").filter({ hasText: line })).toContainText(rupees(data.current[field]));
  }
  expect(finance.failures).toEqual([]);
  await finance.close();
});

test("a payout is created with an idempotency key and released by a second administrator", async ({ browser }) => {
  const finance = await as(browser, "FINANCE", "/workers");
  const page = finance.page;
  await page.getByRole("link", { name: "Meena Devi" }).click();
  await page.getByRole("button", { name: "Create payout" }).click();
  await dialog(page).getByLabel("Amount (₹)").fill("100");
  const sent = page.waitForRequest((r) => r.method() === "POST" && r.url().endsWith("/payouts"));
  await dialog(page).getByRole("button", { name: "Create payout" }).click();
  expect((await sent).headers()["idempotency-key"]).toMatch(/^[0-9a-f-]{36}$/);
  await expect(page.getByText("Payout created.")).toBeVisible();

  await open(page, "/finance");
  await page.getByRole("tab", { name: "Payouts" }).click();
  await expect(page.getByText("Needs another administrator")).toBeVisible();

  const owner = await as(browser, "SUPER_ADMIN", "/finance");
  await owner.page.getByRole("tab", { name: "Payouts" }).click();
  await owner.page.getByRole("button", { name: "Approve" }).click();
  await confirm(owner.page);
  await owner.page.getByRole("button", { name: "Mark paid (simulated)" }).click();
  await confirm(owner.page);
  await expect(owner.page.getByRole("cell", { name: "Paid" })).toBeVisible();
  expect(sql("SELECT status || ':' || amount_paise FROM payouts")).toBe("paid:10000");

  expect([...finance.failures, ...owner.failures]).toEqual([]);
  await finance.close();
  await owner.close();
});

test("operations assigns a waiting booking, then cancels it with a reason", async ({ browser }) => {
  const operations = await as(browser, "OPERATIONS", "/bookings?status=CONFIRMED");
  const page = operations.page;
  const first = page.getByRole("link", { name: /^HC\d+$/ }).first();
  const code = await first.innerText();
  await first.click();
  await expect(page.getByRole("heading", { name: `Booking ${code}` })).toBeVisible();
  await page.getByRole("button", { name: "Assign", exact: true }).first().click();
  await confirm(page);
  await expect(page.getByText("Worker assigned")).toBeVisible();
  await expect(page.getByText(/^Assigned — /)).toBeVisible();

  await page.getByRole("button", { name: "Cancel booking" }).click();
  await dialog(page).getByLabel("Reason").fill("Browser test cancellation");
  await dialog(page).getByRole("button", { name: "Cancel booking" }).click();
  await expect(page.getByText(/^Cancelled — /)).toBeVisible();
  expect(sql(`SELECT status FROM bookings WHERE code = '${code}'`)).toBe("CANCELLED");
  expect(operations.failures).toEqual([]);
  await operations.close();
});

test("operations blocks and unblocks a customer, approves leave, adds a zone and resolves an SOS", async ({ browser }) => {
  const operations = await as(browser, "OPERATIONS", "/customers");
  const page = operations.page;
  await page.getByRole("link", { name: "Priya Shah" }).click();
  await page.getByRole("button", { name: "Block", exact: true }).click();
  await confirm(page);
  await expect(page.getByRole("button", { name: "Unblock" })).toBeVisible();
  await page.getByRole("button", { name: "Unblock" }).click();
  await confirm(page);
  await expect(page.getByRole("button", { name: "Block", exact: true })).toBeVisible();

  await open(page, "/operations");
  await page.getByRole("button", { name: "Approve" }).click();
  await confirm(page);
  await expect(page.getByText("No leave requests")).toBeVisible();

  await open(page, "/zones");
  await page.getByRole("button", { name: "Add zone" }).click();
  await dialog(page).getByLabel("Zone name").fill("Test Pune East");
  await dialog(page).getByLabel("City").fill("Pune");
  await dialog(page).getByLabel("Centre latitude").fill("18.55");
  await dialog(page).getByLabel("Centre longitude").fill("73.9");
  await dialog(page).getByLabel("Radius (km)").fill("5");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row").filter({ hasText: "Test Pune East" })).toContainText("Off");

  await open(page, "/safety");
  await page.getByRole("button", { name: "Resolve" }).click();
  await confirm(page);
  await expect(page.getByText("No open safety alerts")).toBeVisible();
  expect(operations.failures).toEqual([]);
  await operations.close();
});

test("support resolves a complaint with a refund and replies to a customer", async ({ browser }) => {
  const support = await as(browser, "SUPPORT", "/support");
  const page = support.page;
  await page.getByRole("button", { name: "Resolve" }).click();
  await dialog(page).getByLabel("The complaint is valid").check();
  await dialog(page).getByLabel("What was done").fill("Part of the fee returned");
  await dialog(page).getByLabel("Refund to the customer's wallet (₹)").fill("20");
  await dialog(page).getByRole("button", { name: "Close complaint" }).click();
  await expect(page.getByText("Complaint closed")).toBeVisible();
  expect(sql("SELECT status FROM complaints")).toBe("RESOLVED");

  await page.getByRole("tab", { name: "Customer chat" }).click();
  await page.getByRole("button", { name: "Neha Kulkarni" }).click();
  await page.getByRole("textbox", { name: "Reply" }).fill("Your helper is on the way.");
  await page.getByRole("button", { name: "Send reply" }).click();
  await expect(page.locator(".bubble").filter({ hasText: "Your helper is on the way." })).toBeVisible();
  expect(support.failures).toEqual([]);
  await support.close();
});

test("verification opens a document through the protected API and verifies it", async ({ browser }) => {
  const verification = await as(browser, "VERIFICATION", "/verification");
  const page = verification.page;
  const file = page.waitForResponse("**/api/v1/admin/kyc/*/pan/file");
  await page.getByRole("button", { name: "View pan" }).click();
  expect((await file).status()).toBe(200);
  await expect(dialog(page).getByRole("img", { name: "View pan" })).toHaveAttribute("src", /^blob:/);
  await dialog(page).getByRole("button", { name: "Close" }).click();
  await page.getByRole("button", { name: "Verify" }).click();
  await confirm(page);
  await expect(page.getByText("No documents are waiting")).toBeVisible();
  expect(verification.failures).toEqual([]);
  await verification.close();
});

test("marketing creates a coupon and publishes an announcement", async ({ browser }) => {
  const marketing = await as(browser, "MARKETING", "/offers");
  const page = marketing.page;
  await page.getByRole("button", { name: "New coupon" }).click();
  await dialog(page).getByLabel("Code").fill("TEST25");
  await dialog(page).getByLabel("Percent off").fill("25");
  await dialog(page).getByLabel("Largest discount (₹)").fill("100");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("row").filter({ hasText: "TEST25" })).toContainText("No");

  await open(page, "/notifications");
  await page.getByRole("button", { name: "New announcement" }).click();
  await dialog(page).getByLabel("Title").fill("Holiday rota");
  await dialog(page).getByLabel("Message").fill("Please confirm your availability.");
  await dialog(page).getByRole("button", { name: "Publish" }).click();
  await expect(page.getByRole("row").filter({ hasText: "Holiday rota" })).toBeVisible();
  expect(marketing.failures).toEqual([]);
  await marketing.close();
});

test("a super admin adds an administrator who must set up an authenticator", async ({ browser }) => {
  const owner = await as(browser, "SUPER_ADMIN", "/admins");
  const page = owner.page;
  await page.getByRole("button", { name: "Add administrator" }).click();
  await dialog(page).getByLabel("Email").fill("newstaff@e2e.test");
  await dialog(page).getByLabel("Mobile number").fill("9812345670");
  await dialog(page).getByLabel("Temporary password").fill("E2e-only-Temporary-1!");
  await dialog(page).getByRole("combobox", { name: "Role" }).click();
  await page.getByTitle("Support", { exact: true }).click();
  await dialog(page).getByRole("button", { name: "Create" }).click();
  await expect(page.getByRole("row").filter({ hasText: "newstaff@e2e.test" })).toBeVisible();

  sql("DELETE FROM auth_rate_limits");
  const context = await browser.newContext();
  const fresh = await context.newPage();
  await fresh.goto("/");
  await fresh.getByLabel("Email").fill("newstaff@e2e.test");
  await fresh.getByLabel("Password").fill("E2e-only-Temporary-1!");
  await fresh.getByRole("button", { name: "Sign in" }).click();
  await expect(fresh.getByText("Set up two-step verification")).toBeVisible();
  await context.close();
  expect(owner.failures).toEqual([]);
  await owner.close();
});

test("lists and reports download as CSV, Excel and PDF", async ({ browser }) => {
  const finance = await as(browser, "FINANCE", "/finance");
  const page = finance.page;
  await expect(page.getByRole("row").nth(1)).toBeVisible();
  const list = async (format: string) => {
    await page.getByRole("button", { name: /Export/ }).click();
    const saved = page.waitForEvent("download");
    await page.getByRole("menuitem", { name: format }).click();
    const file = await saved;
    const bytes = readFileSync(await file.path());
    // Headless Edge stops reporting elements as still after a download; a reload clears it.
    // The session survives the reload through the refresh cookie.
    await page.reload();
    return { name: file.suggestedFilename(), bytes };
  };
  const csv = await list("CSV");
  expect(csv.name).toBe("payments.csv");
  expect(csv.bytes.toString("utf8").split("\n").length).toBeGreaterThan(2);
  const excel = await list("Excel");
  expect(excel.name).toBe("payments.xlsx");
  expect(excel.bytes.subarray(0, 2).toString()).toBe("PK");

  await open(page, "/reports");
  await expect(page.getByRole("row").nth(1)).toBeVisible();
  const saved = page.waitForEvent("download");
  await page.getByRole("button", { name: /PDF/ }).click();
  const pdf = await saved;
  expect(pdf.suggestedFilename()).toMatch(/\.pdf$/);
  expect(readFileSync(await pdf.path()).subarray(0, 4).toString()).toBe("%PDF");
  expect(finance.failures).toEqual([]);
  await finance.close();
});
