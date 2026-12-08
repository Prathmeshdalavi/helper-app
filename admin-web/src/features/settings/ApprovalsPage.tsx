import { Tabs } from "antd";
import { Link } from "react-router-dom";
import { Page } from "@/components/Page";
import { RecordTable, type Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { PayoutActions } from "@/features/payments/FinancePage";
import { readable, useSettings, type VersionState } from "./api";
import { VersionActions } from "./VersionActions";

const scope = (row: Row) =>
  [row.locationRef, row.serviceRef, row.workerRef].filter(Boolean).join(" / ") || "Whole business";

/** One list of everything waiting for a second person. */
export function ApprovalsPage() {
  const can = useCan();
  const settings = useSettings();

  const versions = (state: string) => (
    <RecordTable
      name="config-versions"
      fixed={{ state }}
      hide={["id", "state", "locationType", "serviceType", "workerType", "serviceRef", "workerRef", "approvedBy"]}
      render={{
        locationRef: (_, row) => scope(row),
        oldValue: (v, row) => readable(String(row.key), v as string | null),
        newValue: (v, row) => readable(String(row.key), v as string | null),
      }}
      actions={(row) => {
        const setting = settings.data?.find((s) => s.key === row.key);
        return setting ? (
          <VersionActions
            setting={setting}
            version={{ id: String(row.id), state: row.state as VersionState, changedBy: String(row.changedBy) }}
          />
        ) : null;
      }}
    />
  );

  return (
    <Page
      title="Approvals"
      note={
        <>
          Zone boundaries are approved on <Link to="/zones">Cities and zones</Link>.
        </>
      }
    >
      <Tabs
        destroyOnHidden
        items={[
          { key: "pending", label: "Settings waiting for approval", children: versions("PENDING_APPROVAL") },
          { key: "drafts", label: "Drafts", children: versions("DRAFT") },
          ...(can("finance:read")
            ? [
                {
                  key: "payouts",
                  label: "Payouts waiting",
                  children: (
                    <RecordTable
                      name="payouts"
                      fixed={{ status: "processing" }}
                      hide={["id", "status", "paidOn"]}
                      actions={(row) => <PayoutActions row={row} />}
                    />
                  ),
                },
              ]
            : []),
          { key: "active", label: "In effect", children: versions("ACTIVE") },
          { key: "scheduled", label: "Scheduled", children: versions("SCHEDULED") },
          { key: "replaced", label: "Replaced", children: versions("SUPERSEDED") },
        ]}
      />
    </Page>
  );
}
