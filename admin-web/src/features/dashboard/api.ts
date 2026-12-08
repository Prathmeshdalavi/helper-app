import { api } from "@/api/client";

export interface Dashboard {
  from: string;
  to: string;
  bookingsByStatus: { status: string; count: number }[];
  newCustomers: number;
  newWorkers: number;
  /** Counts of what is open right now, not limited to the date range. */
  now: Record<string, number>;
  daily: { day: string; bookings: number; completed: number; cancelled: number }[];
  /** Only sent to roles that may read finance. Rupees. */
  money?: {
    completedValue: number;
    platformFees: number;
    tax: number;
    discounts: number;
    workerPay: number;
    platformRevenue: number;
  };
  payoutsWaiting?: { count: number; amount: number };
}

export const fetchDashboard = (from?: string, to?: string) => api.get<Dashboard>("/admin/dashboard", { from, to });
