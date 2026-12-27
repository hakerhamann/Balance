#!/bin/sh
set -eu
umask 077
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
# Одна сессия удерживает блокировку между транзакциями.
cat > "$dir/run.sql" <<'SQL'
select pg_advisory_lock(183512,13);
create schema if not exists balance_deploy;
revoke all on schema balance_deploy from public, anon, authenticated;
create table if not exists balance_deploy.applied (
    name text primary key, digest text not null, applied_at timestamptz not null default now()
);
create temporary table planned(name text primary key, digest text not null);
SQL
for path in /migrations/*.sql; do
    name=$(basename "$path")
    echo "$name" | grep -Eq '^[0-9]+_[a-z0-9_]+\.sql$' || exit 1
    tr -d '\r' < "$path" > "$dir/$name"
    digest=$(sha256sum "$dir/$name" | cut -d' ' -f1)
    [ "$(grep -c '^begin;$' "$dir/$name")" = 1 ]
    [ "$(grep -c '^commit;$' "$dir/$name")" = 1 ]
    echo "insert into planned values ('$name','$digest');" >> "$dir/run.sql"
done
cat >> "$dir/run.sql" <<'SQL'
do $$
begin
    if exists(select from balance_deploy.applied a left join planned p using(name)
              where a.digest is distinct from p.digest)
    then raise exception 'Изменена или отсутствует применённая миграция'; end if;
end $$;
SQL
for path in "$dir"/[0-9]*.sql; do
    name=$(basename "$path")
    {
        printf "select not exists(select from balance_deploy.applied where name='%s') as apply_file \\gset\n" "$name"
        echo '\if :apply_file'
        sed "/^commit;$/i insert into balance_deploy.applied(name,digest) select name,digest from planned where name='$name';" "$path"
        printf '\n\\endif\n'
    } >> "$dir/run.sql"
done
echo "notify pgrst, 'reload schema';" >> "$dir/run.sql"
psql -X -v ON_ERROR_STOP=1 -f "$dir/run.sql"
