import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { SECURITY_HEADERS } from "../security-headers";

const nginx = readFileSync("nginx.conf.template", "utf8");

describe("production server", () => {
  it.each(Object.entries(SECURITY_HEADERS))("sends %s as the tests assume", (name, value) => {
    const sent = name === "Content-Security-Policy" ? `add_header ${name} "${value}" always;` : `add_header ${name} ${value} always;`;
    expect(nginx).toContain(sent);
  });

  it("forwards the API on the same origin", () => {
    expect(nginx).toMatch(/location \/api\/ \{\s*proxy_pass \$\{API_UPSTREAM\};/);
  });

  // Without both, a backend that trusts forwarded headers refuses the dashboard as another origin.
  it("tells the backend the host and port the browser used", () => {
    expect(nginx).toContain("proxy_set_header Host $http_host;");
    expect(nginx).toContain("proxy_set_header X-Forwarded-Port $forwarded_port;");
  });

  it("keeps the security headers on every location", () => {
    // A location with its own add_header would drop the ones declared above it.
    // Server-level directives are indented by two spaces, anything inside a location by more.
    const declared = nginx.split("\n").filter((line) => line.trim().startsWith("add_header "));
    expect(declared).toHaveLength(Object.keys(SECURITY_HEADERS).length);
    for (const line of declared) expect(line.startsWith("  add_header ")).toBe(true);
  });
});
