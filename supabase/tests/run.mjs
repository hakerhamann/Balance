// Проверяет SQL в изолированной БД. Настоящие JWT, Auth и Realtime не используются.
import { PGlite } from "@electric-sql/pglite"
import { readFileSync, readdirSync } from "node:fs"
import { fileURLToPath } from "node:url"

const root = fileURLToPath(new URL("../", import.meta.url))
const db = new PGlite()
try {
    await db.exec(`
        create role authenticated;
        create role anon;
        create publication supabase_realtime;
        create schema auth;
        create table auth.users(id uuid primary key);
        create function auth.uid() returns uuid language sql as $$
            select nullif(current_setting('request.jwt.claim.sub', true),'')::uuid
        $$;
        grant usage on schema auth to authenticated;
    `)
    const migrations = readdirSync(root + "migrations").filter(f => f.endsWith(".sql")).sort()
    for (const file of [...migrations.map(f => "migrations/" + f), "tests/ledger.sql", "tests/family.sql", "tests/household.sql", "tests/import.sql"]) {
        await db.exec(readFileSync(root + file, "utf8"))
        console.log("Пройдено", file)
    }
    // Изолированный снимок каталога PostgreSQL, включая книгу, тему и квитанции.
    await db.exec(`
        do $$
        declare h uuid:=gen_random_uuid(); w uuid:=gen_random_uuid(); f uuid;
        begin
            insert into auth.users(id) values(h),(w);
            f:=balance_private.bootstrap(h,w);
            perform set_config('request.jwt.claim.sub',w::text,true);
            perform public.device_theme('Тёмная');
            perform public.save_book(f,gen_random_uuid(),0,
              '{"members":["Муж","Жена"],"entries":[],"debts":[],"accounts":[{"opening":12345}]}');
        end $$;
    `)
    const restored = new PGlite({loadDataDir: await db.dumpDataDir()})
    try {
        await restored.exec(`
            do $$
            declare h balance_private.household;
            begin
                select * into strict h from balance_private.household;
                perform set_config('request.jwt.claim.sub',h.wife::text,true);
                if public.device_profile()->>'theme' is distinct from 'Тёмная'
                   or public.read_book(h.family)#>>'{book,accounts,0,opening}' is distinct from '12345'
                   or (select count(*) from balance_private.book_receipts where author_id=h.wife)<>1
                then raise exception 'restore failed'; end if;
            end $$;
        `)
        console.log("Пройдено восстановление PGlite")
    } finally { await restored.close() }
} finally {
    await db.close()
}
