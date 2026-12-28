begin;
-- Единственный клиентский путь записи остаётся save_book с проверкой версии.
create function balance_private.check_import() returns trigger language plpgsql set search_path='' as $$
declare
    part record; observation jsonb; data jsonb;
    fields constant text[] := array['AS_OF','DOCUMENT','SIGNED','ISSUED','EFFECTIVE','END','ORIGINAL_END',
        'FIRST','DUE','TIME','MONTHS_COUNT','DAY','INITIAL','ORIGINAL_LIMIT',
        'LIMIT','AVAILABLE','OWN','PRINCIPAL','TOTAL','INTEREST','FEES',
        'PENALTY','CURRENT','OVERDUE','OVERDRAFT','PURCHASES','CASH','TRANSFERS',
        'REFINANCE','GRACED','OUTSIDE','RATE','CASH_RATE','TRANSFER_RATE','APR',
        'APR_MAX','APR_MONEY','PAYMENT','MINIMUM','PAID','MIN_BODY','MIN_INTEREST',
        'STOP','GRACE','FULL','FREE','FEE_RATE','FIXED','FEE_MIN',
        'MIN_RATE','FLOOR','PERIOD_BODY','PERIOD_INTEREST','GRACE_DAYS','POSTPONED','HOLIDAY_START',
        'HOLIDAY_END'];
begin
    if not (new.payload ? 'bankHistory') then return new; end if;
    if octet_length(new.payload::text)>1572864 or jsonb_typeof(new.payload->'bankHistory')<>'object'
       or new.payload->'bankHistory'='{}' then raise exception 'invalid import'; end if;
    for part in select * from jsonb_each(new.payload->'bankHistory') loop
        if not exists(select from jsonb_array_elements(new.payload->'debts') d where d->>'id'=part.key)
            or jsonb_array_length(part.value) not between 1 and 256 then raise exception 'invalid debt'; end if;
        for observation in select value from jsonb_array_elements(part.value) loop
            data:=observation->'data';
            if jsonb_typeof(data) is distinct from 'object' or
                observation-array['batch','revision','importedAt','data','calculated','original']<>'{}' or
                coalesce(observation->>'batch','') !~ '^[a-f0-9-]{36}$' or
                exists(select from jsonb_each_text(observation - array['batch','data','original'])
                       where value !~ '^-?[0-9]{1,19}$') or
                (observation ? 'original' and jsonb_typeof(observation->'original') <> 'boolean') or
                exists(select from jsonb_array_elements_text(data->'rules')
                       where value not in ('NOT_BILLED','ON_EXCESS','ON_ALL','FLOATING','ANNUITY','DIFFERENTIATED','ON_DEMAND','DEFERRED')) or
                exists(select from jsonb_each(data->'evidence') e, lateral jsonb_each_text(e.value) f
                       where f.value !~ '^(true|false|[0-9]{1,9})$') or
                exists(select from jsonb_array_elements(data->'windows') w, lateral jsonb_each_text(w.value) f
                       where f.value !~ '^(PURCHASES|REFINANCE|OTHER|[0-9-]{1,19})$') or
                exists(select from jsonb_array_elements(data->'points') p, lateral jsonb_each_text(p.value) f
                       where f.value !~ '^(true|false|[0-9-]{1,19})$') or
                data-array['bank','product','source','values','tokens','masks','windows','points','rules','evidence']<>'{}' or
                coalesce(data->>'bank','') not in ('SBER','ALFA','OZON','LOKO') or
                coalesce(data->>'product','') not in ('LOAN','CARD','AUTO') or
                coalesce(data->>'source','') not in ('CONTRACT','CERTIFICATE','SCREEN','SCHEDULE','TERMS','STATEMENT') or
                jsonb_typeof(data->'values') is distinct from 'object' or
                (data->'values')-fields<>'{}' or (data->'evidence')-fields<>'{}' or
                exists(select from jsonb_each_text(data->'values') where value !~ '^[0-9.,:-]{1,24}$') or
                exists(select from jsonb_each_text(data->'tokens') where key not in ('uid','contract','account') or value !~ '^[a-f0-9]{64}$') or
                exists(select from jsonb_array_elements_text(data->'masks') where value !~ '^[0-9]{4}$') or
                exists(select from jsonb_each(data->'evidence') where value-array['page','line','ocr','corrected']<>'{}') or
                exists(select from jsonb_array_elements(data->'windows') where value-array['type','end','amount','start']<>'{}') or
                exists(select from jsonb_array_elements(data->'points') where value-array['date','amount','principal','interest','fee','balance','paid']<>'{}')
            then raise exception 'invalid import'; end if;
        end loop;
    end loop;
    return new;
end $$;
revoke all on function balance_private.check_import from public,anon,authenticated;
create trigger check_import before insert or update on balance_private.books
for each row execute function balance_private.check_import();

-- Отмена только автором последней записи с точным предыдущим содержимым.
create or replace function balance_private.protect_book() returns trigger language plpgsql set search_path='' as $$
begin
    if exists(select from balance_private.household where family=new.family_id) then
        if (public.device_profile()->>'family')::uuid<>new.family_id then raise insufficient_privilege; end if;
        if new.payload->'members' is null or new.payload->'members' not in (
             '["Владелец","Участник"]'::jsonb,
             (select jsonb_agg(display_name order by seat) from public.family_members
               where family_id=new.family_id and archived_at is null))
          or jsonb_typeof(new.payload->'accounts') is distinct from 'array'
          or jsonb_typeof(new.payload->'entries') is distinct from 'array'
          or jsonb_typeof(new.payload->'debts') is distinct from 'array' then raise exception 'invalid book'; end if;
        if tg_op='UPDATE' and old.payload ? 'bankHistory' and exists(
            select from public.book_versions v join balance_private.book_receipts r
              on r.family_id=v.family_id and r.version=v.version
            where v.family_id=new.family_id and r.author_id=auth.uid()
              and (exists(select from balance_private.book_receipts previous
                            where previous.family_id=v.family_id and previous.version=v.version-1
                              and previous.payload_hash=sha256(convert_to(new.payload::text,'UTF8')))
                   or (v.version=1 and not (new.payload ? 'bankHistory') and
                      old.payload-array['bankHistory','debts','debtStarts']=new.payload-array['debts','debtStarts']
                      and new.payload->'debts'='[]' and new.payload->'debtStarts'='{}'
                      and not exists(select from jsonb_array_elements(old.payload->'debts') d
                          where (old.payload->'bankHistory'->(d->>'id')->0->>'original') is distinct from 'true'))))
        then return new; end if;
        if tg_op='UPDATE' and old.payload ? 'bankHistory' and not (new.payload ? 'bankHistory')
        then raise exception 'upgrade required'; end if;
        if tg_op='UPDATE' and (
            (jsonb_array_length(old.payload->'entries')>0 and jsonb_array_length(new.payload->'entries')=0)
            or (jsonb_array_length(old.payload->'accounts')>0 and jsonb_array_length(new.payload->'accounts')=0)
            or (jsonb_array_length(old.payload->'debts')>0 and jsonb_array_length(new.payload->'debts')=0)
            or (exists(select from jsonb_each(old.payload - array['members','categories']) v
                         where v.value not in ('[]','{}','0','null'))
                and not exists(select from jsonb_each(new.payload - array['members','categories']) v
                         where v.value not in ('[]','{}','0','null'))))
        then raise exception 'book history missing'; end if;
    end if;
    return new;
end $$;
commit;
