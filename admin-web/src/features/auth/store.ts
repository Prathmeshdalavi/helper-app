import { create } from "zustand";

export type Role =
  | "SUPER_ADMIN"
  | "OPERATIONS"
  | "FINANCE"
  | "VERIFICATION"
  | "SUPPORT"
  | "MARKETING"
  | "AUDITOR";

export interface Me {
  id: string;
  role: Role;
  permissions: string[];
}

export type SessionStatus = "starting" | "signedOut" | "signedIn";

interface SessionState {
  status: SessionStatus;
  /** Kept in memory only: a reload gets a new one from the HttpOnly cookie. */
  token: string | null;
  me: Me | null;
  endedBecause: "expired" | "idle" | null;
  /** True while signing out, when refused requests are expected and say nothing new. */
  leaving: boolean;
  setToken: (token: string) => void;
  signedIn: (me: Me) => void;
  end: (because?: "expired" | "idle") => void;
}

export const useSession = create<SessionState>((set) => ({
  status: "starting",
  token: null,
  me: null,
  endedBecause: null,
  leaving: false,
  setToken: (token) => set({ token }),
  signedIn: (me) => set({ me, status: "signedIn", endedBecause: null }),
  end: (because) =>
    set((s) =>
      because === "expired" && (s.leaving || s.status === "signedOut")
        ? s
        : { token: null, me: null, status: "signedOut", endedBecause: because ?? null, leaving: false },
    ),
}));
