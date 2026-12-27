begin;
do $$
declare h uuid:=gen_random_uuid(); w uuid:=gen_random_uuid(); x uuid:=gen_random_uuid();
 f uuid; old uuid; data jsonb:='{"members":["Владелец","Участник"],"accounts":[],"entries":[{"id":"a","amount":13700}],"debts":[]}';
begin
 insert into auth.users(id) values(h),(w),(x);
 perform set_config('request.jwt.claim.sub',w::text,true);
 old:=public.create_family('Семья');
 perform public.save_book(old,gen_random_uuid(),0,data);
 perform set_config('request.jwt.claim.sub',x::text,true);
 perform public.create_family('Тест');
 begin
   perform balance_private.bootstrap(x,w);
   raise exception 'unexpected merge';
 exception when raise_exception then if sqlerrm<>'ambiguous books' then raise; end if; end;
 f:=balance_private.bootstrap(h,w);
 if old<>f or balance_private.bootstrap(h,w)<>f or (select count(*) from public.family_members where family_id=f)<>2
 then raise exception 'duplicate'; end if;
 set local role authenticated;
 if exists(select from public.book_versions where family_id=f) then raise exception 'leak'; end if;
 begin perform public.device_profile(); raise exception 'stranger'; exception when insufficient_privilege then null; end;
 perform set_config('request.jwt.claim.sub',h::text,true);
 if public.device_profile()->>'slot'<>'2' or public.read_book(f)->'book'<>data then raise exception 'lost history'; end if;
 perform public.device_theme('Тёмная');
 perform public.save_book(f,gen_random_uuid(),1,data);
 begin perform public.save_book(f,gen_random_uuid(),2,jsonb_set(data,'{entries}','[]'));
 raise exception 'reset'; exception when raise_exception then if sqlerrm<>'book history missing' then raise; end if; end;
 perform set_config('request.jwt.claim.sub',w::text,true);
 if public.device_profile()->>'theme' is not null then raise exception 'shared preference'; end if;
 begin perform public.revoke_partner(f); raise exception 'revoke'; exception when insufficient_privilege then null; end;
 perform set_config('request.jwt.claim.sub',h::text,true);
 if public.device_profile()->>'theme'<>'Тёмная' then raise exception 'lost preference'; end if;
end $$;
rollback;
begin;
do $$
declare h uuid:=gen_random_uuid(); w uuid:=gen_random_uuid(); f uuid;
begin
 insert into auth.users(id) values(h),(w);
 f:=balance_private.bootstrap(h,w);
 if balance_private.bootstrap(h,w)<>f or (select count(*) from public.family_members where family_id=f)<>2
 then raise exception 'new household'; end if;
end $$;
rollback;
