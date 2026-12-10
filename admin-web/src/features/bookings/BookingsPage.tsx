import { Segmented } from "antd";
import { useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";

const VIEWS: Record<string, Record<string, string> | undefined> = {
  All: undefined,
  Instant: { kind: "INSTANT" },
  Scheduled: { kind: "SCHEDULED" },
  "Waiting for worker": { status: "CONFIRMED" },
  Assigned: { status: "ASSIGNED" },
  "In progress": { status: "IN_PROGRESS" },
  Completed: { status: "COMPLETED" },
  Cancelled: { status: "CANCELLED" },
};

export function BookingsPage() {
  const [url] = useSearchParams();
  const [view, setView] = useState(
    () => Object.keys(VIEWS).find((name) => VIEWS[name]?.status === url.get("status")) ?? "All",
  );

  return (
    <Page title="Bookings">
      <Segmented
        className="toolbar scroll-x"
        options={Object.keys(VIEWS)}
        value={view}
        onChange={(value) => setView(String(value))}
      />
      <RecordTable
        key={view}
        name="bookings"
        fixed={VIEWS[view]}
        hide={["id"]}
        pollMs={30_000}
        render={{ code: (code, row) => <Link to={`/bookings/${row.id}`}>{String(code)}</Link> }}
      />
    </Page>
  );
}
