import { useQueries, useQuery } from "@tanstack/react-query";
import { Alert, Card, DatePicker, Skeleton, Statistic, Table, Tooltip } from "antd";
import { useState, type ComponentProps } from "react";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { cell } from "@/components/cells";
import type { Chart as ChartType } from "@/components/Chart";
import { Load, Page } from "@/components/Page";
import type { RecordPage, Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { useChunk } from "@/hooks/useChunk";
import { label, money, onDay, todayInIndia } from "@/lib/format";
import { fetchDashboard } from "./api";

// The chart library is large and the figures should not wait for it. Its download starts as soon as
// this page's code arrives, alongside the requests for the data.
const loadChart = () => import("@/components/Chart");
void loadChart().catch(() => undefined);

function Chart(props: ComponentProps<typeof ChartType>) {
  const chunk = useChunk(loadChart);
  if (!chunk) return <Skeleton active />;
  if (chunk === "failed") return <Alert type="error" title="The chart could not be loaded. Reload the page." />;
  return <chunk.Chart {...props} />;
}

const ACTIVE = ["CONFIRMED", "ASSIGNED", "ARRIVED", "IN_PROGRESS"];

function Tile(props: { title: string; value?: number | string; to?: string; hint?: string }) {
  const body = (
    <Card size="small" hoverable={!!props.to}>
      <Statistic title={props.title} value={props.value ?? "—"} loading={props.value === undefined} />
    </Card>
  );
  const wrapped = props.to ? <Link to={props.to}>{body}</Link> : body;
  return props.hint ? <Tooltip title={props.hint}>{wrapped}</Tooltip> : wrapped;
}

/** The total of a list, read from its first page. */
function useTotal(name: string, filters: Record<string, string>, enabled: boolean) {
  return useQuery({
    queryKey: ["records", name, "total", filters],
    queryFn: async () => (await api.get<RecordPage>(`/admin/records/${name}`, { ...filters, size: 1 })).total,
    enabled,
  }).data;
}

function ReportTable({ rows }: { rows: Row[] }) {
  return (
    <Table<Row>
      size="small"
      rowKey={(row) => JSON.stringify(row)}
      dataSource={rows}
      pagination={rows.length > 10 ? { pageSize: 10 } : false}
      scroll={{ x: "max-content" }}
      columns={Object.keys(rows[0] ?? {}).map((key) => ({
        key,
        dataIndex: key,
        title: label(key),
        render: (value: unknown) => cell(key, value),
      }))}
    />
  );
}

export function DashboardPage() {
  const can = useCan();
  const [range, setRange] = useState<[string, string] | null>(null);
  const [from, to] = range ?? [undefined, undefined];
  const today = todayInIndia();

  const dashboard = useQuery({
    queryKey: ["dashboard", "range", from, to],
    queryFn: () => fetchDashboard(from, to),
  });
  const todays = useQuery({
    queryKey: ["dashboard", "range", today, today],
    queryFn: () => fetchDashboard(today, today),
    refetchInterval: 60_000,
  });

  const customers = useTotal("customers", {}, can("users:read"));
  const workers = useTotal("workers", {}, can("experts:read"));
  const active = useQueries({
    queries: ACTIVE.map((status) => ({
      queryKey: ["records", "bookings", "total", { status }],
      queryFn: async () => (await api.get<RecordPage>("/admin/records/bookings", { status, size: 1 })).total,
      enabled: can("bookings:read"),
      refetchInterval: 60_000,
    })),
  });
  const activeBookings = active.every((q) => q.data !== undefined)
    ? active.reduce((sum, q) => sum + q.data!, 0)
    : undefined;

  const useReport = (name: string) =>
    useQuery({
      queryKey: ["report", name, from, to],
      queryFn: () => api.get<Row[]>(`/admin/reports/${name}`, { from, to }),
      enabled: can("reports:read"),
    });
  const revenue = useReport("revenue-by-day");
  const services = useReport("revenue-by-service");
  const refunds = useReport("refunds");

  const recent = useQuery({
    queryKey: ["records", can("audit:read") ? "audit-log" : "bookings", "recent"],
    queryFn: () =>
      api.get<RecordPage>(`/admin/records/${can("audit:read") ? "audit-log" : "bookings"}`, { size: 8 }),
    enabled: can("audit:read") || can("bookings:read"),
  });

  return (
    <Page
      title="Dashboard"
      note="Figures come from the backend. The date range covers the last 30 days unless you choose another."
      actions={
        <DatePicker.RangePicker
          onChange={(_, text) => setRange(text && text[0] && text[1] ? [text[0], text[1]] : null)}
        />
      }
    >
      <Load query={dashboard} isEmpty={() => false}>
        {(data) => {
          const count = (status: string) => data.bookingsByStatus.find((b) => b.status === status)?.count ?? 0;
          return (
            <div className="stack">
              <div className="tiles">
                {can("users:read") && <Tile title="Total customers" value={customers} to="/customers" />}
                {can("experts:read") && <Tile title="Total workers" value={workers} to="/workers" />}
                <Tile title="Workers online now" value={data.now.workersOnline} />
                <Tile
                  title="Documents to review"
                  value={data.now.documentsInReview}
                  to={can("verification:read") ? "/verification" : undefined}
                />
                <Tile title="Today's bookings" value={todays.data?.daily.reduce((n, d) => n + d.bookings, 0)} />
                {can("bookings:read") && (
                  <Tile title="Active bookings now" value={activeBookings} to="/bookings" />
                )}
                <Tile title="Completed in range" value={count("COMPLETED")} />
                <Tile title="Cancelled in range" value={count("CANCELLED")} />
                <Tile title="New customers in range" value={data.newCustomers} />
                <Tile title="New workers in range" value={data.newWorkers} />
              </div>

              {data.money && (
                <Card size="small" title="Money from completed visits in range">
                  <Alert
                    type="info"
                    showIcon
                    className="gap-bottom"
                    title="Customer payments are not company income. Platform revenue is what is left after tax and worker pay."
                    description="Payment gateway charges and other costs are not deducted. Payments run in sandbox mode: no real money has moved."
                  />
                  <div className="tiles">
                    <Tile title="Customer payment volume" value={money(data.money.completedValue)} />
                    <Tile title="Platform revenue" value={money(data.money.platformRevenue)} />
                    <Tile title="Worker earnings" value={money(data.money.workerPay)} />
                    <Tile title="Platform fees (in volume)" value={money(data.money.platformFees)} />
                    <Tile title="Tax collected" value={money(data.money.tax)} />
                    <Tile title="Discounts given" value={money(data.money.discounts)} />
                    {data.payoutsWaiting && (
                      <Tile
                        title={`Pending payouts (${data.payoutsWaiting.count})`}
                        value={money(data.payoutsWaiting.amount)}
                        to="/finance"
                      />
                    )}
                  </div>
                </Card>
              )}

              <div className="two-columns">
                <Card size="small" title="Booking trend">
                  {data.daily.length === 0 ? (
                    "No bookings in this range."
                  ) : (
                    <Chart
                      title="Bookings per day"
                      type="line"
                      categories={data.daily.map((d) => onDay(d.day))}
                      series={[
                        { name: "Bookings", data: data.daily.map((d) => d.bookings) },
                        { name: "Completed", data: data.daily.map((d) => d.completed) },
                        { name: "Cancelled", data: data.daily.map((d) => d.cancelled) },
                      ]}
                    />
                  )}
                </Card>
                {can("reports:read") && (
                  <Card size="small" title="Revenue trend (rupees)">
                    <Load query={revenue} empty="No completed visits in this range">
                      {(rows) => (
                        <Chart
                          title="Customer payments and platform revenue per day"
                          type="bar"
                          categories={rows.map((r) => onDay(String(r.day)))}
                          series={[
                            { name: "Customer payments", data: rows.map((r) => Number(r.customerPaid)) },
                            { name: "Platform revenue", data: rows.map((r) => Number(r.platformRevenue)) },
                          ]}
                        />
                      )}
                    </Load>
                  </Card>
                )}
              </div>

              {can("reports:read") && (
                <div className="two-columns">
                  <Card size="small" title="Service performance">
                    <Load query={services} empty="No completed visits in this range">
                      {(rows) => <ReportTable rows={rows} />}
                    </Load>
                  </Card>
                  <Card size="small" title="Refunds">
                    <Load query={refunds} empty="No refunds in this range">
                      {(rows) => <ReportTable rows={rows} />}
                    </Load>
                  </Card>
                </div>
              )}

              <div className="two-columns">
                <Card size="small" title="City performance">
                  <Alert
                    type="warning"
                    showIcon
                    title="Not available yet"
                    description="The backend has no city-wise report, so no figures are shown here."
                  />
                </Card>
                {(can("audit:read") || can("bookings:read")) && (
                  <Card size="small" title={can("audit:read") ? "Recent admin activity" : "Recent bookings"}>
                    {recent.data ? (
                      <ReportTable
                        rows={recent.data.items.map((r) =>
                          can("audit:read")
                            ? { createdAt: r.createdAt, action: label(String(r.action)), actorId: r.actorId }
                            : { createdAt: r.createdAt, code: r.code, service: r.service, status: r.status },
                        )}
                      />
                    ) : (
                      <Skeleton active />
                    )}
                  </Card>
                )}
              </div>
            </div>
          );
        }}
      </Load>
    </Page>
  );
}
