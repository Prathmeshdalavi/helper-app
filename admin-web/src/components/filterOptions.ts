// The fixed values the database accepts, so those filters can be pick lists. Any other filter is typed.
const YES_NO = ["true", "false"];

const OPTIONS: Record<string, string[]> = {
  "customers.status": ["ACTIVE", "BLOCKED", "DELETED"],
  "workers.status": ["ACTIVE", "SUSPENDED"],
  "workers.online": YES_NO,
  "bookings.status": ["PENDING_PAYMENT", "CONFIRMED", "ASSIGNED", "ARRIVED", "IN_PROGRESS", "COMPLETED", "CANCELLED"],
  "bookings.kind": ["INSTANT", "SCHEDULED"],
  "payments.status": ["PENDING", "SUCCEEDED", "FAILED"],
  "payments.method": ["WALLET", "UPI"],
  "payments.purpose": ["BOOKING", "EXTENSION", "TOPUP", "TIP"],
  "refunds.status": ["PENDING", "COMPLETED", "FAILED"],
  "refunds.destination": ["WALLET", "SOURCE"],
  "payouts.status": ["processing", "paid", "failed"],
  "payouts.kind": ["WEEKLY", "EARLY"],
  "earnings.type": ["JOB", "INCENTIVE", "REFERRAL", "TIP", "PRODUCT_COST", "CASH_COLLECTED", "EARLY_PAYOUT"],
  "complaints.status": ["OPEN", "RESOLVED", "REJECTED"],
  "complaints.category": ["SERVICE", "SAFETY", "PAYMENT", "BEHAVIOUR", "OTHER"],
  "safety-events.kind": ["SOS", "EMERGENCY_LOGOUT", "CHECK_IN_ALERT"],
  "safety-events.resolved": YES_NO,
  "incidents.kind": ["CUSTOMER_NO_SHOW", "WORKER_NO_SHOW", "OVERDUE", "UNSAFE_CHECK_IN"],
  "incidents.resolved": YES_NO,
  "coupons.active": YES_NO,
  "zones.active": YES_NO,
  "zones.boundaryStatus": ["PROVISIONAL", "APPROVED"],
  "categories.active": YES_NO,
  "extra-services.active": YES_NO,
  "booking-options.active": YES_NO,
  "booking-options.kind": ["INSTANT", "SCHEDULE", "EXTEND"],
  "config-versions.state": ["DRAFT", "PENDING_APPROVAL", "ACTIVE", "SCHEDULED", "SUPERSEDED", "REJECTED", "WITHDRAWN"],
  "admins.role": ["SUPER_ADMIN", "OPERATIONS", "FINANCE", "VERIFICATION", "SUPPORT", "MARKETING", "AUDITOR"],
  "admins.active": YES_NO,
  "announcements.kind": ["info", "incentive"],
  "announcements.active": YES_NO,
  "notification-preferences.marketing": YES_NO,
};

export const filterOptions = (record: string, filter: string): string[] | undefined => OPTIONS[`${record}.${filter}`];
