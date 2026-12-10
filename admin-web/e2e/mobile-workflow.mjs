// The whole customer, worker and administrator journey against a running development backend,
// using the same APIs the two apps and the dashboard call. Run on a freshly created throwaway
// database (see e2e/README.md):  node e2e/mobile-workflow.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { OWNER, PASSWORD, sql } from "./support/env.mjs";
import * as app from "./support/fixtures.mjs";
import { totp } from "./support/totp.mjs";

const { call, upload, phone, accept } = app;
const results = [];
let current = "";

async function check(name, run) {
  current = name;
  try {
    await run();
    results.push(["PASS", name]);
    console.log("PASS", name);
  } catch (error) {
    results.push(["FAIL", name]);
    console.log("FAIL", name, "\n    ", error.message.split("\n").slice(0, 4).join(" "));
  }
}

const admins = {};

async function setUpAdmins() {
  admins.maker = (await app.enrolAdmin(OWNER.email, OWNER.password)).token;
  for (const [key, role] of [["checker", "SUPER_ADMIN"], ["finance", "FINANCE"], ["ops", "OPERATIONS"], ["support", "SUPPORT"]]) {
    const email = `${key}@e2e.test`;
    await call("POST", "/admin/accounts", admins.maker, { phone: phone(), email, password: PASSWORD, role });
    sql("UPDATE admin_accounts SET approvals_blocked_until = NULL");
    const first = await call("POST", "/auth/admin/login", null, { email, password: PASSWORD });
    const second = await call("POST", "/auth/admin/login", null, { email, password: PASSWORD, code: totp(first.secret) });
    admins[key] = second.accessToken;
  }
}

/** A draft that is submitted and approved. A sensitive one is first refused to its own author. */
async function configure(key, value, scope) {
  const draft = await call("POST", "/admin/config/drafts", admins.maker, { key, value, scope, reason: "Step 8 check" });
  await call("POST", `/admin/config/versions/${draft.id}/submit`, admins.maker);
  const version = await call("GET", `/admin/config/versions/${draft.id}`, admins.maker);
  if (version.state !== "PENDING_APPROVAL") return;
  let approver = admins.maker;
  if (version.sensitive) {
    await call("POST", `/admin/config/versions/${draft.id}/approve`, admins.maker, { appsAreReady: true }, [403, 409]);
    approver = admins.checker;
  }
  await call("POST", `/admin/config/versions/${draft.id}/approve`, approver, { appsAreReady: true });
}

const appConfig = () => call("GET", "/app/config", null);
const view = (who, id) => call("GET", `/bookings/${id}`, who.token);
const money = (id) => call("GET", `/admin/bookings/${id}/money`, admins.finance);
const instant = (extra = {}) => ({ kind: "INSTANT", serviceTitle: "Cleaning", minutes: 60, ...extra });
const quote = (who, extra) => call("POST", "/bookings/quote", who.token, instant(extra));
const pay = (who, id) => call("POST", `/bookings/${id}/pay`, who.token, { method: "WALLET" });

async function order(who, preferred, extra = {}) {
  const booking = await call("POST", "/bookings", who.token, instant({ preferredExpertId: preferred?.id, ...extra }));
  await pay(who, booking.id);
  return booking.id;
}

async function start(who, expert, id) {
  await call("POST", `/experts/me/jobs/${id}/arrive`, expert.token);
  await upload(`/experts/me/jobs/${id}/photos/before`, expert.token);
  const code = (await view(who, id)).checkInOtp;
  await call("POST", `/experts/me/jobs/${id}/start`, expert.token, { code });
}

async function finish(expert, id, body) {
  const job = await call("GET", "/experts/me/jobs/active", expert.token);
  await call("PUT", `/experts/me/jobs/${id}/tasks`, expert.token, { doneTasks: job.tasks });
  await upload(`/experts/me/jobs/${id}/photos/after`, expert.token);
  await call("POST", `/experts/me/jobs/${id}/complete`, expert.token, body);
}

/** Only one worker is online at a time unless a scenario needs two, so offers are predictable. */
const online = (expert, value) => call("PUT", "/experts/me/availability", expert.token, { online: value });

async function newWorker(name) {
  const expert = await app.worker(name, admins.maker);
  await online(expert, false);
  return expert;
}

function balanced(rows) {
  const sum = (key) => rows.reduce((total, row) => total + Math.round(Number(row[key]) * 100), 0);
  assert.ok(sum("debit") > 0, "the ledger is empty");
  assert.equal(sum("debit"), sum("credit"), "ledger debits and credits differ");
  return sum("debit");
}

async function main() {
  await setUpAdmins();
  const asha = await app.customer("Asha Rao");
  let meena;
  let sunita;
  let first;

  await check("1-3 customer and worker register; admin verifies the worker", async () => {
    meena = await newWorker("Meena Devi");
    sunita = await newWorker("Sunita Pawar");
    const record = await call("GET", `/admin/experts/${meena.id}`, admins.ops);
    assert.equal(record.status, "ACTIVE");
    assert.ok(record.skills.length > 0);
  });

  await check("4+7 admin changes the platform fee; the quote follows", async () => {
    const before = await quote(asha);
    await configure("pricing.platform-fee-paise", "1500");
    const after = await quote(asha);
    assert.equal(after.bill.platformFee, 15);
    assert.ok(after.bill.total !== before.bill.total);
  });

  await check("5-12 book, pay, assign, accept, arrive", async () => {
    await online(meena, true);
    first = await order(asha);
    await accept(meena);
    assert.equal((await view(asha, first)).status, "ASSIGNED");
    await call("POST", `/experts/me/jobs/${first}/arrive`, meena.token);
    assert.equal((await view(asha, first)).status, "ARRIVED");
  });

  await check("13-16 start and completion are verified; earnings and ledger recorded", async () => {
    await upload(`/experts/me/jobs/${first}/photos/before`, meena.token);
    await call("POST", `/experts/me/jobs/${first}/start`, meena.token, { code: "0000" }, [400, 409, 422]);
    await call("POST", `/experts/me/jobs/${first}/start`, meena.token, { code: (await view(asha, first)).checkInOtp });
    await finish(meena, first);
    assert.equal((await view(asha, first)).status, "COMPLETED");
    const split = await money(first);
    assert.ok(split.revenue, "no revenue split");
    const earnings = await call("GET", "/experts/me/earnings", meena.token);
    assert.ok(earnings);
    balanced(await call("GET", "/admin/ledger/trial-balance", admins.finance));
  });

  await check("17+19 admin sees the booking; both sides rate", async () => {
    const seen = await call("GET", `/admin/bookings/${first}`, admins.ops);
    assert.equal(seen.status, "COMPLETED");
    await call("POST", `/bookings/${first}/rating`, asha.token, { stars: 5, extraStar: false });
    await call("POST", `/experts/me/jobs/${first}/customer-rating`, meena.token, { stars: 5 });
    const record = await call("GET", `/admin/experts/${meena.id}`, admins.ops);
    assert.equal(record.rating.count, 1);
  });

  await check("tip and receipt", async () => {
    await call("POST", `/bookings/${first}/tip`, asha.token, { amount: 50, payment: { method: "WALLET" } });
    assert.ok(await call("GET", `/bookings/${first}/receipt`, asha.token));
  });

  await check("18 payout: made by one admin, approved by another, marked paid (simulated)", async () => {
    await call("PUT", "/experts/me/payout-account", meena.token, { kind: "UPI", upiId: "meena@okbank" });
    await call("POST", `/admin/experts/${meena.id}/earnings`, admins.finance, { type: "INCENTIVE", amount: 1000 });
    // A new destination is held for a while; the throwaway database skips the wait.
    sql("UPDATE payout_accounts SET hold_until = NULL");
    const made = await call("POST", `/admin/experts/${meena.id}/payouts`, admins.finance, { amount: 500 });
    const rows = await call("GET", "/admin/payouts", admins.finance);
    const id = made?.id ?? rows.find((r) => r.status === "processing").id;
    await call("POST", `/admin/payouts/${id}/approve`, admins.finance, undefined, [403, 409]);
    await call("POST", `/admin/payouts/${id}/approve`, admins.checker);
    await call("PUT", `/admin/payouts/${id}`, admins.finance, { status: "paid" });
    const mine = await call("GET", "/experts/me/payouts", meena.token);
    assert.ok(JSON.stringify(mine).includes("paid"));
    balanced(await call("GET", "/admin/ledger/trial-balance", admins.finance));
  });

  await check("sync: a confirmed booking keeps its price, a new quote uses the new one", async () => {
    const kept = await order(asha);
    const was = (await view(asha, kept)).bill.total;
    const split = await money(kept);
    await configure("pricing.platform-fee-paise", "2500");
    await configure("pricing.instant-option-prices", "30:9900,60:19900,90:27900,120:35900");
    assert.equal((await view(asha, kept)).bill.total, was);
    assert.deepEqual((await money(kept)).price, split.price);
    const next = await quote(asha);
    assert.equal(next.bill.service, 199);
    assert.equal(next.bill.platformFee, 25);
    await call("POST", `/bookings/${kept}/cancel`, asha.token);
  });

  await check("sync: worker earnings follow the pay rate setting", async () => {
    await online(meena, true);
    const old = await order(asha);
    await accept(meena);
    const oldPay = (await call("GET", "/experts/me/jobs/active", meena.token)).pay;
    await call("POST", `/admin/bookings/${old}/cancel`, admins.ops, { reason: "check" });
    await configure("pay.level-weekday-hourly-paise", "20000");
    await configure("pay.level-weekend-hourly-paise", "20000");
    const next = await order(asha);
    await accept(meena);
    const newPay = (await call("GET", "/experts/me/jobs/active", meena.token)).pay;
    await call("POST", `/admin/bookings/${next}/cancel`, admins.ops, { reason: "check" });
    console.log(`     worker pay before ${oldPay}, after ${newPay}`);
    assert.notEqual(oldPay, newPay);
  });

  await check("sync: a service switched off is refused even if the app still shows it", async () => {
    await configure("booking.service-available", "false", { service: "Cleaning" });
    await call("POST", "/bookings", asha.token, instant(), [400, 409, 422]);
    await configure("booking.service-available", "true", { service: "Cleaning" });
    await quote(asha);
  });

  await check("sync: booking policy and kill switches reach the app", async () => {
    await configure("booking.max-minutes", "60");
    await call("POST", "/bookings", asha.token, instant({ minutes: 120 }), [400, 409, 422]);
    await configure("booking.max-minutes", "480");
    await configure("app.new-bookings-enabled", "false");
    assert.equal((await appConfig()).newBookingsEnabled, false);
    await call("POST", "/bookings", asha.token, instant(), [400, 409, 422, 503]);
    await configure("app.new-bookings-enabled", "true");
    assert.equal((await appConfig()).newBookingsEnabled, true);
    await configure("app.min-customer-version", "9.0.0");
    assert.equal((await appConfig()).minCustomerVersion, "9.0.0");
  });

  await check("coupon: the discount in the quote is the discount charged", async () => {
    await call("PUT", "/admin/coupons", admins.maker, {
      code: "STEP8", flat: 40, minService: 0, firstBookingOnly: false, perUserLimit: 2, active: true,
    });
    const priced = await quote(asha, { couponCode: "STEP8" });
    assert.equal(priced.discount, 40);
    const id = await order(asha, undefined, { couponCode: "STEP8" });
    assert.equal((await view(asha, id)).bill.total, priced.bill.total);
    await call("POST", `/bookings/${id}/cancel`, asha.token);
  });

  await check("failed payment leaves the booking unpaid; retry succeeds", async () => {
    const booking = await call("POST", "/bookings", asha.token, instant());
    const attempt = await call("POST", `/bookings/${booking.id}/pay`, asha.token, { method: "UPI", upiApp: "gpay" });
    const paymentId = attempt.payment?.id ?? attempt.id;
    await call("POST", `/payments/${paymentId}/sandbox-complete`, asha.token, { success: false });
    assert.equal((await view(asha, booking.id)).status, "PENDING_PAYMENT");
    await pay(asha, booking.id);
    assert.equal((await view(asha, booking.id)).status, "CONFIRMED");
    await call("POST", `/bookings/${booking.id}/cancel`, asha.token);
  });

  await check("cancellation refunds the wallet and the customer can see it", async () => {
    const balance = async () => (await call("GET", "/wallet", asha.token)).balance;
    const before = await balance();
    const id = await order(asha);
    await call("POST", `/bookings/${id}/cancel`, asha.token);
    assert.equal((await view(asha, id)).status, "CANCELLED");
    assert.equal(await balance(), before);
    assert.ok((await call("GET", "/refunds", asha.token)).length > 0);
  });

  await check("scheduled booking, customer reschedule once, admin reschedule", async () => {
    const date = new Date(Date.now() + 3 * 86400000).toISOString().slice(0, 10);
    const day = await call("GET", `/booking/availability?date=${date}`, asha.token);
    const plain = day.slots.filter((s) => !s.extra);
    const booking = await call("POST", "/bookings", asha.token, {
      kind: "SCHEDULED", serviceTitle: "Cooking", minutes: day.durations[0].minutes, startAt: plain[0].startAt,
    });
    await pay(asha, booking.id);
    await call("POST", `/bookings/${booking.id}/reschedule`, asha.token, { startAt: plain[1].startAt });
    await call("POST", `/bookings/${booking.id}/reschedule`, asha.token, { startAt: plain[2].startAt }, [409]);
    await call("POST", `/admin/bookings/${booking.id}/reschedule`, admins.ops, {
      startAt: plain[2].startAt, reason: "Customer called",
    });
    assert.equal(Date.parse((await view(asha, booking.id)).draft.start), Date.parse(plain[2].startAt));
    await call("POST", `/bookings/${booking.id}/cancel`, asha.token);
  });

  await check("extension waits for the worker's approval, then is paid", async () => {
    await configure("visit.extension-approval-required", "true");
    await online(meena, true);
    const id = await order(asha);
    await accept(meena);
    await start(asha, meena, id);
    const total = (await view(asha, id)).bill.total;
    const ask = { minutes: 30, payment: { method: "WALLET" } };
    assert.equal((await call("POST", `/bookings/${id}/extend`, asha.token, ask)).approval, "PENDING");
    assert.equal((await view(asha, id)).bill.total, total);
    await call("POST", `/experts/me/jobs/${id}/extension`, meena.token, { approve: true });
    await call("POST", `/bookings/${id}/extend`, asha.token, ask);
    assert.equal((await call("GET", "/experts/me/jobs/active", meena.token)).extraMinutes, 30);
    await finish(meena, id);
    balanced(await call("GET", "/admin/ledger/trial-balance", admins.finance));
    await configure("visit.extension-approval-required", "false");
  });

  await check("completion code, when switched on, is required", async () => {
    await configure("visit.completion-code-required", "true");
    await online(meena, true);
    const id = await order(asha);
    await accept(meena);
    await start(asha, meena, id);
    const job = await call("GET", "/experts/me/jobs/active", meena.token);
    assert.equal(job.completionCodeRequired, true);
    await call("PUT", `/experts/me/jobs/${id}/tasks`, meena.token, { doneTasks: job.tasks });
    await upload(`/experts/me/jobs/${id}/photos/after`, meena.token);
    await call("POST", `/experts/me/jobs/${id}/complete`, meena.token, undefined, [400, 409, 422]);
    await call("POST", `/experts/me/jobs/${id}/complete`, meena.token, {
      checkOutCode: (await view(asha, id)).checkOutOtp,
    });
    await configure("visit.completion-code-required", "false");
  });

  await check("admin reassigns a visit to another worker", async () => {
    await online(meena, true);
    const id = await order(asha);
    await accept(meena);
    await online(sunita, true);
    await call("POST", `/admin/bookings/${id}/reassign`, admins.ops, { expertId: sunita.id, reason: "Unwell" });
    assert.equal(await call("GET", "/experts/me/jobs/active", meena.token), undefined);
    assert.ok(await call("GET", "/experts/me/jobs/active", sunita.token));
    await call("POST", `/admin/bookings/${id}/cancel`, admins.ops, { reason: "check" });
    await online(sunita, false);
  });

  await check("worker no-show is refunded", async () => {
    await online(meena, true);
    const before = (await call("GET", "/wallet", asha.token)).balance;
    const id = await order(asha);
    await accept(meena);
    sql(`UPDATE bookings SET start_at = start_at - interval '3 hours', assigned_at = assigned_at - interval '3 hours' WHERE id = '${id}'`);
    await call("POST", `/bookings/${id}/worker-no-show`, asha.token, { resolution: "REFUND" });
    assert.equal((await call("GET", "/wallet", asha.token)).balance, before);
    await online(meena, false);
  });

  await check("customer no-show follows the server's charge", async () => {
    const priya = await app.customer("Priya Shah");
    await online(sunita, true);
    const id = await order(priya);
    await accept(sunita);
    await call("POST", `/experts/me/jobs/${id}/arrive`, sunita.token);
    sql(`UPDATE bookings SET start_at = start_at - interval '3 hours', arrived_at = arrived_at - interval '3 hours' WHERE id = '${id}'`);
    await call("POST", `/experts/me/jobs/${id}/customer-no-show`, sunita.token);
    assert.equal((await view(priya, id)).status, "CANCELLED");
    balanced(await call("GET", "/admin/ledger/trial-balance", admins.finance));
    await online(sunita, false);
  });

  await check("SOS: contacts visible only while open; acknowledge, escalate, resolve", async () => {
    await call("POST", "/safety/contacts", meena.token, { name: "Ravi", phone: "9800000002", relation: "Brother" });
    const raised = await call("POST", "/experts/me/sos", meena.token, { latitude: 12.93, longitude: 77.62 });
    assert.equal(raised.alertDelivery, "NOT_CONFIGURED");
    const event = (await call("GET", "/admin/safety-events", admins.support)).find((e) => e.expertId === meena.id);
    const path = `/admin/safety-events/${event.id}`;
    assert.equal((await call("GET", `${path}/emergency-contacts`, admins.support)).contacts.length, 1);
    await call("GET", `${path}/emergency-contacts`, admins.finance, undefined, [403]);
    await call("POST", `${path}/acknowledge`, admins.support);
    await call("POST", `${path}/escalate`, admins.support, { note: "Called the brother" });
    await call("POST", `${path}/resolve`, admins.support);
    await call("GET", `${path}/emergency-contacts`, admins.support, undefined, [404]);
  });

  await check("security: no cross-account or cross-role access; logout revokes the session", async () => {
    const other = await app.customer("Neha Kulkarni");
    await call("GET", `/bookings/${first}`, other.token, undefined, [403, 404]);
    await call("GET", `/bookings/${first}/receipt`, other.token, undefined, [403, 404]);
    await call("POST", `/experts/me/jobs/${first}/arrive`, sunita.token, undefined, [403, 404, 409]);
    await call("GET", "/admin/bookings", other.token, undefined, [401, 403]);
    await call("GET", "/experts/me", other.token, undefined, [403]);
    await call("GET", "/bookings", null, undefined, [401]);
    const number = phone();
    await call("POST", "/auth/send-otp", null, { phone: number });
    await new Promise((r) => setTimeout(r, 150));
    const otp = [...readFileSync(process.env.E2E_BACKEND_LOG, "utf8").matchAll(/OTP for \S+ is (\d+)/g)].at(-1)[1];
    const session = await call("POST", "/auth/verify-otp", null, { phone: number, otp, name: "Leaving" });
    const renewed = await call("POST", "/auth/refresh", null, { refreshToken: session.refreshToken });
    // A rotated refresh token cannot be used again, and logout ends the newest one.
    await call("POST", "/auth/refresh", null, { refreshToken: session.refreshToken }, [401]);
    await call("POST", "/auth/logout", renewed.accessToken, { refreshToken: renewed.refreshToken });
    await call("POST", "/auth/refresh", null, { refreshToken: renewed.refreshToken }, [401]);
  });

  const failed = results.filter(([state]) => state === "FAIL").length;
  console.log(`\n${results.length - failed} passed, ${failed} failed`);
  process.exitCode = failed ? 1 : 0;
}

main().catch((error) => {
  console.error("Stopped at", current, error);
  process.exit(1);
});
