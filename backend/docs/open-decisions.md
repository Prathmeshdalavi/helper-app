# Open money, tax and ledger decisions

None of these has been decided or switched on. Nothing is deployed and no real money has moved, so each can
still be chosen freely. Ledger rows cannot be edited once written: decide the first five before real money.

| # | Decision | What the backend does now | Choices |
|---|---|---|---|
| 1 | Who receives kept cancellation and customer no-show fees | They stay in `CUSTOMER_FUNDS`. Only the share set in `cancellation.fee-worker-share-bp` (default 0) moves to the expert | Platform revenue; split with the expert; return as wallet credit |
| 2 | Past ledger gaps (records made before commit `fdec3de`: wallet bonuses, complaint refunds, manual incentives, cash collected, product costs) | Not back-filled. New records are journalled | Start the ledger clean at go-live (no real money exists yet); or back-fill with dated adjustment journals after review |
| 3 | Complaint refunds after a visit | Paid by the platform (`PLATFORM_REVENUE`); the expert's pay is not reduced | Keep; or charge part to the expert |
| 4 | TDS | Calculated on the expert's earnings screen and deducted from what can be paid out; not journalled, nothing filed | Rate, section, who files, and the journal entry. Needs a tax adviser |
| 5 | GST | Rates are settings; `TAX_PAYABLE` collects the amount on completed visits. Receipts are **not** GST invoices | Registration, rate per service, inclusive or exclusive, invoice format, tax on cancellation fees. Needs a tax adviser |
| 6 | Cancellation policy | `APP` policy. The `APPROVED` policy cannot be switched on until its two fees are given | Give both fees, change the app text, then approve the setting |
| 7 | Payout of older earnings | A payout can only draw on the current month; an unpaid earlier amount stays unpaid | Carry balances forward (recommended before real payouts) or pay on a fixed cycle |
| 8 | Pending gateway refunds | Never completed or retried | Needs the real payment provider's documented contract |
| 9 | One-person approvals | Coupons, zone approval and complaint refunds need one administrator | Require a second administrator for some or all |
| 10 | Second login by a super admin | Can create another login and approve with it after 24 hours | Give finance approval to a second real person |
| 11 | Stale draft | A draft made before another approval can later replace it (the approver sees the current value) | Refuse stale drafts, or keep |
| 12 | Manual assignment | Does not apply the daily limit or the expert's zones | Apply both, warn, or keep |
| 13 | Finance access to visit photos | Finance administrators can open before and after photos | Restrict or keep |
| 14 | Tax on paid extra time | Extensions are charged at the `EXTEND` price with no tax and no platform fee; the ledger books them untaxed (found in Step 8) | Tax extensions like the booking, or keep. Needs a tax adviser |
| 15 | Worker pay against discounts | With `pay.model = LEVEL_RATE` the worker gets the hourly rate card whatever the customer paid, so a coupon or offer comes out of the platform's share | Keep; fund some offers from the worker's share; or cap discounts so the margin stays positive |
| 16 | Negative margin on longer visits | See the table below. With the seeded prices and rate card the platform loses money on many longer or weekend visits before any gateway cost | Raise long-duration prices, lower the rate card for long visits, change the pay model, or accept the loss |

Business-rule conflicts between the apps and the approved rules are in the
[decision table](../../docs/decision-table.md).

## Margin with the seeded prices (Step 8)

Platform gross in rupees per visit = service price + platform fee (₹10, none on extensions) − worker pay, with no discount, no travel and 0% gateway cost. Worker pay is the level's hourly rate (weekday / weekend) for the minutes booked. Tax is collected on top and passed to `TAX_PAYABLE`, so it is not in these figures. Negative figures are a loss. Nothing was changed; the figures follow from `booking_options` and `ExpertLevel`.

| Kind and minutes | Price | Seed | Bloom | Shine | Star |
|---|---|---|---|---|---|
| Instant 30 | 99 | 49 / 39 | 44 / 34 | 39 / 29 | 31 / 21 |
| Instant 60 | 149 | 39 / 19 | 29 / 9 | 19 / −1 | 4 / −16 |
| Instant 90 | 199 | 29 / −1 | 14 / −16 | −1 / −31 | −24 / −54 |
| Instant 120 | 249 | 19 / −21 | −1 / −41 | −21 / −61 | −51 / −91 |
| Instant 180 | 349 | −1 / −61 | −31 / −91 | −61 / −121 | −106 / −166 |
| Instant 240 | 449 | −21 / −101 | −61 / −141 | −101 / −181 | −161 / −241 |
| Scheduled 30 | 79 | 29 / 19 | 24 / 14 | 19 / 9 | 11 / 1 |
| Scheduled 60 | 129 | 19 / −1 | 9 / −11 | −1 / −21 | −16 / −36 |
| Scheduled 90 | 179 | 9 / −21 | −6 / −36 | −21 / −51 | −44 / −74 |
| Scheduled 120 | 229 | −1 / −41 | −21 / −61 | −41 / −81 | −71 / −111 |
| Scheduled 180 | 329 | −21 / −81 | −51 / −111 | −81 / −141 | −126 / −186 |
| Extension 15 | 49 | 19 / 14 | 16 / 11 | 14 / 9 | 10 / 5 |
| Extension 30 | 79 | 19 / 9 | 14 / 4 | 9 / −1 | 1 / −9 |
| Extension 45 | 109 | 19 / 4 | 11 / −4 | 4 / −11 | −7 / −22 |
| Extension 60 | 129 | 9 / −11 | −1 / −21 | −11 / −31 | −26 / −46 |

The admin booking page (`GET /admin/bookings/{id}/money`) now counts paid extra time and its pay, so its `revenue.grossPaise` equals the booking's `PLATFORM_REVENUE` ledger entry; checked by `PricingAndLifecycleIntegrationTest.theMoneyBreakdownCountsPaidExtraTimeLikeTheLedger`.

## Settings that do nothing yet

Stored and versioned, read by no code (`SettingBehaviourIntegrationTest` fails if that changes).

| Setting | Waiting for |
|---|---|
| `payout.frequency` | A payout provider and an automatic payout batch |
| `worker.referral-reward-paise`, `offers.customer-referral-reward-paise` | The referral rule: who qualifies, when it is paid, limits |
| `worker.incentive-paise` | The incentive rule: what earns it |
| `allocation.travel-buffer-minutes` | The meaning of the gap, once experts can hold more than one visit at a time |
