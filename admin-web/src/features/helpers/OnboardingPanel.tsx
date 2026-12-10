import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Checkbox, Form, Input, Table, Tag } from "antd";
import { api } from "@/api/client";
import { ConfirmButton } from "@/components/Confirm";
import { Load } from "@/components/Page";
import { useCan } from "@/features/auth/permissions";
import { useAction } from "@/hooks/useAction";
import { label } from "@/lib/format";

interface Reference {
  id: string;
  name: string;
  phone: string;
  relation: string;
  verified: boolean;
}

interface Checks {
  dateOfBirth: string | null;
  addressProofVerified: boolean;
  livenessVerified: boolean;
  skillAssessed: boolean;
  trainingPassed: boolean;
  approved: boolean;
}

interface Onboarding extends Checks {
  references: Reference[];
  missing: string[];
  clearedForSensitiveServices: boolean;
  enforced: boolean;
}

const BOXES: [keyof Checks, string][] = [
  ["addressProofVerified", "Address proof verified"],
  ["livenessVerified", "Liveness check passed"],
  ["skillAssessed", "Skill assessment done"],
  ["trainingPassed", "Training passed"],
  ["approved", "Approved for work"],
];

/** Skill, training and background checks, and the final approval. */
export function OnboardingPanel({ expertId }: { expertId: string }) {
  const can = useCan();
  const query = useQuery({
    queryKey: ["onboarding", expertId],
    queryFn: () => api.get<Onboarding>(`/admin/experts/${expertId}/onboarding`),
  });
  const save = useAction((checks: Checks) => api.put(`/admin/experts/${expertId}/onboarding`, checks), {
    success: "Checks saved",
    invalidate: ["onboarding"],
  });
  const verify = useAction(
    (referenceId: string) => api.put(`/admin/experts/${expertId}/references/${referenceId}/verify`),
    { success: "Reference verified", invalidate: ["onboarding"] },
  );
  const writable = can("verification:write");

  return (
    <Card size="small" title="Verification and training">
      <Load query={query} isEmpty={() => false}>
        {(data) => (
          <>
            <Alert
              className="gap-bottom"
              showIcon
              type={data.missing.length ? "warning" : "success"}
              title={
                data.missing.length
                  ? `Still missing: ${data.missing.map(label).join(", ")}`
                  : "All checks are complete"
              }
              description={
                data.enforced
                  ? undefined
                  : "Strict onboarding is switched off, so missing checks do not stop this worker from going online."
              }
            />
            <Form<Checks>
              name="onboarding"
              key={JSON.stringify(data)}
              layout="vertical"
              disabled={!writable || save.isPending}
              initialValues={data}
              onFinish={(values) => save.mutate({ ...values, dateOfBirth: values.dateOfBirth || null })}
            >
              <Form.Item name="dateOfBirth" label="Date of birth">
                <Input type="date" className="control" />
              </Form.Item>
              {BOXES.map(([name, text]) => (
                <Form.Item key={name} name={name} valuePropName="checked" noStyle>
                  <Checkbox>{text}</Checkbox>
                </Form.Item>
              ))}
              {writable && (
                <div className="toolbar">
                  <Button type="primary" htmlType="submit" loading={save.isPending}>
                    Save checks
                  </Button>
                </div>
              )}
            </Form>
            <Table<Reference>
              size="small"
              pagination={false}
              scroll={{ x: "max-content" }}
              rowKey="id"
              dataSource={data.references}
              locale={{ emptyText: "No references added by the worker" }}
              columns={[
                { title: "Reference", dataIndex: "name" },
                { title: "Phone", dataIndex: "phone" },
                { title: "Relation", dataIndex: "relation" },
                {
                  title: "Status",
                  render: (_, r) =>
                    r.verified ? (
                      <Tag color="green">Verified</Tag>
                    ) : writable ? (
                      <ConfirmButton
                        size="small"
                        title={`Confirm you have spoken to ${r.name}?`}
                        onConfirm={() => verify.mutateAsync(r.id)}
                      >
                        Mark verified
                      </ConfirmButton>
                    ) : (
                      <Tag color="gold">Not verified</Tag>
                    ),
                },
              ]}
            />
          </>
        )}
      </Load>
    </Card>
  );
}
