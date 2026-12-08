import { DownloadOutlined, ReloadOutlined } from "@ant-design/icons";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { App, Button, DatePicker, Dropdown, Empty, Input, Select, Skeleton, Space, Table } from "antd";
import type { TableProps } from "antd";
import { useState, type ReactNode } from "react";
import { useSearchParams } from "react-router-dom";
import { api, ApiError } from "@/api/client";
import { download, type ExportFormat } from "@/api/download";
import { label } from "@/lib/format";
import { cell } from "./cells";
import { filterOptions } from "./filterOptions";
import { ErrorState } from "./Page";

export interface RecordMeta {
  columns: string[];
  filters: string[];
  searchable: boolean;
  dateFilter: boolean;
  defaultSort: string;
}

export type Row = Record<string, unknown>;

export interface RecordPage {
  items: Row[];
  page: number;
  size: number;
  total: number;
  totalPages: number;
}

/** Which lists this role may read, and what each can be filtered and sorted by. */
export function useRecordCatalog() {
  return useQuery({
    queryKey: ["record-catalog"],
    queryFn: () => api.get<Record<string, RecordMeta>>("/admin/records"),
    staleTime: Infinity,
  });
}

export interface RecordTableProps {
  name: string;
  /** Filters the page sets itself; they are not shown as controls. */
  fixed?: Record<string, string>;
  /** Columns not worth a place on this page. */
  hide?: string[];
  render?: Record<string, (value: unknown, row: Row) => ReactNode>;
  actions?: (row: Row) => ReactNode;
  /** Refresh every so many milliseconds while the page is visible. */
  pollMs?: number;
}

export function RecordTable(props: RecordTableProps) {
  const catalog = useRecordCatalog();
  if (catalog.isPending) return <Skeleton active />;
  if (!catalog.data) return <ErrorState error={catalog.error} onRetry={() => void catalog.refetch()} />;
  const meta = catalog.data[props.name];
  if (!meta) {
    return <ErrorState error={new ApiError("Your role cannot read these records.", 403, "FORBIDDEN")} />;
  }
  return <Records {...props} meta={meta} />;
}

function Records({ meta, name, fixed, hide, render, actions, pollMs }: RecordTableProps & { meta: RecordMeta }) {
  const { message } = App.useApp();
  const [url] = useSearchParams();
  const [filters, setFilters] = useState<Record<string, string>>(() =>
    Object.fromEntries(meta.filters.flatMap((f) => (url.get(f) ? [[f, url.get(f)!]] : []))),
  );
  const [search, setSearch] = useState("");
  const [range, setRange] = useState<[string, string] | null>(null);
  const [sort, setSort] = useState(meta.defaultSort);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const [exporting, setExporting] = useState(false);

  const criteria = { ...filters, ...fixed, q: search, from: range?.[0], to: range?.[1], sort };
  const query = useQuery({
    queryKey: ["records", name, criteria, page, size],
    queryFn: () => api.get<RecordPage>(`/admin/records/${name}`, { ...criteria, page, size }),
    placeholderData: keepPreviousData,
    refetchInterval: pollMs,
  });

  const setFilter = (key: string, value: string | undefined) => {
    setPage(0);
    setFilters((current) => {
      const next = { ...current };
      if (value) next[key] = value;
      else delete next[key];
      return next;
    });
  };

  async function exportAs(format: ExportFormat) {
    setExporting(true);
    try {
      const file = await download(`/admin/records/${name}`, criteria, format);
      if (file.truncated) {
        message.warning(`${file.name} was cut at the row limit. Narrow the filters to get everything.`, 8);
      } else {
        message.success(`Downloaded ${file.name}`);
      }
    } catch (e) {
      message.error(e instanceof Error ? e.message : "Export failed");
    } finally {
      setExporting(false);
    }
  }

  const sortKey = sort.replace(/^-/, "");
  const columns: TableProps<Row>["columns"] = meta.columns
    .filter((c) => !hide?.includes(c))
    .map((c) => ({
      key: c,
      dataIndex: c,
      title: label(c),
      sorter: true,
      sortOrder: sortKey === c ? (sort.startsWith("-") ? "descend" : "ascend") : null,
      render: (value: unknown, row: Row) => (render?.[c] ? render[c](value, row) : cell(c, value)),
    }));
  if (actions) {
    columns.push({ key: "actions", title: "Actions", render: (_, row) => <Space wrap>{actions(row)}</Space> });
  }

  const controls = meta.filters.filter((f) => !(fixed && f in fixed));

  return (
    <div className="records">
      <Space wrap className="toolbar">
        {meta.searchable && (
          <Input.Search
            allowClear
            placeholder="Search"
            aria-label="Search"
            className="control-wide"
            onSearch={(value) => {
              setPage(0);
              setSearch(value.trim());
            }}
          />
        )}
        {controls.map((f) => {
          const options = filterOptions(name, f);
          return options ? (
            <Select
              key={f}
              allowClear
              className="control"
              aria-label={label(f)}
              placeholder={label(f)}
              value={filters[f]}
              onChange={(value) => setFilter(f, value)}
              options={options.map((value) => ({ value, label: label(value) }))}
            />
          ) : (
            <Input
              key={`${f}:${filters[f] ?? ""}`}
              allowClear
              className="control"
              aria-label={label(f)}
              placeholder={label(f)}
              defaultValue={filters[f]}
              onPressEnter={(e) => setFilter(f, e.currentTarget.value.trim())}
              onBlur={(e) => e.target.value.trim() !== (filters[f] ?? "") && setFilter(f, e.target.value.trim())}
              onClear={() => setFilter(f, undefined)}
            />
          );
        })}
        {meta.dateFilter && (
          <DatePicker.RangePicker
            onChange={(_, text) => {
              setPage(0);
              setRange(text && text[0] && text[1] ? [text[0], text[1]] : null);
            }}
          />
        )}
        <Button icon={<ReloadOutlined />} onClick={() => void query.refetch()} loading={query.isFetching}>
          Refresh
        </Button>
        <Dropdown
          menu={{
            items: [
              { key: "csv", label: "CSV" },
              { key: "xlsx", label: "Excel" },
              { key: "pdf", label: "PDF" },
            ],
            onClick: ({ key }) => void exportAs(key as ExportFormat),
          }}
        >
          <Button icon={<DownloadOutlined />} loading={exporting}>
            Export
          </Button>
        </Dropdown>
      </Space>

      {query.error ? (
        <ErrorState error={query.error} onRetry={() => void query.refetch()} />
      ) : query.isPending ? (
        <Skeleton active paragraph={{ rows: 6 }} />
      ) : (
        <Table<Row>
          size="small"
          rowKey={(row) => String(row.id ?? JSON.stringify(row))}
          columns={columns}
          dataSource={query.data.items}
          loading={query.isPlaceholderData}
          scroll={{ x: "max-content" }}
          locale={{ emptyText: <Empty description="No records match" /> }}
          pagination={{
            current: page + 1,
            pageSize: size,
            total: query.data.total,
            showSizeChanger: true,
            pageSizeOptions: [10, 20, 50, 100],
            showTotal: (total) => `${total} records`,
          }}
          onChange={(pagination, _, sorter, extra) => {
            if (extra.action === "sort") {
              const s = Array.isArray(sorter) ? sorter[0] : sorter;
              setSort(s?.order ? `${s.order === "descend" ? "-" : ""}${String(s.columnKey)}` : meta.defaultSort);
              setPage(0);
              return;
            }
            setPage((pagination.current ?? 1) - 1);
            setSize(pagination.pageSize ?? 20);
          }}
        />
      )}
    </div>
  );
}
