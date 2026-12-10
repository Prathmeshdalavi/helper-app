-- Money rules that must hold in any database (the first five and "debits minus credits" must be 0). Read only.
select 'unbalanced journals', count(*) from (select journal_id from ledger_lines group by journal_id having sum(debit_paise) <> sum(credit_paise)) x
union all select 'experts with two live visits', count(*) from (select expert_id from bookings where status in ('ASSIGNED','ARRIVED','IN_PROGRESS') group by expert_id having count(*) > 1) x
union all select 'payments refunded beyond their amount', count(*) from payments p where p.amount_paise < (select coalesce(sum(r.amount_paise),0) from refunds r where r.payment_id = p.id)
union all select 'bookings charged twice', count(*) from (select booking_id from payments where purpose = 'BOOKING' and status = 'SUCCEEDED' group by booking_id having count(*) > 1) x
union all select 'bookings refunded beyond what was paid', count(*) from (select r.booking_id from refunds r where r.booking_id is not null group by r.booking_id having sum(r.amount_paise) > (select coalesce(sum(p.amount_paise),0) from payments p where p.booking_id = r.booking_id and p.status in ('SUCCEEDED','REFUNDED','PARTIALLY_REFUNDED') and p.purpose <> 'TIP')) x
union all select 'ledger journals in total', count(*) from ledger_journals
union all select 'ledger debits minus credits (paise)', coalesce(sum(debit_paise) - sum(credit_paise), 0) from ledger_lines
union all select 'ledger total debits (paise)', coalesce(sum(debit_paise), 0) from ledger_lines;
