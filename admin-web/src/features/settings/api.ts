import { useQuery } from "@tanstack/react-query";
import { api } from "@/api/client";

export interface Setting {
  key: string;
  module: string;
  type: "integer" | "boolean" | "choice" | "text" | "list";
  /** The allowed values or range, in words. */
  rule: string;
  value: string | null;
  version: number | null;
  shippedValue: string | null;
  scopes: ScopeKind[];
  needsSecondApprover: boolean;
  needsAppsReady: boolean;
  status: "FULL" | "PARTIAL" | "FUTURE";
  statusNote: string | null;
  canPropose: boolean;
  canApprove: boolean;
}

export type ScopeKind = "CITY" | "ZONE" | "CATEGORY" | "SERVICE" | "LEVEL" | "WORKER";

export interface Scope {
  city?: string;
  zoneId?: string;
  category?: string;
  service?: string;
  level?: string;
  workerId?: string;
}

/** Approved changes are reported by what they are doing now: in effect, waiting to start, or replaced. */
export type VersionState =
  | "DRAFT"
  | "PENDING_APPROVAL"
  | "ACTIVE"
  | "SCHEDULED"
  | "SUPERSEDED"
  | "REJECTED"
  | "WITHDRAWN";

export const APPROVED_STATES: VersionState[] = ["ACTIVE", "SCHEDULED", "SUPERSEDED"];

export interface Version {
  id: string;
  version: number;
  key?: string;
  state: VersionState;
  newValue: string | null;
  oldValue: string | null;
  sensitive?: boolean;
  reason: string;
  note: string | null;
  changedBy: string;
  approvedBy: string | null;
  effectiveFrom: string | null;
  createdAt: string;
  rollbackOf: string | null;
}

export const STATUS_TEXT: Record<Setting["status"], { text: string; color: string; help: string }> = {
  FULL: { text: "Working", color: "green", help: "The backend applies this setting." },
  PARTIAL: { text: "Partly working", color: "gold", help: "Only part of the behaviour is in place." },
  FUTURE: { text: "Not active", color: "default", help: "Stored only. Changing it has no effect yet." },
};

export const useSettings = () =>
  useQuery({ queryKey: ["config", "settings"], queryFn: () => api.get<Setting[]>("/admin/config/settings") });

/** Money settings are kept in paise; show what that is in rupees next to the stored number. */
export function readable(key: string, value: string | null | undefined): string {
  if (value === null || value === undefined) return "Not set";
  if (value === "") return "(empty)";
  const number = Number(value);
  if (key.endsWith("paise") && Number.isFinite(number)) return `${value} paise (₹${(number / 100).toFixed(2)})`;
  if (key.endsWith("-bp") && Number.isFinite(number)) return `${value} (${number / 100}%)`;
  return value;
}
