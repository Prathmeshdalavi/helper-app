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
});
