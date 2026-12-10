import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Form, Input, Modal, Space, Table, Tabs, Tag } from "antd";
import { useState } from "react";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { cell, StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { SecureImage } from "@/components/SecureImage";
import { useCan } from "@/features/auth/permissions";
import { SettingsTable } from "@/features/settings/SettingsTable";
import { useAction } from "@/hooks/useAction";
import { label, when } from "@/lib/format";

interface SafetyEvent {
  id: string;
  expertId: string;
  code: string;
  name: string;
  phone: string;
  kind: string;
  reason: string | null;
  bookingId: string | null;
  latitude: number | null;
  longitude: number | null;
  createdAt: string;
  acknowledgedAt: string | null;
  escalatedAt: string | null;
  escalationNote: string | null;
  /** The server decides this from the acknowledgement time limit. */
  overdue: boolean;
}

interface Contacts {
  subject: "expert" | "customer";
  name: string | null;
  phone: string;
  contacts: { id: string; name: string; phone: string; relation: string | null }[];
}

const call = (phone: string) => <a href={`tel:${phone}`}>{phone}</a>;

/** Fetched only when asked for, because every look is written to the activity log. */
export function EmergencyContacts({ eventId }: { eventId: string }) {
  const [open, setOpen] = useState(false);
  const query = useQuery({
    queryKey: ["emergency-contacts", eventId],
    queryFn: () => api.get<Contacts>(`/admin/safety-events/${eventId}/emergency-contacts`),
    enabled: open,
    gcTime: 0,
  });
  return (
    <>
      <Button size="small" onClick={() => setOpen(true)}>
        Emergency contacts
      </Button>
      <Modal open={open} title="Emergency contacts" footer={null} onCancel={() => setOpen(false)} destroyOnHidden>
        <Alert
          type="warning"
          showIcon
          className="gap-bottom"
          title="Nobody is called or messaged automatically. Call them yourself. This look is recorded."
        />
        <Load query={query} isEmpty={() => false}>
          {(who) => (
            <>
              <p>
                {who.subject === "customer" ? "Customer" : "Worker"}: {who.name || "Unnamed"} · {call(who.phone)}
              </p>
              <Table
                size="small"
                rowKey="id"
                pagination={false}
                dataSource={who.contacts}
                locale={{ emptyText: "No emergency contacts saved" }}
                columns={[
                  { title: "Name", dataIndex: "name" },
                  { title: "Relation", dataIndex: "relation", render: (v: string | null) => v || "—" },
                  { title: "Phone", dataIndex: "phone", render: call },
                ]}
              />
            </>
          )}
        </Load>
      </Modal>
    </>
  );
}

function Evidence({ incidentId }: { incidentId: string }) {
  const [open, setOpen] = useState(false);
  const query = useQuery({
    queryKey: ["evidence", incidentId],
    queryFn: () => api.get<Row[]>(`/admin/incidents/${incidentId}/evidence`),
    enabled: open,
  });
  return (
    <>
      <Button size="small" onClick={() => setOpen(true)}>
        Evidence
      </Button>
      <Modal open={open} title="Incident evidence" footer={null} width={640} onCancel={() => setOpen(false)}>
        <Load query={query} empty="No evidence was recorded">
          {(rows) => (
            <Table<Row>
              size="small"
              rowKey="id"
              scroll={{ x: "max-content" }}
              dataSource={rows}
              columns={[
                ...Object.keys(rows[0])
                  .filter((k) => k !== "id")
                  .map((key) => ({
                    key,
                    dataIndex: key,
                    title: label(key),
                    render: (value: unknown) =>
                      typeof value === "object" && value ? JSON.stringify(value) : cell(key, value),
                  })),
                {
                  key: "photo",
                  title: "Photo",
                  render: (_: unknown, row: Row) =>
                    row.kind === "PHOTO" ? (
                      <SecureImage url={`/admin/incidents/${incidentId}/evidence/${row.id}/photo`} label="View photo" />
                    ) : null,
                },
              ]}
            />
          )}
        </Load>
      </Modal>
    </>
  );
}

export function SafetyPage() {
  const can = useCan();
  const writable = can("safety:write");
  const events = useQuery({
    queryKey: ["safety-events"],
    queryFn: () => api.get<SafetyEvent[]>("/admin/safety-events"),
    refetchInterval: 15_000,
  });
  const resolveEvent = useAction((id: string) => api.post(`/admin/safety-events/${id}/resolve`), {
    success: "Marked resolved",
    invalidate: ["safety-events", "records", "dashboard"],
  });
  const acknowledge = useAction((id: string) => api.post(`/admin/safety-events/${id}/acknowledge`), {
    success: "Acknowledged",
    invalidate: ["safety-events", "records"],
  });
  const escalate = useAction(
    (input: { id: string; note: string }) => api.post(`/admin/safety-events/${input.id}/escalate`, { note: input.note }),
    { success: "Escalation recorded", invalidate: ["safety-events", "records"] },
  );
  const resolveIncident = useAction((id: string) => api.post(`/admin/incidents/${id}/resolve`), {
    success: "Incident resolved",
    invalidate: ["records", "dashboard"],
  });

  const open = (
    <div className="panel">
      <Load query={events} empty="No open safety alerts">
        {(rows) => (
          <Table<SafetyEvent>
            size="small"
            rowKey="id"
            scroll={{ x: "max-content" }}
            dataSource={rows}
            columns={[
              { title: "Raised", dataIndex: "createdAt", render: (v: string) => when(v) },
              { title: "Kind", dataIndex: "kind", render: (v: string) => <StatusTag value={v} /> },
              { title: "Worker", render: (_, e) => `${e.name || "Unnamed"} (${e.code})` },
              { title: "Call", dataIndex: "phone", render: call },
              { title: "Reason", dataIndex: "reason", render: (v: string | null) => v || "—" },
              {
                title: "Location",
                render: (_, e) => (e.latitude === null ? "Unknown" : `${e.latitude}, ${e.longitude}`),
              },
              {
                title: "Booking",
                render: (_, e) =>
                  e.bookingId && can("bookings:read") ? <Link to={`/bookings/${e.bookingId}`}>Open</Link> : "—",
              },
              {
                title: "Response",
                render: (_, e) => (
                  <Space orientation="vertical" size={2}>
                    {e.overdue && <Tag color="red">Overdue</Tag>}
                    {e.acknowledgedAt ? (
                      <span>Acknowledged {when(e.acknowledgedAt)}</span>
                    ) : (
                      <span>Not acknowledged</span>
                    )}
                    {e.escalatedAt && (
                      <span>
                        Escalated {when(e.escalatedAt)}: {e.escalationNote}
                      </span>
                    )}
                  </Space>
                ),
              },
              {
                title: "Action",
                render: (_, e) =>
                  writable && (
                    <Space>
                      {!e.acknowledgedAt && (
                        <Button size="small" type="primary" onClick={() => acknowledge.mutate(e.id)}>
                          Acknowledge
                        </Button>
                      )}
                      {(e.kind === "SOS" || e.kind === "CHECK_IN_ALERT") && <EmergencyContacts eventId={e.id} />}
                      <FormModal<{ note: string }>
                        trigger="Escalate"
                        title="Record an escalation"
                        okText="Record"
                        buttonProps={{ size: "small" }}
                        onSubmit={({ note }) => escalate.mutateAsync({ id: e.id, note })}
                      >
                        <Form.Item name="note" label="Who was told and what was done" rules={[{ required: true }]}>
                          <Input.TextArea maxLength={200} showCount />
                        </Form.Item>
                      </FormModal>
                      <ConfirmButton
                        size="small"
                        title="Mark this alert as resolved?"
                        description="Only after you have confirmed the person is safe."
                        onConfirm={() => resolveEvent.mutateAsync(e.id)}
                      >
                        Resolve
                      </ConfirmButton>
                    </Space>
                  ),
              },
            ]}
          />
        )}
      </Load>
    </div>
  );

  return (
    <Page title="Safety" note="Open alerts refresh every 15 seconds.">
      <Tabs
        destroyOnHidden
        items={[
          { key: "alerts", label: "Open alerts (SOS and check-ins)", children: open },
          {
            key: "incidents",
            label: "Incidents",
            children: (
              <RecordTable
                name="incidents"
                hide={["id"]}
                pollMs={30_000}
                actions={(row) => (
                  <Space>
                    <Evidence incidentId={String(row.id)} />
                    {writable && !row.resolved && (
                      <ConfirmButton
                        size="small"
                        title="Mark this incident as resolved?"
                        onConfirm={() => resolveIncident.mutateAsync(String(row.id))}
                      >
                        Resolve
                      </ConfirmButton>
                    )}
                  </Space>
                )}
              />
            ),
          },
          { key: "history", label: "Alert history", children: <RecordTable name="safety-events" hide={["id"]} /> },
          ...(can("config:read")
            ? [
                {
                  key: "settings",
                  label: "Safety settings",
                  children: (
                    <Card size="small">
                      <Alert
                        type="info"
                        showIcon
                        className="gap-bottom"
                        title="Emergency contacts can be seen only from an open SOS or safety check-in alert. No emergency service is contacted automatically."
                      />
                      <SettingsTable modules={["safety"]} />
                    </Card>
                  ),
                },
              ]
            : []),
        ]}
      />
    </Page>
  );
}
