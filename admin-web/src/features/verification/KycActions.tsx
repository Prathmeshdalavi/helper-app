import { Form, Input, Space } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { SecureImage } from "@/components/SecureImage";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { label } from "@/lib/format";

export function KycActions({ expertId, type, status }: { expertId: string; type: string; status: string }) {
  const can = useCan();
  const decide = useAction(
    (body: { status: "verified" | "rejected"; reason?: string }) => api.put(`/admin/kyc/${expertId}/${type}`, body),
    { success: "Decision recorded", invalidate: ["kyc", "worker", "records", "dashboard", "onboarding"] },
  );
  if (!can("verification:read")) return null;
  return (
    <Space wrap>
      <SecureImage url={`/admin/kyc/${expertId}/${type}/file`} label={`View ${label(type).toLowerCase()}`} />
      {can("verification:write") && status === "inReview" && (
        <>
          <ConfirmButton
            size="small"
            type="primary"
            title={`Mark this ${label(type).toLowerCase()} as verified?`}
            onConfirm={() => decide.mutateAsync({ status: "verified" })}
          >
            Verify
          </ConfirmButton>
          <FormModal<{ reason: string }>
            trigger="Reject"
            title="Reject document"
            okText="Reject"
            buttonProps={{ size: "small", danger: true }}
            onSubmit={({ reason }) => decide.mutateAsync({ status: "rejected", reason })}
          >
            <Form.Item name="reason" label="Reason shown to the worker" rules={[{ required: true }]}>
              <Input.TextArea maxLength={200} showCount />
            </Form.Item>
          </FormModal>
        </>
      )}
    </Space>
  );
}
