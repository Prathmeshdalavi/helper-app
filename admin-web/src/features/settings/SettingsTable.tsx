import { Button, Input, Select, Space, Table, Tag, Tooltip } from "antd";
import { useState } from "react";
import { Load } from "@/components/Page";
import { label } from "@/lib/format";
import { readable, STATUS_TEXT, useSettings, type Setting } from "./api";
import { SettingDrawer } from "./SettingDrawer";

/** The settings catalogue the backend publishes; `modules` limits it to some of them. */
export function SettingsTable({ modules }: { modules?: string[] }) {
  const query = useSettings();
  const [module, setModule] = useState<string>();
  const [status, setStatus] = useState<Setting["status"]>();
  const [search, setSearch] = useState("");
  const [open, setOpen] = useState<Setting | null>(null);

  return (
    <div className="panel">
      <Load query={query}>
        {(all) => {
          const mine = modules ? all.filter((s) => modules.includes(s.module)) : all;
          const rows = mine.filter(
            (s) =>
              (!module || s.module === module) &&
              (!status || s.status === status) &&
              s.key.toLowerCase().includes(search),
          );
          return (
            <>
              <Space wrap className="toolbar">
                <Input.Search
                  allowClear
                  className="control-wide"
                  placeholder="Search settings"
                  aria-label="Search settings"
                  onChange={(e) => setSearch(e.target.value.trim().toLowerCase())}
                />
                <Select
                  allowClear
                  className="control"
                  aria-label="Module"
                  placeholder="Module"
                  value={module}
                  onChange={setModule}
                  options={[...new Set(mine.map((s) => s.module))].map((m) => ({ value: m, label: label(m) }))}
                />
                <Select
                  allowClear
                  className="control"
                  aria-label="Working status"
                  placeholder="Working status"
                  value={status}
                  onChange={setStatus}
                  options={Object.entries(STATUS_TEXT).map(([value, s]) => ({ value: value as Setting["status"], label: s.text }))}
                />
              </Space>
              <Table<Setting>
                size="small"
                rowKey="key"
                scroll={{ x: "max-content" }}
                dataSource={rows}
                pagination={{ defaultPageSize: 20, showTotal: (t) => `${t} settings` }}
                columns={[
                  {
                    title: "Setting",
                    dataIndex: "key",
                    render: (key: string, s) => (
                      <Button type="link" className="link-button" onClick={() => setOpen(s)}>
                        {key}
                      </Button>
                    ),
                  },
                  { title: "Module", dataIndex: "module", render: (m: string) => label(m) },
                  { title: "Business-wide value", render: (_, s) => readable(s.key, s.value) },
                  {
                    title: "Status",
                    render: (_, s) => (
                      <Tooltip title={s.statusNote ?? STATUS_TEXT[s.status].help}>
                        <Tag color={STATUS_TEXT[s.status].color}>{STATUS_TEXT[s.status].text}</Tag>
                      </Tooltip>
                    ),
                  },
                  {
                    title: "Your access",
                    render: (_, s) => (s.canApprove ? "Propose and approve" : s.canPropose ? "Propose" : "View"),
                  },
                ]}
              />
            </>
          );
        }}
      </Load>
      <SettingDrawer setting={open} onClose={() => setOpen(null)} />
    </div>
  );
}
