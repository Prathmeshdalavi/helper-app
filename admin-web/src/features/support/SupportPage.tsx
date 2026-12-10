import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Checkbox, Form, Input, InputNumber, Table, Tabs } from "antd";
import { useState } from "react";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { when } from "@/lib/format";

interface Thread {
  customerId: string;
  name: string | null;
  lastSender: string;
  lastMessage: string;
  lastAt: string;
}

interface Message {
  id: string;
  sender: string;
  body: string;
  createdAt: string;
}

interface Resolution {
  upheld: boolean;
  resolution: string;
  refund: number;
}

function Resolve({ row }: { row: Row }) {
  const resolve = useAction((body: Resolution) => api.put(`/admin/complaints/${row.id}`, body), {
    success: "Complaint closed",
    invalidate: ["records", "dashboard"],
  });
  return (
    <FormModal<Resolution>
      trigger="Resolve"
      title="Resolve complaint"
      okText="Close complaint"
      buttonProps={{ size: "small", type: "primary" }}
      initial={{ upheld: false, refund: 0 }}
      note={<Alert type="info" showIcon className="gap-bottom" title={String(row.description)} />}
      onSubmit={(v) => resolve.mutateAsync({ ...v, refund: v.refund ?? 0 })}
    >
      <Form.Item name="upheld" valuePropName="checked">
        <Checkbox>The complaint is valid</Checkbox>
      </Form.Item>
      <Form.Item name="resolution" label="What was done" rules={[{ required: true, whitespace: true }]}>
        <Input.TextArea maxLength={500} showCount />
      </Form.Item>
      <Form.Item name="refund" label="Refund to the customer's wallet (₹)" extra="The server enforces your refund limit.">
        <InputNumber min={0} precision={0} style={{ width: "100%" }} />
      </Form.Item>
    </FormModal>
  );
}

function Conversation({ customerId }: { customerId: string }) {
  const can = useCan();
  const [form] = Form.useForm<{ body: string }>();
  const messages = useQuery({
    queryKey: ["support", customerId],
    queryFn: () => api.get<Message[]>(`/admin/support/${customerId}/messages`),
    refetchInterval: 10_000,
  });
  const reply = useAction((body: string) => api.post(`/admin/support/${customerId}/messages`, { body }), {
    invalidate: ["support"],
    onSuccess: () => form.resetFields(),
  });
  return (
    <Card
      size="small"
      title="Conversation"
      extra={can("users:read") && <Link to={`/customers/${customerId}`}>Customer profile</Link>}
    >
      <Load query={messages} empty="No messages">
        {(rows) => (
          <div className="chat">
            {rows.map((m) => (
              <div key={m.id} className={m.sender === "CUSTOMER" ? "bubble" : "bubble mine"}>
                {m.body}
                <br />
                <small>
                  {m.sender === "CUSTOMER" ? "Customer" : m.sender === "SYSTEM" ? "Automatic reply" : "Support"} ·{" "}
                  {when(m.createdAt)}
                </small>
              </div>
            ))}
          </div>
        )}
      </Load>
      {can("support:write") && (
        <Form name="support-reply" form={form} onFinish={({ body }) => reply.mutate(body.trim())}>
          <Form.Item name="body" rules={[{ required: true, whitespace: true, message: "Write a reply" }]}>
            <Input.TextArea aria-label="Reply" placeholder="Reply to the customer" maxLength={1000} rows={3} />
          </Form.Item>
          <Button type="primary" htmlType="submit" loading={reply.isPending}>
            Send reply
          </Button>
        </Form>
      )}
    </Card>
  );
}

function Conversations() {
  const [selected, setSelected] = useState<string>();
  const threads = useQuery({
    queryKey: ["support", "threads"],
    queryFn: () => api.get<Thread[]>("/admin/support/threads"),
    refetchInterval: 15_000,
  });
  return (
    <div className="two-columns">
      <Card size="small" title="Conversations">
        <Load query={threads} empty="No conversations">
          {(rows) => (
            <Table<Thread>
              size="small"
              rowKey="customerId"
              scroll={{ x: "max-content" }}
              dataSource={rows}
              columns={[
                {
                  title: "Customer",
                  render: (_, t) => (
                    <Button type="link" className="link-button" onClick={() => setSelected(t.customerId)}>
                      {t.name || "Unnamed"}
                    </Button>
                  ),
                },
                { title: "Last message", dataIndex: "lastMessage", ellipsis: true },
                { title: "At", dataIndex: "lastAt", render: (v: string) => when(v) },
              ]}
            />
          )}
        </Load>
      </Card>
      {selected && <Conversation key={selected} customerId={selected} />}
    </div>
  );
}

export function SupportPage() {
  const can = useCan();
  return (
    <Page title="Support" note="Complaints and customer chat. Ticket assignment and escalation are not available yet.">
      <Tabs
        destroyOnHidden
        items={[
          {
            key: "complaints",
            label: "Complaints",
            children: (
              <RecordTable
                name="complaints"
                hide={["id"]}
                render={{
                  bookingId: (id) =>
                    id && can("bookings:read") ? <Link to={`/bookings/${id}`}>Open booking</Link> : "—",
                }}
                actions={
                  can("support:write") ? (row) => (row.status === "OPEN" ? <Resolve row={row} /> : null) : undefined
                }
              />
            ),
          },
          { key: "chat", label: "Customer chat", children: <Conversations /> },
        ]}
      />
    </Page>
  );
}
