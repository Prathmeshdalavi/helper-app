import { useQuery } from "@tanstack/react-query";
import { Alert, Space, Table, Tabs, Tag } from "antd";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { Load, Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { useSession } from "@/features/auth/store";
import { useAction } from "@/hooks/useAction";
import { money } from "@/lib/format";

/** Maker-checker: whoever created a payout cannot release it. */
export function PayoutActions({ row }: { row: Row }) {
  const can = useCan();
  const me = useSession((s) => s.me);
  const id = String(row.id);
  const approve = useAction(() => api.post(`/admin/payouts/${id}/approve`), {
    success: "Payout approved",
    invalidate: ["records", "dashboard"],
  });
  const settle = useAction((status: "paid" | "failed") => api.put(`/admin/payouts/${id}`, { status }), {
    success: "Payout updated",
    invalidate: ["records", "dashboard", "trial-balance"],
  });

  if (!can("finance:write") || row.status !== "processing") return null;
  return (
    <Space>
      {!row.approvedBy &&
        (row.createdBy === me?.id ? (
          <Tag color="gold">Needs another administrator</Tag>
        ) : (
          <ConfirmButton
            size="small"
            type="primary"
            title={`Approve payout of ${money(Number(row.amount))} to ${String(row.code)}?`}
            onConfirm={() => approve.mutateAsync(undefined)}
          >
            Approve
          </ConfirmButton>
        ))}
      {!!row.approvedBy && (
        <ConfirmButton
          size="small"
          title="Record this payout as paid?"
          description="Simulated: no bank transfer is made."
          onConfirm={() => settle.mutateAsync("paid")}
        >
          Mark paid (simulated)
        </ConfirmButton>
      )}
      <ConfirmButton
        size="small"
        danger
        title="Record this payout as failed?"
        description="The amount becomes payable to the worker again."
        onConfirm={() => settle.mutateAsync("failed")}
      >
        Mark failed
      </ConfirmButton>
    </Space>
  );
}

function TrialBalance() {
  const query = useQuery({ queryKey: ["trial-balance"], queryFn: () => api.get<Row[]>("/admin/ledger/trial-balance") });
  return (
    <Load query={query} empty="The ledger is empty">
      {(rows) => (
        <Table<Row>
          size="small"
          pagination={false}
          rowKey="account"
          dataSource={rows}
          columns={[
            { title: "Account", dataIndex: "account" },
            { title: "Debit", dataIndex: "debit", render: (v: number) => money(v) },
            { title: "Credit", dataIndex: "credit", render: (v: number) => money(v) },
          ]}
        />
      )}
    </Load>
  );
}

const bookingLink = (id: unknown) => (id ? <Link to={`/bookings/${id}`}>Open booking</Link> : "—");

export function FinancePage() {
  const record = (key: string, text: string) => ({
    key,
    label: text,
    children: <RecordTable name={key} render={{ bookingId: bookingLink }} />,
  });

  return (
    <Page title="Payments and payouts">
      <Alert
        type="warning"
        showIcon
        className="gap-bottom"
        title="Simulated money: payments run on a sandbox gateway and payouts make no bank transfer."
      />
      <Tabs
        destroyOnHidden
        items={[
          record("payments", "Customer payments"),
          {
            key: "payouts",
            label: "Payouts",
            children: <RecordTable name="payouts" hide={["id"]} actions={(row) => <PayoutActions row={row} />} />,
          },
          record("earnings", "Worker earnings"),
          record("refunds", "Refunds"),
          record("wallet-entries", "Wallet entries"),
          record("ledger", "Ledger"),
          { key: "trial-balance", label: "Trial balance", children: <TrialBalance /> },
        ]}
      />
    </Page>
  );
}
