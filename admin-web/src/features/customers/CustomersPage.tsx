import { Link } from "react-router-dom";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";

export function CustomersPage() {
  return (
    <Page title="Customers" note="Phone numbers and email addresses are masked by the server.">
      <RecordTable
        name="customers"
        hide={["id"]}
        render={{ name: (name, row) => <Link to={`/customers/${row.id}`}>{String(name || "Unnamed")}</Link> }}
      />
    </Page>
  );
}
