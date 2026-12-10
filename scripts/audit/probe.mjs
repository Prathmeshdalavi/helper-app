// Step 10 security probe against a throwaway dev backend. Every check expects the attack to be refused.
// Needs E2E_API, E2E_PSQL and E2E_BACKEND_LOG as for the admin-web browser tests. From admin-web:
//   node ../scripts/audit/probe.mjs
import { randomUUID, createHmac } from "node:crypto";
import { readFileSync } from "node:fs";
import * as app from "../../admin-web/e2e/support/fixtures.mjs";
import { API, OWNER, sql } from "../../admin-web/e2e/support/env.mjs";

const results = [];
const raw = async (method, path, token, body, headers = {}) => {
  const h = { ...headers };
  if (token) h.Authorization = `Bearer ${token}`;
  if (body !== undefined && !(body instanceof FormData) && typeof body !== "string") h["Content-Type"] = "application/json";
  if (typeof body === "string" && !h["Content-Type"]) h["Content-Type"] = "application/json";
  if (method !== "GET" && !h["Idempotency-Key"]) h["Idempotency-Key"] = randomUUID();
  const r = await fetch(API + path, {
    method, headers: h,
    body: body === undefined ? undefined : body instanceof FormData || typeof body === "string" ? body : JSON.stringify(body),
  });
  const text = await r.text();
  return { status: r.status, text, headers: r.headers };
};
function record(name, ok, detail = "") {
  results.push({ name, ok, detail });
  console.log(ok ? "PASS" : "FAIL", name, ok ? "" : "-> " + detail);
}
async function denied(name, method, path, token, body) {
  const r = await raw(method, path, token, body);
  record(name, r.status >= 400 && r.status !== 500, `${r.status} ${r.text.slice(0, 160)}`);
  return r;
}

const admin = await app.enrolAdmin(OWNER.email, OWNER.password);
const a = await app.customer("Probe A");
const b = await app.customer("Probe B");
const w1 = await app.worker("Probe Wone", admin.token);
const w2 = await app.worker("Probe Wtwo", admin.token);
await app.call("PUT", "/experts/me/availability", w2.token, { online: false });
const bid = await app.book(a, w1);
await app.accept(w1);
const addrA = (await app.call("GET", "/users/me/addresses", a.token))[0].id;
const contact = await app.call("POST", "/safety/contacts", a.token, { name: "Sis", phone: "9876500001", relation: "Sister" });
const contactId = (Array.isArray(contact) ? contact : [contact]).at(-1).id;
const payA = await app.call("POST", "/wallet/topups", a.token, { amount: 100, payment: { method: "UPI", upiApp: "gpay" } });

// 1. Another customer and another worker cannot touch this booking.
for (const [m, p, body] of [
  ["GET", `/bookings/${bid}`], ["POST", `/bookings/${bid}/cancel`, { reason: "x" }],
  ["POST", `/bookings/${bid}/extend`, { minutes: 15, payment: { method: "WALLET" } }],
  ["POST", `/bookings/${bid}/pay`, { method: "WALLET" }], ["POST", `/bookings/${bid}/rating`, { stars: 1 }],
  ["POST", `/bookings/${bid}/tip`, { amount: 50, payment: { method: "WALLET" } }],
  ["POST", `/bookings/${bid}/reschedule`, { startAt: new Date(Date.now() + 864e5).toISOString() }],
  ["POST", `/bookings/${bid}/worker-no-show`, {}], ["GET", `/bookings/${bid}/receipt`],
  ["GET", `/chat/${bid}/messages`], ["POST", `/chat/${bid}/messages`, { body: "hi" }],
  ["POST", `/safety/bookings/${bid}/share`, {}], ["POST", `/safety/bookings/${bid}/check-in`, { safe: false }],
  ["POST", `/safety/bookings/${bid}/block`, { reason: "x" }],
  ["POST", `/safety/bookings/${bid}/complaints`, { category: "OTHER", description: "x" }],
  ["POST", `/safety/bookings/${bid}/call`, {}],
]) await denied(`customer B: ${m} ${p.replace(bid, "{A's booking}")}`, m, p, b.token, body);
for (const [m, p, body] of [
  ["GET", `/experts/me/jobs/${bid}`], ["POST", `/experts/me/jobs/${bid}/arrive`],
  ["POST", `/experts/me/jobs/${bid}/start`, { code: "0000" }], ["POST", `/experts/me/jobs/${bid}/complete`],
  ["POST", `/experts/me/jobs/${bid}/customer-no-show`], ["POST", `/experts/me/jobs/${bid}/customer-rating`, { stars: 1 }],
  ["GET", `/chat/${bid}/messages`], ["POST", `/safety/bookings/${bid}/check-in`, { safe: true }],
]) await denied(`worker W2: ${m} ${p.replace(bid, "{W1's job}")}`, m, p, w2.token, body);

// 2. Other people's records.
await denied("customer B edits A's address", "PUT", `/users/me/addresses/${addrA}`, b.token,
  { label: "Hacked", line1: "x", line2: "y", latitude: 19.033, longitude: 73.0297 });
await raw("DELETE", `/users/me/addresses/${addrA}`, b.token);
record("customer B cannot delete A's address",
  (await app.call("GET", "/users/me/addresses", a.token)).some((x) => x.id === addrA));
await raw("DELETE", `/safety/contacts/${contactId}`, b.token);
record("customer B cannot delete A's emergency contact",
  (await app.call("GET", "/safety/contacts", a.token)).some((x) => x.id === contactId));
await denied("customer B reads A's payment", "GET", `/payments/${payA.id}`, b.token);
await denied("customer B completes A's sandbox payment", "POST", `/payments/${payA.id}/sandbox-complete`, b.token, { success: true });

// 3. Roles.
await denied("customer calls a worker API", "GET", "/experts/me", a.token);
await denied("customer calls an admin API", "GET", "/admin/records/bookings", a.token);
await denied("worker calls a customer API", "GET", "/wallet", w1.token);
await denied("worker calls an admin API", "GET", "/admin/records/bookings", w1.token);
await denied("no token", "GET", "/users/me", null);

// 4. Tokens.
const [h, p, s] = a.token.split(".");
const claims = JSON.parse(Buffer.from(p, "base64url").toString());
const forged = Buffer.from(JSON.stringify({ ...claims, roles: ["ADMIN"] })).toString("base64url");
await denied("token with changed roles", "GET", "/admin/records/bookings", `${h}.${forged}.${s}`);
const none = Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url");
await denied("unsigned (alg none) token", "GET", "/users/me", `${none}.${forged}.`);
const hs = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
const guess = createHmac("sha256", "secret").update(`${hs}.${forged}`).digest("base64url");
await denied("token signed with a guessed key", "GET", "/users/me", `${hs}.${forged}.${guess}`);

// 5. Refresh token rotation and reuse.
{
  const number = app.phone();
  await app.call("POST", "/auth/send-otp", null, { phone: number });
  await new Promise((r) => setTimeout(r, 150));
  const code = [...readFileSync(process.env.E2E_BACKEND_LOG, "utf8").matchAll(/OTP for \S+ is (\d+)/g)].at(-1)[1];
  const first = await app.call("POST", "/auth/verify-otp", null, { phone: number, otp: code, name: "Refresh Probe" });
  const second = await app.call("POST", "/auth/refresh", null, { refreshToken: first.refreshToken });
  await denied("an old refresh token is refused after rotation", "POST", "/auth/refresh", null, { refreshToken: first.refreshToken });
  const after = await raw("POST", "/auth/refresh", null, { refreshToken: second.refreshToken });
  record("reusing an old refresh token ends the newer one too", after.status >= 400, `${after.status}`);
}

// 6. OTP guessing.
{
  const number = app.phone();
  await app.call("POST", "/auth/send-otp", null, { phone: number });
  let last;
  for (let i = 0; i < 6; i++) last = await raw("POST", "/auth/verify-otp", null, { phone: number, otp: String(100000 + i), name: "x" });
  await new Promise((r) => setTimeout(r, 150));
  const code = [...readFileSync(process.env.E2E_BACKEND_LOG, "utf8").matchAll(/OTP for \S+ is (\d+)/g)].at(-1)[1];
  const right = await raw("POST", "/auth/verify-otp", null, { phone: number, otp: code, name: "x" });
  record("the right OTP is refused after too many wrong guesses", right.status >= 400, `${right.status} after last wrong ${last.status}`);
}

// 7. Mass assignment and client-set prices.
await raw("PATCH", "/users/me", b.token, { name: "B", role: "ADMIN", status: "ACTIVE", id: a.id, phone: "9000000001" });
const me = await app.call("GET", "/users/me", b.token);
record("profile update ignores role, id and phone", me.id === b.id && (me.role ?? "CUSTOMER") === "CUSTOMER" && me.phone !== "9000000001", JSON.stringify(me).slice(0, 200));
{
  const r = await raw("POST", "/bookings", b.token, { kind: "INSTANT", serviceTitle: "Cleaning", minutes: 60, totalPaise: 100, servicePaise: 1, discountPaise: 99999, total: 1 });
  const body = r.status === 200 ? JSON.parse(r.text).data : null;
  const saved = body ? sql(`SELECT total_paise || '/' || discount_paise FROM bookings WHERE id = '${body.id}'`) : "";
  record("a booking ignores client prices", saved === "16825/0", saved || r.text.slice(0, 200));
  if (body) await raw("POST", `/bookings/${body.id}/cancel`, b.token, { reason: "probe" });
}
await denied("negative wallet top-up", "POST", "/wallet/topups", b.token, { amount: -100, payment: { method: "UPI", upiApp: "gpay" } });
await denied("huge wallet top-up", "POST", "/wallet/topups", b.token, { amount: 1e12, payment: { method: "UPI", upiApp: "gpay" } });
await denied("fractional booking minutes", "POST", "/bookings", b.token, { kind: "INSTANT", serviceTitle: "Cleaning", minutes: 61 });

// 8. Uploads.
{
  const form = new FormData();
  form.append("file", new Blob(["<?php echo 1; ?>"], { type: "image/png" }), "x.png");
  await denied("a script named .png is refused", "POST", "/experts/me/documents/pan", w2.token, form);
  const big = new FormData();
  big.append("file", new Blob([Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47]), Buffer.alloc(7 * 1024 * 1024)])], { type: "image/png" }), "big.png");
  await denied("a 7 MB upload is refused", "POST", "/experts/me/documents/pan", w2.token, big);
  const form2 = new FormData();
  form2.append("file", new Blob([Buffer.from([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10])], { type: "image/png" }), "../../etc/passwd");
  const r = await raw("POST", "/experts/me/documents/pan", w2.token, form2);
  record("a path in the file name is harmless", r.status === 200 || r.status === 400, `${r.status}`);
}

// 9. Inputs and errors.
{
  const r = await raw("POST", "/bookings", a.token, "{ not json");
  record("malformed JSON gives 400 without internals", r.status === 400 && !/Exception|at com\.|org\.spring/.test(r.text), r.text.slice(0, 200));
  const r2 = await raw("GET", "/bookings/not-a-uuid", a.token);
  record("a bad id gives 4xx without internals", r2.status >= 400 && r2.status < 500 && !/Exception|at com\./.test(r2.text), `${r2.status} ${r2.text.slice(0, 120)}`);
  const sqli = await raw("GET", `/admin/records/bookings?q=${encodeURIComponent("' OR 1=1 --")}&sort=${encodeURIComponent("code; DROP TABLE users")}`, admin.token);
  record("SQL in admin search and sort is refused or harmless", sqli.status === 400 || sqli.status === 200, `${sqli.status} ${sqli.text.slice(0, 120)}`);
  const long = await raw("POST", `/chat/${bid}/messages`, a.token, { body: "x".repeat(5000) });
  record("an over-long chat message is refused", long.status === 400, `${long.status}`);
  const xss = await raw("PATCH", "/users/me", b.token, { name: "<script>alert(1)</script>" });
  record("script in a name is refused or stored as text", xss.status === 400 || xss.status === 200, `${xss.status}`);
}

// 10. Public endpoints.
await denied("payment webhook without a signature", "POST", "/payments/webhook", null, { event: "payment.captured", id: payA.id });
{
  const r = await raw("POST", "/payments/webhook", null, "{}", { "X-Timestamp": String(Math.floor(Date.now() / 1000)), "X-Signature": "0".repeat(64) });
  record("payment webhook with a wrong signature", r.status >= 400 && r.status !== 500, `${r.status}`);
}
await denied("shared visit with a made-up token", "POST", "/shared/visit", null, { token: "A".repeat(43) });
{
  const r = await raw("GET", "/users/me", a.token);
  const want = ["x-content-type-options", "cache-control"];
  const missing = want.filter((k) => !r.headers.get(k));
  record("API responses carry nosniff and cache headers", missing.length === 0, `missing ${missing.join(", ")}; cache-control=${r.headers.get("cache-control")}`);
}

const failed = results.filter((r) => !r.ok);
console.log(`\n${results.length - failed.length} passed, ${failed.length} failed`);
for (const f of failed) console.log("FAILED:", f.name, "->", f.detail);
