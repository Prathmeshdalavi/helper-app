import { QueryClientProvider } from "@tanstack/react-query";
import { App as AntApp, Button, ConfigProvider, Result, Spin } from "antd";
import { useEffect } from "react";
import { LoginPage } from "@/features/auth/LoginPage";
import { restoreSession } from "@/features/auth/session";
import { useSession } from "@/features/auth/store";
import { useChunk } from "@/hooks/useChunk";
import { loadSignedIn } from "./loadSignedIn";
import { queryClient } from "./queryClient";
import { theme } from "./theme";

const loading = <Spin size="large" fullscreen description="Loading" />;

function Dashboard() {
  const chunk = useChunk(loadSignedIn);
  if (!chunk) return loading;
  // A download can fail on a bad connection, or because a newer release has replaced the file.
  if (chunk === "failed") {
    return (
      <Result
        status="error"
        title="The dashboard could not be loaded"
        extra={<Button onClick={() => window.location.reload()}>Reload</Button>}
      />
    );
  }
  return <chunk.default />;
}

function Root() {
  const status = useSession((s) => s.status);
  useEffect(() => {
    void restoreSession();
  }, []);

  if (status === "starting") return loading;
  if (status !== "signedIn") return <LoginPage />;
  return <Dashboard />;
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
