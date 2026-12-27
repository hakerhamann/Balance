# Закрытое развёртывание 1.3

Используется [официальный каталог docker](https://github.com/supabase/supabase/tree/9a003b4ac08434d9b2cdce9d024ebf3785f653ca/docker) на коммите 9a003b4ac08434d9b2cdce9d024ebf3785f653ca с официальным дополнением docker-compose.kong.yml. PostgreSQL 17.6.1.136, GoTrue 2.200.0, PostgREST 14.18, Realtime 2.190.20 и Kong 3.9.5. Отдельный Docker 29.1.3 с Compose 2.40.3 запускается через balance-docker.service. Его сокет доступен root, параметры bridge=none, iptables=false, ip6tables=false, ip-forward=false, ip-masq=false, userland-proxy=false. До запуска проверьте свободную подсеть из private.yml, отсутствие маршрутизации и конфликтов портов. Сеть internal, публикации портов Docker отсутствуют. На этом VPS для межпроцессных сигналов нужен отдельный профиль AppArmor balance-stack. Не отключайте AppArmor. Директория /srv/balance закрыта для других пользователей.

## Обновление действующего сервера

Сначала сохраните рабочую ревизию, настройки служб и проверьте восстановление свежей копии. В project/docker находится закреплённый стек, в project/deploy — дополнения, в project/supabase/migrations — SQL. Загружайте только проверенные изменения. Не заменяйте .env, данные, адрес, PKI или получателя age. Не запускайте весь набор сервисов без списка. При первичном создании .env из .env.example использована штатная utils/generate-keys.sh --update-env с перенаправлением вывода в /dev/null, закрытая регистрация, отключённое автоподтверждение и одинаковый адрес HTTPS для SITE_URL, API_EXTERNAL_URL, SUPABASE_PUBLIC_URL. Пользователи создаются администратором Auth в изолированной сети. Почта и публичная регистрация отключены. Для будущего SMTP отдельно подготовьте доверенную страницу восстановления и ограниченный маршрут, сохранив запрет регистрации.

```sh
cd /srv/balance
. ./env
systemctl start balance-backup
./dc config -q
./dc up -d db auth rest realtime api-gw
./dc --profile maintenance run --rm -T balance-migrations
./dc ps
systemctl is-active balance-docker balance-https balance-backup.timer
```

Команда dc использует только выделенный проект balance. После обновления проверьте пять healthy, отсутствие опубликованных портов, отказ на /auth/v1/signup и вход тестовой пары через TLS. Caddy работает от отдельного пользователя, конфигурация /opt/balance-https/Caddyfile, переменная BALANCE_IP из /srv/balance/address. Порт 48443. Срок листового сертификата продлевает Caddy. Публичный корень передаётся по проверенному SSH. При смене корня или IP нужна новая сборка. Проверка TLS остаётся включённой. Для отката верните прежние дополнения и образы при совместимой схеме. Старые SQL не редактируйте. При несовместимой схеме разверните запасной контур из копии и сверяйте новые записи до переключения.

## Восстановление

balance-backup.timer ежедневно в 03:17 UTC запускает backup.sh. Хранение на том же VPS около 14 дней, минимальный свободный объём 2 ГиБ. Контроль через systemctl status balance-backup.service, systemctl list-timers и возраст файлов backups. Логи контейнеров отключены во избежание утечки. Отдельного оповещения и внешнего хранилища нет. Копии на сервере не защищают от потери VPS. На ПК ключ сохранён в recovery.dpapi в личной папке владельца. Защитите независимую копию ключа до переноса Windows. Для восстановления расшифруйте DPAPI в профиле владельца, передайте ключ age проверенным защищённым каналом во временный файл с доступом только для владельца на изолированной машине.

```sh
set -eu
umask 077
mkdir restored
age -d -i "$KEY" "$ARCHIVE" | tar -xf - -C restored
age -d -i "$KEY" restored/db.age | pg_restore --exit-on-error -U supabase_admin -d "$EMPTY_DB"
```

Нужен новый пустой кластер того же образа с ролями исходной версии, pg_cron, pg_net, pg_stat_statements и pgaudit в shared_preload_libraries, wal_level=logical. При проверке использовались initdb, контейнер без сети и роли из pg_roles исходной БД без системных. На чистом сервере восстановите также права ролей и их пароли по штатным сценариям Supabase с сохранённым env. Проверьте auth.users, balance_private.books, квитанции, журнал миграций и права. Перед переключением восстановите закрытый env и PKI, владельца каталога Caddy, проверьте вход, WSS и обе стороны обмена. Удалите временную расшифрованную копию после сверки. Не запускайте SQL-тесты на основной БД.
