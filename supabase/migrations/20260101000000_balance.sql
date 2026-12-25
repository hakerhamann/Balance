begin;
create schema balance_private;
revoke all on schema balance_private from public;

create table public.families (
    id uuid primary key default gen_random_uuid(),
    name text not null check (length(trim(name)) between 1 and 100),
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz
);

create table public.family_members (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    user_id uuid not null references auth.users,
    display_name text,
    role text not null check (role in ('owner', 'editor', 'viewer')),
    seat smallint not null check (seat in (1, 2)),
    unique (family_id, user_id),
    unique (family_id, seat)
);

create table public.banks (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    name text not null
);

create table public.accounts (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    name text not null,
    kind text not null check (kind in ('cash','debit','savings','deposit','card','other')),
    bank_id uuid,
    foreign key (family_id, bank_id) references public.banks(family_id, id)
);

create table public.debts (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    name text not null,
    owner_id uuid not null,
    bank_id uuid,
    kind text not null check (kind in ('consumer','mortgage','auto','card','installment','loan','other')),
    original bigint not null check (original >= 0),
    due_on date,
    ends_on date,
    foreign key (family_id, bank_id) references public.banks(family_id, id),
    foreign key (family_id, owner_id) references public.family_members(family_id, id)
);

create table public.loan_terms (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    debt_id uuid not null,
    annual_rate numeric(10,6) not null check (annual_rate >= 0),
    method text not null check (method in ('annuity','differentiated')),
    monthly_payment bigint check (monthly_payment > 0),
    effective_from date not null,
    unique (family_id, debt_id, effective_from),
    foreign key (family_id, debt_id) references public.debts(family_id, id)
);

create table public.credit_card_terms (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    debt_id uuid not null,
    account_id uuid not null,
    credit_limit bigint not null check (credit_limit > 0),
    purchase_rate numeric(10,6) not null check (purchase_rate >= 0),
    cash_rate numeric(10,6) check (cash_rate >= 0),
    minimum_payment bigint check (minimum_payment >= 0),
    grace_until date,
    grace_payment bigint check (grace_payment >= 0),
    unique (family_id, debt_id),
    unique (family_id, account_id),
    foreign key (family_id, debt_id) references public.debts(family_id, id),
    foreign key (family_id, account_id) references public.accounts(family_id, id)
);

create table public.payment_schedules (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    debt_id uuid not null, effective_from date not null,
    foreign key (family_id, debt_id) references public.debts(family_id, id)
);

create table public.scheduled_payments (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    schedule_id uuid not null,
    due_on date not null,
    principal bigint not null check (principal >= 0),
    interest bigint not null check (interest >= 0),
    foreign key (family_id, schedule_id) references public.payment_schedules(family_id, id)
);

create table public.categories (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    name text not null
);

create table public.transactions (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    kind text not null check (kind in ('income','expense','transfer','payment','refund','adjustment','opening_debt','reversal')),
    amount bigint not null,
    interest bigint not null default 0,
    account_id uuid,
    destination_id uuid,
    debt_id uuid,
    booked_on date not null,
    category_id uuid,
    note text,
    unplanned boolean not null default false,
    reverses uuid,
    unique (family_id, reverses),
    check (amount > 0 or (amount < 0 and kind = 'adjustment')),
    check (interest between 0 and amount or (kind = 'adjustment' and interest = 0)),
    check (kind = 'expense' or not unplanned),
    check (interest = 0 or kind = 'payment'),
    check ((destination_id is not null) = (kind = 'transfer')),
    check (account_id <> destination_id),
    check ((reverses is not null) = (kind = 'reversal')),
    foreign key (family_id, account_id) references public.accounts(family_id, id),
    foreign key (family_id, destination_id) references public.accounts(family_id, id),
    foreign key (family_id, debt_id) references public.debts(family_id, id),
    foreign key (family_id, category_id) references public.categories(family_id, id),
    foreign key (family_id, reverses) references public.transactions(family_id, id)
);

create table public.ledger_entries (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    transaction_id uuid not null,
    account_id uuid,
    debt_id uuid,
    delta bigint not null check (delta <> 0),
    check (num_nonnulls(account_id, debt_id) = 1),
    foreign key (family_id, transaction_id) references public.transactions(family_id, id),
    foreign key (family_id, account_id) references public.accounts(family_id, id),
    foreign key (family_id, debt_id) references public.debts(family_id, id)
);

create table public.debt_payments (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    transaction_id uuid not null,
    scheduled_id uuid,
    unique (family_id, transaction_id),
    foreign key (family_id, transaction_id) references public.transactions(family_id, id),
    foreign key (family_id, scheduled_id) references public.scheduled_payments(family_id, id)
);

create table public.budgets (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    period date not null check (extract(day from period) = 1),
    planned_income bigint not null check (planned_income >= 0),
    spontaneous_limit bigint check (spontaneous_limit >= 0),
    unique (family_id, period)
);

create table public.budget_limits (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    budget_id uuid not null, category_id uuid not null,
    amount bigint not null check (amount >= 0),
    unique (family_id, budget_id, category_id),
    foreign key (family_id, budget_id) references public.budgets(family_id, id),
    foreign key (family_id, category_id) references public.categories(family_id, id)
);

create table public.financial_goals (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    name text not null, target bigint not null check (target > 0), due_on date
);

create table public.goal_contributions (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    goal_id uuid not null, amount bigint not null check (amount <> 0),
    foreign key (family_id, goal_id) references public.financial_goals(family_id, id)
);

create table public.repayment_strategies (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    kind text not null check (kind in ('avalanche','snowball','custom','combined'))
);

create table public.repayment_scenarios (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    strategy_id uuid not null, monthly_extra bigint not null check (monthly_extra >= 0),
    foreign key (family_id, strategy_id) references public.repayment_strategies(family_id, id)
);

create table public.notifications (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    kind text not null, due_at timestamptz not null, read_at timestamptz
);

create table public.sync_metadata (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    device_id uuid not null, last_event bigint not null default 0, unique(family_id, device_id)
);

create table public.audit_events (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references public.families,
    created_by uuid not null default auth.uid() references auth.users,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    version bigint not null default 1,
    archived_at timestamptz,
    unique (family_id, id),
    sequence_no bigint generated always as identity unique,
    entity text not null, record_id uuid not null, record_version bigint not null
);

create index tx_history on public.transactions(family_id, booked_on desc);
create index ledger_account on public.ledger_entries(family_id, account_id);
create index ledger_debt on public.ledger_entries(family_id, debt_id);
create index audit_cursor on public.audit_events(family_id, sequence_no);
create index membership on public.family_members(user_id, family_id);

create function balance_private.access_level(f uuid)
returns text language sql stable security definer set search_path = '' as $$
    select m.role from public.family_members m join public.families g on g.id=m.family_id
    where m.family_id=f and m.user_id=auth.uid() and m.archived_at is null and g.archived_at is null
$$;

create function balance_private.audit() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
    if tg_op='UPDATE' then
        new.version := old.version + 1;
        new.updated_at := clock_timestamp();
    end if;
    insert into public.audit_events(family_id, entity, record_id, record_version)
    values (new.family_id,tg_table_name,new.id,new.version);
    return new;
end $$;

alter table public.families enable row level security;
revoke all on public.families from public, anon, authenticated;
grant select on public.families to authenticated;
create policy member on public.families for select to authenticated
using (balance_private.access_level(id) is not null);

do $$
declare t text;
begin
    foreach t in array array['family_members','banks','accounts','debts','loan_terms',
        'credit_card_terms','payment_schedules','scheduled_payments','categories',
        'transactions','ledger_entries','debt_payments','budgets','budget_limits',
        'financial_goals','goal_contributions','repayment_strategies','repayment_scenarios',
        'notifications','sync_metadata','audit_events']
    loop
        execute format('alter table public.%I enable row level security',t);
        execute format('revoke all on public.%I from public, anon, authenticated',t);
        execute format('grant select on public.%I to authenticated',t);
        execute format('create policy member on public.%I for select to authenticated
            using (balance_private.access_level(family_id) is not null)',t);
        if t <> 'audit_events' then
            execute format('create trigger log_change before insert or update on public.%I
                for each row execute function balance_private.audit()',t);
        end if;
    end loop;
    if exists(select from pg_publication where pubname='supabase_realtime') then
        alter publication supabase_realtime add table public.audit_events;
    end if;
end $$;

create function public.create_family(label text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare f uuid;
begin
    if auth.uid() is null then raise insufficient_privilege; end if;
    insert into public.families(name) values(label) returning id into f;
    insert into public.family_members(family_id,user_id,role,seat) values(f,auth.uid(),'owner',1);
    return f;
end $$;

create function public.add_member(f uuid, partner uuid, access_role text) returns void
language plpgsql security definer set search_path = '' as $$
begin
    if balance_private.access_level(f) is distinct from 'owner'
        or access_role not in ('viewer','editor') then raise insufficient_privilege; end if;
    perform 1 from public.families where id=f for update;
    insert into public.family_members(family_id,user_id,role,seat) values(f,partner,access_role,2);
end $$;

create function public.save_account(f uuid, a uuid, expected bigint, label text,
    account_kind text, archive boolean default false) returns bigint
language plpgsql security definer set search_path = '' as $$
declare v bigint;
begin
    if coalesce(balance_private.access_level(f),'') not in ('owner','editor') then
        raise insufficient_privilege;
    end if;
    perform 1 from public.families where id=f for update;
    if expected=0 then
        insert into public.accounts(family_id,id,name,kind) values(f,a,label,account_kind)
        returning version into v;
    else
        update public.accounts set name=label, archived_at=case when archive then now() end
        where family_id=f and id=a and version=expected and kind=account_kind
        returning version into v;
        if not found then raise exception 'version conflict'; end if;
    end if;
    return v;
end $$;

create function public.post_operation(
    f uuid, op uuid, action text, value_minor bigint, day_date date,
    account uuid default null, destination uuid default null, debt uuid default null,
    interest_minor bigint default 0, category uuid default null, memo text default null,
    spontaneous boolean default false, original uuid default null
) returns uuid language plpgsql security definer set search_path = '' as $$
declare prev public.transactions; change_minor bigint;
begin
    if coalesce(balance_private.access_level(f),'') not in ('owner','editor') then
        raise insufficient_privilege;
    end if;
    perform 1 from public.families where id=f for update;
    select * into prev from public.transactions where family_id=f and id=op;
    if found then
        if row(prev.created_by,prev.kind,prev.amount,prev.booked_on,prev.account_id,
            prev.destination_id,prev.debt_id,prev.interest,prev.category_id,prev.note,
            prev.unplanned,prev.reverses) is distinct from
            row(auth.uid(),action,value_minor,day_date,account,destination,debt,interest_minor,
                category,memo,spontaneous,original)
        then raise exception 'operation conflict'; end if;
        return op;
    end if;

    if exists(select from public.accounts where family_id=f
        and id in (account,destination) and archived_at is not null)
    then raise exception 'archived account'; end if;

    if action='reversal' then
        if account is not null or debt is not null or not exists(
            select from public.transactions where family_id=f and id=original
            and kind <> 'reversal' and abs(amount)=value_minor)
        then raise exception 'invalid reversal'; end if;
    elsif action='payment' then
        if debt is null or account is null then raise exception 'missing payment details'; end if;
    elsif action in ('expense','refund') and debt is not null then
        if account is not null or not exists(
            select from public.debts where family_id=f and id=debt and kind='card')
        then raise exception 'invalid credit purchase'; end if;
    elsif action='opening_debt' then
        if account is not null or debt is null or exists(
            select from public.ledger_entries where family_id=f and debt_id=debt)
        then raise exception 'invalid opening'; end if;
    elsif account is null or debt is not null then
        raise exception 'invalid source';
    end if;

    insert into public.transactions(family_id,id,kind,amount,booked_on,account_id,destination_id,
        debt_id,interest,category_id,note,unplanned,reverses)
    values(f,op,action,value_minor,day_date,account,destination,debt,interest_minor,
        category,memo,spontaneous,original);

    if action='reversal' then
        insert into public.ledger_entries(family_id,transaction_id,account_id,debt_id,delta)
        select f,op,account_id,debt_id,-delta from public.ledger_entries
        where family_id=f and transaction_id=original;
    end if;
    if account is not null then
        insert into public.ledger_entries(family_id,transaction_id,account_id,delta)
        values(f,op,account,case when action in ('expense','payment','transfer')
            then -value_minor else value_minor end);
    end if;
    if destination is not null then
        insert into public.ledger_entries(family_id,transaction_id,account_id,delta)
        values(f,op,destination,value_minor);
    end if;
    if action='payment' then
        insert into public.debt_payments(family_id,transaction_id) values(f,op);
    end if;
    if debt is not null then
        change_minor := case action when 'payment' then interest_minor-value_minor
            when 'refund' then -value_minor else value_minor end;
        if change_minor <> 0 then
            insert into public.ledger_entries(family_id,transaction_id,debt_id,delta)
            values(f,op,debt,change_minor);
        end if;
    end if;
    if exists(select from public.ledger_entries where family_id=f and debt_id is not null
        group by debt_id having sum(delta)<0)
    then raise exception 'negative debt'; end if;
    return op;
end $$;

revoke all on function public.create_family, public.add_member, public.save_account,
    public.post_operation from public, anon;
grant execute on function public.create_family, public.add_member, public.save_account,
    public.post_operation to authenticated;
commit;
