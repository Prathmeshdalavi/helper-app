import { Page } from "@/components/Page";
import { SettingsTable } from "./SettingsTable";

export function SettingsPage() {
  return (
    <Page
      title="Business settings"
      note="Every change is a draft first, then approved. Only settings marked Working are fully applied."
    >
      <SettingsTable />
    </Page>
  );
}
