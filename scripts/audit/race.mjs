// Throwaway backend only; run from admin-web like probe.mjs. Concurrency: the same money action sent many times at once must happen only as often as allowed.
import { randomUUID } from "node:crypto";
import * as app from "../../admin-web/e2e/support/fixtures.mjs";
import { API, sql } from "../../admin-web/e2e/support/env.mjs";
const results = [];
const rec = (n, ok, d) => { results.push(ok); console.log(ok ? "PASS" : "FAIL", n, d); };
const post = (path, token, body) => fetch(API + path, { method: "POST", headers: { Authorization: `Bearer ${token}`,
  "Content-Type": "application/json", "Idempotency-Key": randomUUID() }, body: JSON.stringify(body) }).then((r) => r.status);
const wallet = (id) => Number(sql(`SELECT cash_paise + bonus_paise FROM wallets WHERE user_id = '${id}'`));
const ledgerOk = () => sql("SELECT count(*) FROM (SELECT journal_id FROM ledger_lines GROUP BY 1 HAVING sum(debit_paise) <> sum(credit_paise)) x");

// 1. One booking paid 20 times at once from the wallet.
{
  const c = await app.customer("Race One");
  const before = wallet(c.id);
  const b = await app.call("POST", "/bookings", c.token, { kind: "INSTANT", serviceTitle: "Cleaning", minutes: 60 });
  const codes = await Promise.all(Array.from({ length: 20 }, () => post(`/bookings/${b.id}/pay`, c.token, { method: "WALLET" })));
  const paid = Number(sql(`SELECT count(*) FROM payments WHERE booking_id = '${b.id}' AND status = 'SUCCEEDED'`));
  const total = Number(sql(`SELECT total_paise FROM bookings WHERE id = '${b.id}'`));
  rec("20 parallel pays charge once", paid === 1 && before - wallet(c.id) === total, `succeeded=${paid} charged=${before - wallet(c.id)} total=${total} statuses=${[...new Set(codes)]}`);
}
// 2. Wallet cannot go negative with parallel bookings.
{
  const c = await app.customer("Race Two"); // ₹3000 in the wallet
  sql(`UPDATE wallets SET cash_paise = 20000, bonus_paise = 0 WHERE user_id = '${c.id}'`);
  const ids = [];
  for (let i = 0; i < 5; i++) {
    const r = await fetch(API + "/bookings", { method: "POST", headers: { Authorization: `Bearer ${c.token}`, "Content-Type": "application/json", "Idempotency-Key": randomUUID() },
      body: JSON.stringify({ kind: "SCHEDULED", serviceTitle: "Cleaning", minutes: 60, startAt: new Date(Date.now() + (2 + i) * 864e5).toISOString().slice(0, 13) + ":00:00+05:30" }) });
    const j = await r.json(); if (j.data?.id) ids.push(j.data.id); else console.log("book:", JSON.stringify(j).slice(0, 200));
  }
  await Promise.all(ids.map((id) => post(`/bookings/${id}/pay`, c.token, { method: "WALLET" })));
  const left = wallet(c.id);
  const paid = Number(sql(`SELECT count(*) FROM payments WHERE user_id = '${c.id}' AND purpose = 'BOOKING' AND status = 'SUCCEEDED'`));
  rec("parallel wallet pays never overdraw", left >= 0 && paid >= 1 && paid <= 1 + Math.floor((20000 - 16825) / 16825), `bookings=${ids.length} paid=${paid} left=${left}`);
}
// 3. A coupon with a total limit of 3 used by 10 customers at once.
{
  sql("INSERT INTO coupons (code, flat_paise, per_user_limit, total_limit, starts_at, active, advertised, first_booking_only, min_service_paise) VALUES ('RACE3', 1000, 1, 3, now() - interval '1 day', true, false, false, 0) ON CONFLICT DO NOTHING");
  const people = [];
  for (let i = 0; i < 10; i++) people.push(await app.customer("Race Coupon"));
  const codes = await Promise.all(people.map((p) => fetch(API + "/bookings", { method: "POST", headers: { Authorization: `Bearer ${p.token}`, "Content-Type": "application/json", "Idempotency-Key": randomUUID() },
    body: JSON.stringify({ kind: "INSTANT", serviceTitle: "Cleaning", minutes: 60, couponCode: "RACE3" }) }).then((r) => r.status)));
  const used = Number(sql("SELECT count(*) FROM coupon_redemptions WHERE coupon_code = 'RACE3'"));
  rec("a coupon limited to 3 is used at most 3 times", used <= 3 && used >= 1, `redemptions=${used} statuses=${codes.join(",")}`);
}
// 4. One customer, the same per-user-limited coupon, 10 bookings at once.
{
  sql("INSERT INTO coupons (code, flat_paise, per_user_limit, starts_at, active, advertised, first_booking_only, min_service_paise) VALUES ('RACEONE', 1000, 1, now() - interval '1 day', true, false, false, 0) ON CONFLICT DO NOTHING");
  const c = await app.customer("Race Four");
  await Promise.all(Array.from({ length: 10 }, (_, i) => fetch(API + "/bookings", { method: "POST", headers: { Authorization: `Bearer ${c.token}`, "Content-Type": "application/json", "Idempotency-Key": randomUUID() },
    body: JSON.stringify({ kind: "SCHEDULED", serviceTitle: "Cleaning", minutes: 60, couponCode: "RACEONE", startAt: new Date(Date.now() + (2 + i) * 864e5).toISOString().slice(0, 13) + ":00:00+05:30" }) })));
  const used = Number(sql(`SELECT count(*) FROM coupon_redemptions WHERE coupon_code = 'RACEONE' AND user_id = '${c.id}'`));
  rec("a once-per-person coupon is used once", used <= 1, `redemptions=${used}`);
}
// 5. Afterwards every journal still balances.
{
  rec("every ledger journal balances", ledgerOk() === "0", ledgerOk());
}
console.log(`\n${results.filter(Boolean).length}/${results.length} passed`);
