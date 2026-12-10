import { api, refreshSession } from "@/api/client";
import { queryClient } from "@/app/queryClient";
import { useSession, type Me } from "./store";

export interface LoginReply {
  accessToken?: string;
  mfaSetupRequired?: boolean;
  secret?: string;
  otpauthUrl?: string;
}

async function loadMe() {
  useSession.getState().signedIn(await api.get<Me>("/admin/me"));
}

export async function signIn(email: string, password: string, code?: string): Promise<LoginReply> {
  const reply = await api.post<LoginReply>("/auth/admin/login", { email, password, code });
  if (reply.accessToken) {
    queryClient.clear();
    useSession.getState().setToken(reply.accessToken);
    await loadMe();
  }
  return reply;
}

/** On page load: continue the session held in the refresh cookie, if there is one. */
export async function restoreSession(): Promise<void> {
  try {
    if (await refreshSession()) {
      await loadMe();
      return;
    }
  } catch {
    // Treated the same as having no session.
  }
  useSession.getState().end();
}

export async function signOut(because?: "idle"): Promise<void> {
  useSession.setState({ leaving: true });
  try {
    await api.post("/auth/admin/logout");
  } catch {
    // The local session is dropped whatever the server said.
  }
  queryClient.clear();
  useSession.getState().end(because);
}
