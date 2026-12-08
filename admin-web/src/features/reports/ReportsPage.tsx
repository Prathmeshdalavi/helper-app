import { DownloadOutlined } from "@ant-design/icons";
import { useQuery } from "@tanstack/react-query";
import { App, Button, DatePicker, Select, Space, Table } from "antd";
import { useState } from "react";
import { api } from "@/api/client";
import { download, type ExportFormat } from "@/api/download";
import { cell } from "@/components/cells";
import { Load, Page } from "@/components/Page";
import { RecordTable, useRecordCatalog, type Row } from "@/components/RecordTable";
import { label } from "@/lib/format";

const REPORTS = [
  { value: "revenue-by-day", label: "Revenue by day" },
  { value: "revenue-by-service", label: "Revenue by service" },
  { value: "worker-earnings", label: "Worker earnings" },
  { value: "refunds", label: "Refunds" },
  { value: "tax", label: "Tax recorded on completed visits" },
  { value: "reconciliation", label: "Financial reconciliation" },
];
const LISTS = ["bookings", "customers", "workers", "payments", "payouts", "refunds", "ledger"];

export function ReportsPage() {
  const { message } = App.useApp();
  const catalog = useRecordCatalog();
  const [name, setName] = useState(REPORTS[0].value);
  const [list, setList] = useState<string>();
  const [range, setRange] = useState<[string, string] | null>(null);
  const [busy, setBusy] = useState<ExportFormat>();
  const params = { from: range?.[0], to: range?.[1] };
  const report = useQuery({
    queryKey: ["report", name, params.from, params.to],
    queryFn: () => api.get<Row[]>(`/admin/reports/${name}`, params),
  });

  async function save(format: ExportFormat) {
    setBusy(format);
    try {
      const file = await download(`/admin/reports/${name}`, params, format);
      if (file.truncated) message.warning(`${file.name} was cut at the row limit. Choose a shorter range.`, 8);
      else message.success(`Downloaded ${file.name}`);
    } catch (e) {
      message.error(e instanceof Error ? e.message : "Export failed");
    } finally {
      setBusy(undefined);
    }
  }

  const available = LISTS.filter((l) => catalog.data?.[l]);

  return (
    <Page title="Reports" note="Dates are India time. Without a range, the last 30 days are used.">
      <div className="stack">
        <div className="panel">
          <Space wrap className="toolbar">
            <Select aria-label="Report" className="control-wide" value={name} onChange={setName} options={REPORTS} />
            <DatePicker.RangePicker
              onChange={(_, text) => setRange(text && text[0] && text[1] ? [text[0], text[1]] : null)}
            />
            {(["csv", "xlsx", "pdf"] as const).map((format) => (
              <Button
                key={format}
                icon={<DownloadOutlined />}
                loading={busy === format}
                disabled={!!busy}
                onClick={() => void save(format)}
              >
                {format === "xlsx" ? "Excel" : format.toUpperCase()}
              </Button>
            ))}
          </Space>
          <Load query={report} empty="No data in this range">
            {(rows) => (
              <Table<Row>
                size="small"
                scroll={{ x: "max-content" }}
                rowKey={(r) => JSON.stringify(r)}
                dataSource={rows}
                columns={Object.keys(rows[0]).map((key) => ({
                  key,
                  dataIndex: key,
                  title: label(key),
                  render: (value: unknown) => cell(key, value),
                }))}
              />
            )}
          </Load>
        </div>

        <div>
          <Select
            aria-label="Detailed list"
            className="control-wide toolbar"
            placeholder="Detailed list to view or export"
            value={list}
            onChange={setList}
            options={available.map((l) => ({ value: l, label: label(l) }))}
          />
          {list && <RecordTable key={list} name={list} />}
        </div>
      </div>
    </Page>
  );
}
