import { useQuery } from "@tanstack/react-query";
import { Button, Card, Form, Input, Table } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { Load, Page } from "@/components/Page";
import { useAction } from "@/hooks/useAction";
import { when } from "@/lib/format";
import { PASSWORD_RULE } from "./AdminsPage";

interface Session {
  id: string;
  createdAt: string;
  lastSeenAt: string;
  expiresAt: string;
}

export function AccountPage() {
  const [form] = Form.useForm<{ currentPassword: string; newPassword: string }>();
  const sessions = useQuery({ queryKey: ["my-sessions"], queryFn: () => api.get<Session[]>("/admin/me/sessions") });
  const change = useAction(
    (body: { currentPassword: string; newPassword: string }) => api.post("/admin/me/password", body),
    { success: "Password changed", invalidate: ["my-sessions"], onSuccess: () => form.resetFields() },
  );
  const end = useAction((id: string) => api.delete(`/admin/me/sessions/${id}`), {
    success: "Session ended",
    invalidate: ["my-sessions"],
  });

  return (
    <Page title="My account">
      <div className="two-columns">
        <Card size="small" title="Change password">
          <Form name="password-change" form={form} layout="vertical" onFinish={(v) => change.mutate(v)}>
            <Form.Item name="currentPassword" label="Current password" rules={[{ required: true }]}>
              <Input.Password autoComplete="current-password" />
            </Form.Item>
            <Form.Item name="newPassword" label="New password" rules={PASSWORD_RULE}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
            <Button type="primary" htmlType="submit" loading={change.isPending}>
              Change password
            </Button>
          </Form>
        </Card>
        <Card size="small" title="Where you are signed in">
          <Load query={sessions} empty="No sessions">
            {(rows) => (
              <Table<Session>
                size="small"
                rowKey="id"
                scroll={{ x: "max-content" }}
                dataSource={rows}
                columns={[
                  { title: "Signed in", dataIndex: "createdAt", render: (v: string) => when(v) },
                  { title: "Last used", dataIndex: "lastSeenAt", render: (v: string) => when(v) },
                  {
                    title: "Action",
                    render: (_, s) => (
                      <ConfirmButton
                        size="small"
                        title="End this session?"
                        description="If it is the one you are using now, you will be signed out."
                        onConfirm={() => end.mutateAsync(s.id)}
                      >
                        End
                      </ConfirmButton>
                    ),
                  },
                ]}
              />
            )}
          </Load>
        </Card>
      </div>
    </Page>
  );
}
