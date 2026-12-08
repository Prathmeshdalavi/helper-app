import { QueryClientProvider } from "@tanstack/react-query";
import { App as AntApp, ConfigProvider, Spin } from "antd";
import { useEffect, useMemo } from "react";
import { RouterProvider } from "react-router-dom";
import { LoginPage } from "@/features/auth/LoginPage";
import { restoreSession } from "@/features/auth/session";
import { useSession } from "@/features/auth/store";
import { queryClient } from "./queryClient";
import { createRouter } from "./router";
import { theme } from "./theme";

function Root() {
  const status = useSession((s) => s.status);
  // Created once someone is signed in, so it opens the address that is in the bar.
  const router = useMemo(() => (status === "signedIn" ? createRouter() : null), [status]);

  useEffect(() => {
    void restoreSession();
  }, []);

  if (status === "starting") return <Spin size="large" fullscreen description="Loading" />;
  if (!router) return <LoginPage />;
  return <RouterProvider router={router} />;
}

export function App() {
  return (
    <ConfigProvider theme={theme}>
      <AntApp>
        <QueryClientProvider client={queryClient}>
          <Root />
        </QueryClientProvider>
      </AntApp>
    </ConfigProvider>
  );
}
