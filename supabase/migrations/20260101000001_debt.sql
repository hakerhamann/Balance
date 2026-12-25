begin;
create function public.create_debt(f uuid, label text, debt_kind text, initial bigint,
    remaining bigint, next_due date default null) returns uuid
language plpgsql security definer set search_path = '' as $$
declare d uuid; member_id uuid;
begin
    select id into member_id from public.family_members where family_id=f
        and user_id=auth.uid() and archived_at is null;
    if coalesce(balance_private.access_level(f),'') not in ('owner','editor') then
        raise insufficient_privilege;
    end if;
    if remaining is null or remaining<0 or (debt_kind<>'card' and remaining>initial)
    then raise exception 'invalid principal'; end if;
    perform 1 from public.families where id=f for update;
    insert into public.debts(family_id,name,owner_id,kind,original,due_on)
    values(f,label,member_id,debt_kind,initial,next_due) returning id into d;
    if remaining>0 then
        perform public.post_operation(f,gen_random_uuid(),'opening_debt',remaining,current_date,debt=>d);
    end if;
    return d;
end $$;
revoke all on function public.create_debt from public, anon;
grant execute on function public.create_debt to authenticated;
commit;
