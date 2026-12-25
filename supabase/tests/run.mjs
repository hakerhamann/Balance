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
    for (const file of [...migrations.map(f => "migrations/" + f), "tests/ledger.sql", "tests/family.sql"]) {
        await db.exec(readFileSync(root + file, "utf8"))
        console.log("Пройдено", file)
    }
} finally {
    await db.close()
}
