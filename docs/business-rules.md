# Business rules: what is applied, where the apps disagree, what is undecided

## Where an approved rule contradicts the existing apps

The apps were not changed, so the app behaviour stays the default where applying the rule would break
a screen or make its text untrue. **Product owners must decide; the frontend developer then updates the app.**

| Rule | Apps today | Backend now | To switch |
|---|---|---|---|
| Six-digit OTP | four boxes, auto-submits at 4 | dev/test: 4, **prod: 6 (apps cannot sign in until updated)** | `security.otp.length` |
| Resend after 60 s | resend button after 20 s | 60 s (security rule wins; an early tap shows "please wait") | app timer |
| Minimum booking 60 min | offers 30 min; extends by 15/45 | offered durations unchanged | `booking_options` rows |
| Cancellation (50% after arrival, free until 30 min before) | text says free until 2 hours before, then ₹49 | app text applied | `rules.cancellation-policy=APPROVED` plus the two undecided fees |
| Worker gets 90% of pre-tax value | rate card shows hourly rates by level | level rates | `rules.earnings-model=COMMISSION` |
| UPI-only prepaid | wallet and UPI | both | product decision |
| Tax-inclusive price, fee included | bill shows fee and tax added | as the app shows | needs new prices from product |
| Starting price ₹99/hour | seeded app prices (from ₹129 for an hour slot) | app prices unchanged | product decision |
| Service completion OTP | worker app may finish without it | verified when sent, not required | app must always send it |
| 4-digit service codes | four boxes | 4 digits | app first |

## Applied now

Instant and scheduled booking; 7 days ahead; instant bookings 06:00 to 22:00 IST; broadcast offers with
atomic first acceptance, 60 s expiry, instant visits refunded after 300 s unassigned; one live visit per
worker; search radius 3 km then 5 km and worker zones (only when a position under 60 s old is known);
zones and waitlist (nothing restricted until operations enters a zone); manual assignment with ranking
weights 40/25/15/10/10; blocking; complaints within 24 h (safety any time) with part or full refund;
maker-checker on payouts; 24 h hold after a payout account change; two emergency contacts; location
history kept 30 days and chat 90 days (kept longer when a complaint exists); OTP 3 minutes, 3 attempts,
15 minute lockout, 5 per hour and 10 per day; access 15 minutes, refresh 7 days with rotation.

The ranking scales each input to 0..1 (30 minutes, 5 km, 5 stars, 100 visits, 20 visits a week). Those
caps are an assumption of this implementation.

## Undecided: not implemented on purpose

- Travel charge slabs: how the prepaid reference distance is measured.
- Multi-service pricing.
- Cancellation fee before assignment and after acceptance; who receives each fee. Kept fees stay in `CUSTOMER_FUNDS` in the ledger until decided.
- Whether coupons, offers and customer referrals discount a bill, and by how much.
- Emergency cancellation and protective account restrictions.
- Tax treatment, invoices and marketplace settlement (needs professional review).
- Which service areas (zone centres and radii) are live.

## Not built yet

Worker onboarding extras (age check, address proof, liveness, skill assessment, mandatory training gate,
agreements, references, annual re-verification; today going online needs profile plus Aadhaar, photo and
police documents for every service); tips; admin-editable surge pricing (the peak surcharge is a setting);
reschedule; customer and worker no-show handling; worker approval for extensions; 30 minute reminder;
Hindi and Marathi templates; automatic 15-day payout batches; receipts, tax invoices and gateway
reconciliation; trusted-contact location sharing; safety check-ins and overdue alerts; extra verification
for high-risk bookings; arrival proximity check and GPS accuracy filter; per-device rate limits.

## For the frontend developer (nothing here was changed)

1. Six OTP boxes before production.
2. Show the server's "please wait" message on early resend, or change the timer to 60 s.
3. Send location (30 s available, 10 s travelling, 5 s near, 60 s on a visit) or distance rules never apply.
4. New APIs with no screen yet: notifications and device tokens, chat (REST and `/ws/chat?bookingId=`), emergency contacts, block, complaints, masked call, zone check and waitlist.
5. The admin dashboard is still a placeholder. Its sign-in is `POST /api/v1/auth/admin/login`.
