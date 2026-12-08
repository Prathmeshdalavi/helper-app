# What the dashboard cannot do yet

Step 7 did not change the backend. Where an API is missing, the page says so instead of showing made-up
data. Each item needs a backend change, and approval before it is made.

| Area | Missing | What the dashboard does now |
| --- | --- | --- |
| Dashboard | City-wise performance report | Says it is not available |
| Customers | Email and full phone (masked on purpose) | Shows the masked values |
| Workers | Skills, assigned services, ratings, bank/UPI verification status in the admin overview | Says they are not sent |
| Services | Editing service names, descriptions, list prices | Read only; scoped prices go through settings |
| Bookings | Reschedule, extend, reassign an assigned booking, admin-raised no-show | Cancel, and assign while waiting |
| Refunds | A refund request queue or a free-standing admin refund | Refunds happen through cancellation and complaints |
| Offers | Customer referral rewards | Says it is not built |
| Marketing | Editing or withdrawing an announcement | Warns before publishing |
| Notifications | Message templates per language, delivery history | Says they are not available |
| Support | Ticket assignment and escalation | Complaints and chat only |
| Safety | Emergency contacts and a combined incident timeline for admins | Alerts, incidents, evidence |
| Operations | Listing published overtime slots and hospitals | Create only |
| Live updates | No WebSocket for administrators | Polls: safety 15 s, chat 10 s, bookings and alerts 30 s |
| Accounts | Custom permissions per person | The seven fixed roles |

## Needs a third party that has not been chosen

Real payment gateway and payouts, SMS, push, email and WhatsApp delivery, a map provider (zones are
edited as coordinates and GeoJSON), live routing for arrival times.

## Documentation to correct

`backend/docs/admin-integration-guide.md` suggests calling the API from another origin with
credentials. The CORS setup does not allow credentials, so the dashboard must be served from the same
origin as the API (see this project's README).

Business and tax decisions still open are in `backend/docs/open-decisions.md`.
