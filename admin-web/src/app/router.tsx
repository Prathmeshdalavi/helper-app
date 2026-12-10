import { Button, Result } from "antd";
import { lazy, type ComponentType, type ReactNode } from "react";
import { createBrowserRouter, Link, useRouteError } from "react-router-dom";
import { useCan, type Permission } from "@/features/auth/permissions";
import { AppLayout } from "@/features/layout/AppLayout";

// Each page is its own chunk, downloaded when it is first opened.
const page = <K extends string>(load: () => Promise<Record<K, ComponentType>>, name: K) =>
  lazy(async () => ({ default: (await load())[name] }));

const Dashboard = page(() => import("@/features/dashboard/DashboardPage"), "DashboardPage");
const Customers = page(() => import("@/features/customers/CustomersPage"), "CustomersPage");
const Customer = page(() => import("@/features/customers/CustomerPage"), "CustomerPage");
const Workers = page(() => import("@/features/helpers/WorkersPage"), "WorkersPage");
const Worker = page(() => import("@/features/helpers/WorkerPage"), "WorkerPage");
const Verification = page(() => import("@/features/verification/VerificationPage"), "VerificationPage");
const Bookings = page(() => import("@/features/bookings/BookingsPage"), "BookingsPage");
const Booking = page(() => import("@/features/bookings/BookingPage"), "BookingPage");
const Operations = page(() => import("@/features/bookings/OperationsPage"), "OperationsPage");
const Zones = page(() => import("@/features/zones/ZonesPage"), "ZonesPage");
const Safety = page(() => import("@/features/safety/SafetyPage"), "SafetyPage");
const Support = page(() => import("@/features/support/SupportPage"), "SupportPage");
const Finance = page(() => import("@/features/payments/FinancePage"), "FinancePage");
const Pricing = page(() => import("@/features/pricing/PricingPage"), "PricingPage");
const Reports = page(() => import("@/features/reports/ReportsPage"), "ReportsPage");
const Services = page(() => import("@/features/services/ServicesPage"), "ServicesPage");
const Offers = page(() => import("@/features/offers/OffersPage"), "OffersPage");
const Notifications = page(() => import("@/features/notifications/NotificationsPage"), "NotificationsPage");
const Settings = page(() => import("@/features/settings/SettingsPage"), "SettingsPage");
const Approvals = page(() => import("@/features/settings/ApprovalsPage"), "ApprovalsPage");
const Admins = page(() => import("@/features/admins/AdminsPage"), "AdminsPage");
const Audit = page(() => import("@/features/audit/AuditPage"), "AuditPage");
const Account = page(() => import("@/features/admins/AccountPage"), "AccountPage");

const home = <Link to="/">Back to the dashboard</Link>;

export function Guard({ permission, children }: { permission: Permission; children: ReactNode }) {
  const can = useCan();
  if (!can(permission)) {
    return <Result status="403" title="Not allowed" subTitle="Your role cannot open this page." extra={home} />;
  }
  return <>{children}</>;
}

function Crash() {
  const error = useRouteError();
  console.error(error);
  return (
    <Result
      status="error"
      title="This page could not be shown"
      extra={<Button onClick={() => window.location.reload()}>Reload</Button>}
    />
  );
}

const route = (path: string, permission: Permission, element: ReactNode) => ({
  path,
  element: <Guard permission={permission}>{element}</Guard>,
  errorElement: <Crash />,
});

export const createRouter = () =>
  createBrowserRouter([
    {
      path: "/",
      element: <AppLayout />,
      errorElement: <Crash />,
      children: [
        route("", "dashboard:read", <Dashboard />),
        route("customers", "users:read", <Customers />),
        route("customers/:id", "users:read", <Customer />),
        route("workers", "experts:read", <Workers />),
        route("workers/:id", "experts:read", <Worker />),
        route("verification", "verification:read", <Verification />),
        route("bookings", "bookings:read", <Bookings />),
        route("bookings/:id", "bookings:read", <Booking />),
        route("operations", "operations:read", <Operations />),
        route("zones", "zones:read", <Zones />),
        route("safety", "safety:read", <Safety />),
        route("support", "support:read", <Support />),
        route("finance", "finance:read", <Finance />),
        route("pricing", "pricing:read", <Pricing />),
        route("reports", "reports:read", <Reports />),
        route("services", "config:read", <Services />),
        route("offers", "coupons:read", <Offers />),
        route("notifications", "announcements:read", <Notifications />),
        route("settings", "config:read", <Settings />),
        route("approvals", "config:read", <Approvals />),
        route("admins", "accounts:read", <Admins />),
        route("audit", "audit:read", <Audit />),
        route("account", "dashboard:read", <Account />),
        { path: "*", element: <Result status="404" title="Page not found" extra={home} /> },
      ],
    },
  ]);
