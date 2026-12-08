# What the dashboard cannot do yet

Step 7 did not change the backend. Where an API is missing, the page says so instead of showing made-up
data or a button that does nothing. Each item needs a backend change or a decision, and approval before it
is made. The priorities below are a recommendation, not an approved plan.

Every administrative action the backend offers has a screen, except data key re-encryption
(`POST /admin/security/reencrypt`), which is left to operations staff on purpose.

## 1. Mandatory before production

| Missing | Why it blocks | What the dashboard does now |
| --- | --- | --- |
| Emergency contacts of the customer and worker visible to the safety desk during an SOS | Whoever answers an SOS cannot reach anyone the person trusts | Shows the worker's phone, location and booking only |
| Reassigning or rescheduling an already assigned booking | If a worker cannot come, the only choice is to cancel | Cancel; assign only while waiting |
| Alerting the safety desk when no dashboard is open (also needs a delivery provider, section 3) | An SOS is seen only while someone is watching the page | Polls every 15 seconds while open |
| Decisions on money, tax and ledger (`backend/docs/open-decisions.md`, items 1 to 5 and 7) | Ledger rows cannot be edited once real money is recorded | Shows what the backend calculates, marked as simulated |
| A second real person with approval rights (open decision 10) | One super admin can create a second login and approve their own change a day later | Blocks self-approval from the same login |

Deployment, not an API: serve the dashboard over HTTPS on the same origin as the API. A proxy in front of
the dashboard container must pass the original `Host` and `X-Forwarded-Proto`.

## 2. Required during Customer and Worker App integration

| Missing or unconnected | Note |
| --- | --- |
| App screens for tips, rescheduling, no-show reports, evidence photos, check-ins, visit sharing, references and preferences | The APIs exist; the apps do not call them yet. The dashboard shows their data once they do |
| Worker skills, assigned services and ratings in the admin overview | Needed to judge an assignment |
| Bank or UPI verification status of a worker in the admin overview | Needed before releasing a real payout |
| Customer referral rewards and the worker referral and incentive rules | Settings are stored but read by no code |
| Settings that need the apps to be ready | The dashboard asks the approver to confirm this before approving |

## 3. Dependent on third-party services (none chosen or purchased)

| Service | Waiting on it |
| --- | --- |
| Payment gateway and payouts | Real payments, refunds that complete, automatic payout batches. Today: sandbox and "mark paid (simulated)" |
| SMS, push, email, WhatsApp | One-time passwords outside development, notification delivery and history, SOS alerting |
| Map and routing provider | Drawing zones on a map (today: coordinates and GeoJSON), real arrival times |
| Identity, liveness and background checks | These are ticked by hand on the worker page |

## 4. Optional future improvements

| Area | Missing | What the dashboard does now |
| --- | --- | --- |
| Dashboard | City-wise performance report | Says it is not available |
| Activity log | Administrator names next to actor ids | Shows the first eight characters of the id |
| Customers | Email and full phone (masked on purpose; a privacy decision) | Shows the masked values |
| Services | Editing service names, descriptions, list prices | Read only; scoped prices go through settings |
| Refunds | A refund request queue or a free-standing admin refund | Refunds happen through cancellation and complaints |
| Bookings | Admin-raised no-show, extending a visit | Customers extend from their app |
| Marketing | Editing or withdrawing an announcement; message templates per language | Warns before publishing |
| Support | Ticket assignment and escalation | Complaints and chat only |
| Safety | A combined incident timeline | Alerts, incidents and evidence as separate lists |
| Operations | Listing published overtime slots and hospitals | Create only |
| Live updates | No WebSocket for administrators | Polls: safety 15 s, chat 10 s, bookings and alerts 30 s |
| Accounts | Custom permissions per person | The seven fixed roles |

## Documentation to correct

`backend/docs/admin-integration-guide.md` suggests calling the auth endpoints from another origin with
credentials. The CORS setup does not allow credentials, so the dashboard must be served from the same
origin as the API (see this project's README).

Other open business decisions are in `backend/docs/open-decisions.md`.
