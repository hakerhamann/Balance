begin;
-- Сохраняем старые ссылки на участника, освобождаем только активное место.
alter table public.family_members
    drop constraint family_members_family_id_user_id_key,
    drop constraint family_members_family_id_seat_key;
create unique index active_seat on public.family_members(family_id,seat) where archived_at is null;
-- one_active_family из третьей миграции ограничивает активные записи пользователя.

create function public.revoke_partner(f uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
    if auth.uid() is null or balance_private.access_level(f) is distinct from 'owner'
    then raise insufficient_privilege; end if;
    perform 1 from public.families where id=f for update;
    delete from balance_private.invites where family_id=f;
    update public.family_members set archived_at=clock_timestamp()
        where family_id=f and seat=2 and role<>'owner' and archived_at is null;
end $$;

create or replace function public.invite_partner(f uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare token uuid := gen_random_uuid();
begin
    if auth.uid() is null or balance_private.access_level(f) is distinct from 'owner'
    then raise insufficient_privilege; end if;
    perform 1 from public.families where id=f for update;
    if exists (select from public.family_members where family_id=f and seat=2 and archived_at is null)
    then raise exception 'family full'; end if;
    insert into balance_private.invites(family_id,token_hash,expires_at)
    values (f,sha256(uuid_send(token)),clock_timestamp()+interval '24 hours')
    on conflict (family_id) do update set token_hash=excluded.token_hash, expires_at=excluded.expires_at;
    return token;
end $$;

-- Блокировка членства сериализует отзыв и сохранение, в том числе повтор квитанции.
alter function public.save_book(uuid,uuid,bigint,jsonb) set schema balance_private;
revoke all on function balance_private.save_book from public, anon, authenticated;
create function public.save_book(f uuid, op uuid, expected bigint, book jsonb) returns bigint
language plpgsql security definer set search_path = '' as $$
begin
    perform 1 from public.family_members where family_id=f and user_id=auth.uid()
        and archived_at is null and role in ('owner','editor') for share;
    if not found then raise insufficient_privilege; end if;
    return balance_private.save_book(f,op,expected,book);
end $$;
revoke all on function public.revoke_partner, public.save_book from public, anon;
grant execute on function public.revoke_partner, public.save_book to authenticated;
commit;
