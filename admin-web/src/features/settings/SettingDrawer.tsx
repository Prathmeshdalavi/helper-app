import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Descriptions, Divider, Drawer, Form, Input, Select, Space, Table, Tag } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { Load } from "@/components/Page";
import { useAction } from "@/hooks/useAction";
import { label, when } from "@/lib/format";
import { readable, STATUS_TEXT, type Scope, type Setting, type Version } from "./api";
import { ScopePicker } from "./ScopePicker";
import { VersionActions } from "./VersionActions";

interface Proposal {
  value?: string;
  effectiveFrom?: string;
  reason: string;
}

interface ChangePreview {
  currentValue: string | null;
  proposedValue: string | null;
  effectiveFrom: string;
  valid: boolean;
  problem: string | null;
  needsSecondApprover: boolean;
  needsAppsReady: boolean;
  statusNote: string | null;
}

export function SettingDrawer({ setting, onClose }: { setting: Setting | null; onClose: () => void }) {
  return (
    <Drawer open={!!setting} onClose={onClose} title={setting?.key} size={720} destroyOnHidden>
      {setting && <Detail key={setting.key} setting={setting} />}
    </Drawer>
  );
}

function ValueInput({ setting, ...input }: { setting: Setting; value?: string; onChange?: (v: string) => void; id?: string }) {
  if (setting.type === "boolean") {
    return <Select {...input} options={[{ value: "true", label: "On (true)" }, { value: "false", label: "Off (false)" }]} />;
  }
  if (setting.type === "choice") {
    return (
      <Select
        {...input}
        options={setting.rule.split(",").map((v) => ({ value: v.trim(), label: v.trim() }))}
      />
    );
  }
  return (
    <Input
      {...input}
      inputMode={setting.type === "integer" ? "numeric" : "text"}
      onChange={(e) => input.onChange?.(e.target.value)}
      maxLength={500}
    />
  );
}

function Detail({ setting }: { setting: Setting }) {
  const [scope, setScope] = useState<Scope>({});
  const [preview, setPreview] = useState<ChangePreview | null>(null);
  const [form] = Form.useForm<Proposal>();
  const effective = useQuery({
    queryKey: ["config", "setting", setting.key, scope],
    queryFn: () => api.get<Setting>(`/admin/config/settings/${setting.key}`, { ...scope }),
  });
  const history = useQuery({
    queryKey: ["config", "history", setting.key, scope],
    queryFn: () => api.get<Version[]>(`/admin/config/settings/${setting.key}/history`, { ...scope }),
  });

  const proposal = (values: Proposal) => ({
    key: setting.key,
    scope,
    value: values.value?.trim() ?? "",
    effectiveFrom: values.effectiveFrom ? new Date(values.effectiveFrom).toISOString() : null,
    reason: values.reason.trim(),
  });
  const check = useAction((values: Proposal) => api.post<ChangePreview>("/admin/config/preview", proposal(values)), {
    onSuccess: (result) => setPreview(result),
  });
  const draft = useAction((values: Proposal) => api.post("/admin/config/drafts", proposal(values)), {
    success: "Draft saved. Submit it below to send it for approval.",
    invalidate: ["config", "records"],
    onSuccess: () => {
      form.resetFields();
      setPreview(null);
    },
  });
  const status = STATUS_TEXT[setting.status];

  return (
    <>
      <Alert
        showIcon
        className="gap-bottom"
        type={setting.status === "FULL" ? "success" : "warning"}
        title={`${status.text}. ${status.help}`}
        description={setting.statusNote}
      />
      <ScopePicker
        allowed={setting.scopes}
        value={scope}
        onChange={(next) => {
          setScope(next);
          setPreview(null);
        }}
      />
      <Load query={effective} isEmpty={() => false}>
        {(current) => (
          <Descriptions
            column={1}
            size="small"
            className="gap-bottom"
            items={[
              { key: "value", label: "Value in effect here", children: <strong>{readable(setting.key, current.value)}</strong> },
              { key: "version", label: "From", children: current.version ? `Approved change, version ${current.version}` : "Built-in default or a wider scope" },
              { key: "shipped", label: "Built-in default", children: readable(setting.key, setting.shippedValue) },
              { key: "rule", label: "Allowed", children: setting.rule },
              {
                key: "approval",
                label: "Approval",
                children: setting.needsSecondApprover
                  ? "A second administrator must approve"
                  : "The proposer may approve",
              },
            ]}
          />
        )}
      </Load>

      {setting.canPropose && (
        <>
          <Divider titlePlacement="start">Propose a change</Divider>
          <Form<Proposal>
            name="proposal"
            form={form}
            layout="vertical"
            onValuesChange={() => setPreview(null)}
            onFinish={(values) => draft.mutate(values)}
          >
            <Form.Item
              name="value"
              label="New value"
              extra={setting.key.endsWith("paise") ? "Enter paise: 100 paise = ₹1." : setting.rule}
              rules={[{ required: setting.type !== "list" && setting.type !== "text", message: "Enter a value" }]}
            >
              <ValueInput setting={setting} />
            </Form.Item>
            <Form.Item name="effectiveFrom" label="Start at (leave empty to start when approved)">
              <Input type="datetime-local" />
            </Form.Item>
            <Form.Item name="reason" label="Reason for the change" rules={[{ required: true, whitespace: true }]}>
              <Input.TextArea maxLength={300} showCount />
            </Form.Item>
            {preview && (
              <Alert
                showIcon
                className="gap-bottom"
                type={preview.valid ? "info" : "error"}
                title={
                  preview.valid
                    ? `${readable(setting.key, preview.currentValue)} → ${readable(setting.key, preview.proposedValue)}`
                    : preview.problem
                }
                description={
                  preview.valid ? (
                    <Space wrap>
                      <span>Starts: {when(preview.effectiveFrom)}</span>
                      {preview.needsSecondApprover && <Tag color="gold">Needs a second approver</Tag>}
                      {preview.needsAppsReady && <Tag color="red">Apps must be ready</Tag>}
                    </Space>
                  ) : undefined
                }
              />
            )}
            <Space>
              <Button
                loading={check.isPending}
                onClick={() => void form.validateFields().then((v) => check.mutate(v)).catch(() => undefined)}
              >
                Preview change
              </Button>
              <Button type="primary" htmlType="submit" loading={draft.isPending}>
                Save draft
              </Button>
            </Space>
          </Form>
        </>
      )}

      <Divider titlePlacement="start">History at this scope</Divider>
      <Load query={history} empty="No changes have been made at this scope">
        {(rows) => (
          <Table<Version>
            size="small"
            scroll={{ x: "max-content" }}
            rowKey="id"
            dataSource={rows}
            expandable={{
              expandedRowRender: (v) => (
                <>
                  <div>Reason: {v.reason}</div>
                  {v.note && <div>Decision note: {v.note}</div>}
                  {v.rollbackOf && <div>This is a rollback.</div>}
                </>
              ),
            }}
            columns={[
              { title: "Version", dataIndex: "version" },
              { title: "State", dataIndex: "state", render: (s: string) => <StatusTag value={s} /> },
              { title: "Value", dataIndex: "newValue", render: (v: string | null) => (v === null ? "Override removed" : readable(setting.key, v)) },
              { title: "Starts", dataIndex: "effectiveFrom", render: (v: string | null) => when(v) },
              { title: label("createdAt"), dataIndex: "createdAt", render: (v: string) => when(v) },
              { title: "Actions", render: (_, v) => <VersionActions setting={setting} version={v} /> },
            ]}
          />
        )}
      </Load>
    </>
  );
}
