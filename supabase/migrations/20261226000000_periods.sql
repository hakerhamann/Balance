-- Поля нормализованных договоров. Доступ наследуется от RLS соответствующих таблиц.
begin;
alter table public.accounts add column opening_on date;
alter table public.debts
    add column interest_basis text not null default 'monthly'
        check (interest_basis in ('monthly','actual','365','360')),
    add column round_daily boolean not null default false;
alter table public.credit_card_terms
    add column period_start date,
    add column statement_on date,
    add column mandatory_on date,
    add column grace_days integer check (grace_days between 1 and 730),
    add column close_month_end boolean not null default false,
    add constraint cycle_dates check (
        (num_nonnulls(period_start, statement_on, mandatory_on, grace_days) = 0 and not close_month_end)
        or (num_nonnulls(period_start, statement_on, mandatory_on, grace_days) = 4
            and period_start <= statement_on and statement_on <= mandatory_on
            and (not close_month_end or extract(day from statement_on + 1) = 1))
    );
commit;
