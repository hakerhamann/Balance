-- Only on a disposable DB with Supabase Auth or the minimal auth fixture.
begin;
do $$
declare
    u uuid := gen_random_uuid(); spouse uuid := gen_random_uuid(); outsider uuid := gen_random_uuid();
    f uuid; g uuid; a uuid := gen_random_uuid(); b uuid := gen_random_uuid(); c uuid := gen_random_uuid();
    op uuid := gen_random_uuid(); card uuid;
begin
    insert into auth.users(id) values(u),(spouse),(outsider);
    set local role authenticated;
    perform set_config('request.jwt.claim.sub',u::text,true);
    f := public.create_family('Семья');
    reset role;
    -- Seed a read-only membership as the migration owner. Client access is revoked.
    perform public.add_member(f,spouse,'viewer');
    set local role authenticated;
    perform public.save_account(f,a,0,'Основной','cash');
    perform public.save_account(f,b,0,'Второй','debit');
    perform public.save_account(f,b,1,'Карта','debit');
    begin
        perform public.save_account(f,b,1,'Старая версия','debit');
        raise exception 'stale version accepted';
    exception when raise_exception then
        if sqlerrm <> 'version conflict' then raise; end if;
    end;
    perform public.post_operation(f,gen_random_uuid(),'income',15000,current_date,a);
    perform public.post_operation(f,op,'transfer',5000,current_date,a,b);
    perform public.post_operation(f,op,'transfer',5000,current_date,a,b);
    if (select count(*) from public.ledger_entries) <> 3 or
       (select sum(delta) from public.ledger_entries where account_id=a) <> 10000
    then raise exception 'transfer duplication'; end if;
    begin
        perform public.post_operation(f,op,'transfer',5100,current_date,a,b);
        raise exception 'collision accepted';
    exception when raise_exception then
        if sqlerrm <> 'operation conflict' then raise; end if;
    end;
    perform public.post_operation(f,gen_random_uuid(),'reversal',5000,current_date,original=>op);
    if (select sum(delta) from public.ledger_entries where account_id=a) <> 15000
    then raise exception 'reversal failed'; end if;
    card := public.create_debt(f,'Карта','card',0,0);
    perform public.post_operation(f,gen_random_uuid(),'expense',6000,current_date,debt=>card);
    perform public.post_operation(f,gen_random_uuid(),'refund',1000,current_date,debt=>card);
    perform public.post_operation(f,gen_random_uuid(),'payment',2100,current_date,a,debt=>card,interest_minor=>100);
    if (select sum(delta) from public.ledger_entries where debt_id=card) <> 3000 or
       (select sum(delta) from public.ledger_entries where account_id=a) <> 12900
    then raise exception 'wrong principal or cash'; end if;
    begin
        perform public.post_operation(f,gen_random_uuid(),'payment',3100,current_date,a,debt=>card);
        raise exception 'overpayment accepted';
    exception when raise_exception then
        if sqlerrm <> 'negative debt' then raise; end if;
    end;
    if (select sum(delta) from public.ledger_entries where account_id=a) <> 12900
    then raise exception 'partial rollback'; end if;
    perform set_config('request.jwt.claim.sub',spouse::text,true);
    if (select count(*) from public.transactions) <> 6 then raise exception 'viewer read'; end if;
    begin
        perform public.save_book(f,gen_random_uuid(),0,'{}');
        raise exception 'viewer book write';
    exception when insufficient_privilege then null;
    end;
    begin
        perform public.post_operation(f,gen_random_uuid(),'expense',100,current_date,a);
        raise exception 'viewer write';
    exception when insufficient_privilege then null;
    end;
    perform set_config('request.jwt.claim.sub',outsider::text,true);
    if exists(select from public.transactions) or exists(select from public.audit_events)
    then raise exception 'tenant leak'; end if;
    g := public.create_family('Другая семья');
    perform public.save_account(g,c,0,'Наличные','cash');
    begin
        perform public.post_operation(g,gen_random_uuid(),'transfer',100,current_date,c,a);
        raise exception 'cross-family transfer';
    exception when foreign_key_violation then null;
    end;
    begin
        delete from public.transactions;
        raise exception 'direct delete';
    exception when insufficient_privilege then null;
    end;
    reset role;
end $$;
rollback;
