import { useQuery } from "@tanstack/react-query";
import { Card, Input, Table } from "antd";
import { useState } from "react";
import { Link } from "react-router-dom";
import { api } from "@/api/client";
import { cell } from "@/components/cells";
import { Load, Page } from "@/components/Page";
import type { Row } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { label, when } from "@/lib/format";
import { KycActions } from "./KycActions";

interface Document {
  expertId: string;
  code: string;
  name: string;
  type: string;
  status: string;
  updatedAt: string;
}

export function VerificationPage() {
  const can = useCan();
  const [search, setSearch] = useState("");
  const queue = useQuery({
    queryKey: ["kyc", "inReview"],
    queryFn: () => api.get<Document[]>("/admin/kyc", { status: "inReview" }),
    refetchInterval: 60_000,
  });
  const expiring = useQuery({
    queryKey: ["kyc", "reverification"],
    queryFn: () => api.get<Row[]>("/admin/kyc-reverification"),
  });

  return (
    <Page title="Verification" note="Identity, police and other documents waiting for a decision.">
      <div className="stack">
        <Card size="small" title="Waiting for review">
          <Input.Search
            allowClear
            placeholder="Search name or code"
            aria-label="Search name or code"
            className="control-wide toolbar"
            onChange={(e) => setSearch(e.target.value.trim().toLowerCase())}
          />
          <Load query={queue} empty="No documents are waiting">
            {(rows) => (
              <Table<Document>
                size="small"
                scroll={{ x: "max-content" }}
                rowKey={(r) => `${r.expertId}:${r.type}`}
                dataSource={rows.filter((r) => `${r.name} ${r.code}`.toLowerCase().includes(search))}
                columns={[
                  {
                    title: "Worker",
                    render: (_, r) =>
                      can("experts:read") ? <Link to={`/workers/${r.expertId}`}>{r.name || r.code}</Link> : r.name || r.code,
                  },
                  { title: "Code", dataIndex: "code" },
                  { title: "Document", dataIndex: "type", render: (t: string) => label(t) },
                  { title: "Submitted", dataIndex: "updatedAt", render: (v: string) => when(v) },
                  { title: "Actions", render: (_, r) => <KycActions {...r} /> },
                ]}
              />
            )}
          </Load>
        </Card>
        <Card size="small" title="Due for re-verification">
          <Load query={expiring} empty="No documents are due">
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
        </Card>
      </div>
    </Page>
  );
}
