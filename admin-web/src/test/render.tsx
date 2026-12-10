import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import { App, ConfigProvider } from "antd";
import type { ReactElement } from "react";
import { MemoryRouter } from "react-router-dom";
import { useSession, type Role } from "@/features/auth/store";

export function signedInAs(role: Role, permissions: string[], id = "me-1") {
  useSession.setState({ status: "signedIn", token: "token", me: { id, role, permissions }, endedBecause: null });
}

export function renderApp(element: ReactElement, path = "/") {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <ConfigProvider theme={{ token: { motion: false } }}>
      <App>
        <QueryClientProvider client={client}>
          <MemoryRouter initialEntries={[path]}>{element}</MemoryRouter>
        </QueryClientProvider>
      </App>
    </ConfigProvider>,
  );
}
