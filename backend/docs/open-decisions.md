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

Business-rule conflicts between the apps and the approved rules are in the
[decision table](../../docs/decision-table.md).

## Settings that do nothing yet

Stored and versioned, read by no code (`SettingBehaviourIntegrationTest` fails if that changes).

| Setting | Waiting for |
|---|---|
| `payout.frequency` | A payout provider and an automatic payout batch |
| `worker.referral-reward-paise`, `offers.customer-referral-reward-paise` | The referral rule: who qualifies, when it is paid, limits |
| `worker.incentive-paise` | The incentive rule: what earns it |
| `allocation.travel-buffer-minutes` | The meaning of the gap, once experts can hold more than one visit at a time |
| `safety.check-in-interval-minutes` | A decision to prompt experts during visits, its message text, and real delivery |
