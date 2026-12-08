import { Alert, Button, Empty, Skeleton, Space, Typography } from "antd";
import type { ReactNode } from "react";
import { ApiError } from "@/api/client";

export function Page(props: { title: string; note?: ReactNode; actions?: ReactNode; children: ReactNode }) {
  return (
    <section className="page">
      <header className="page-head">
        <div>
          <Typography.Title level={3} className="page-title">
            {props.title}
          </Typography.Title>
          {props.note && <Typography.Text type="secondary">{props.note}</Typography.Text>}
        </div>
        {props.actions && <Space wrap>{props.actions}</Space>}
      </header>
      {props.children}
    </section>
  );
}

export function ErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  const status = error instanceof ApiError ? error.status : 0;
  return (
    <Alert
      type={status === 403 ? "warning" : "error"}
      showIcon
      title={status === 403 ? "Not allowed" : "Could not load"}
      description={error instanceof Error ? error.message : "Something went wrong."}
      action={onRetry && status !== 403 ? <Button onClick={onRetry}>Try again</Button> : undefined}
    />
  );
}

interface Loadable<T> {
  data: T | undefined;
  error: unknown;
  isPending: boolean;
  refetch: () => unknown;
}

/** Skeleton while loading, the error with a retry, an empty state, or the content. */
export function Load<T>(props: {
  query: Loadable<T>;
  empty?: string;
  isEmpty?: (data: T) => boolean;
  children: (data: T) => ReactNode;
}) {
  const { data, error, isPending, refetch } = props.query;
  if (isPending) return <Skeleton active paragraph={{ rows: 4 }} />;
  if (data === undefined) return <ErrorState error={error} onRetry={() => void refetch()} />;
  const empty = props.isEmpty ? props.isEmpty(data) : Array.isArray(data) && data.length === 0;
  if (empty) return <Empty description={props.empty ?? "Nothing here yet"} />;
  return <>{props.children(data)}</>;
}
