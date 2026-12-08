import {
  AlertOutlined,
  AppstoreOutlined,
  AuditOutlined,
  BarChartOutlined,
  BellOutlined,
  CalendarOutlined,
  CheckSquareOutlined,
  CustomerServiceOutlined,
  DashboardOutlined,
  EnvironmentOutlined,
  GiftOutlined,
  IdcardOutlined,
  KeyOutlined,
  SafetyCertificateOutlined,
  ScheduleOutlined,
  SettingOutlined,
  TeamOutlined,
  UserOutlined,
  WalletOutlined,
  CalculatorOutlined,
} from "@ant-design/icons";
import type { ReactNode } from "react";
import type { Permission } from "@/features/auth/permissions";

export interface NavItem {
  path: string;
  label: string;
  icon: ReactNode;
  permission: Permission;
}

export interface NavGroup {
  label: string;
  items: NavItem[];
}

const item = (path: string, label: string, icon: ReactNode, permission: Permission): NavItem => ({
  path,
  label,
  // Decorative: without this a screen reader reads the icon's name before the label.
  icon: <span aria-hidden="true">{icon}</span>,
  permission,
});

export const NAV: NavGroup[] = [
  { label: "Overview", items: [item("/", "Dashboard", <DashboardOutlined />, "dashboard:read")] },
  {
    label: "People",
    items: [
      item("/customers", "Customers", <UserOutlined />, "users:read"),
      item("/workers", "Workers", <TeamOutlined />, "experts:read"),
      item("/verification", "Verification", <IdcardOutlined />, "verification:read"),
    ],
  },
  {
    label: "Operations",
    items: [
      item("/bookings", "Bookings", <CalendarOutlined />, "bookings:read"),
      item("/operations", "Leave and shifts", <ScheduleOutlined />, "operations:read"),
      item("/zones", "Cities and zones", <EnvironmentOutlined />, "zones:read"),
      item("/safety", "Safety", <AlertOutlined />, "safety:read"),
      item("/support", "Support", <CustomerServiceOutlined />, "support:read"),
    ],
  },
  {
    label: "Money",
    items: [
      item("/finance", "Payments and payouts", <WalletOutlined />, "finance:read"),
      item("/pricing", "Pricing and revenue", <CalculatorOutlined />, "pricing:read"),
      item("/reports", "Reports", <BarChartOutlined />, "reports:read"),
    ],
  },
  {
    label: "Catalogue and marketing",
    items: [
      item("/services", "Services", <AppstoreOutlined />, "config:read"),
      item("/offers", "Offers", <GiftOutlined />, "coupons:read"),
      item("/notifications", "Notifications", <BellOutlined />, "announcements:read"),
    ],
  },
  {
    label: "Administration",
    items: [
      item("/settings", "Business settings", <SettingOutlined />, "config:read"),
      item("/approvals", "Approvals", <CheckSquareOutlined />, "config:read"),
      item("/admins", "Admin accounts", <SafetyCertificateOutlined />, "accounts:read"),
      item("/audit", "Activity log", <AuditOutlined />, "audit:read"),
      item("/account", "My account", <KeyOutlined />, "dashboard:read"),
    ],
  },
];

export const ALL_ITEMS = NAV.flatMap((group) => group.items);
