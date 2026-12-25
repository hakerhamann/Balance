begin;

-- A user must not be added to a household without accepting an invitation.
revoke execute on function public.add_member(uuid, uuid, text) from authenticated, anon, public;
create unique index one_active_family on public.family_members(user_id) where archived_at is null;

create table balance_private.invites (
    family_id uuid primary key references public.families,
    token_hash bytea unique not null,
    expires_at timestamptz not null
);

create table balance_private.books (
    family_id uuid primary key references public.families,
    payload jsonb not null check (jsonb_typeof(payload)='object')
);

create table balance_private.book_receipts (
    family_id uuid not null references public.families,
    operation_id uuid not null,
    author_id uuid not null references auth.users,
    version bigint not null check (version>0),
    payload_hash bytea not null,
    created_at timestamptz not null default now(),
    primary key (family_id,operation_id),
    unique (family_id,version)
);

alter table balance_private.invites enable row level security;
alter table balance_private.books enable row level security;
alter table balance_private.book_receipts enable row level security;
revoke all on balance_private.invites, balance_private.books, balance_private.book_receipts
    from public, anon, authenticated;

-- Only the version is broadcast. Subscribers must fetch the payload through read_book.
create table public.book_versions (
    family_id uuid primary key references public.families,
    version bigint not null default 0 check (version>=0)
);
alter table public.book_versions enable row level security;
revoke all on public.book_versions from public, anon, authenticated;
grant select on public.book_versions to authenticated;
create policy member on public.book_versions for select to authenticated
    using (balance_private.access_level(family_id) is not null);

insert into public.book_versions(family_id) select id from public.families;
do $$
begin
    if exists(select from pg_publication where pubname='supabase_realtime') then
        alter publication supabase_realtime add table public.book_versions;
    end if;
end $$;

create or replace function public.create_family(label text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare f uuid;
begin
    if auth.uid() is null then raise insufficient_privilege; end if;
    insert into public.families(name) values(label) returning id into f;
    insert into public.family_members(family_id,user_id,role,seat) values(f,auth.uid(),'owner',1);
    insert into public.book_versions(family_id) values(f);
    return f;
end $$;

create function public.current_family() returns uuid
language sql stable security definer set search_path = '' as $$
    select m.family_id from public.family_members m join public.families g on g.id=m.family_id
    where m.user_id=auth.uid() and m.archived_at is null and g.archived_at is null
$$;

create function public.invite_partner(f uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare token uuid := gen_random_uuid();
begin
    if balance_private.access_level(f) is distinct from 'owner' then raise insufficient_privilege; end if;
    perform 1 from public.families where id=f for update;
    if exists (select from public.family_members where family_id=f and seat=2)
    then raise exception 'family full'; end if;
    insert into balance_private.invites(family_id,token_hash,expires_at)
    values (f,sha256(uuid_send(token)),clock_timestamp()+interval '24 hours')
    on conflict (family_id) do update set token_hash=excluded.token_hash, expires_at=excluded.expires_at;
    return token;
end $$;

create function public.join_family(code uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare f uuid; digest bytea := sha256(uuid_send(code));
begin
    if auth.uid() is null then raise insufficient_privilege; end if;
    select family_id into f from balance_private.invites where token_hash=digest;
    -- Match invite_partner's lock order. Recheck the token after acquiring the lock.
    perform 1 from public.families where id=f and archived_at is null for update;
    if not found then raise exception 'invalid invitation'; end if;
    delete from balance_private.invites
        where family_id=f and token_hash=digest and expires_at>clock_timestamp();
    if not found then raise exception 'invalid invitation'; end if;
    insert into public.family_members(family_id,user_id,role,seat) values(f,auth.uid(),'editor',2);
    return f;
end $$;

create function public.read_book(f uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare result jsonb;
begin
    select jsonb_build_object('version',v.version,'slot',m.seat,'book',b.payload)
    into result from public.book_versions v
    join public.family_members m using (family_id)
    join public.families g on g.id=v.family_id
    left join balance_private.books b on b.family_id=v.family_id
    where v.family_id=f and m.user_id=auth.uid() and m.archived_at is null and g.archived_at is null;
    if not found then raise insufficient_privilege; end if;
    return result;
end $$;

create function public.save_book(f uuid, op uuid, expected bigint, book jsonb) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
    receipt balance_private.book_receipts;
    fingerprint bytea;
    current_version bigint;
begin
    if coalesce(balance_private.access_level(f),'') not in ('owner','editor') then
        raise insufficient_privilege;
    end if;
    if op is null or expected is null or expected<0 or jsonb_typeof(book) is distinct from 'object'
    then raise exception 'invalid book request'; end if;
    fingerprint := sha256(convert_to(book::text,'UTF8'));
    select version into strict current_version from public.book_versions where family_id=f for update;
    select * into receipt from balance_private.book_receipts where family_id=f and operation_id=op;
    if found then
        if receipt.author_id<>auth.uid() or receipt.version-1<>expected or receipt.payload_hash<>fingerprint
        then raise exception 'operation conflict'; end if;
        return receipt.version;
    end if;
    if current_version<>expected then
        raise exception 'version conflict' using errcode='40001';
    end if;
    insert into balance_private.books(family_id,payload) values(f,book)
    on conflict (family_id) do update set payload=excluded.payload;
    update public.book_versions set version=version+1 where family_id=f;
    insert into balance_private.book_receipts(family_id,operation_id,author_id,version,payload_hash)
    values(f,op,auth.uid(),current_version+1,fingerprint);
    insert into public.audit_events(family_id,entity,record_id,record_version)
    values(f,'book_versions',f,current_version+1);
    return current_version+1;
end $$;

revoke all on function public.current_family, public.invite_partner, public.join_family,
    public.read_book, public.save_book from public, anon;
grant execute on function public.current_family, public.invite_partner, public.join_family,
    public.read_book, public.save_book to authenticated;
commit;
