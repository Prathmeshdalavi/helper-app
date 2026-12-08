import { useQuery } from "@tanstack/react-query";
import { Card, Descriptions, Tabs } from "antd";
import { useParams } from "react-router-dom";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { Load, Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { label, money, when } from "@/lib/format";

interface Customer {
  id: string;
  name: string | null;
  phone: string;
  status: string;
  createdAt: string;
  wallet: { cash: number; bonus: number } | null;
  bookingsByStatus: { status: string; count: number }[];
  complaints: number;
}

export function CustomerPage() {
  const { id = "" } = useParams();
  const can = useCan();
  const customer = useQuery({ queryKey: ["customer", id], queryFn: () => api.get<Customer>(`/admin/users/${id}`) });
  const setStatus = useAction(
    (status: "ACTIVE" | "BLOCKED") => api.put(`/admin/users/${id}/status`, { status }),
    { success: "Account status changed", invalidate: ["customer", "records"] },
  );

  const bookingLink = (value: unknown) =>
    value && can("bookings:read") ? <Link to={`/bookings/${value}`}>Open booking</Link> : "—";
  const history = [
    { key: "bookings", record: "bookings", filter: "customerId", permission: can("bookings:read") },
    { key: "payments", record: "payments", filter: "userId", permission: can("finance:read") },
    { key: "refunds", record: "refunds", filter: "userId", permission: can("finance:read") },
    { key: "wallet", record: "wallet-entries", filter: "userId", permission: can("finance:read") },
    { key: "complaints", record: "complaints", filter: "userId", permission: can("support:read") },
  ].filter((t) => t.permission);

  return (
    <Load query={customer} isEmpty={() => false}>
      {(c) => (
        <Page
          title={c.name || "Unnamed customer"}
          actions={
            can("users:write") &&
            (c.status === "BLOCKED" ? (
              <ConfirmButton title="Unblock this customer?" onConfirm={() => setStatus.mutateAsync("ACTIVE")}>
                Unblock
              </ConfirmButton>
            ) : (
              c.status === "ACTIVE" && (
                <ConfirmButton
                  danger
                  title="Block this customer?"
                  description="They will be signed out and cannot book until unblocked."
                  onConfirm={() => setStatus.mutateAsync("BLOCKED")}
                >
                  Block
                </ConfirmButton>
              )
            ))
          }
        >
          <div className="stack">
            <Card size="small">
              <Descriptions
                column={{ xs: 1, sm: 2, lg: 3 }}
                items={[
                  { key: "status", label: "Status", children: <StatusTag value={c.status} /> },
                  { key: "phone", label: "Phone", children: c.phone },
                  { key: "joined", label: "Joined", children: when(c.createdAt) },
                  { key: "cash", label: "Wallet cash", children: money(c.wallet?.cash) },
                  { key: "bonus", label: "Wallet bonus", children: money(c.wallet?.bonus) },
                  { key: "complaints", label: "Complaints raised", children: c.complaints },
                  {
                    key: "bookings",
                    label: "Bookings",
                    children:
                      c.bookingsByStatus.map((b) => `${label(b.status)}: ${b.count}`).join(", ") || "None",
                  },
                ]}
              />
            </Card>
            <Tabs
              destroyOnHidden
              items={history.map((t) => ({
                key: t.key,
                label: label(t.key),
                children: (
                  <RecordTable
                    name={t.record}
                    fixed={{ [t.filter]: id }}
                    hide={["id", "userId", "customerId"]}
                    render={{ bookingId: bookingLink, code: (code, row) => t.record === "bookings"
                      ? <Link to={`/bookings/${row.id}`}>{String(code)}</Link>
                      : String(code) }}
                  />
                ),
              }))}
            />
          </div>
        </Page>
      )}
    </Load>
  );
}
