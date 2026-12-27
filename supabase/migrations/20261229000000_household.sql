begin;
create table balance_private.household (
    singleton boolean primary key default true check(singleton),
    family uuid not null references public.families,
    husband uuid not null references auth.users,
    wife uuid not null references auth.users,
    check (husband<>wife)
);
create table balance_private.preferences (
    person uuid primary key references auth.users,
    theme text not null check(theme in ('Светлая','Тёмная','Системная'))
);
revoke all on balance_private.household, balance_private.preferences from public,anon,authenticated;

-- Вызывается администратором с двумя проверенными UUID из закрытого accounts.
create function balance_private.bootstrap(h uuid,w uuid) returns uuid
language plpgsql security definer set search_path='' as $$
declare
    f uuid; ids uuid[]; p uuid; pos smallint; label text; payload jsonb;
    previous_sub text := current_setting('request.jwt.claim.sub',true);
begin
    lock table balance_private.household,public.family_members in share row exclusive mode;
    if h=w or (select count(*) from auth.users where id in (h,w))<>2 then
        raise exception 'check production accounts';
    end if;
    if exists(select from balance_private.household where husband<>h or wife<>w) then
        raise exception 'profile mismatch';
    end if;
    select array_agg(distinct family_id) into ids from public.family_members where user_id in (h,w);
    if cardinality(ids)>1 then raise exception 'ambiguous books'; end if;
    f:=ids[1];
    perform set_config('request.jwt.claim.sub',h::text,true);
    if f is null then
        if exists(select from balance_private.household) or
           exists(select from public.families where created_by in (h,w)) then
            raise exception 'missing members';
        end if;
        insert into public.families(name,created_by) values('Мы вместе',h) returning id into f;
        insert into public.book_versions(family_id) values(f);
    elsif exists(select from public.families where created_by in (h,w) and id<>f) or
          exists(select from public.family_members where family_id=f and
            (user_id not in (h,w) or archived_at is not null or role='viewer')) or
          exists(select from balance_private.household where family<>f) or
          not exists(select from public.families g join public.book_versions v on g.id=v.family_id
            where g.id=f and g.archived_at is null and g.created_by in (h,w) and
              (v.version=0)=(not exists(select from balance_private.books where family_id=f))) then
        raise exception 'review family history';
    end if;
    select b.payload into payload from balance_private.books b where b.family_id=f;
    if payload is not null and (jsonb_array_length(payload->'members') is distinct from 2 or
        not (payload->'members' in ('["Владелец","Участник"]'::jsonb,'["Муж","Жена"]'::jsonb,
                                   '["Жена","Муж"]'::jsonb))) then
        raise exception 'review book profiles';
    end if;
    foreach p in array array[h,w] loop
        label:=case when p=h then 'Муж' else 'Жена' end;
        select seat into pos from public.family_members where family_id=f and user_id=p;
        if not found then
            pos:=case when exists(select from public.family_members where family_id=f and seat=1) then 2 else 1 end;
            insert into public.family_members(family_id,user_id,created_by,seat,role,display_name)
              values(f,p,h,pos,case when pos=1 then 'owner' else 'editor' end,label);
        else
            update public.family_members set display_name=label
             where family_id=f and user_id=p and display_name is distinct from label;
        end if;
        if payload is not null and payload->'members' <> '["Владелец","Участник"]'::jsonb
            and payload->'members'->>(pos-1) is distinct from label then raise exception 'seat mismatch'; end if;
    end loop;
    insert into balance_private.household(family,husband,wife) values(f,h,w) on conflict do nothing;
    delete from balance_private.invites where family_id=f;
    revoke execute on function public.create_family, public.invite_partner, public.join_family,
      public.revoke_partner, public.current_family, public.add_member, public.save_account,
      public.post_operation, public.create_debt from authenticated,anon,public;
    perform set_config('request.jwt.claim.sub',coalesce(previous_sub,''),true);
    return f;
end $$;
revoke all on function balance_private.bootstrap from public,anon,authenticated;

create function public.device_profile() returns jsonb language plpgsql stable security definer set search_path='' as $$
declare result jsonb;
begin
    select jsonb_build_object('family',g.id,'slot',m.seat,'role',case when h.husband=m.user_id then 'husband' else 'wife' end,
      'theme',p.theme)
    into result from balance_private.household h join public.families g on g.id=h.family
      join public.family_members m on m.family_id=g.id left join balance_private.preferences p on p.person=m.user_id
      where g.archived_at is null and m.archived_at is null and m.user_id=auth.uid()
        and m.user_id in (h.husband,h.wife) and m.role in ('owner','editor');
    if result is null then raise insufficient_privilege; end if;
    return result;
end $$;
create function public.device_theme(value text) returns void language plpgsql security definer set search_path='' as $$
begin
    perform public.device_profile();
    insert into balance_private.preferences(person,theme) values(auth.uid(),value)
      on conflict(person) do update set theme=excluded.theme;
end $$;
revoke all on function public.device_profile, public.device_theme from public,anon;
grant execute on function public.device_profile, public.device_theme to authenticated;
-- Старые автономные стенды работают как прежде до активации частного режима.
create function balance_private.protect_book() returns trigger language plpgsql set search_path='' as $$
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
create trigger preserve_history before insert or update on balance_private.books
for each row execute function balance_private.protect_book();
commit;
