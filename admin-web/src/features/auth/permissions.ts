import { useSession, type Me } from "./store";

export type Area =
  | "users"
  | "experts"
  | "verification"
  | "bookings"
  | "operations"
  | "announcements"
  | "zones"
  | "finance"
  | "coupons"
  | "safety"
  | "support"
  | "audit"
  | "accounts"
  | "config"
  | "reports"
  | "pricing"
  | "dashboard";

export type Permission = `${Area}:${"read" | "write"}`;

export function allows(me: Me | null, permission: Permission): boolean {
  return !!me?.permissions.includes(permission);
}

/**
 * What the signed in administrator may see or do. This only hides controls that would be refused;
 * the backend checks every request itself.
 */
export function useCan(): (permission: Permission) => boolean {
  const me = useSession((s) => s.me);
  return (permission) => allows(me, permission);
}
