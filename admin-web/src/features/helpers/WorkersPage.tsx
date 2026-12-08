import { Link } from "react-router-dom";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";

export function WorkersPage() {
  return (
    <Page title="Workers">
      <RecordTable
        name="workers"
        hide={["id"]}
        render={{ name: (name, row) => <Link to={`/workers/${row.id}`}>{String(name || "Unnamed")}</Link> }}
      />
    </Page>
  );
}
