import { afterEach, describe, expect, it } from "vitest";
import { useSession } from "@/features/auth/store";
import { fakeServer } from "@/test/server";
import { api, ApiError, clean } from "./client";
import { fileNameFrom } from "./download";

let server: ReturnType<typeof fakeServer>;
afterEach(() => {
  server?.restore();
  useSession.setState({ status: "signedOut", token: null, me: null, endedBecause: null });
});

describe("API client", () => {
  it("sends the access token and unwraps the reply", async () => {
    useSession.setState({ token: "abc" });
    server = fakeServer(() => ({ data: { ok: 1 } }));
    await expect(api.get("/admin/me")).resolves.toEqual({ ok: 1 });
    expect(server.calls[0].headers.Authorization).toBe("Bearer abc");
  });

  it("refreshes once for parallel 401 replies and repeats the requests with the new token", async () => {
    useSession.setState({ status: "signedIn", token: "old" });
    server = fakeServer((call) => {
      if (call.url.endsWith("/auth/admin/refresh")) return { data: { accessToken: "new" } };
      return call.headers.Authorization === "Bearer new" ? { data: "fine" } : { status: 401 };
    });
    await expect(Promise.all([api.get("/admin/a"), api.get("/admin/b")])).resolves.toEqual(["fine", "fine"]);
    expect(server.calls.filter((c) => c.url.endsWith("/refresh"))).toHaveLength(1);
  });

  it("ends the session when the refresh is refused", async () => {
    useSession.setState({ status: "signedIn", token: "old" });
    server = fakeServer(() => ({ status: 401 }));
    await expect(api.get("/admin/a")).rejects.toBeInstanceOf(ApiError);
    expect(useSession.getState()).toMatchObject({ status: "signedOut", token: null, endedBecause: "expired" });
  });

  it("does not try to refresh a refused sign in", async () => {
    server = fakeServer(() => ({ status: 401, error: { code: "UNAUTHORIZED", message: "Wrong email, password or code" } }));
    await expect(api.post("/auth/admin/login", {})).rejects.toThrow("Wrong email, password or code");
    expect(server.calls).toHaveLength(1);
  });

  it.each([
    [403, "Your role does not allow this."],
    [409, "This was changed by someone else. Reload and try again."],
    [429, "Too many requests. Try again in 30 seconds."],
    [500, "The server could not complete this. Try again."],
  ])("explains a %i without a body", async (status, message) => {
    server = fakeServer(() => ({ status, raw: "", headers: { "retry-after": "30" } }));
    await expect(api.get("/admin/a")).rejects.toMatchObject({ status, message });
  });

  it("keeps the server's validation messages", async () => {
    server = fakeServer(() => ({
      status: 400,
      error: { code: "VALIDATION_ERROR", message: "Invalid request", details: { city: "Letters only" } },
    }));
    await expect(api.put("/admin/zones", {})).rejects.toMatchObject({ fields: { city: "Letters only" } });
  });

  it("leaves empty filters out of the address", () => {
    expect(clean({ q: "", status: undefined, page: 0, online: "false" })).toEqual({ page: 0, online: "false" });
  });

  it("takes the download name from the header, never a path", () => {
    expect(fileNameFrom('attachment; filename="bookings.csv"', "x.csv")).toBe("bookings.csv");
    expect(fileNameFrom('attachment; filename="../../evil.csv"', "x.csv")).toBe("evil.csv");
    expect(fileNameFrom(undefined, "x.csv")).toBe("x.csv");
  });
});
