import { useQuery } from "@tanstack/react-query";
import { Alert, Card, Descriptions, Form, Input, Space, Table, Tabs, Timeline } from "antd";
import { Link, useParams } from "react-router-dom";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { SecureImage } from "@/components/SecureImage";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { label, money, paise, when } from "@/lib/format";

interface Booking {
  id: string;
  code: string;
  kind: string;
  status: string;
  serviceTitle: string;
  minutes: number;
  extraMinutes: number;
  startAt: string;
  total: number;
  customerId: string;
  expertId: string | null;
  history: { status: string; at: string }[];
}

interface BookingMoney {
  price: Record<string, number | string>;
  configVersions: unknown[];
  /** Sent only once a worker is assigned, because it depends on their pay. */
  revenue?: Record<string, number>;
}

interface Candidate {
  expertId: string;
  code: string;
  name: string;
  distanceKm: number | null;
  etaMinutes: number | null;
  etaSimulated: boolean;
  score: number;
}

const FINISHED = ["COMPLETED", "CANCELLED"];

function Amounts({ values }: { values: Record<string, number | string> }) {
  return (
    <Descriptions
      size="small"
      column={1}
      items={Object.entries(values).map(([key, value]) => ({
        key,
        label: label(key.replace(/(Paise|Bp)$/, "")),
        children: key.endsWith("Paise")
          ? paise(Number(value))
          : key.endsWith("Bp")
            ? `${Number(value) / 100}%`
            : label(String(value)),
      }))}
    />
  );
}

function Assign({ bookingId }: { bookingId: string }) {
  const candidates = useQuery({
    queryKey: ["candidates", bookingId],
    queryFn: () => api.get<Candidate[]>(`/admin/bookings/${bookingId}/candidates`),
  });
  const assign = useAction(
    (expertId: string) => api.post(`/admin/bookings/${bookingId}/assign`, { expertId }),
    { success: "Worker assigned", invalidate: ["booking", "candidates", "records", "dashboard"] },
  );
  return (
    <Card size="small" title="Assign a worker">
      <Load query={candidates} empty="No online worker can take this booking right now">
        {(rows) => (
          <Table<Candidate>
            size="small"
            scroll={{ x: "max-content" }}
            rowKey="expertId"
            dataSource={rows}
            columns={[
              { title: "Worker", render: (_, c) => `${c.name || "Unnamed"} (${c.code})` },
              {
                title: "Distance",
                render: (_, c) => (c.distanceKm === null ? "—" : `${c.distanceKm} km`),
              },
              {
                title: "Arrival",
                render: (_, c) =>
                  c.etaMinutes === null ? "—" : `${c.etaMinutes} min${c.etaSimulated ? " (estimate)" : ""}`,
              },
              { title: "Match score", dataIndex: "score" },
              {
                title: "Action",
                render: (_, c) => (
                  <ConfirmButton
                    size="small"
                    title={`Assign ${c.name || c.code} to this booking?`}
                    onConfirm={() => assign.mutateAsync(c.expertId)}
                  >
                    Assign
                  </ConfirmButton>
                ),
              },
            ]}
          />
        )}
      </Load>
    </Card>
  );
}

export function BookingPage() {
  const { id = "" } = useParams();
  const can = useCan();
  const booking = useQuery({
    queryKey: ["booking", id],
    queryFn: () => api.get<Booking>(`/admin/bookings/${id}`),
    refetchInterval: 30_000,
  });
  const amounts = useQuery({
    queryKey: ["booking", id, "money"],
    queryFn: () => api.get<BookingMoney>(`/admin/bookings/${id}/money`),
  });
  const cancel = useAction((reason: string) => api.post(`/admin/bookings/${id}/cancel`, { reason }), {
    success: "Booking cancelled",
    invalidate: ["booking", "records", "dashboard"],
  });

  const related = [
    { key: "payments", record: "payments", permission: can("finance:read") },
    { key: "refunds", record: "refunds", permission: can("finance:read") },
    { key: "complaints", record: "complaints", permission: can("support:read") },
    { key: "incidents", record: "incidents", permission: can("safety:read") },
  ].filter((t) => t.permission);

  return (
    <Load query={booking} isEmpty={() => false}>
      {(b) => (
        <Page
          title={`Booking ${b.code}`}
          actions={
            can("bookings:write") &&
            !FINISHED.includes(b.status) && (
              <FormModal<{ reason: string }>
                trigger="Cancel booking"
                title={`Cancel booking ${b.code}?`}
                okText="Cancel booking"
                buttonProps={{ danger: true }}
                note={
                  <Alert
                    type="warning"
                    showIcon
                    className="gap-bottom"
                    title="Refunds and fees follow the cancellation rules on the server."
                  />
                }
                onSubmit={({ reason }) => cancel.mutateAsync(reason)}
              >
                <Form.Item name="reason" label="Reason" rules={[{ required: true }]}>
                  <Input.TextArea maxLength={200} showCount />
                </Form.Item>
              </FormModal>
            )
          }
        >
          <div className="stack">
            <Card size="small">
              <Descriptions
                column={{ xs: 1, sm: 2, lg: 3 }}
                items={[
                  { key: "status", label: "Status", children: <StatusTag value={b.status} /> },
                  { key: "kind", label: "Kind", children: label(b.kind) },
                  { key: "service", label: "Service", children: b.serviceTitle },
                  { key: "start", label: "Start", children: when(b.startAt) },
                  {
                    key: "duration",
                    label: "Duration",
                    children: `${b.minutes} min${b.extraMinutes ? ` + ${b.extraMinutes} min extension` : ""}`,
                  },
                  { key: "total", label: "Customer total", children: money(b.total) },
                  {
                    key: "customer",
                    label: "Customer",
                    children: can("users:read") ? <Link to={`/customers/${b.customerId}`}>Open profile</Link> : "—",
                  },
                  {
                    key: "worker",
                    label: "Worker",
                    children: !b.expertId ? (
                      "Not assigned"
                    ) : can("experts:read") ? (
                      <Link to={`/workers/${b.expertId}`}>Open profile</Link>
                    ) : (
                      "Assigned"
                    ),
                  },
                ]}
              />
              {can("bookings:read") && b.status !== "PENDING_PAYMENT" && b.expertId && (
                <Space>
                  <SecureImage url={`/admin/bookings/${id}/photos/before`} label="Photo before work" />
                  <SecureImage url={`/admin/bookings/${id}/photos/after`} label="Photo after work" />
                </Space>
              )}
            </Card>

            {can("bookings:write") && b.status === "CONFIRMED" && <Assign bookingId={id} />}

            <div className="two-columns">
              <Card size="small" title="Timeline">
                <Timeline
                  items={b.history.map((h) => ({
                    key: `${h.status}-${h.at}`,
                    content: `${label(h.status)} — ${when(h.at)}`,
                  }))}
                />
              </Card>
              <Card size="small" title="Price and revenue split">
                <Load query={amounts} isEmpty={() => false}>
                  {(m) => (
                    <>
                      <Amounts values={m.price} />
                      {m.revenue ? <Amounts values={m.revenue} /> : "The revenue split appears once a worker is assigned."}
                    </>
                  )}
                </Load>
              </Card>
            </div>

            <Alert
              type="info"
              showIcon
              title="Rescheduling, extending and moving an assigned booking to another worker are not available to administrators in the backend yet."
              description="Customers reschedule and extend from their app. A booking can be assigned by hand only while it is waiting for a worker."
            />

            <Tabs
              destroyOnHidden
              items={related.map((t) => ({
                key: t.key,
                label: label(t.key),
                children: <RecordTable name={t.record} fixed={{ bookingId: id }} hide={["id", "bookingId"]} />,
              }))}
            />
          </div>
        </Page>
      )}
    </Load>
  );
}
