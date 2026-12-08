import { Alert, Tabs } from "antd";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { SettingsTable } from "@/features/settings/SettingsTable";

export function ServicesPage() {
  const list = (name: string) => <RecordTable name={name} hide={["id", "categoryId"]} />;
  return (
    <Page title="Services" note="The catalogue customers see.">
      <Alert
        type="info"
        showIcon
        className="gap-bottom"
        title="Service names, descriptions and list prices are read only: the backend has no API to edit them."
        description="Prices per city or service, availability and worker requirements are changed through the settings tab, with approval."
      />
      <Tabs
        destroyOnHidden
        items={[
          { key: "categories", label: "Categories", children: list("categories") },
          { key: "extras", label: "Extra services", children: list("extra-services") },
          { key: "options", label: "Durations and prices", children: list("booking-options") },
          {
            key: "rules",
            label: "Availability and qualification settings",
            children: <SettingsTable modules={["booking", "worker", "zones", "visit"]} />,
          },
        ]}
      />
    </Page>
  );
}
