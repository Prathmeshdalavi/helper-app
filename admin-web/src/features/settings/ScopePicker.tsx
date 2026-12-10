import { useQuery } from "@tanstack/react-query";
import { Input, Select, Space } from "antd";
import { api } from "@/api/client";
import type { RecordPage } from "@/components/RecordTable";
import { useCan } from "@/features/auth/permissions";
import { label } from "@/lib/format";
import type { Scope, ScopeKind } from "./api";

/** One place, one kind of service and one kind of worker at most, as the backend requires. */
const GROUPS: Partial<Scope>[] = [
  { city: undefined, zoneId: undefined },
  { category: undefined, service: undefined },
  { level: undefined, workerId: undefined },
];
const LEVELS = ["SEED", "BLOOM", "SHINE", "STAR"];

export function narrow(scope: Scope, key: keyof Scope, value: string | undefined): Scope {
  const group = GROUPS.find((g) => key in g)!;
  const next: Scope = { ...scope, ...group };
  if (value) next[key] = value;
  return Object.fromEntries(Object.entries(next).filter(([, v]) => v)) as Scope;
}

export function useCatalogueTitles() {
  return useQuery({
    queryKey: ["catalogue-titles"],
    queryFn: async () => {
      const [categories, extras] = await Promise.all(
        ["categories", "extra-services"].map((name) => api.get<RecordPage>(`/admin/records/${name}`, { size: 100 })),
      );
      const categoryTitles = categories.items.map((c) => String(c.title));
      return {
        categories: categoryTitles,
        services: [...new Set([...categoryTitles, ...extras.items.map((e) => String(e.title))])],
      };
    },
  });
}

export function ScopePicker({
  allowed,
  value,
  onChange,
}: {
  allowed: ScopeKind[];
  value: Scope;
  onChange: (scope: Scope) => void;
}) {
  const can = useCan();
  const zones = useQuery({
    queryKey: ["zones"],
    queryFn: () => api.get<{ id: string; name: string; city: string }[]>("/admin/zones"),
    enabled: can("zones:read") && (allowed.includes("CITY") || allowed.includes("ZONE")),
  });
  const titles = useCatalogueTitles();
  const set = (key: keyof Scope) => (next: string | undefined) => onChange(narrow(value, key, next));

  const pick = (key: keyof Scope, text: string, options: { value: string; label: string }[]) => (
    <Select
      key={key}
      allowClear
      showSearch={{ optionFilterProp: "label" }}
      className="control"
      aria-label={text}
      placeholder={text}
      value={value[key]}
      onChange={set(key)}
      options={options}
    />
  );

  if (allowed.length === 0) return <span>This setting can only be set for the whole business.</span>;
  const same = (values: string[]) => values.map((v) => ({ value: v, label: v }));

  return (
    <Space wrap>
      {allowed.includes("CITY") && pick("city", "All cities", same([...new Set(zones.data?.map((z) => z.city))]))}
      {allowed.includes("ZONE") &&
        pick("zoneId", "All zones", zones.data?.map((z) => ({ value: z.id, label: z.name })) ?? [])}
      {allowed.includes("CATEGORY") && pick("category", "All categories", same(titles.data?.categories ?? []))}
      {allowed.includes("SERVICE") && pick("service", "All services", same(titles.data?.services ?? []))}
      {allowed.includes("LEVEL") &&
        pick("level", "All worker levels", LEVELS.map((l) => ({ value: l, label: label(l) })))}
      {allowed.includes("WORKER") && (
        <Input
          allowClear
          className="control-wide"
          aria-label="Worker ID"
          placeholder="One worker (ID)"
          defaultValue={value.workerId}
          onBlur={(e) => set("workerId")(e.target.value.trim() || undefined)}
          onClear={() => set("workerId")(undefined)}
        />
      )}
    </Space>
  );
}
