import { LockOutlined, MailOutlined, SafetyOutlined } from "@ant-design/icons";
import { Alert, Button, Card, Form, Input, Typography } from "antd";
import { useEffect, useState } from "react";
import { ApiError } from "@/api/client";
import { loadSignedIn } from "@/app/loadSignedIn";
import { signIn, type LoginReply } from "./session";
import { useSession } from "./store";

type Step = "password" | "code" | "setup";

export function LoginPage() {
  const endedBecause = useSession((s) => s.endedBecause);
  const [step, setStep] = useState<Step>("password");
  const [setup, setSetup] = useState<LoginReply | null>(null);
  const [credentials, setCredentials] = useState({ email: "", password: "" });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // The password was accepted: fetch the rest of the dashboard while the code is being typed.
  useEffect(() => {
    if (step !== "password") loadSignedIn().catch(() => undefined);
  }, [step]);

  async function submit(values: { email?: string; password?: string; code?: string }) {
    const email = values.email ?? credentials.email;
    const password = values.password ?? credentials.password;
    setBusy(true);
    setError(null);
    try {
      const reply = await signIn(email, password, values.code?.trim() || undefined);
      if (!reply.accessToken) {
        setCredentials({ email, password });
        if (reply.mfaSetupRequired) {
          setSetup(reply);
          setStep("setup");
        } else {
          setStep("code");
        }
      }
    } catch (e) {
      // The password was right and this account already has an authenticator: ask for the code.
      if (e instanceof ApiError && e.status === 401 && e.message === "Enter your authenticator code") {
        setCredentials({ email, password });
        setStep("code");
        return;
      }
      setError(e instanceof ApiError ? e.message : "Sign in failed.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="login">
      <Card className="login-card">
        <Typography.Title level={2} className="login-title">
          HerCare Admin
        </Typography.Title>
        {endedBecause && (
          <Alert
            type="info"
            showIcon
            className="gap-bottom"
            title={
              endedBecause === "idle"
                ? "You were signed out after 15 minutes of inactivity."
                : "Your session ended. Sign in again."
            }
          />
        )}
        {error && <Alert type="error" showIcon className="gap-bottom" title={error} />}

        {step === "password" && (
          <Form key="password" name="sign-in" layout="vertical" onFinish={submit} requiredMark={false}>
            <Form.Item name="email" label="Email" rules={[{ required: true, message: "Enter your email" }]}>
              <Input prefix={<MailOutlined />} type="email" autoComplete="username" autoFocus />
            </Form.Item>
            <Form.Item
              name="password"
              label="Password"
              rules={[{ required: true, message: "Enter your password" }]}
            >
              <Input.Password prefix={<LockOutlined />} autoComplete="current-password" />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={busy}>
              Sign in
            </Button>
          </Form>
        )}

        {step !== "password" && (
          <Form key="code" name="second-step" layout="vertical" onFinish={submit} requiredMark={false}>
            {step === "setup" && setup?.secret && (
              <Alert
                type="warning"
                showIcon
                className="gap-bottom"
                title="Set up two-step verification"
                description={
                  <>
                    Add this key to an authenticator app, then enter the six digit code it shows. The key is
                    shown only now.
                    <Typography.Paragraph copyable className="secret">
                      {setup.secret}
                    </Typography.Paragraph>
                    {setup.otpauthUrl && <a href={setup.otpauthUrl}>Open in an authenticator app</a>}
                  </>
                }
              />
            )}
            <Form.Item
              name="code"
              label="Six digit code"
              rules={[{ required: true, pattern: /^\d{6}$/, message: "Enter the six digit code" }]}
            >
              <Input
                prefix={<SafetyOutlined />}
                inputMode="numeric"
                autoComplete="one-time-code"
                maxLength={6}
                autoFocus
              />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={busy}>
              Verify
            </Button>
            <Button
              type="link"
              block
              onClick={() => {
                setStep("password");
                setError(null);
                setSetup(null);
              }}
            >
              Use a different account
            </Button>
          </Form>
        )}
      </Card>
    </main>
  );
}
