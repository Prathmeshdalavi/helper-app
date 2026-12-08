import { useQuery } from "@tanstack/react-query";
import { Alert, Card, Form, Input, InputNumber, Select, Space, Table } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { onDay } from "@/lib/format";

interface Leave {
  id: string;
  expertId: string;
  code: string;
  from: string;
  to: string;
  reason: string;
  status: string;
}

interface Slot {
  day: string;
  startTime: string;
  endTime: string;
  pay: number;
  capacity: number;
}

interface Hospital {
  name: string;
  area: string;
  latitude?: number;
  longitude?: number;
}

export function OperationsPage() {
  const can = useCan();
  const writable = can("operations:write");
  const [status, setStatus] = useState("PENDING");
  const leaves = useQuery({
    queryKey: ["leaves", status],
    queryFn: () => api.get<Leave[]>("/admin/leaves", { status }),
  });
  const decide = useAction(
    ({ id, approved }: { id: string; approved: boolean }) => api.put(`/admin/leaves/${id}`, { approved }),
    { success: "Leave updated", invalidate: ["leaves"] },
  );
  const slot = useAction((body: Slot) => api.post("/admin/overtime-slots", body), { success: "Slot published" });
  const hospital = useAction((body: Hospital) => api.put("/admin/hospitals", body), { success: "Hospital saved" });

  return (
    <Page title="Leave and shifts">
      <div className="stack">
        <Card
          size="small"
          title="Leave requests"
          extra={
            <Select
              aria-label="Leave status"
              className="control"
              value={status}
              onChange={setStatus}
              options={[
                { value: "PENDING", label: "Pending" },
                { value: "APPROVED", label: "Approved" },
                { value: "REJECTED", label: "Rejected" },
              ]}
            />
          }
        >
          <Load query={leaves} empty="No leave requests">
            {(rows) => (
              <Table<Leave>
                size="small"
                scroll={{ x: "max-content" }}
                rowKey="id"
                dataSource={rows}
                columns={[
                  { title: "Worker", dataIndex: "code" },
                  { title: "From", dataIndex: "from", render: (v: string) => onDay(v) },
                  { title: "To", dataIndex: "to", render: (v: string) => onDay(v) },
                  { title: "Reason", dataIndex: "reason" },
                  { title: "Status", dataIndex: "status", render: (v: string) => <StatusTag value={v} /> },
                  {
                    title: "Actions",
                    render: (_, leave) =>
                      writable &&
                      leave.status === "PENDING" && (
                        <Space>
                          <ConfirmButton
                            size="small"
                            type="primary"
                            title="Approve this leave?"
                            onConfirm={() => decide.mutateAsync({ id: leave.id, approved: true })}
                          >
                            Approve
                          </ConfirmButton>
                          <ConfirmButton
                            size="small"
                            danger
                            title="Reject this leave?"
                            onConfirm={() => decide.mutateAsync({ id: leave.id, approved: false })}
                          >
                            Reject
                          </ConfirmButton>
                        </Space>
                      ),
                  },
                ]}
              />
            )}
          </Load>
        </Card>

        {writable && (
          <Card size="small" title="Publish">
            <Alert
              type="info"
              showIcon
              className="gap-bottom"
              title="The backend does not list published slots or hospitals back to the dashboard."
            />
            <Space wrap>
              <FormModal<Slot> trigger="New overtime slot" title="Overtime slot" onSubmit={(v) => slot.mutateAsync(v)}>
                <Form.Item name="day" label="Day" rules={[{ required: true }]}>
                  <Input type="date" />
                </Form.Item>
                <Form.Item name="startTime" label="Start time" rules={[{ required: true }]}>
                  <Input type="time" />
                </Form.Item>
                <Form.Item name="endTime" label="End time" rules={[{ required: true }]}>
                  <Input type="time" />
                </Form.Item>
                <Form.Item name="pay" label="Pay (₹)" rules={[{ required: true }]}>
                  <InputNumber min={1} max={100000} precision={0} />
                </Form.Item>
                <Form.Item name="capacity" label="Number of workers" rules={[{ required: true }]}>
                  <InputNumber min={1} max={500} precision={0} />
                </Form.Item>
              </FormModal>
              <FormModal<Hospital>
                trigger="Add or update hospital"
                title="Nearby hospital"
                onSubmit={(v) => hospital.mutateAsync(v)}
              >
                <Form.Item name="name" label="Name" rules={[{ required: true }]}>
                  <Input maxLength={100} />
                </Form.Item>
                <Form.Item name="area" label="Area" rules={[{ required: true }]}>
                  <Input maxLength={80} />
                </Form.Item>
                <Form.Item name="latitude" label="Latitude">
                  <InputNumber min={-90} max={90} style={{ width: "100%" }} />
                </Form.Item>
                <Form.Item name="longitude" label="Longitude">
                  <InputNumber min={-180} max={180} style={{ width: "100%" }} />
                </Form.Item>
              </FormModal>
            </Space>
          </Card>
        )}
      </div>
    </Page>
  );
}
