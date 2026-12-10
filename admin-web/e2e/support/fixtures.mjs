// Makes test people and visits through the real APIs, as the customer and worker apps would.
// Used by seed.mjs and by tests that need records of their own. Throwaway backends only (see env.mjs).
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { API } from "./env.mjs";
import { totp } from "./totp.mjs";

const PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10, 1, 2, 3, 4]);

export async function call(method, path, token, body, expected = [200]) {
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

export function upload(path, token) {
  const form = new FormData();
  form.append("file", new Blob([PNG], { type: "image/png" }), "photo.png");
  return call("POST", path, token, form);
}

export const phone = () => "9" + String(Math.floor(Math.random() * 1e9)).padStart(9, "0");

/** The dev backend writes one-time passwords to its log instead of sending them. */
export async function otpSignIn(path, number, extra = {}) {
  const log = process.env.E2E_BACKEND_LOG;
  if (!log) throw new Error("Set E2E_BACKEND_LOG to the backend's log file (it holds the test OTPs)");
  await call("POST", "/auth/send-otp", null, { phone: number });
  await new Promise((r) => setTimeout(r, 150));
  const code = [...readFileSync(log, "utf8").matchAll(/OTP for \S+ is (\d+)/g)].at(-1)[1];
  const data = await call("POST", path, null, { phone: number, otp: code, ...extra });
  return { token: data.accessToken, id: data.user.id };
}

/** First sign-in of a new administrator: sets up the authenticator and returns its secret. */
export async function enrolAdmin(email, password) {
  const first = await call("POST", "/auth/admin/login", null, { email, password });
  const second = await call("POST", "/auth/admin/login", null, { email, password, code: totp(first.secret) });
  return { secret: first.secret, token: second.accessToken };
}

/** A verified worker who is online, with the documents the dev rules ask for. */
export async function worker(name, approver) {
  const person = await otpSignIn("/auth/worker/verify-otp", phone());
  await call("PUT", "/experts/me/profile", person.token, { name, area: "Koramangala", skills: ["mopping", "dishes"] });
  for (const doc of ["aadhaar", "photo", "police"]) {
    await upload(`/experts/me/documents/${doc}`, person.token);
    await call("PUT", `/admin/kyc/${person.id}/${doc}`, approver, { status: "verified" });
  }
  await call("PUT", "/experts/me/availability", person.token, { online: true });
  return person;
}

/** A customer with an address and money in the wallet. */
export async function customer(name) {
  const person = await otpSignIn("/auth/verify-otp", phone(), { name });
  await call("POST", "/users/me/addresses", person.token, {
    label: "Home",
    line1: "12 Lake View",
    line2: "Koramangala, Bengaluru",
    // Inside the seeded Navi Mumbai zone: a booking needs a located address.
    latitude: 19.033,
    longitude: 73.0297,
  });
  const payment = await call("POST", "/wallet/topups", person.token, {
    amount: 3000,
    payment: { method: "UPI", upiApp: "gpay" },
  });
  await call("POST", `/payments/${payment.id}/sandbox-complete`, person.token, { success: true });
  return person;
}

export async function book(who, preferred) {
  const booking = await call("POST", "/bookings", who.token, {
    kind: "INSTANT",
    serviceTitle: "Cleaning",
    minutes: 60,
    ...(preferred ? { preferredExpertId: preferred.id } : {}),
  });
  await call("POST", `/bookings/${booking.id}/pay`, who.token, { method: "WALLET" });
  return booking.id;
}

export async function accept(who) {
  const offer = await call("GET", "/experts/me/offers/current", who.token);
  await call("POST", `/experts/me/offers/${offer.offerId}/accept`, who.token);
}
