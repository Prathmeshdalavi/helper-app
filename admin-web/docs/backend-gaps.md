# What the dashboard cannot do yet

Where an API is missing, the page says so instead of showing made-up data or a button that does nothing.
Each item needs a backend change or a decision, and approval before it is made. The priorities below are a
recommendation, not an approved plan.

Closed in Step 8: emergency contacts during an open SOS or check-in alert, acknowledging and escalating an
alert, reassigning and rescheduling a booking, a worker's skills, rating and payout verification status,
and app screens for tips, rescheduling, no-show reports and safety check-ins.

Closed in the Step 8 completion: the apps now use in-app chat (polling), visit sharing by code, blocking and
unblocking, terms and privacy version consent, account deletion and data export, no-show evidence photos, safety
check-in prompts, feature flags, maintenance mode, an offline strip with automatic retry, and a restart that stays
signed in without a network. Offers appear only from coupons an administrator marks "Show in the Customer App".
Addresses must have a location before a booking is priced or made.

Fixed in the Step 8 device testing: a booking's "Price and revenue split" now includes paid extra time and its worker pay, so it matches the ledger, and a document rejection reason now reaches the Worker App (`documentNotes` on `GET /experts/me`).

Every administrative action the backend offers has a screen, except data key re-encryption
(`POST /admin/security/reencrypt`), which is left to operations staff on purpose.

## 1. Mandatory before production

| Missing | Why it blocks | What the dashboard does now |
| --- | --- | --- |
| Calling or messaging emergency contacts and the safety desk automatically (needs a delivery provider, section 3) | An SOS is seen only while someone is watching the page | Polls every 15 seconds while open, marks late alerts overdue, shows contacts to call by hand |
| Decisions on money, tax and ledger (`backend/docs/open-decisions.md`, items 1 to 5, 7 and 14 to 16, including the negative margin on longer visits) | Ledger rows cannot be edited once real money is recorded | Shows what the backend calculates, marked as simulated |
| A second real person with approval rights (open decision 10) | One super admin can create a second login and approve their own change a day later | Blocks self-approval from the same login |

Deployment, not an API: serve the dashboard over HTTPS on the same origin as the API. A proxy in front of
the dashboard container must pass the original `Host` and `X-Forwarded-Proto`.

## 2. Left after Customer and Worker App integration

| Missing or unconnected | Note |
| --- | --- |
| Masked calls | Needs a telephony provider (section 3) |
| A web page for a shared visit | The Customer App makes a sharing code and has a screen to follow one; a link people can open without the app needs hosting and a page |
| The wording of the terms of use and privacy policy | The apps ask for agreement to a published version, but no document text exists to show; the apps still say "coming soon" for reading them |
| Live chat without polling, and push for a new message | Chat refreshes every 5 seconds while open; push needs a provider |
| Safety check-in prompts when the app is closed | They are asked only while the job or visit screen is open |
| Data export as a file | The export is shown and copied; saving or sharing a file needs a file-sharing plugin |
| Choosing an address on a map, or finding its coordinates from the typed text | The Customer App can add only the phone's current position, and only if the customer taps for it, standing at the address. Without it, the address cannot be booked (`zones.require-coordinates` is on). The seeded zones are provisional circles around Mumbai, Navi Mumbai and Thane, so other places are refused |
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
