import { BellOutlined } from "@ant-design/icons";
import { useQuery } from "@tanstack/react-query";
import { App, Badge, Button, Popover } from "antd";
import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { useCan, type Permission } from "@/features/auth/permissions";
import { fetchDashboard } from "@/features/dashboard/api";

const ITEMS: { key: string; text: string; path: string; permission: Permission }[] = [
  { key: "openSafetyEvents", text: "open safety alerts", path: "/safety", permission: "safety:read" },
  { key: "openIncidents", text: "open incidents", path: "/safety", permission: "safety:read" },
  { key: "openComplaints", text: "open complaints", path: "/support", permission: "support:read" },
  { key: "waitingForExpert", text: "bookings waiting for a worker", path: "/bookings?status=CONFIRMED", permission: "bookings:read" },
  { key: "lateArrivals", text: "late arrivals", path: "/bookings?status=ASSIGNED", permission: "bookings:read" },
  { key: "documentsInReview", text: "documents to review", path: "/verification", permission: "verification:read" },
];

/**
 * Things waiting for an administrator, checked every 30 seconds. The backend has no live channel for
 * administrators, so this polls.
 */
export function Alerts() {
  const can = useCan();
  const { notification } = App.useApp();
  const [open, setOpen] = useState(false);
  const { data } = useQuery({
    queryKey: ["dashboard", "now"],
    queryFn: () => fetchDashboard(),
    refetchInterval: 30_000,
  });
  const safety = data?.now.openSafetyEvents;
  const seen = useRef<number | undefined>(undefined);

  useEffect(() => {
    if (safety === undefined) return;
    if (seen.current !== undefined && safety > seen.current && can("safety:read")) {
      notification.warning({ title: "New safety alert", description: "Open Safety to respond.", duration: 0 });
    }
    seen.current = safety;
  }, [safety, can, notification]);

  const waiting = ITEMS.filter((i) => can(i.permission) && (data?.now[i.key] ?? 0) > 0);
  const total = waiting.reduce((sum, i) => sum + (data?.now[i.key] ?? 0), 0);

  return (
    <Popover
      open={open}
      onOpenChange={setOpen}
      trigger="click"
      title="Needs attention"
      content={
        waiting.length === 0 ? (
          "Nothing is waiting."
        ) : (
          <ul className="alert-list">
            {waiting.map((i) => (
              <li key={i.key}>
                <Link to={i.path} onClick={() => setOpen(false)}>
                  {data!.now[i.key]} {i.text}
                </Link>
              </li>
            ))}
          </ul>
        )
      }
    >
      <Badge count={total} size="small">
        <Button type="text" icon={<BellOutlined />} aria-label={`Notifications: ${total} waiting`} />
      </Badge>
    </Popover>
  );
}
