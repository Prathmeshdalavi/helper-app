import { readFileSync } from "node:fs";
import { expect, type Page } from "@playwright/test";
import { API, emailFor, PASSWORD, sql } from "./env.mjs";
import { totp } from "./totp.mjs";

const secrets = (): Record<string, string> =>
  JSON.parse(readFileSync(new URL("../.state.json", import.meta.url), "utf8")).secrets;

export function code(role: string): string {
  const email = emailFor(role);
  // A code may open only one session; the tests sign in more often than once in 30 seconds.
  sql(`UPDATE admin_accounts SET last_totp_step = NULL WHERE email = '${email}'`);
  // The server allows 30 sign-ins per address in 15 minutes; a test run needs more than that.
  sql("DELETE FROM auth_rate_limits");
  return totp(secrets()[email]);
}

export async function signIn(page: Page, role: string, path = "/") {
  sql("DELETE FROM auth_rate_limits");
  await page.goto(path);
  await page.getByLabel("Email").fill(emailFor(role));
  await page.getByLabel("Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Sign in" }).click();
  await page.getByLabel("Six digit code").fill(code(role));
  await page.getByRole("button", { name: "Verify" }).click();
  await expect(page.getByRole("button", { name: "Sign out" })).toBeVisible();
}

/** Moves inside the app without a reload, as clicking a link would. */
export async function open(page: Page, path: string) {
  await page.evaluate((to) => {
    window.history.pushState({}, "", to);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }, path);
}

/**
 * Every API reply of 400 or more, except the two expected before anyone has signed in: the refresh check,
 * and the sign-in reply asking for the authenticator code.
 */
export function watchFailures(page: Page): string[] {
  const failures: string[] = [];
  page.on("response", (reply) => {
    const url = reply.url();
    if (!url.includes("/api/") || reply.status() < 400) return;
    const signingIn = url.endsWith("/auth/admin/refresh") || url.endsWith("/auth/admin/login");
    if (signingIn && reply.status() === 401) return;
    failures.push(`${reply.status()} ${reply.request().method()} ${url.replace(/^.*\/api\/v1/, "")}`);
  });
  page.on("pageerror", (error) => failures.push(`page error: ${error.message}`));
  page.on("console", (message) => {
    if (message.text().includes("Content Security Policy")) failures.push(`blocked: ${message.text()}`);
  });
  return failures;
}

/** An access token for checking the server's own answer next to what the page shows. */
export async function token(role: string): Promise<string> {
  const reply = await fetch(`${API}/auth/admin/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: emailFor(role), password: PASSWORD, code: code(role) }),
  });
  return ((await reply.json()) as { data: { accessToken: string } }).data.accessToken;
}
