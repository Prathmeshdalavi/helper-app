import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Form, Input, InputNumber, Select, Space } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { FormModal } from "@/components/FormModal";
import { useCan } from "@/features/auth/permissions";
import { useAction, useIdempotencyKey } from "@/hooks/useAction";

interface Zone {
  id: string;
  name: string;
  city: string;
  active: boolean;
}

/** The overview may send zone ids, or zone objects. */
const zoneId = (zone: unknown) => String((zone as { id?: string }).id ?? (zone as { zoneId?: string }).zoneId ?? zone);

export function WorkerZones({ expertId, assigned }: { expertId: string; assigned: unknown[] }) {
  const can = useCan();
  const zones = useQuery({ queryKey: ["zones"], queryFn: () => api.get<Zone[]>("/admin/zones") });
  const [chosen, setChosen] = useState<string[]>(() => assigned.map(zoneId));
  const save = useAction((zoneIds: string[]) => api.put(`/admin/experts/${expertId}/zones`, { zoneIds }), {
    success: "Zones saved",
    invalidate: ["worker"],
  });
  const writable = can("experts:write");

  return (
    <Card size="small" title="Work zones">
      <Space.Compact block>
        <Select
          mode="multiple"
          aria-label="Work zones"
          style={{ width: "100%" }}
          placeholder="No zone assigned"
          disabled={!writable}
          loading={zones.isPending}
          value={chosen}
          onChange={setChosen}
          options={zones.data?.map((z) => ({ value: z.id, label: `${z.name} (${z.city})` }))}
        />
        {writable && (
          <Button type="primary" loading={save.isPending} onClick={() => save.mutate(chosen)}>
            Save
          </Button>
        )}
      </Space.Compact>
    </Card>
  );
}

interface Insurance {
  kind: "HEALTH" | "ACCIDENT";
  policyNo: string;
  plan: string;
  cover: number;
  validTill: string;
}

export function InsuranceForm({ expertId }: { expertId: string }) {
  const save = useAction((body: Insurance) => api.put(`/admin/experts/${expertId}/insurance`, body), {
    success: "Insurance saved",
    invalidate: ["worker"],
  });
  return (
    <Card size="small" title="Insurance">
      <FormModal<Insurance> trigger="Record a policy" title="Insurance policy" onSubmit={(v) => save.mutateAsync(v)}>
        <Form.Item name="kind" label="Kind" rules={[{ required: true }]}>
          <Select options={["HEALTH", "ACCIDENT"].map((v) => ({ value: v, label: v }))} />
        </Form.Item>
        <Form.Item name="policyNo" label="Policy number" rules={[{ required: true }]}>
          <Input maxLength={40} />
        </Form.Item>
        <Form.Item name="plan" label="Plan" rules={[{ required: true }]}>
          <Input maxLength={60} />
        </Form.Item>
        <Form.Item name="cover" label="Cover (₹)" rules={[{ required: true }]}>
          <InputNumber min={1} max={100000000} precision={0} style={{ width: "100%" }} />
        </Form.Item>
        <Form.Item name="validTill" label="Valid till" rules={[{ required: true }]}>
          <Input type="date" />
        </Form.Item>
      </FormModal>
    </Card>
  );
}

const SIMULATED = (
  <Alert
    type="warning"
    showIcon
    className="gap-bottom"
    title="Simulated payments"
    description="No bank transfer happens. This only records the entry in the books."
  />
);

/** Money operations. Each carries an Idempotency-Key so a repeat cannot be booked twice. */
export function WorkerMoney({ expertId }: { expertId: string }) {
  const earningKey = useIdempotencyKey();
  const payoutKey = useIdempotencyKey();
  const earning = useAction(
    (body: { type: string; amount: number }) =>
      api.post(`/admin/experts/${expertId}/earnings`, body, { "Idempotency-Key": earningKey.keyFor(body) }),
    { success: "Entry recorded", invalidate: ["records", "worker"], onSuccess: () => earningKey.done() },
  );
  const payout = useAction(
    (body: { amount: number }) =>
      api.post(`/admin/experts/${expertId}/payouts`, body, { "Idempotency-Key": payoutKey.keyFor(body) }),
    {
      success: "Payout created. Another administrator has to approve it.",
      invalidate: ["records", "worker", "dashboard"],
      onSuccess: () => payoutKey.done(),
    },
  );

  return (
    <Card size="small" title="Earnings and payouts">
      <Space wrap>
        <FormModal<{ type: string; amount: number }>
          trigger="Add earning entry"
          title="Add earning entry"
          note={SIMULATED}
          onSubmit={(v) => earning.mutateAsync(v)}
        >
          <Form.Item name="type" label="Type" rules={[{ required: true }]}>
            <Select
              options={[
                { value: "INCENTIVE", label: "Incentive" },
                { value: "REFERRAL", label: "Referral" },
                { value: "TIP", label: "Tip" },
                { value: "CASH_COLLECTED", label: "Cash collected" },
              ]}
            />
          </Form.Item>
          <Form.Item name="amount" label="Amount (₹)" rules={[{ required: true }]}>
            <InputNumber min={1} max={1000000} precision={0} style={{ width: "100%" }} />
          </Form.Item>
        </FormModal>
        <FormModal<{ amount: number }>
          trigger="Create payout"
          title="Create payout"
          okText="Create payout"
          note={SIMULATED}
          onSubmit={(v) => payout.mutateAsync(v)}
        >
          <Form.Item name="amount" label="Amount (₹)" rules={[{ required: true }]}>
            <InputNumber min={1} max={1000000} precision={0} style={{ width: "100%" }} />
          </Form.Item>
        </FormModal>
      </Space>
    </Card>
  );
}
