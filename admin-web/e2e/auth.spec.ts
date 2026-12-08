import { expect, test } from "@playwright/test";
import { code, signIn } from "./support/app";
import { emailFor, PASSWORD } from "./support/env.mjs";

test("a wrong password is refused and no code is asked", async ({ page }) => {
  await page.goto("/");
  await page.getByLabel("Email").fill(emailFor("OPERATIONS"));
  await page.getByLabel("Password").fill("not the password at all");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByText("Wrong email, password or code")).toBeVisible();
  await expect(page.getByLabel("Six digit code")).toHaveCount(0);
});

test("the password alone does not sign in, and a wrong code is refused", async ({ page }) => {
  await page.goto("/");
  await page.getByLabel("Email").fill(emailFor("OPERATIONS"));
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByLabel("Six digit code")).toBeVisible();
  const right = code("OPERATIONS");
  await page.getByLabel("Six digit code").fill(right === "000000" ? "111111" : "000000");
  await page.getByRole("button", { name: "Verify" }).click();
  await expect(page.getByText("Wrong email, password or code")).toBeVisible();
  await expect(page.getByRole("button", { name: "Sign out" })).toHaveCount(0);
});

test("tokens stay out of web storage, a reload keeps the session, sign out ends it", async ({ page, context }) => {
  await signIn(page, "OPERATIONS");

  const stored = await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage }));
  expect(stored).not.toContain("eyJ");
  const cookie = (await context.cookies()).find((c) => c.name === "admin_refresh");
  expect(cookie?.httpOnly).toBe(true);
  expect(cookie?.sameSite).toBe("Strict");
  expect(cookie?.path).toBe("/api/v1/auth/admin");
  // Set when the backend runs with its production cookie setting (the dev profile drops Secure).
  if (process.env.E2E_SECURE_COOKIE) expect(cookie?.secure).toBe(true);
  expect(await page.evaluate(() => document.cookie)).not.toContain("admin_refresh");

  await page.reload();
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();

  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("button", { name: "Sign in" })).toBeVisible();
  await page.reload();
  await expect(page.getByRole("button", { name: "Sign in" })).toBeVisible();
});

test("fifteen idle minutes sign the administrator out", async ({ page }) => {
  await page.clock.install();
  await signIn(page, "OPERATIONS");
  await page.clock.fastForward("16:00");
  await expect(page.getByText("You were signed out after 15 minutes of inactivity.")).toBeVisible();
});

test("an expired access token is renewed without the administrator noticing", async ({ page }) => {
  await signIn(page, "SUPER_ADMIN");
  let refused = false;
  // The next list request is answered as if the token had just expired.
  await page.route("**/api/v1/admin/records/customers?**", async (route) => {
    if (refused) return route.continue();
    refused = true;
    await route.fulfill({ status: 401, contentType: "application/json", body: "{}" });
  });
  const renewed = page.waitForResponse("**/api/v1/auth/admin/refresh");
  await page.getByRole("menuitem", { name: "Customers" }).click();
  expect((await renewed).status()).toBe(200);
  await expect(page.getByRole("link", { name: "Asha Rao" })).toBeVisible();
});
