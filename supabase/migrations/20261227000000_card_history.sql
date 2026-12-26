-- Дополнение нормализованной модели. Работающие RPC передают книгу целиком.
begin;
alter table public.transactions add column grace_excluded boolean not null default false;
alter table public.debts add column repayment_position integer check (repayment_position >= 0);
create unique index debt_position on public.debts(family_id, repayment_position)
    where archived_at is null and repayment_position is not null;

create table public.withdrawal_tariffs (
    family_id uuid not null,
    card_id uuid not null,
    effective_on date not null,
    revision bigint not null check (revision > 0),
    percent_bp integer not null check (percent_bp between 0 and 10000),
    fixed_kopecks bigint not null check (fixed_kopecks between 0 and 999999999999999),
    free_kopecks bigint not null check (free_kopecks between 0 and 999999999999999),
    minimum_kopecks bigint not null check (minimum_kopecks between 0 and 999999999999999),
    primary key(family_id,card_id,effective_on,revision),
    foreign key(family_id,card_id) references public.debts(family_id,id)
);
alter table public.withdrawal_tariffs enable row level security;
revoke all on public.withdrawal_tariffs from public, anon, authenticated;
grant select on public.withdrawal_tariffs to authenticated;
create policy member on public.withdrawal_tariffs for select to authenticated
    using (balance_private.access_level(family_id) is not null);
commit;
