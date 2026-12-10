// Sends N bodies of 60 MB at once to a public endpoint while pinging the server. Before the body cap this
// ran the backend out of memory. Throwaway local backend on port 8095 only:  node bigbody.mjs 20
const big = JSON.stringify({ phone: "x".repeat(60 * 1024 * 1024) });
const n = Number(process.argv[2] ?? 20);
const t = Date.now();
const codes = {};
let healthy = 0, sick = 0;
const probe = setInterval(async () => {
  const r = await fetch("http://127.0.0.1:8095/api/v1/system/ping").catch(() => null);
  r && r.ok ? healthy++ : sick++;
}, 200);
await Promise.all(Array.from({ length: n }, () => fetch("http://127.0.0.1:8095/api/v1/auth/check-phone", {
  method: "POST", headers: { "Content-Type": "application/json" }, body: big })
  .then((r) => { codes[r.status] = (codes[r.status] ?? 0) + 1; return r.text(); })
  .catch((e) => { codes.err = (codes.err ?? 0) + 1; })));
clearInterval(probe);
console.log(`${n} x 60MB: ${JSON.stringify(codes)} in ${Date.now() - t} ms; ping ok ${healthy}, failed ${sick}`);
