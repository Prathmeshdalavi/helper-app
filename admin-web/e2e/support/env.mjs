// Settings of the end-to-end tests. They only ever run against a local backend with a throwaway
// database; the passwords below exist nowhere else.
import { execFileSync } from "node:child_process";

export const API = process.env.E2E_API ?? "http://127.0.0.1:8090/api/v1";
export const DB = process.env.E2E_DB ?? "hercare_admin_dev_test";
export const PASSWORD = "E2e-only-Passw0rd!";
export const OWNER = { email: "owner@e2e.test", password: "E2e-only-Owner-1!", phone: "9000000001" };
export const ROLES = [
  "SUPER_ADMIN",
  "OPERATIONS",
  "FINANCE",
  "VERIFICATION",
  "SUPPORT",
  "MARKETING",
  "AUDITOR",
];
export const emailFor = (role) => `${role.toLowerCase().replace("_", "")}@e2e.test`;

if (!/(test|e2e)/i.test(DB) || !/^https?:\/\/(127\.0\.0\.1|localhost)[:/]/.test(API)) {
  throw new Error("End-to-end tests only run against a local test database");
}

export function sql(statement) {
  return execFileSync(
    process.env.E2E_PSQL ?? "psql",
    [
      "-h", process.env.E2E_PGHOST ?? "127.0.0.1",
      "-p", process.env.E2E_PGPORT ?? "5434",
      "-U", process.env.E2E_PGUSER ?? "hercare",
      "-d", DB,
      "-v", "ON_ERROR_STOP=1",
      "-Atc", statement,
    ],
    { encoding: "utf8" },
  ).trim();
}
