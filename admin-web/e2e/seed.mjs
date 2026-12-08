// Fills the throwaway database through the real APIs: one administrator per role, customers, workers,
// and visits in several states. Run once against a freshly created database; see e2e/README.md.
import { writeFileSync } from "node:fs";
import { OWNER, PASSWORD, ROLES, emailFor, sql } from "./support/env.mjs";
import * as app from "./support/fixtures.mjs";

const { call, upload, phone, accept, book } = app;

async function main() {
  const secrets = {};
  const enrol = async (email, password) => {
    const admin = await app.enrolAdmin(email, password);
    secrets[email] = admin.secret;
    return admin.token;
  };
  const owner = await enrol(OWNER.email, OWNER.password);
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
  for (const role of ROLES) await enrol(emailFor(role), PASSWORD);

  const workers = [];
  for (const [index, name] of ["Meena Devi", "Sunita Pawar", "Kavita Nair"].entries()) {
    const worker = await app.worker(name, owner);
    if (index === 2) await upload("/experts/me/documents/pan", worker.token);
    workers.push(worker);
  }

  const customers = [];
  for (const name of ["Asha Rao", "Priya Shah", "Neha Kulkarni"]) customers.push(await app.customer(name));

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
