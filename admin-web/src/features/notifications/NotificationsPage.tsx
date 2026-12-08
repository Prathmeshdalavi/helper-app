import { Alert, Form, Input, Select, Tabs } from "antd";
import { api } from "@/api/client";
import { FormModal } from "@/components/FormModal";
import { Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { SettingsTable } from "@/features/settings/SettingsTable";
import { useAction } from "@/hooks/useAction";

interface Announcement {
  kind: "info" | "incentive";
  title: string;
  body: string;
}

export function NotificationsPage() {
  const can = useCan();
  const publish = useAction((body: Announcement) => api.post("/admin/announcements", body), {
    success: "Announcement published",
    invalidate: ["records"],
  });

  return (
    <Page
      title="Notifications"
      actions={
        can("announcements:write") && (
          <FormModal<Announcement>
            trigger="New announcement"
            title="Announcement to workers"
            okText="Publish"
            buttonProps={{ type: "primary" }}
            initial={{ kind: "info" }}
            note={
              <Alert
                type="warning"
                showIcon
                className="gap-bottom"
                title="Published at once. The backend cannot edit or withdraw it afterwards."
              />
            }
            onSubmit={(v) => publish.mutateAsync(v)}
          >
            <Form.Item name="kind" label="Kind">
              <Select options={[{ value: "info", label: "Information" }, { value: "incentive", label: "Incentive" }]} />
            </Form.Item>
            <Form.Item name="title" label="Title" rules={[{ required: true }]}>
              <Input maxLength={100} showCount />
            </Form.Item>
            <Form.Item name="body" label="Message" rules={[{ required: true }]}>
              <Input.TextArea maxLength={500} showCount />
            </Form.Item>
          </FormModal>
        )
      }
    >
      <Alert
        type="warning"
        showIcon
        className="gap-bottom"
        title="Push, SMS, email and WhatsApp delivery need a provider that has not been chosen."
        description="Editing message templates per language and viewing delivery history are not available in the backend yet."
      />
      <Tabs
        destroyOnHidden
        items={[
          { key: "announcements", label: "Announcements", children: <RecordTable name="announcements" hide={["id"]} /> },
          { key: "preferences", label: "Customer preferences", children: <RecordTable name="notification-preferences" /> },
          ...(can("config:read")
            ? [
                {
                  key: "settings",
                  label: "Reminder and notification settings",
                  children: <SettingsTable modules={["notifications"]} />,
                },
              ]
            : []),
        ]}
      />
    </Page>
  );
}
