import { Tag, Tooltip, Typography } from "antd";
import type { ReactNode } from "react";
import { label, money, onDay, shortId, when } from "@/lib/format";

const GOOD = ["ACTIVE", "COMPLETED", "SUCCEEDED", "PAID", "VERIFIED", "APPROVED", "RESOLVED", "UPHELD", "FULL"];
const WARN = ["PENDING", "PENDING_PAYMENT", "PROCESSING", "INREVIEW", "PARTIAL", "PROVISIONAL", "OPEN", "SCHEDULED", "DRAFT"];
const BAD = ["BLOCKED", "SUSPENDED", "CANCELLED", "FAILED", "REJECTED", "NO_SHOW"];

export function StatusTag({ value }: { value: string }) {
  const key = value.toUpperCase();
  const color = GOOD.includes(key) ? "green" : WARN.includes(key) ? "gold" : BAD.includes(key) ? "red" : "default";
  return <Tag color={color}>{label(value)}</Tag>;
}

const MONEY = new Set([
  "amount", "total", "discount", "price", "originalPrice", "flat", "maxDiscount", "minService", "debit", "credit",
  "customerPaid", "discounts", "tax", "workerPay", "platformRevenue", "taxableValue",
]);
const TIMES = /At$|^lockedUntil$|^approvalsBlockedUntil$|^effectiveFrom$/;
const DAYS = new Set(["day", "paidOn", "from", "to"]);
const STATUSES = new Set(["status", "state", "boundaryStatus", "kind", "type", "role"]);

/** How a column from the records or reports API is shown. */
export function cell(column: string, value: unknown): ReactNode {
  if (value === null || value === undefined || value === "") return <Typography.Text type="secondary">—</Typography.Text>;
  if (typeof value === "boolean") return value ? "Yes" : "No";
  if (typeof value === "number" && MONEY.has(column)) return money(value);
  const text = String(value);
  if (TIMES.test(column)) return when(text);
  if (DAYS.has(column)) return onDay(text);
  if (STATUSES.has(column)) return <StatusTag value={text} />;
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-/.test(text)) {
    return (
      <Tooltip title={text}>
        <Typography.Text code copyable={{ text }}>
          {shortId(text)}
        </Typography.Text>
      </Tooltip>
    );
  }
  return text;
}
