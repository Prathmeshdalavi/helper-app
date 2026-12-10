import { useQuery } from "@tanstack/react-query";
import { Alert, Form, Input, Select, Table, Tabs, Tag } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { useSession, type Role } from "@/features/auth/store";
import { useAction } from "@/hooks/useAction";
import { label } from "@/lib/format";

const ROLES: Role[] = ["SUPER_ADMIN", "OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"];
const roleOptions = ROLES.map((value) => ({ value, label: label(value) }));
export const PASSWORD_RULE = [{ required: true, min: 12, max: 128, message: "At least 12 characters" }];

function AccountActions({ row }: { row: Row }) {
  const id = String(row.id);
  const email = String(row.email);
  const options = { invalidate: ["records"] };
  const access = useAction((body: { role?: Role; active?: boolean }) => api.put(`/admin/accounts/${id}`, body), {
    ...options,
    success: "Access changed",
  });
  const reset = useAction(
    (password: string) => api.post(`/admin/accounts/${id}/reset-credentials`, { password }),
    { ...options, success: "Credentials reset. They must set up a new authenticator at next sign in." },
  );
  const revoke = useAction(() => api.delete(`/admin/accounts/${id}/sessions`), {
    ...options,
    success: "Signed out everywhere",
  });

  return (
    <>
      <FormModal<{ role: Role }>
        trigger="Change role"
        title={`Role of ${email}`}
        buttonProps={{ size: "small" }}
        initial={{ role: row.role as Role }}
        onSubmit={({ role }) => access.mutateAsync({ role })}
      >
        <Form.Item name="role" label="Role">
          <Select options={roleOptions} />
        </Form.Item>
      </FormModal>
      <ConfirmButton
        size="small"
        danger={Boolean(row.active)}
        title={`${row.active ? "Disable" : "Enable"} ${email}?`}
        onConfirm={() => access.mutateAsync({ active: !row.active })}
      >
        {row.active ? "Disable" : "Enable"}
      </ConfirmButton>
      <FormModal<{ password: string }>
        trigger="Reset credentials"
        title={`Reset ${email}`}
        okText="Reset"
        buttonProps={{ size: "small" }}
        note={
          <Alert
            type="warning"
            showIcon
            className="gap-bottom"
            title="Sets a temporary password, removes the authenticator and blocks approvals for 24 hours."
          />
        }
        onSubmit={({ password }) => reset.mutateAsync(password)}
      >
        <Form.Item name="password" label="Temporary password" rules={PASSWORD_RULE}>
          <Input.Password autoComplete="new-password" />
        </Form.Item>
      </FormModal>
      <ConfirmButton size="small" title={`Sign ${email} out everywhere?`} onConfirm={() => revoke.mutateAsync(undefined)}>
        Revoke sessions
      </ConfirmButton>
    </>
  );
}

function RoleMatrix() {
  const matrix = useQuery({
    queryKey: ["roles"],
    queryFn: () => api.get<Record<string, string[]>>("/admin/accounts/roles"),
  });
  return (
    <Load query={matrix} isEmpty={() => false}>
      {(data) => {
        const areas = [...new Set(Object.values(data).flat().map((p) => p.split(":")[0]))].sort();
        return (
          <Table
            size="small"
            pagination={false}
            scroll={{ x: "max-content" }}
            rowKey="area"
            dataSource={areas.map((area) => ({ area }))}
            columns={[
              { title: "Area", dataIndex: "area", fixed: "left", render: (a: string) => label(a) },
              ...ROLES.map((role) => ({
                key: role,
                title: label(role),
                render: (_: unknown, { area }: { area: string }) =>
                  data[role]?.includes(`${area}:write`) ? (
                    <Tag color="purple">Change</Tag>
                  ) : data[role]?.includes(`${area}:read`) ? (
                    <Tag>View</Tag>
                  ) : (
                    "—"
                  ),
              })),
            ]}
          />
        );
      }}
    </Load>
  );
}

export function AdminsPage() {
  const superAdmin = useSession((s) => s.me?.role === "SUPER_ADMIN");
  const me = useSession((s) => s.me?.id);
  const create = useAction(
    (body: { email: string; phone: string; password: string; role: Role }) => api.post("/admin/accounts", body),
    { success: "Administrator created", invalidate: ["records"] },
  );

  return (
    <Page
      title="Admin accounts"
      actions={
        superAdmin && (
          <FormModal<{ email: string; phone: string; password: string; role: Role }>
            trigger="Add administrator"
            title="Add administrator"
            okText="Create"
            buttonProps={{ type: "primary" }}
            note={
              <Alert
                type="info"
                showIcon
                className="gap-bottom"
                title="They set up an authenticator at first sign in and cannot approve changes for 24 hours."
              />
            }
            onSubmit={(v) => create.mutateAsync(v)}
          >
            <Form.Item name="email" label="Email" rules={[{ required: true, type: "email" }]}>
              <Input autoComplete="off" />
            </Form.Item>
            <Form.Item
              name="phone"
              label="Mobile number"
              rules={[{ required: true, pattern: /^[6-9]\d{9}$/, message: "10 digit mobile number" }]}
            >
              <Input inputMode="numeric" maxLength={10} autoComplete="off" />
            </Form.Item>
            <Form.Item name="password" label="Temporary password" rules={PASSWORD_RULE}>
              <Input.Password autoComplete="new-password" />
            </Form.Item>
            <Form.Item name="role" label="Role" rules={[{ required: true }]}>
              <Select options={roleOptions} />
            </Form.Item>
          </FormModal>
        )
      }
    >
      <Tabs
        destroyOnHidden
        items={[
          {
            key: "accounts",
            label: "Accounts",
            children: (
              <RecordTable
                name="admins"
                hide={["id"]}
                actions={
                  superAdmin
                    ? (row) => (row.id === me ? <Tag>You</Tag> : <AccountActions row={row} />)
                    : undefined
                }
              />
            ),
          },
          { key: "roles", label: "What each role can do", children: <RoleMatrix /> },
        ]}
      />
    </Page>
  );
}
