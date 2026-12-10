// The remaining administrative actions. Each test makes the records it changes, so the tests do not
// depend on one another. Changes data: expects a seeded throwaway database (see README.md).
import { expect, test, type Browser, type Page } from "@playwright/test";
import { open, signIn, token, watchFailures } from "./support/app";
import { emailFor, sql } from "./support/env.mjs";
import * as app from "./support/fixtures.mjs";
import { totp } from "./support/totp.mjs";

const dialog = (page: Page) => page.getByRole("dialog").last();
const confirm = (page: Page) => dialog(page).getByRole("button", { name: "Confirm" }).click();
const row = (page: Page, text: string | RegExp) => page.getByRole("row").filter({ hasText: text });

async function as(browser: Browser, role: string, path: string) {
  const context = await browser.newContext();
  const page = await context.newPage();
  const failures = watchFailures(page);
  await signIn(page, role);
  await open(page, path);
  return { page, failures, close: () => context.close() };
}

async function choose(page: Page, field: ReturnType<Page["getByRole"]>, option: string) {
  await field.click();
  await page.getByTitle(option, { exact: true }).click();
}

const workerCode = (id: string) => sql(`SELECT code FROM experts WHERE user_id = '${id}'`);

const newWorker = async (name: string) => app.worker(name, await token("SUPER_ADMIN"));

test.beforeEach(() => {
  // Test sign-ins and OTP requests all come from one address.
  sql("DELETE FROM auth_rate_limits");
});

test("operations suspends and reactivates a worker, records insurance and assigns a zone", async ({ browser }) => {
  const worker = await newWorker("Rekha Jadhav");
  const operations = await as(browser, "OPERATIONS", `/workers/${worker.id}`);
  const page = operations.page;

  await page.getByRole("button", { name: "Suspend" }).click();
  await confirm(page);
  await expect(page.getByRole("button", { name: "Reactivate" })).toBeVisible();
  expect(sql(`SELECT status FROM experts WHERE user_id = '${worker.id}'`)).toBe("SUSPENDED");
  await page.getByRole("button", { name: "Reactivate" }).click();
  await confirm(page);
  await expect(page.getByRole("button", { name: "Suspend" })).toBeVisible();

  await page.getByRole("button", { name: "Record a policy" }).click();
  await choose(page, dialog(page).getByRole("combobox", { name: "Kind" }), "HEALTH");
  await dialog(page).getByLabel("Policy number").fill("TEST-POLICY-1");
  await dialog(page).getByLabel("Plan").fill("Basic");
  await dialog(page).getByLabel("Cover (₹)").fill("100000");
  await dialog(page).getByLabel("Valid till").fill("2030-01-31");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Insurance saved")).toBeVisible();

  const zones = page.getByRole("combobox", { name: "Work zones" });
  await zones.click();
  await page.locator(".ant-select-item-option").first().click();
  await page.keyboard.press("Escape");
  const saved = page.waitForResponse((r) => r.request().method() === "PUT" && r.url().endsWith("/zones"));
  await page.locator(".ant-card").filter({ hasText: "Work zones" }).getByRole("button", { name: "Save" }).click();
  expect((await saved).status()).toBe(200);
  await expect(page.getByText("Zones saved")).toBeVisible();
  await page.reload();
  await expect(page.locator(".ant-card").filter({ hasText: "Work zones" }).locator(".ant-select-selection-item")).toHaveCount(1);

  expect(operations.failures).toEqual([]);
  await operations.close();
});

test("verification rejects a document with a reason, saves the checks and verifies a reference", async ({ browser }) => {
  const worker = await newWorker("Lata Gaikwad");
  await app.upload("/experts/me/documents/pan", worker.token);
  await app.call("POST", "/experts/me/onboarding/references", worker.token, {
    name: "Mrs Joshi",
    phone: app.phone(),
    relation: "Past employer",
  });
  const verification = await as(browser, "VERIFICATION", `/workers/${worker.id}`);
  const page = verification.page;

  await row(page, /Pan/).getByRole("button", { name: "Reject" }).click();
  await dialog(page).getByLabel("Reason shown to the worker").fill("The photo is not readable");
  await dialog(page).getByRole("button", { name: "Reject" }).click();
  await expect(row(page, /Pan/)).toContainText("The photo is not readable");

  await page.getByLabel("Date of birth").fill("1990-05-17");
  await page.getByRole("checkbox", { name: "Address proof verified" }).check();
  await page.getByRole("checkbox", { name: "Training passed" }).check();
  await page.getByRole("button", { name: "Save checks" }).click();
  await expect(page.getByText("Checks saved")).toBeVisible();
  await page.reload();
  await expect(page.getByRole("checkbox", { name: "Address proof verified" })).toBeChecked();
  await expect(page.getByRole("checkbox", { name: "Training passed" })).toBeChecked();
  await expect(page.getByRole("checkbox", { name: "Liveness check passed" })).not.toBeChecked();

  await page.getByRole("button", { name: "Mark verified" }).click();
  await confirm(page);
  await expect(row(page, "Mrs Joshi")).toContainText("Verified");

  expect(verification.failures).toEqual([]);
  await verification.close();
});

test("finance records an earning entry and marks a payout as failed", async ({ browser }) => {
  const worker = await newWorker("Shobha Kamble");
  const finance = await as(browser, "FINANCE", `/workers/${worker.id}`);
  const page = finance.page;

  await page.getByRole("button", { name: "Add earning entry" }).click();
  await choose(page, dialog(page).getByRole("combobox", { name: "Type" }), "Incentive");
  await dialog(page).getByLabel("Amount (₹)").fill("300");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Entry recorded")).toBeVisible();

  await page.getByRole("button", { name: "Create payout" }).click();
  await dialog(page).getByLabel("Amount (₹)").fill("150");
  await dialog(page).getByRole("button", { name: "Create payout" }).click();
  await expect(page.getByText("Payout created.")).toBeVisible();

  await open(page, "/finance");
  await page.getByRole("tab", { name: "Payouts" }).click();
  const payout = row(page, workerCode(worker.id));
  await payout.getByRole("button", { name: "Mark failed" }).click();
  await confirm(page);
  await expect(payout).toContainText("Failed");
  expect(sql(`SELECT status FROM payouts WHERE expert_id = '${worker.id}'`)).toBe("failed");

  expect(finance.failures).toEqual([]);
  await finance.close();
});

test("operations rejects a leave request and publishes an overtime slot and a hospital", async ({ browser }) => {
  const worker = await newWorker("Anita More");
  const day = new Date(Date.now() + 10 * 86400000).toISOString().slice(0, 10);
  await app.call("POST", "/experts/me/leaves", worker.token, { from: day, to: day, reason: "Family" });
  const code = workerCode(worker.id);
  const operations = await as(browser, "OPERATIONS", "/operations");
  const page = operations.page;

  await row(page, code).getByRole("button", { name: "Reject" }).click();
  await confirm(page);
  await expect(page.getByText("Leave updated")).toBeVisible();
  await expect(row(page, code)).toHaveCount(0);
  expect(sql(`SELECT status FROM leaves WHERE expert_id = '${worker.id}'`)).toBe("REJECTED");

  await page.getByRole("button", { name: "New overtime slot" }).click();
  await dialog(page).getByLabel("Day").fill(day);
  await dialog(page).getByLabel("Start time").fill("18:00");
  await dialog(page).getByLabel("End time").fill("21:00");
  await dialog(page).getByLabel("Pay (₹)").fill("400");
  await dialog(page).getByLabel("Number of workers").fill("3");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Slot published")).toBeVisible();

  await page.getByRole("button", { name: "Add or update hospital" }).click();
  await dialog(page).getByLabel("Name").fill("Test City Hospital");
  await dialog(page).getByLabel("Area").fill("Koramangala");
  await dialog(page).getByLabel("Latitude").fill("12.93");
  await dialog(page).getByLabel("Longitude").fill("77.62");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Hospital saved")).toBeVisible();

  expect(operations.failures).toEqual([]);
  await operations.close();
});

test("an unsafe check-in opens an incident that operations reads and resolves", async ({ browser }) => {
  const worker = await newWorker("Pooja Salunke");
  const customer = await app.customer("Ritu Menon");
  const booking = await app.book(customer, worker);
  await app.accept(worker);
  await app.call("POST", `/safety/bookings/${booking}/check-in`, customer.token, {
    safe: false,
    note: "Test unsafe check-in",
  });
  const operations = await as(browser, "OPERATIONS", "/safety");
  const page = operations.page;

  await page.getByRole("tab", { name: "Incidents" }).click();
  const incident = row(page, "Test unsafe check-in");
  await incident.getByRole("button", { name: "Evidence" }).click();
  await expect(dialog(page)).toContainText(/No evidence was recorded|Kind/);
  await dialog(page).getByRole("button", { name: "Close" }).click();
  await incident.getByRole("button", { name: "Resolve" }).click();
  await confirm(page);
  await expect(page.getByText("Incident resolved")).toBeVisible();
  await expect(incident.getByRole("button", { name: "Resolve" })).toHaveCount(0);

  expect(operations.failures).toEqual([]);
  await operations.close();
});

test("a zone is edited, activated, given a boundary and approved by a super admin", async ({ browser }) => {
  const operations = await as(browser, "OPERATIONS", "/zones");
  const page = operations.page;
  await page.getByRole("button", { name: "Add zone" }).click();
  await dialog(page).getByLabel("Zone name").fill("Test Nashik");
  await dialog(page).getByLabel("City").fill("Nashik");
  await dialog(page).getByLabel("Centre latitude").fill("19.99");
  await dialog(page).getByLabel("Centre longitude").fill("73.79");
  await dialog(page).getByLabel("Radius (km)").fill("4");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  const zone = row(page, "Test Nashik");
  await expect(zone).toContainText("Off");

  await zone.getByRole("button", { name: "Edit" }).click();
  await dialog(page).getByLabel("Radius (km)").fill("6");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(zone).toContainText("6 km");
  await zone.getByRole("button", { name: "Activate" }).click();
  await confirm(page);
  await expect(zone.getByRole("button", { name: "Deactivate" })).toBeVisible();

  await zone.getByRole("button", { name: "Boundary" }).click();
  const editor = page.getByLabel(/^Boundary of Test Nashik/);
  await editor.fill(
    JSON.stringify({
      type: "Polygon",
      coordinates: [[[73.77, 19.97], [73.81, 19.97], [73.81, 20.01], [73.77, 20.01], [73.77, 19.97]]],
    }),
  );
  await page.getByRole("button", { name: "Save boundary" }).click();
  await expect(zone).toContainText("Drawn");
  await expect(zone).toContainText("Provisional");
  await expect(zone.getByRole("button", { name: "Approve boundary" })).toHaveCount(0);

  await page.getByLabel("Latitude", { exact: true }).fill("19.99");
  await page.getByLabel("Longitude", { exact: true }).fill("73.79");
  await page.getByRole("button", { name: "Check" }).click();
  await expect(page.getByText(/^Served|^Outside the service area/)).toBeVisible();

  const owner = await as(browser, "SUPER_ADMIN", "/zones");
  await row(owner.page, "Test Nashik").getByRole("button", { name: "Approve boundary" }).click();
  await confirm(owner.page);
  await expect(row(owner.page, "Test Nashik")).toContainText("Approved");

  expect([...operations.failures, ...owner.failures]).toEqual([]);
  await operations.close();
  await owner.close();
});

test("a pending setting change can be rejected, and another withdrawn by its author", async ({ browser }) => {
  const key = "pricing.platform-fee-paise";
  const finance = await as(browser, "FINANCE", "/settings");
  const page = finance.page;

  async function propose(city: string, value: string, reason: string) {
    await open(page, "/settings");
    await page.getByRole("searchbox", { name: "Search settings" }).fill(key);
    await page.getByRole("button", { name: key }).click();
    const drawer = page.getByRole("dialog").first();
    await choose(page, drawer.getByRole("combobox", { name: "All cities" }), city);
    await drawer.getByLabel("New value").fill(value);
    await drawer.getByLabel("Reason for the change").fill(reason);
    await drawer.getByRole("button", { name: "Preview change" }).click();
    await drawer.getByRole("button", { name: "Save draft" }).click();
    await drawer.getByRole("button", { name: "Submit" }).click();
    await confirm(page);
    await expect(drawer.getByText("Needs another administrator")).toBeVisible();
    await page.reload();
  }
  await propose("Thane", "1300", "Change to be rejected");
  await propose("Navi Mumbai", "1400", "Change to be withdrawn");

  const owner = await as(browser, "SUPER_ADMIN", "/approvals");
  await row(owner.page, "Change to be rejected").getByRole("button", { name: "Reject" }).click();
  await dialog(owner.page).getByLabel("Reason").fill("Not agreed");
  await dialog(owner.page).getByRole("button", { name: "Reject" }).click();
  await expect(owner.page.getByText("Rejected", { exact: true }).first()).toBeVisible();

  await open(page, "/approvals");
  await row(page, "Change to be withdrawn").getByRole("button", { name: "Withdraw" }).click();
  await confirm(page);
  await expect(page.getByText("Withdrawn", { exact: true }).first()).toBeVisible();

  const state = (reason: string) => sql(`SELECT status FROM config_versions WHERE reason = '${reason}'`);
  expect(state("Change to be rejected")).toBe("REJECTED");
  expect(state("Change to be withdrawn")).toBe("WITHDRAWN");

  expect([...finance.failures, ...owner.failures]).toEqual([]);
  await finance.close();
  await owner.close();
});

test("marketing edits a coupon, activates it and deactivates it", async ({ browser }) => {
  const marketing = await as(browser, "MARKETING", "/offers");
  const page = marketing.page;
  await page.getByRole("button", { name: "New coupon" }).click();
  await dialog(page).getByLabel("Code").fill("EDITME");
  await dialog(page).getByLabel("Flat amount off (₹)").fill("30");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  const coupon = row(page, "EDITME");
  await coupon.getByRole("button", { name: "Edit" }).click();
  await expect(dialog(page).getByLabel("Code")).toBeDisabled();
  await dialog(page).getByLabel("Flat amount off (₹)").fill("45");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(coupon).toContainText("₹45");
  await coupon.getByRole("button", { name: "Activate" }).click();
  await confirm(page);
  await coupon.getByRole("button", { name: "Deactivate" }).click();
  await confirm(page);
  await expect(coupon.getByRole("button", { name: "Activate" })).toBeVisible();
  expect(sql("SELECT active FROM coupons WHERE code = 'EDITME'")).toBe("f");
  expect(marketing.failures).toEqual([]);
  await marketing.close();
});

const TEMPORARY = "E2e-only-Temporary-1!";

async function newAdmin(email: string, role: string) {
  await app.call("POST", "/admin/accounts", await token("SUPER_ADMIN"), {
    email,
    phone: app.phone(),
    password: TEMPORARY,
    role,
  });
  return app.enrolAdmin(email, TEMPORARY);
}

test("a super admin changes a role, disables, resets and signs out another administrator", async ({ browser }) => {
  const email = "managed@e2e.test";
  const { token: theirs } = await newAdmin(email, "SUPPORT");
  const owner = await as(browser, "SUPER_ADMIN", "/admins");
  const page = owner.page;
  const account = row(page, email);

  await account.getByRole("button", { name: "Revoke sessions" }).click();
  await confirm(page);
  await expect(page.getByText("Signed out everywhere")).toBeVisible();
  await app.call("GET", "/admin/me", theirs, undefined, [401]);

  await account.getByRole("button", { name: "Change role" }).click();
  await choose(page, dialog(page).getByRole("combobox", { name: "Role" }), "Marketing");
  await dialog(page).getByRole("button", { name: "Save" }).click();
  await expect(account).toContainText("Marketing");

  await account.getByRole("button", { name: "Disable" }).click();
  await confirm(page);
  await expect(account.getByRole("button", { name: "Enable" })).toBeVisible();
  await app.call("POST", "/auth/admin/login", null, { email, password: TEMPORARY }, [401, 403]);
  await account.getByRole("button", { name: "Enable" }).click();
  await confirm(page);
  await expect(account.getByRole("button", { name: "Disable" })).toBeVisible();

  await account.getByRole("button", { name: "Reset credentials" }).click();
  await dialog(page).getByLabel("Temporary password").fill("E2e-only-After-Reset-1!");
  await dialog(page).getByRole("button", { name: "Reset" }).click();
  await expect(page.getByText(/^Credentials reset/)).toBeVisible();
  await app.call("POST", "/auth/admin/login", null, { email, password: TEMPORARY }, [401]);
  const next = await app.call<{ secret?: string }>("POST", "/auth/admin/login", null, {
    email,
    password: "E2e-only-After-Reset-1!",
  });
  expect(next.secret).toBeTruthy();

  expect(owner.failures).toEqual([]);
  await owner.close();
});

test("an administrator changes their own password and ends their session", async ({ page }) => {
  const email = "self@e2e.test";
  // Enrolling leaves one session behind, which the password change must end.
  const { secret, token: earlier } = await newAdmin(email, "SUPPORT");
  const failures = watchFailures(page);
  const changed = "E2e-only-Changed-Pass-1!";
  const signInAs = async (password: string) => {
    sql(`UPDATE admin_accounts SET last_totp_step = NULL WHERE email = '${email}'`);
    await page.getByLabel("Email").fill(email);
    await page.getByLabel("Password").fill(password);
    await page.getByRole("button", { name: "Sign in" }).click();
    await page.getByLabel("Six digit code").fill(totp(secret));
    await page.getByRole("button", { name: "Verify" }).click();
    await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
  };
  await page.goto("/");
  await signInAs(TEMPORARY);
  await open(page, "/account");
  await page.getByLabel("Current password").fill(TEMPORARY);
  await page.getByLabel("New password").fill(changed);
  await page.getByRole("button", { name: "Change password" }).click();
  await expect(page.getByText("Password changed")).toBeVisible();
  await app.call("POST", "/auth/admin/login", null, { email, password: TEMPORARY }, [401]);
  expect(failures).toEqual([]);

  // The server keeps the session that made the change and ends every other one.
  await app.call("GET", "/admin/me", earlier, undefined, [401]);
  await page.reload();
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
  await expect(page.getByRole("button", { name: "End", exact: true })).toHaveCount(1);

  await page.getByRole("button", { name: "End", exact: true }).click();
  await confirm(page);
  await open(page, "/customers");
  await expect(page.getByRole("button", { name: "Sign in" })).toBeVisible();
});

test("the activity log shows the auditor's own sign-in, with the actor's id", async ({ browser }) => {
  const auditor = await as(browser, "AUDITOR", "/audit");
  const page = auditor.page;
  const id = sql(`SELECT user_id FROM admin_accounts WHERE email = '${emailFor("AUDITOR")}'`);
  // The backend sends ids, not names; the table shows the first eight characters.
  await expect(row(page, id.slice(0, 8)).filter({ hasText: "ADMIN_SIGNED_IN" }).first()).toBeVisible();
  expect(auditor.failures).toEqual([]);
  await auditor.close();
});
