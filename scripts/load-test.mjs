// Read-only load check against a LOCAL server: 100 concurrent callers, reports p95 per endpoint.
// Usage: node scripts/load-test.mjs <path-to-server-log-with-dev-OTPs>
import { readFileSync } from 'node:fs';

const base = 'http://127.0.0.1:8080/api/v1';
const log = process.argv[2];
const CONCURRENCY = 100;
const PER_ENDPOINT = 2000;

const post = (path, body) => fetch(base + path, {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
}).then(r => r.json());

async function signIn() {
  const phone = '9' + String(Math.floor(Math.random() * 1e9)).padStart(9, '0');
  await post('/auth/send-otp', { phone });
  await new Promise(r => setTimeout(r, 500));
  const codes = [...readFileSync(log, 'utf8').matchAll(/OTP for \+91\*+\d{4} is (\d{4,6})/g)];
  const reply = await post('/auth/verify-otp', { phone, otp: codes.at(-1)[1], name: 'Load Tester' });
  return reply.data.accessToken;
}

const token = await signIn();
let failed = false;
for (const path of ['/catalog/categories', '/users/me', '/bookings', '/notifications']) {
  const times = [];
  let errors = 0;
  let next = 0;
  const started = performance.now();
  await Promise.all(Array.from({ length: CONCURRENCY }, async () => {
    while (next++ < PER_ENDPOINT) {
      const t = performance.now();
      const r = await fetch(base + path, { headers: { Authorization: 'Bearer ' + token } });
      await r.arrayBuffer();
      if (!r.ok) errors++;
      times.push(performance.now() - t);
    }
  }));
  times.sort((a, b) => a - b);
  const p95 = Math.round(times[Math.floor(times.length * 0.95)]);
  const rps = Math.round(times.length / ((performance.now() - started) / 1000));
  console.log(`${path.padEnd(22)} requests=${times.length} errors=${errors} p95=${p95}ms rps=${rps}`);
  failed ||= errors > 0 || p95 > 500;
}
process.exit(failed ? 1 : 0);
