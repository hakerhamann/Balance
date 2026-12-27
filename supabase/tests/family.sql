begin;
do $$
declare
    u uuid := gen_random_uuid(); partner uuid := gen_random_uuid(); stranger uuid := gen_random_uuid();
    op uuid := gen_random_uuid(); f uuid; code uuid; expired uuid; obsolete uuid;
begin
    if not exists(select from pg_publication_tables where pubname='supabase_realtime' and schemaname='public' and tablename='book_versions')
        or exists(select from pg_publication_tables where pubname='supabase_realtime' and schemaname='balance_private')
    then raise exception 'invalid realtime publication'; end if;
    insert into auth.users(id) values(u),(partner),(stranger);
    set local role authenticated;
    perform set_config('request.jwt.claim.sub',u::text,true);
    if public.current_family() is not null then raise exception 'unexpected membership'; end if;
    f := public.create_family('Вместе');
    if public.current_family() is distinct from f or
       public.read_book(f) is distinct from '{"version":0,"slot":1,"book":null}'::jsonb then
        raise exception 'wrong initial state';
    end if;
    begin
        perform public.add_member(f,stranger,'editor');
        raise exception 'legacy bypass';
    exception when insufficient_privilege then null;
    end;
    begin
        perform public.create_family('Повтор');
        raise exception 'second membership';
    exception when unique_violation then null;
    end;
    expired := public.invite_partner(f);
    reset role;
    update balance_private.invites set expires_at=now()-interval '1 hour' where family_id=f;
    set local role authenticated;
    perform set_config('request.jwt.claim.sub',partner::text,true);
    begin
        perform public.join_family(expired);
        raise exception 'expired token accepted';
    exception when raise_exception then
        if sqlerrm<>'invalid invitation' then raise; end if;
    end;
    perform set_config('request.jwt.claim.sub',u::text,true);
    obsolete := public.invite_partner(f);
    code := public.invite_partner(f);
    if public.save_book(f,op,0,'{"entries":[]}') is distinct from 1 then raise exception 'first save'; end if;
    perform set_config('request.jwt.claim.sub',partner::text,true);
    begin
        perform public.join_family(obsolete);
        raise exception 'replaced token accepted';
    exception when raise_exception then
        if sqlerrm<>'invalid invitation' then raise; end if;
    end;
    if public.join_family(code) is distinct from f then raise exception 'wrong family'; end if;
    if public.read_book(f) is distinct from '{"version":1,"slot":2,"book":{"entries":[]}}'::jsonb
    then raise exception 'missing shared data'; end if;
    begin
        perform public.invite_partner(f);
        raise exception 'editor invite';
    exception when insufficient_privilege then null;
    end;
    begin
        perform public.save_book(f,op,0,'{"entries":[]}');
        raise exception 'impersonation';
    exception when raise_exception then
        if sqlerrm<>'operation conflict' then raise; end if;
    end;
    perform public.save_book(f,gen_random_uuid(),1,'{"entries":[1]}');
    perform set_config('request.jwt.claim.sub',u::text,true);
    if public.save_book(f,op,0,'{"entries":[]}') is distinct from 1 then raise exception 'retry'; end if;
    begin
        perform public.save_book(f,op,0,'{}');
        raise exception 'changed payload';
    exception when raise_exception then
        if sqlerrm<>'operation conflict' then raise; end if;
    end;
    begin
        perform public.save_book(f,gen_random_uuid(),1,'{}');
        raise exception 'stale overwrite';
    exception when serialization_failure then null;
    end;
    if public.read_book(f) is distinct from '{"version":2,"slot":1,"book":{"entries":[1]}}'::jsonb
        or (select count(*) from public.audit_events where entity='book_versions')<>2
        or (select version from public.book_versions where family_id=f) is distinct from 2
    then raise exception 'retry or conflict changed data'; end if;
    begin
        update public.book_versions set version=0;
        raise exception 'direct write';
    exception when insufficient_privilege then null;
    end;
    begin
        perform 1 from balance_private.books;
        raise exception 'direct payload access';
    exception when insufficient_privilege then null;
    end;
    perform set_config('request.jwt.claim.sub',stranger::text,true);
    begin
        perform public.join_family(code);
        raise exception 'replay';
    exception when raise_exception then
        if sqlerrm<>'invalid invitation' then raise; end if;
    end;
    if exists(select from public.book_versions) then raise exception 'version leak'; end if;
    begin
        perform public.read_book(f);
        raise exception 'cross-family read';
    exception when insufficient_privilege then null;
    end;
    begin
        perform public.save_book(f,gen_random_uuid(),2,'{}');
        raise exception 'cross-family write';
    exception when insufficient_privilege then null;
    end;
    perform public.create_family('Другая семья');
    reset role;
    perform set_config('request.jwt.claim.sub',u::text,true);
    insert into public.debts(family_id,name,owner_id,kind,original,repayment_position)
        select f,'Карта',id,'card',0,0 from public.family_members where family_id=f and user_id=u;
    insert into public.withdrawal_tariffs
        select f,id,current_date,1,100,0,0,0 from public.debts where family_id=f;
    set local role authenticated;
    if (select count(*) from public.withdrawal_tariffs)<>1 then raise exception 'missing tariff'; end if;
    perform set_config('request.jwt.claim.sub',stranger::text,true);
    if exists(select from public.withdrawal_tariffs) or exists(select from public.debts where family_id=f)
        then raise exception 'other family sees tariff'; end if;
    begin
        perform public.revoke_partner(f);
        raise exception 'foreign owner revoke';
    exception when insufficient_privilege then null;
    end;
    perform set_config('request.jwt.claim.sub',partner::text,true);
    begin
        perform public.revoke_partner(f);
        raise exception 'editor revoke';
    exception when insufficient_privilege then null;
    end;
    perform set_config('request.jwt.claim.sub',u::text,true);
    perform public.revoke_partner(f);
    code := public.invite_partner(f);
    perform set_config('request.jwt.claim.sub',partner::text,true);
    if exists(select from public.withdrawal_tariffs) then raise exception 'revoked read'; end if;
    begin
        perform public.save_book(f,gen_random_uuid(),2,'{}');
        raise exception 'revoked write';
    exception when insufficient_privilege then null;
    end;
    if public.current_family() is not null or exists(select from public.book_versions)
        then raise exception 'revoked membership'; end if;
    begin
        perform public.read_book(f);
        raise exception 'revoked book';
    exception when insufficient_privilege then null;
    end;
    if public.join_family(code) is distinct from f then raise exception 'rejoin'; end if;
    reset role;
    if has_function_privilege('anon','public.revoke_partner(uuid)','execute')
       or has_function_privilege('anon','public.save_book(uuid,uuid,bigint,jsonb)','execute')
       then raise exception 'anonymous RPC'; end if;
end $$;
rollback;
