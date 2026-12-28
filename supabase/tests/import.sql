begin;
do $$
declare h uuid:=gen_random_uuid(); w uuid:=gen_random_uuid(); f uuid; op uuid:=gen_random_uuid();
 base jsonb:='{"members":["Муж","Жена"],"debts":[],"accounts":[],"entries":[],"debtStarts":{}}';
 data jsonb; bad jsonb;
begin
 insert into auth.users(id) values(h),(w);
 f:=balance_private.bootstrap(h,w);
 perform set_config('request.jwt.claim.sub',w::text,true);
 set local role authenticated;
 data:=base||jsonb_build_object('debts','[{"id":"test"}]'::jsonb,'bankHistory',
 '{"test":[{"batch":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","original":true,"data":{"bank":"ALFA","product":"CARD","source":"SCREEN","values":{"TOTAL":"12.34"}}}]}'::jsonb);
 bad:=jsonb_set(data,'{bankHistory,test,0,data,ocr}','"test"');
 begin
   perform public.save_book(f,op,0,bad);
   raise exception 'unexpected field';
 exception when raise_exception then if sqlerrm<>'invalid import' then raise; end if; end;
 bad:=jsonb_set(data,'{bankHistory,test,0,data,evidence}','{"TOTAL":{"line":"raw text"}}');
 begin
   perform public.save_book(f,op,0,bad);
   raise exception 'unexpected nested content';
 exception when raise_exception then if sqlerrm<>'invalid import' then raise; end if; end;
 perform public.save_book(f,op,0,data);
 if public.save_book(f,op,0,data)<>1 then raise exception 'retry'; end if;
 perform set_config('request.jwt.claim.sub',h::text,true);
 begin
   perform public.save_book(f,gen_random_uuid(),0,data);
   raise exception 'missing conflict';
 exception when serialization_failure then null; end;
 begin
   perform public.save_book(f,gen_random_uuid(),1,base);
   raise exception 'wrong author';
 exception when raise_exception then if sqlerrm<>'upgrade required' then raise; end if; end;
 perform set_config('request.jwt.claim.sub',w::text,true);
 perform public.save_book(f,gen_random_uuid(),1,base);
 perform public.save_book(f,gen_random_uuid(),2,data);
 perform public.save_book(f,gen_random_uuid(),3,base);
 if public.read_book(f)->'book'<>base then raise exception 'undo'; end if;
end $$;
rollback;
