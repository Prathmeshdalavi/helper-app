import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Card, Checkbox, Form, Input, InputNumber, Space, Table, Tabs, Tag } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { StatusTag } from "@/components/cells";
import { ConfirmButton } from "@/components/Confirm";
import { FormModal } from "@/components/FormModal";
import { Load, Page } from "@/components/Page";
import { RecordTable } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { useSession } from "@/features/auth/store";
import { SettingsTable } from "@/features/settings/SettingsTable";
import { useAction } from "@/hooks/useAction";
import { boundaryProblem } from "./boundary";

interface Zone {
  id: string;
  name: string;
  city: string;
  latitude: number;
  longitude: number;
  radiusKm: number;
  active: boolean;
  boundaryStatus: string;
  drawn: boolean;
}

type ZoneInput = Pick<Zone, "name" | "city" | "latitude" | "longitude" | "radiusKm" | "active">;

function ZoneFields() {
  return (
    <>
      <Form.Item name="name" label="Zone name" extra="Saving with an existing name updates that zone." rules={[{ required: true }]}>
        <Input maxLength={60} />
      </Form.Item>
      <Form.Item
        name="city"
        label="City"
        rules={[{ required: true, pattern: /^[A-Za-z][A-Za-z .'-]{1,39}$/, message: "Letters only, 2 to 40" }]}
      >
        <Input maxLength={40} />
      </Form.Item>
      <Form.Item name="latitude" label="Centre latitude" rules={[{ required: true }]}>
        <InputNumber min={-90} max={90} style={{ width: "100%" }} />
      </Form.Item>
      <Form.Item name="longitude" label="Centre longitude" rules={[{ required: true }]}>
        <InputNumber min={-180} max={180} style={{ width: "100%" }} />
      </Form.Item>
      <Form.Item name="radiusKm" label="Radius (km)" rules={[{ required: true }]}>
        <InputNumber min={0.1} max={50} style={{ width: "100%" }} />
      </Form.Item>
      <Form.Item name="active" valuePropName="checked">
        <Checkbox>Active (customers inside can book)</Checkbox>
      </Form.Item>
    </>
  );
}

function BoundaryEditor({ zone }: { zone: Zone }) {
  const can = useCan();
  const detail = useQuery({
    queryKey: ["zones", zone.id],
    queryFn: () => api.get<Zone & { boundary: unknown }>(`/admin/zones/${zone.id}`),
  });
  const save = useAction(
    (boundary: string | null) => api.put(`/admin/zones/${zone.id}/boundary`, { boundary }),
    { success: "Boundary saved. It is provisional until a super admin approves it.", invalidate: ["zones"] },
  );

  return (
    <Load query={detail} isEmpty={() => false}>
      {(data) => (
        <Form<{ boundary: string }>
          name="boundary"
          key={JSON.stringify(data.boundary)}
          layout="vertical"
          initialValues={{
            boundary: !data.boundary
              ? ""
              : typeof data.boundary === "string"
                ? data.boundary
                : JSON.stringify(data.boundary, null, 2),
          }}
          disabled={!can("zones:write")}
          onFinish={({ boundary }) => save.mutate(boundary.trim() || null)}
        >
          <Form.Item
            name="boundary"
            label={`Boundary of ${zone.name} (GeoJSON, longitude first). Leave empty to use the radius.`}
            rules={[
              {
                validator: (_, value: string) => {
                  const problem = boundaryProblem(value ?? "");
                  return problem ? Promise.reject(new Error(problem)) : Promise.resolve();
                },
              },
            ]}
          >
            <Input.TextArea rows={8} spellCheck={false} />
          </Form.Item>
          {can("zones:write") && (
            <Button type="primary" htmlType="submit" loading={save.isPending}>
              Save boundary
            </Button>
          )}
        </Form>
      )}
    </Load>
  );
}

function LocationCheck() {
  const [result, setResult] = useState<{ serviceable: boolean; zone: { city: string } | null; engine: string } | null>(null);
  const lookup = useAction(
    (v: { latitude: number; longitude: number }) =>
      api.get<{ serviceable: boolean; zone: { city: string } | null; engine: string }>("/admin/zones/lookup", v),
    { onSuccess: setResult },
  );
  return (
    <Card size="small" title="Is a location served?">
      <Form<{ latitude: number; longitude: number }> name="location-check" layout="inline" onFinish={(v) => lookup.mutate(v)}>
        <Form.Item name="latitude" label="Latitude" rules={[{ required: true }]}>
          <InputNumber min={-90} max={90} />
        </Form.Item>
        <Form.Item name="longitude" label="Longitude" rules={[{ required: true }]}>
          <InputNumber min={-180} max={180} />
        </Form.Item>
        <Button htmlType="submit" loading={lookup.isPending}>
          Check
        </Button>
      </Form>
      {result && (
        <Alert
          showIcon
          type={result.serviceable ? "success" : "warning"}
          title={result.serviceable ? `Served (${result.zone?.city})` : "Outside the service area"}
          description={`Checked with ${result.engine === "POSTGIS" ? "PostGIS" : "the application's own geometry"}.`}
        />
      )}
    </Card>
  );
}

export function ZonesPage() {
  const can = useCan();
  const superAdmin = useSession((s) => s.me?.role === "SUPER_ADMIN");
  const zones = useQuery({ queryKey: ["zones"], queryFn: () => api.get<Zone[]>("/admin/zones") });
  const [editing, setEditing] = useState<string>();
  const save = useAction((zone: ZoneInput) => api.put("/admin/zones", zone), {
    success: "Zone saved",
    invalidate: ["zones", "records"],
  });
  const approve = useAction((id: string) => api.post(`/admin/zones/${id}/boundary/approve`), {
    success: "Boundary approved",
    invalidate: ["zones", "records"],
  });

  const list = (
    <div className="stack">
      <div className="panel">
        <Load query={zones} empty="No zones yet">
          {(rows) => (
            <Table<Zone>
              size="small"
              rowKey="id"
              scroll={{ x: "max-content" }}
              dataSource={rows}
              columns={[
                { title: "Zone", dataIndex: "name", sorter: (a, b) => a.name.localeCompare(b.name) },
                {
                  title: "City",
                  dataIndex: "city",
                  filters: [...new Set(rows.map((z) => z.city))].map((c) => ({ text: c, value: c })),
                  onFilter: (value, z) => z.city === value,
                },
                { title: "Radius", render: (_, z) => `${z.radiusKm} km` },
                { title: "Active", render: (_, z) => (z.active ? <Tag color="green">Active</Tag> : <Tag>Off</Tag>) },
                {
                  title: "Boundary",
                  render: (_, z) => (
                    <Space>
                      <StatusTag value={z.boundaryStatus} />
                      {z.drawn ? "Drawn" : "Radius only"}
                    </Space>
                  ),
                },
                {
                  title: "Actions",
                  render: (_, z) => (
                    <Space wrap>
                      {can("zones:write") && (
                        <>
                          <FormModal<ZoneInput>
                            trigger="Edit"
                            title={`Edit ${z.name}`}
                            buttonProps={{ size: "small" }}
                            initial={z}
                            onSubmit={(v) => save.mutateAsync(v)}
                          >
                            <ZoneFields />
                          </FormModal>
                          <ConfirmButton
                            size="small"
                            danger={z.active}
                            title={`${z.active ? "Deactivate" : "Activate"} ${z.name}?`}
                            onConfirm={() =>
                              save.mutateAsync({
                                name: z.name,
                                city: z.city,
                                latitude: z.latitude,
                                longitude: z.longitude,
                                radiusKm: z.radiusKm,
                                active: !z.active,
                              })
                            }
                          >
                            {z.active ? "Deactivate" : "Activate"}
                          </ConfirmButton>
                        </>
                      )}
                      <Button size="small" onClick={() => setEditing(editing === z.id ? undefined : z.id)}>
                        Boundary
                      </Button>
                      {superAdmin && z.drawn && z.boundaryStatus === "PROVISIONAL" && (
                        <ConfirmButton
                          size="small"
                          type="primary"
                          title={`Approve the boundary of ${z.name}?`}
                          onConfirm={() => approve.mutateAsync(z.id)}
                        >
                          Approve boundary
                        </ConfirmButton>
                      )}
                    </Space>
                  ),
                },
              ]}
            />
          )}
        </Load>
      </div>
      {zones.data?.some((z) => z.id === editing) && (
        <Card size="small">
          <BoundaryEditor key={editing} zone={zones.data.find((z) => z.id === editing)!} />
        </Card>
      )}
      <LocationCheck />
    </div>
  );

  return (
    <Page
      title="Cities and zones"
      actions={
        can("zones:write") && (
          <FormModal<ZoneInput>
            trigger="Add zone"
            title="Add zone"
            buttonProps={{ type: "primary" }}
            initial={{ active: false }}
            onSubmit={(v) => save.mutateAsync(v)}
          >
            <ZoneFields />
          </FormModal>
        )
      }
    >
      <Alert
        type="info"
        showIcon
        className="gap-bottom"
        title="There is no interactive map: no map provider is connected. Zones are edited with coordinates and GeoJSON."
      />
      <Tabs
        destroyOnHidden
        items={[
          { key: "zones", label: "Zones", children: list },
          { key: "waitlist", label: "Outside-area waitlist", children: <RecordTable name="waitlist" /> },
          ...(can("config:read")
            ? [{ key: "settings", label: "Zone settings", children: <SettingsTable modules={["zones", "pricing"]} /> }]
            : []),
        ]}
      />
    </Page>
  );
}
