# Business rules: what the backend applies

Conflicts with the apps, chosen values and open decisions are in the [decision table](decision-table.md).

## Booking and dispatch
- Instant and scheduled booking, up to 7 days ahead; instant bookings 06:00 to 22:00 IST.
- Offers go to eligible experts; the first to accept wins; offers expire after 60 s; an instant visit
  nobody takes within 300 s is refunded. One live visit per expert.
- Search radius 3 km, then 5 km, and expert zones: only when a position under 60 s old is known.
- Service areas Mumbai, Navi Mumbai and Thane (provisional circles); an address with coordinates outside
  them is refused and can join the waitlist. App addresses carry no coordinates yet.
- Arrival within 100 m when a fresh position is known; positions less accurate than 50 m are ignored.
- Manual assignment ranked ETA 40, distance 25, rating 15, experience 10, fairness 10. The scaling caps
  (30 min, 5 km, 5 stars, 100 visits, 20 a week) are this implementation's assumption.

## Changes to a visit
- **Reschedule:** scheduled visits, once, free, until the cancellation cut-off (2 h under the app policy),
  only to a slot with the same price.
- **Customer no-show:** after 15 minutes at the door the expert can report it; 50% is kept.
- **Worker no-show:** 15 minutes past the promised time the customer chooses another expert or a full refund.
  No charge to the worker is applied (amount undecided).
- **Reminder** 30 minutes before a scheduled visit; **overdue alert** 30 minutes past its end.

## Money
- Server-side prices only. Tips: one per completed visit, all to the expert.
- Coupons: only what an administrator configures; none exist by default. Discount comes off the service
  price before tax, on new bookings that send `couponCode`.
- Receipts for completed visits and paid cancellations. **Not GST tax invoices.**
- Append-only ledger; maker-checker on payouts; 24 h hold after a payout account change.
- Kept cancellation and no-show fees stay in `CUSTOMER_FUNDS` until a beneficiary is decided. Only a share
  set in `cancellation.fee-worker-share-bp` (default 0) moves to the expert.

## Workers
- Online needs a profile and verified Aadhaar, photo and police documents; under-18s are refused.
- **Baby care and elder care** additionally need training passed, current police verification and two
  verified references, for both automatic offers and manual assignment.
- Recorded but enforced only with `visit.strict-onboarding=true`: date of birth, address proof, liveness,
  skill assessment, bank or UPI, two emergency contacts, agreement, manual approval, yearly re-check.

## Safety, messages and data
- Two emergency contacts; blocking; complaints within 24 h (safety any time); SOS.
- Share a visit with a trusted person for 24 h (no address or phone numbers; location only while live).
- "Are you safe" check-ins; a "no" opens an incident.
- Notifications in English, Hindi or Marathi (wording needs native review). Marketing consent is stored;
  no marketing is sent.
- Location history 30 days, chat 90 days (kept when a complaint exists).
- OTP 3 minutes, 3 attempts, 15 minute lockout, 5 per hour and 10 per day; access token 15 minutes,
  refresh 7 days with rotation.

## Not built
Travel charges and multi-service pricing (undecided); admin-editable surge (the peak surcharge is a
setting); worker approval of extensions; automatic 15-day payout batches; customer referrals; GST invoices
and gateway reconciliation; per-device rate limits; document upload for address proof and liveness capture
(operations records the result).

## For the frontend developer (no frontend file was changed)
1. Six OTP boxes before production, and a 60 s resend timer.
2. Send address coordinates, and worker location (30 s available, 10 s travelling, 5 s near, 60 s on a
   visit) with `accuracyMeters`.
3. Screens needed for: tips, reschedule, no-show, coupon code, receipt, onboarding checks and references,
   trusted sharing, check-in, notifications and language, chat, contacts, block, complaints, call.
4. The admin dashboard is still a placeholder. Its sign-in is `POST /api/v1/auth/admin/login`.
