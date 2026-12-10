import { Alert, Checkbox, Form, Input, InputNumber, Tabs } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { SettingsTable } from "@/features/settings/SettingsTable";
import { useAction } from "@/hooks/useAction";

export interface CouponInput {
  code: string;
  percent?: number | null;
  flat?: number | null;
  maxDiscount?: number | null;
  minService: number;
  firstBookingOnly: boolean;
  perUserLimit: number;
  totalLimit?: number | null;
  endsAt?: string | null;
  active: boolean;
  /** Shown to customers in the app. Off unless chosen here. */
  advertised: boolean;
}

const toLocalInput = (iso: unknown) => {
  if (!iso) return undefined;
  const date = new Date(String(iso));
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
};

const fromRow = (row: Row): CouponInput => ({
  code: String(row.code),
  percent: row.percent as number | null,
  flat: row.flat as number | null,
  maxDiscount: row.maxDiscount as number | null,
  minService: Number(row.minService),
  firstBookingOnly: Boolean(row.firstBookingOnly),
  perUserLimit: Number(row.perUserLimit),
  totalLimit: row.totalLimit as number | null,
  endsAt: row.endsAt as string | null,
  active: Boolean(row.active),
  advertised: Boolean(row.advertised),
});

function CouponFields({ editing }: { editing?: boolean }) {
  const whole = { precision: 0, style: { width: "100%" } };
  return (
    <>
      <Form.Item
        name="code"
        label="Code"
        rules={[{ required: true, pattern: /^[A-Za-z0-9]{3,20}$/, message: "3 to 20 letters or digits" }]}
      >
        <Input maxLength={20} disabled={editing} />
      </Form.Item>
      <Form.Item
        name="percent"
        label="Percent off"
        extra="Fill either percent or flat amount."
        dependencies={["flat"]}
        rules={[
          ({ getFieldValue }) => ({
            validator: (_, value) =>
              !!value === !!getFieldValue("flat")
                ? Promise.reject(new Error("Give a percent or a flat amount, not both"))
                : Promise.resolve(),
          }),
        ]}
      >
        <InputNumber min={1} max={100} {...whole} />
      </Form.Item>
      <Form.Item name="flat" label="Flat amount off (₹)">
        <InputNumber min={1} max={100000} {...whole} />
      </Form.Item>
      <Form.Item name="maxDiscount" label="Largest discount (₹)">
        <InputNumber min={1} max={100000} {...whole} />
      </Form.Item>
      <Form.Item name="minService" label="Minimum service price (₹)" rules={[{ required: true }]}>
        <InputNumber min={0} max={100000} {...whole} />
      </Form.Item>
      <Form.Item name="perUserLimit" label="Uses per customer" rules={[{ required: true }]}>
        <InputNumber min={1} {...whole} />
      </Form.Item>
      <Form.Item name="totalLimit" label="Uses in total">
        <InputNumber min={1} {...whole} />
      </Form.Item>
      <Form.Item name="endsAt" label="Expires">
        <Input type="datetime-local" />
      </Form.Item>
      <Form.Item name="firstBookingOnly" valuePropName="checked" noStyle>
        <Checkbox>First booking only</Checkbox>
      </Form.Item>
      <Form.Item name="active" valuePropName="checked" noStyle>
        <Checkbox>Active</Checkbox>
      </Form.Item>
      <Form.Item
        name="advertised"
        valuePropName="checked"
        extra="The app lists only active coupons marked here, while they are in date and not used up. Nothing else is advertised."
      >
        <Checkbox>Show in the Customer App</Checkbox>
      </Form.Item>
    </>
  );
}

export function OffersPage() {
  const can = useCan();
  const writable = can("coupons:write");
  const save = useAction(
    (coupon: CouponInput) =>
      api.put("/admin/coupons", {
        ...coupon,
        code: coupon.code.toUpperCase(),
        endsAt: coupon.endsAt ? new Date(coupon.endsAt).toISOString() : null,
      }),
    { success: "Coupon saved", invalidate: ["records"] },
  );

  return (
    <Page
      title="Offers"
      actions={
        writable && (
          <FormModal<CouponInput>
            trigger="New coupon"
            title="New coupon"
            buttonProps={{ type: "primary" }}
            initial={{ minService: 0, perUserLimit: 1, firstBookingOnly: false, active: false, advertised: false }}
            onSubmit={(v) => save.mutateAsync(v)}
          >
            <CouponFields />
          </FormModal>
        )
      }
    >
      <Tabs
        destroyOnHidden
        items={[
          {
            key: "coupons",
            label: "Coupons",
            children: (
              <RecordTable
                name="coupons"
                actions={
                  writable
                    ? (row) => (
                        <>
                          <FormModal<CouponInput>
                            trigger="Edit"
                            title={`Edit ${row.code}`}
                            buttonProps={{ size: "small" }}
                            initial={{ ...fromRow(row), endsAt: toLocalInput(row.endsAt) }}
                            onSubmit={(v) => save.mutateAsync({ ...v, code: String(row.code) })}
                          >
                            <CouponFields editing />
                          </FormModal>
                          <ConfirmButton
                            size="small"
                            danger={Boolean(row.active)}
                            title={`${row.active ? "Deactivate" : "Activate"} ${row.code}?`}
                            onConfirm={() => save.mutateAsync({ ...fromRow(row), active: !row.active })}
                          >
                            {row.active ? "Deactivate" : "Activate"}
                          </ConfirmButton>
                        </>
                      )
                    : undefined
                }
              />
            ),
          },
          { key: "uses", label: "Coupon use", children: <RecordTable name="coupon-redemptions" /> },
          ...(can("config:read")
            ? [
                {
                  key: "settings",
                  label: "Discount and referral settings",
                  children: (
                    <>
                      <Alert
                        type="warning"
                        showIcon
                        className="gap-bottom"
                        title="Customer referral rewards are not built in the backend yet."
                      />
                      <SettingsTable modules={["offers"]} />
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
