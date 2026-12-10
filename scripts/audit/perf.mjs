// Latency of the main reads over a large throwaway dataset. Throwaway backend only: load bulk.sql into its
// database first (psql -f bulk.sql), then run from admin-web like probe.mjs. It resets the e2e owner's
// authenticator so it can sign in again.
import * as app from "../../admin-web/e2e/support/fixtures.mjs";
import { API, OWNER, sql } from "../../admin-web/e2e/support/env.mjs";
sql("UPDATE admin_accounts SET totp_enabled = false, totp_secret = NULL, last_totp_step = NULL WHERE email = 'owner@e2e.test'");
const admin = await app.enrolAdmin(OWNER.email, OWNER.password);
const heavy = await app.customer("Perf Heavy");
sql(`UPDATE bookings SET customer_id = '${heavy.id}' WHERE code IN (SELECT 'PX'||g FROM generate_series(1,3000) g)`);
const w = await app.worker("Perf Worker", admin.token);
sql(`UPDATE bookings SET expert_id = '${w.id}' WHERE code IN (SELECT 'PX'||g FROM generate_series(3001,6000) g)`);
async function time(name, method, path, token, body, n = 15) {
  const ms = [];
  for (let i = 0; i < n; i++) {
    const t = performance.now();
    await app.call(method, path, token, body);
    ms.push(performance.now() - t);
  }
  ms.sort((a, b) => a - b);
  console.log(`${name.padEnd(46)} p50 ${ms[n >> 1].toFixed(0).padStart(5)} ms   max ${ms.at(-1).toFixed(0).padStart(5)} ms`);
}
const paths = await import("node:fs").then((f) => f.readFileSync(new URL("./perf-paths.txt", import.meta.url), "utf8"));
for (const line of paths.split("\n").filter((l) => l.trim() && !l.startsWith("#"))) {
  const [who, path] = line.trim().split(/\s+/);
  const token = { admin: admin.token, customer: heavy.token, worker: w.token }[who];
  await time(`${who} GET ${path}`, "GET", path, token).catch((e) => console.log(`${who} GET ${path} ERROR ${e.message.slice(0, 150)}`));
}
