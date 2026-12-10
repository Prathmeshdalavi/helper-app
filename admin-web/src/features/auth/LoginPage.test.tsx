import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderApp } from "@/test/render";
import { fakeServer } from "@/test/server";
import { LoginPage } from "./LoginPage";
import { useSession } from "./store";
import { renderHook } from "@testing-library/react";
import { IDLE_LIMIT_MS, useIdleTimeout } from "./useIdleTimeout";

let server: ReturnType<typeof fakeServer>;
beforeEach(() => useSession.setState({ status: "signedOut", token: null, me: null, endedBecause: null }));
afterEach(() => {
  server?.restore();
  vi.useRealTimers();
});

async function enterPassword() {
  await userEvent.type(screen.getByLabelText("Email"), "ops@example.test");
  await userEvent.type(screen.getByLabelText("Password"), "a long password");
  await userEvent.click(screen.getByRole("button", { name: "Sign in" }));
}

describe("sign in with a second step", () => {
  it("asks for the authenticator code, then signs in", async () => {
    server = fakeServer((call) => {
      if (call.url === "/admin/me") return { data: { id: "1", role: "OPERATIONS", permissions: [] } };
      const body = call.body as { code?: string };
      return body.code
        ? { data: { accessToken: "t" } }
        : { status: 401, error: { code: "UNAUTHORIZED", message: "Enter your authenticator code" } };
    });
    renderApp(<LoginPage />);
    await enterPassword();
    await userEvent.type(await screen.findByLabelText("Six digit code"), "123456");
    await userEvent.click(screen.getByRole("button", { name: "Verify" }));
    await waitFor(() => expect(useSession.getState().status).toBe("signedIn"));
    expect(server.calls.filter((c) => c.url === "/auth/admin/login")[1].body).toEqual({
      email: "ops@example.test",
      password: "a long password",
      code: "123456",
    });
  });

  it("shows the setup key on first sign in and stays signed out", async () => {
    server = fakeServer(() => ({ data: { mfaSetupRequired: true, secret: "JBSWY3DPEHPK3PXP" } }));
    renderApp(<LoginPage />);
    await enterPassword();
    expect(await screen.findByText("JBSWY3DPEHPK3PXP")).toBeInTheDocument();
    expect(useSession.getState().status).toBe("signedOut");
  });

  it("shows why a sign in failed", async () => {
    server = fakeServer(() => ({ status: 401, error: { code: "UNAUTHORIZED", message: "Wrong email, password or code" } }));
    renderApp(<LoginPage />);
    await enterPassword();
    expect(await screen.findByText("Wrong email, password or code")).toBeInTheDocument();
  });
});

describe("inactivity timeout", () => {
  it("fires after fifteen idle minutes and not before", () => {
    vi.useFakeTimers();
    const idle = vi.fn();
    renderHook(() => useIdleTimeout(idle));
    vi.advanceTimersByTime(IDLE_LIMIT_MS - 20000);
    expect(idle).not.toHaveBeenCalled();
    vi.advanceTimersByTime(30000);
    expect(idle).toHaveBeenCalled();
  });

  it("starts again when the administrator does something", () => {
    vi.useFakeTimers();
    const idle = vi.fn();
    renderHook(() => useIdleTimeout(idle));
    vi.advanceTimersByTime(IDLE_LIMIT_MS - 60000);
    window.dispatchEvent(new Event("keydown"));
    vi.advanceTimersByTime(IDLE_LIMIT_MS - 60000);
    expect(idle).not.toHaveBeenCalled();
  });
});
