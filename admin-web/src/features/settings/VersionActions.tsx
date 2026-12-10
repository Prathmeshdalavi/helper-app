import { App, Checkbox, Form, Input, Space, Tag } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { useSession } from "@/features/auth/store";
import { useAction } from "@/hooks/useAction";
import { APPROVED_STATES, type Setting, type Version } from "./api";

type Step = { path: "submit" | "approve" | "reject" | "withdraw" | "rollback"; body?: unknown };

const DONE: Record<Step["path"], string> = {
  submit: "Sent for approval",
  approve: "Approved",
  reject: "Rejected",
  withdraw: "Withdrawn",
  rollback: "Rollback saved as a new draft. Submit it for approval.",
};

/**
 * The maker-checker steps of one configuration change. Buttons follow the backend's rules, and the
 * backend enforces them again.
 */
export function VersionActions({
  setting,
  version,
}: {
  setting: Pick<Setting, "canPropose" | "canApprove" | "needsSecondApprover" | "needsAppsReady">;
  version: Pick<Version, "id" | "state" | "changedBy">;
}) {
  const me = useSession((s) => s.me);
  const { message } = App.useApp();
  const run = useAction(
    ({ path, body }: Step) => api.post(`/admin/config/versions/${version.id}/${path}`, body),
    { invalidate: ["config", "records"], onSuccess: (_, { path }) => message.success(DONE[path]) },
  );
  const act = async (step: Step) => {
    await run.mutateAsync(step);
  };
  const own = version.changedBy === me?.id;
  const size = "small" as const;

  return (
    <Space wrap>
      {version.state === "DRAFT" && setting.canPropose && (
        <ConfirmButton size={size} type="primary" title="Send this change for approval?" onConfirm={() => act({ path: "submit" })}>
          Submit
        </ConfirmButton>
      )}

      {version.state === "PENDING_APPROVAL" && setting.canApprove && (
        <>
          {own && setting.needsSecondApprover ? (
            <Tag color="gold">Needs another administrator</Tag>
          ) : (
            <FormModal<{ note?: string; appsAreReady?: boolean }>
              trigger="Approve"
              title="Approve change"
              okText="Approve"
              buttonProps={{ size, type: "primary" }}
              onSubmit={(body) => act({ path: "approve", body })}
            >
              <Form.Item name="note" label="Note">
                <Input.TextArea maxLength={300} />
              </Form.Item>
              {setting.needsAppsReady && (
                <Form.Item name="appsAreReady" valuePropName="checked">
                  <Checkbox>I have confirmed that the customer and worker apps are ready for this</Checkbox>
                </Form.Item>
              )}
            </FormModal>
          )}
          <FormModal<{ reason: string }>
            trigger="Reject"
            title="Reject change"
            okText="Reject"
            buttonProps={{ size, danger: true }}
            onSubmit={(body) => act({ path: "reject", body })}
          >
            <Form.Item name="reason" label="Reason" rules={[{ required: true }]}>
              <Input.TextArea maxLength={300} />
            </Form.Item>
          </FormModal>
        </>
      )}

      {(version.state === "DRAFT" || version.state === "PENDING_APPROVAL") && setting.canPropose && (
        <ConfirmButton size={size} title="Withdraw this change?" onConfirm={() => act({ path: "withdraw" })}>
          Withdraw
        </ConfirmButton>
      )}

      {APPROVED_STATES.includes(version.state) && setting.canPropose && (
        <FormModal<{ reason: string }>
          trigger="Roll back"
          title="Roll back to the value before this change"
          okText="Create rollback draft"
          buttonProps={{ size }}
          onSubmit={(body) => act({ path: "rollback", body })}
        >
          <Form.Item name="reason" label="Reason" rules={[{ required: true }]}>
            <Input.TextArea maxLength={300} />
          </Form.Item>
        </FormModal>
      )}
    </Space>
  );
}
