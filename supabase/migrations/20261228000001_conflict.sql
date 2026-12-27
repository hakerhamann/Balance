begin;
-- SQL-клиент сохраняет serialization_failure. PostgREST не должен повторять
-- заведомо устаревшую команду как транзитный сбой сериализации PostgreSQL.
create or replace function public.save_book(f uuid, op uuid, expected bigint, book jsonb) returns bigint
language plpgsql security definer set search_path = '' as $$
begin
    perform 1 from public.family_members where family_id=f and user_id=auth.uid()
        and archived_at is null and role in ('owner','editor') for share;
    if not found then raise insufficient_privilege; end if;
    return balance_private.save_book(f,op,expected,book);
exception when serialization_failure then
    if sqlerrm='version conflict' and current_setting('request.method',true)='POST' then
        raise sqlstate 'PGRST' using
            message='{"code":"40001","message":"version conflict","details":null,"hint":null}',
            detail='{"status":409,"headers":{}}';
    end if;
    raise;
end $$;
commit;
