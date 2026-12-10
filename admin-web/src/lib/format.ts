const rupees = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 2 });
const dateTime = new Intl.DateTimeFormat("en-IN", {
  day: "2-digit",
  month: "short",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  timeZone: "Asia/Kolkata",
});
const day = new Intl.DateTimeFormat("en-IN", { day: "2-digit", month: "short", year: "numeric", timeZone: "UTC" });

/** Amounts the API already sends in rupees. */
export const money = (value: number | null | undefined) =>
  value === null || value === undefined ? "—" : rupees.format(value);

/** Amounts the API sends in paise. Formatting only: no figure is calculated here. */
export const paise = (value: number | null | undefined) =>
  value === null || value === undefined ? "—" : rupees.format(value / 100);

export const when = (value: string | null | undefined) => (value ? dateTime.format(new Date(value)) : "—");

export const onDay = (value: string | null | undefined) =>
  value ? day.format(new Date(`${value.slice(0, 10)}T00:00:00Z`)) : "—";

/** "documentsInReview" → "Documents in review", "PENDING_PAYMENT" → "Pending payment". */
export function label(name: string): string {
  const words = /^[A-Z0-9_]+$/.test(name)
    ? name.toLowerCase().replace(/_/g, " ")
    : name
        .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
        .replace(/[-_.]/g, " ")
        .toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

export const shortId = (id: string) => id.slice(0, 8);

/** The API works in India time; this is today's date there. */
export const todayInIndia = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Kolkata" }).format(new Date());
