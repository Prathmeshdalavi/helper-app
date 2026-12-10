import { useQuery } from "@tanstack/react-query";
import { Card, Descriptions, Table, Tabs } from "antd";
import { Link, useParams } from "react-router-dom";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { Load, Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { KycActions } from "@/features/verification/KycActions";
import { useAction } from "@/hooks/useAction";
import { label, onDay, when } from "@/lib/format";
import { OnboardingPanel } from "./OnboardingPanel";
import { WorkerMoney, WorkerZones, InsuranceForm } from "./WorkerForms";

export interface Worker {
  id: string;
  code: string;
  name: string | null;
  phone: string;
  area: string | null;
  status: string;
  online: boolean;
  createdAt: string;
  coins: number;
  level: string;
  documents: { type: string; status: string; rejectionReason: string | null; reviewedAt: string | null }[];
  zones: unknown[];
  completedVisits: number;
  skills: string[];
  rating: { average: number | null; count: number };
  /** The account number is never sent to the dashboard. */
  payoutAccount: { kind: string; verificationStatus: string; holdUntil: string | null } | null;
}

export function WorkerPage() {
  const { id = "" } = useParams();
  const can = useCan();
  const worker = useQuery({ queryKey: ["worker", id], queryFn: () => api.get<Worker>(`/admin/experts/${id}`) });
  const setStatus = useAction(
    (status: "ACTIVE" | "SUSPENDED") => api.put(`/admin/experts/${id}/status`, { status }),
    { success: "Worker status changed", invalidate: ["worker", "records"] },
  );

  const history = [
    { key: "bookings", record: "bookings", permission: can("bookings:read") },
    { key: "earnings", record: "earnings", permission: can("finance:read") },
    { key: "payouts", record: "payouts", permission: can("finance:read") },
    { key: "safety alerts", record: "safety-events", permission: can("safety:read") },
    { key: "incidents", record: "incidents", permission: can("safety:read") },
  ].filter((t) => t.permission);

  return (
    <Load query={worker} isEmpty={() => false}>
      {(w) => (
        <Page
          title={w.name || w.code}
          note={w.code}
          actions={
            can("experts:write") &&
            (w.status === "SUSPENDED" ? (
              <ConfirmButton title="Reactivate this worker?" onConfirm={() => setStatus.mutateAsync("ACTIVE")}>
                Reactivate
              </ConfirmButton>
            ) : (
              <ConfirmButton
                danger
                title="Suspend this worker?"
                description="They stop receiving jobs until reactivated."
                onConfirm={() => setStatus.mutateAsync("SUSPENDED")}
              >
                Suspend
              </ConfirmButton>
            ))
          }
        >
          <div className="stack">
            <Card size="small">
              <Descriptions
                column={{ xs: 1, sm: 2, lg: 3 }}
                items={[
                  { key: "status", label: "Status", children: <StatusTag value={w.status} /> },
                  { key: "online", label: "Available now", children: w.online ? "Online" : "Offline" },
                  { key: "level", label: "Level", children: label(w.level) },
                  { key: "phone", label: "Phone", children: w.phone },
                  { key: "area", label: "Area", children: w.area || "—" },
                  { key: "joined", label: "Registered", children: when(w.createdAt) },
                  { key: "visits", label: "Completed visits", children: w.completedVisits },
                  { key: "coins", label: "Coins", children: w.coins },
                  { key: "skills", label: "Skills", children: w.skills.map(label).join(", ") || "None added" },
                  {
                    key: "rating",
                    label: "Rating",
                    children: w.rating.count ? `${w.rating.average} from ${w.rating.count} ratings` : "No ratings yet",
                  },
                  {
                    key: "payout",
                    label: "Payout account",
                    children: !w.payoutAccount ? (
                      "Not added"
                    ) : (
                      <>
                        {label(w.payoutAccount.kind)} <StatusTag value={w.payoutAccount.verificationStatus} />
                        {w.payoutAccount.holdUntil && ` On hold until ${onDay(w.payoutAccount.holdUntil)}`}
                      </>
                    ),
                  },
                ]}
              />
            </Card>

            <Card size="small" title="Documents">
              <Table
                size="small"
                pagination={false}
                scroll={{ x: "max-content" }}
                rowKey="type"
                dataSource={w.documents}
                locale={{ emptyText: "No documents uploaded" }}
                columns={[
                  { title: "Document", dataIndex: "type", render: (t: string) => label(t) },
                  { title: "Status", dataIndex: "status", render: (s: string) => <StatusTag value={s} /> },
                  { title: "Reason", dataIndex: "rejectionReason", render: (v: string | null) => v || "—" },
                  { title: "Reviewed", dataIndex: "reviewedAt", render: (v: string | null) => when(v) },
                  { title: "Actions", render: (_, d) => <KycActions expertId={id} type={d.type} status={d.status} /> },
                ]}
              />
            </Card>

            {can("verification:read") && <OnboardingPanel expertId={id} />}

            <div className="two-columns">
              {can("zones:read") && <WorkerZones expertId={id} assigned={w.zones} />}
              {can("experts:write") && <InsuranceForm expertId={id} />}
              {can("finance:write") && <WorkerMoney expertId={id} />}
            </div>

            <Tabs
              destroyOnHidden
              items={history.map((t) => ({
                key: t.key,
                label: label(t.key),
                children: (
                  <RecordTable
                    name={t.record}
                    fixed={{ expertId: id }}
                    hide={["id", "expertId"]}
                    render={{
                      code: (code, row) =>
                        t.record === "bookings" ? <Link to={`/bookings/${row.id}`}>{String(code)}</Link> : String(code),
                    }}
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
