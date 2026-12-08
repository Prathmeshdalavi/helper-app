import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Col, Form, Input, InputNumber, Row, Select, Space, Table, Tabs } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { Page } from "@/components/Page";
import { useCan } from "@/features/auth/permissions";
import { useSettings } from "@/features/settings/api";
import { useCatalogueTitles } from "@/features/settings/ScopePicker";
import { SettingsTable } from "@/features/settings/SettingsTable";
import { useAction } from "@/hooks/useAction";
import { label, paise } from "@/lib/format";

interface Breakdown {
  [key: string]: number | string | null;
}

interface Preview {
  current: Breakdown;
  proposed: Breakdown;
  warnings: string[];
}

interface Inputs {
  serviceTitle: string;
  kind: "INSTANT" | "SCHEDULE";
  minutes: number;
  zoneId?: string;
  level?: string;
  startAt?: string;
  discountRupees?: number;
  changes?: { key?: string; value?: string }[];
}

const LINES: [string, string][] = [
  ["customerTotalPaise", "Customer total payable"],
  ["servicePricePaise", "Service price"],
  ["originalPricePaise", "Listed price"],
  ["discountPaise", "Discount"],
  ["platformFeePaise", "Customer platform fee"],
  ["travelPaise", "Travel charge"],
  ["taxPaise", "Tax"],
  ["workerEarningsPaise", "Worker earnings"],
  ["platformCommissionPaise", "Platform commission"],
  ["gatewayExpensePaise", "Payment gateway expense"],
  ["platformGrossRevenuePaise", "Platform gross revenue"],
  ["platformNetEstimatePaise", "Platform net revenue (estimate)"],
];

/** Asks the backend what a visit would cost, now and with proposed values. Nothing is saved. */
function Calculator() {
  const titles = useCatalogueTitles();
  const settings = useSettings();
  const zones = useQuery({
    queryKey: ["zones"],
    queryFn: () => api.get<{ id: string; name: string }[]>("/admin/zones"),
  });
  const [result, setResult] = useState<Preview | null>(null);
  const preview = useAction(
    (input: Inputs) =>
      api.post<Preview>("/admin/pricing/preview", {
        serviceTitle: input.serviceTitle,
        kind: input.kind,
        minutes: input.minutes,
        zoneId: input.zoneId,
        level: input.level,
        startAt: input.startAt ? new Date(input.startAt).toISOString() : undefined,
        discountPaise: input.discountRupees ? Math.round(input.discountRupees * 100) : undefined,
        changes: Object.fromEntries(
          (input.changes ?? []).filter((c) => c.key).map((c) => [c.key!, c.value ?? ""]),
        ),
      }),
    { onSuccess: setResult },
  );

  return (
    <div className="two-columns">
      <Card size="small" title="Visit">
        <Form<Inputs>
          name="preview"
          layout="vertical"
          initialValues={{ kind: "INSTANT", minutes: 60 }}
          onFinish={(values) => preview.mutate(values)}
          onValuesChange={() => setResult(null)}
        >
          <Row gutter={12}>
            <Col xs={24} sm={12}>
              <Form.Item name="serviceTitle" label="Service" rules={[{ required: true }]}>
                <Select
                  loading={titles.isPending}
                  options={titles.data?.services.map((s) => ({ value: s, label: s }))}
                />
              </Form.Item>
            </Col>
            <Col xs={12} sm={6}>
              <Form.Item name="kind" label="Booking">
                <Select options={[{ value: "INSTANT", label: "Instant" }, { value: "SCHEDULE", label: "Scheduled" }]} />
              </Form.Item>
            </Col>
            <Col xs={12} sm={6}>
              <Form.Item name="minutes" label="Minutes" rules={[{ required: true }]}>
                <InputNumber min={15} max={720} precision={0} style={{ width: "100%" }} />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item name="zoneId" label="Zone">
                <Select allowClear placeholder="Any" options={zones.data?.map((z) => ({ value: z.id, label: z.name }))} />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item name="level" label="Worker level">
                <Select
                  allowClear
                  placeholder="Entry level"
                  options={["SEED", "BLOOM", "SHINE", "STAR"].map((l) => ({ value: l, label: label(l) }))}
                />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item name="startAt" label="Start time (for surge and holidays)">
                <Input type="datetime-local" />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              <Form.Item name="discountRupees" label="Discount to test (₹)">
                <InputNumber min={0} max={100000} style={{ width: "100%" }} />
              </Form.Item>
            </Col>
          </Row>

          <Form.List name="changes">
            {(fields, { add, remove }) => (
              <>
                {fields.map((field) => (
                  <Space key={field.key} wrap align="start">
                    <Form.Item name={[field.name, "key"]} rules={[{ required: true, message: "Choose a setting" }]}>
                      <Select
                        showSearch
                        className="control-wide"
                        aria-label="Setting to try"
                        placeholder="Setting"
                        options={settings.data
                          ?.filter((s) => ["pricing", "pay", "offers", "payments"].includes(s.module))
                          .map((s) => ({ value: s.key, label: s.key }))}
                      />
                    </Form.Item>
                    <Form.Item name={[field.name, "value"]} rules={[{ required: true, message: "Enter a value" }]}>
                      <Input aria-label="Trial value" placeholder="Trial value (money in paise)" />
                    </Form.Item>
                    <Button onClick={() => remove(field.name)}>Remove</Button>
                  </Space>
                ))}
                <div className="toolbar">
                  <Button type="dashed" onClick={() => add()} disabled={fields.length >= 20}>
                    Try a different setting value
                  </Button>
                </div>
              </>
            )}
          </Form.List>
          <Button type="primary" htmlType="submit" loading={preview.isPending}>
            Calculate preview
          </Button>
        </Form>
      </Card>

      <Card size="small" title="Result from the server">
        {!result ? (
          "Choose a service and calculate."
        ) : (
          <>
            {result.warnings.map((w) => (
              <Alert key={w} type="warning" showIcon title={w} className="gap-bottom" />
            ))}
            <Table
              size="small"
              pagination={false}
              scroll={{ x: "max-content" }}
              dataSource={LINES.map(([key, text]) => ({ key, text }))}
              columns={[
                { title: "Line", dataIndex: "text" },
                { title: "Now", render: (_, r) => paise(result.current[r.key] as number) },
                { title: "With changes", render: (_, r) => paise(result.proposed[r.key] as number) },
              ]}
              footer={() =>
                `Tax mode: ${label(String(result.proposed.taxMode))} · Pay model: ${label(String(result.proposed.payModel))} · Level: ${label(String(result.proposed.level))}`
              }
            />
          </>
        )}
      </Card>
    </div>
  );
}

export function PricingPage() {
  const can = useCan();
  return (
    <Page
      title="Pricing and revenue"
      note="Prices, commission, fees, surge, travel, tax and discounts. All amounts are calculated by the server."
    >
      <Tabs
        items={[
          { key: "preview", label: "Price preview", children: <Calculator /> },
          ...(can("config:read")
            ? [
                {
                  key: "settings",
                  label: "Money settings",
                  children: (
                    <>
                      <Alert
                        type="info"
                        showIcon
                        className="gap-bottom"
                        title="Open a setting to choose a city, zone, category, service or worker level, then propose a value."
                      />
                      <SettingsTable modules={["pricing", "pay", "offers", "cancellation", "tips", "payments", "payout"]} />
                    </>
                  ),
                },
              ]
            : []),
        ]}
      />
    </Page>
  );
}
