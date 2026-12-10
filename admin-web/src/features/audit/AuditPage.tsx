import { Tabs } from "antd";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";

export function AuditPage() {
  const can = useCan();
  return (
    <Page title="Activity log" note="What administrators and the system did. Entries cannot be changed.">
      <Tabs
        destroyOnHidden
        items={[
          { key: "admin", label: "Administrative activity", children: <RecordTable name="audit-log" hide={["id"]} /> },
          ...(can("config:read")
            ? [
                {
                  key: "config",
                  label: "Configuration changes",
                  children: <RecordTable name="config-versions" hide={["id"]} />,
                },
              ]
            : []),
        ]}
      />
    </Page>
  );
}
