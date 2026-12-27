#!/bin/bash
set -euo pipefail
umask 077
cd /srv/balance
. ./env
exec 8>backup.lock
flock -n 8
test "$(df -Pm . | awk 'NR==2{print $4}')" -gt 2048
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Дамп идёт сразу в age. В архив попадают уже зашифрованная БД и настройки.
docker exec supabase-db pg_dump -U supabase_admin -Fc -d postgres |
    age -R recipient > "$tmp/db.age"
test -s "$tmp/db.age"
cp -a project/docker/.env "$tmp/env"
cp -a /var/lib/balance-https/.local/share/caddy/pki "$tmp/pki"
cp -a project/deploy project/supabase "$tmp/"
mkdir "$tmp/access"
cp /srv/balance/private/accounts /opt/balance-https/{Caddyfile,devices.py} /etc/systemd/system/balance-devices.service "$tmp/access/"
python3 project/deploy/snapshot.py /var/lib/balance-devices/devices.db "$tmp/access/devices.db"
docker images --digests --format '{{.Repository}}:{{.Tag}} {{.Digest}}' > "$tmp/images"
tar -C "$tmp" -cf - db.age env pki deploy supabase images access |
    age -R recipient > "$tmp/full.age"
test -s "$tmp/full.age"
mv "$tmp/full.age" "backups/balance-$(date -u +%Y%m%dT%H%M%SZ).age"
find backups -type f -name 'balance-*.age' -mtime +13 -delete
