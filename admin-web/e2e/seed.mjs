// Fills the throwaway database through the real APIs: one administrator per role, customers, workers,
// and visits in several states. Run once against a freshly created database; see e2e/README.md.
import { randomUUID } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { API, OWNER, PASSWORD, ROLES, emailFor, sql } from "./support/env.mjs";
import { totp } from "./support/totp.mjs";

const LOG = process.env.E2E_BACKEND_LOG;
const PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10, 1, 2, 3, 4]);

async function call(method, path, token, body, expected = [200]) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined && !(body instanceof FormData)) headers["Content-Type"] = "application/json";
  if (method === "POST") headers["Idempotency-Key"] = randomUUID();
  const reply = await fetch(API + path, {
    method,
    headers,
    body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body),
  });
  const text = await reply.text();
  if (!expected.includes(reply.status)) {
    throw new Error(`${method} ${path} -> ${reply.status} ${text.slice(0, 300)}`);
  }
  return text ? JSON.parse(text).data : undefined;
}

function upload(path, token) {
  const form = new FormData();
  form.append("file", new Blob([PNG], { type: "image/png" }), "photo.png");
  return call("POST", path, token, form);
}

const phone = () => "9" + String(Math.floor(Math.random() * 1e9)).padStart(9, "0");

async function otpSignIn(path, number, extra = {}) {
  await call("POST", "/auth/send-otp", null, { phone: number });
  await new Promise((r) => setTimeout(r, 150));
  const code = [...readFileSync(LOG, "utf8").matchAll(/OTP for \S+ is (\d+)/g)].at(-1)[1];
  const data = await call("POST", path, null, { phone: number, otp: code, ...extra });
  return { token: data.accessToken, id: data.user.id };
}

async function adminSignIn(email, password, secrets) {
  const body = { email, password };
  const first = await call("POST", "/auth/admin/login", null, body);
  secrets[email] = first.secret;
  const second = await call("POST", "/auth/admin/login", null, { ...body, code: totp(first.secret) });
  return second.accessToken;
}

async function main() {
  if (!LOG) throw new Error("Set E2E_BACKEND_LOG to the backend's log file (it holds the test OTPs)");
  const secrets = {};
  const owner = await adminSignIn(OWNER.email, OWNER.password, secrets);
  for (const role of ROLES) {
    await call("POST", "/admin/accounts", owner, {
      phone: phone(),
      email: emailFor(role),
      password: PASSWORD,
      role,
    });
  }
  // New logins may not approve for a day; the approval tests need them to.
  sql("UPDATE admin_accounts SET approvals_blocked_until = NULL");
  for (const role of ROLES) await adminSignIn(emailFor(role), PASSWORD, secrets);

  const workers = [];
  for (const [index, name] of ["Meena Devi", "Sunita Pawar", "Kavita Nair"].entries()) {
    const worker = await otpSignIn("/auth/worker/verify-otp", phone());
    await call("PUT", "/experts/me/profile", worker.token, {
      name,
      area: "Koramangala",
      skills: ["mopping", "dishes"],
    });
    for (const doc of ["aadhaar", "photo", "police"]) {
      await upload(`/experts/me/documents/${doc}`, worker.token);
      await call("PUT", `/admin/kyc/${worker.id}/${doc}`, owner, { status: "verified" });
    }
    if (index === 2) await upload("/experts/me/documents/pan", worker.token);
    await call("PUT", "/experts/me/availability", worker.token, { online: true });
    workers.push(worker);
  }

  const customers = [];
  for (const name of ["Asha Rao", "Priya Shah", "Neha Kulkarni"]) {
    const customer = await otpSignIn("/auth/verify-otp", phone(), { name });
    await call("POST", "/users/me/addresses", customer.token, {
      label: "Home",
      line1: "12 Lake View",
      line2: "Koramangala, Bengaluru",
    });
    const payment = await call("POST", "/wallet/topups", customer.token, {
      amount: 3000,
      payment: { method: "UPI", upiApp: "gpay" },
    });
    await call("POST", `/payments/${payment.id}/sandbox-complete`, customer.token, { success: true });
    customers.push(customer);
  }

  async function book(customer, preferred) {
    const booking = await call("POST", "/bookings", customer.token, {
      kind: "INSTANT",
      serviceTitle: "Cleaning",
      minutes: 60,
      ...(preferred ? { preferredExpertId: preferred.id } : {}),
    });
    await call("POST", `/bookings/${booking.id}/pay`, customer.token, { method: "WALLET" });
    return booking.id;
  }
  async function accept(worker) {
    const offer = await call("GET", "/experts/me/offers/current", worker.token);
    await call("POST", `/experts/me/offers/${offer.offerId}/accept`, worker.token);
  }

  // One completed visit with a rating and a complaint.
  const done = await book(customers[0], workers[0]);
  await accept(workers[0]);
  const detail = await call("GET", `/bookings/${done}`, customers[0].token);
  await call("POST", `/experts/me/jobs/${done}/arrive`, workers[0].token);
  await upload(`/experts/me/jobs/${done}/photos/before`, workers[0].token);
  await call("POST", `/experts/me/jobs/${done}/start`, workers[0].token, { code: detail.checkInOtp });
  await call("PUT", `/experts/me/jobs/${done}/tasks`, workers[0].token, {
    doneTasks: ["mopping", "dusting", "surfaces"],
  });
  await upload(`/experts/me/jobs/${done}/photos/after`, workers[0].token);
  await call("POST", `/experts/me/jobs/${done}/complete`, workers[0].token);
  await call("POST", `/bookings/${done}/rating`, customers[0].token, { stars: 4, extraStar: false });
  await call("POST", `/safety/bookings/${done}/complaints`, customers[0].token, {
    category: "SERVICE",
    description: "The kitchen floor was not mopped",
  });

  // One cancelled, one assigned, one waiting for a worker.
  const cancelled = await book(customers[1]);
  await call("POST", `/bookings/${cancelled}/cancel`, customers[1].token);
  await book(customers[1], workers[1]);
  await accept(workers[1]);
  await book(customers[2]);

  await call("POST", "/support/messages", customers[2].token, { body: "When will my helper arrive?" });
  await call("POST", "/experts/me/sos", workers[2].token, { latitude: 12.93, longitude: 77.62 });
  const today = new Date(Date.now() + 7 * 86400000).toISOString().slice(0, 10);
  await call("POST", "/experts/me/leaves", workers[2].token, { from: today, to: today, reason: "Family" });
  await call("POST", "/zones/waitlist", customers[2].token, { latitude: 15.1, longitude: 74.1 }, [200]);
  await call("PUT", "/admin/coupons", owner, {
    code: "WELCOME50",
    flat: 50,
    minService: 0,
    firstBookingOnly: true,
    perUserLimit: 1,
    active: true,
  });
  await call("POST", `/admin/experts/${workers[0].id}/earnings`, owner, { type: "INCENTIVE", amount: 500 });

  writeFileSync(new URL("./.state.json", import.meta.url), JSON.stringify({ secrets }, null, 2));
  console.log("Seeded", ROLES.length, "roles,", workers.length, "workers,", customers.length, "customers");
}

await main();
