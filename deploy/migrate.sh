#!/bin/sh
set -eu
# Все миграции проекта обёрнуты в BEGIN/COMMIT. Записываем квитанцию до COMMIT.
psql -X -v ON_ERROR_STOP=1 <<'SQL'
create schema if not exists balance_deploy;
revoke all on schema balance_deploy from public, anon, authenticated;
create table if not exists balance_deploy.applied (
    name text primary key, digest text not null, applied_at timestamptz not null default now()
);
SQL
for path in /migrations/*.sql; do
    name=$(basename "$path")
    echo "$name" | grep -Eq '^[0-9]+_[a-z0-9_]+\.sql$' || exit 1
    digest=$(sha256sum "$path" | cut -d' ' -f1)
    previous=$(psql -XAt -v ON_ERROR_STOP=1 -c "select digest from balance_deploy.applied where name='$name'")
    if [ -n "$previous" ]; then
        [ "$previous" = "$digest" ] || { echo "Изменилась применённая миграция $name" >&2; exit 1; }
        continue
    fi
    grep -ixq 'begin;' "$path"
    [ "$(grep -ic '^commit;$' "$path")" = 1 ]
    echo "Применение $name"
    sed "/^commit;$/i insert into balance_deploy.applied(name,digest) values ('$name','$digest');" "$path" > /tmp/balance-migration.sql
    psql -X -v ON_ERROR_STOP=1 -f /tmp/balance-migration.sql
done
psql -X -v ON_ERROR_STOP=1 -c "notify pgrst, 'reload schema';"
