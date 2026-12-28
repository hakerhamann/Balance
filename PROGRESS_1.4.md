# Баланс 1.4.0 · код 16

Исходная ветка work, основание 4f59631. Восстановлены 23 ранее изменённых и 22 новых файла. Снимок перед исправлениями сохранён в 7d511a1. Исправление проверки nullable-даты, импорта класса ошибок и вложенных значений SQL в b75cfd1. Получить точный список и размер изменений можно командой `git diff --stat 4f59631..v1.4.0`.

## Логический состав

| Область | Изменения |
|---|---|
| app | BankInput, BankImport, BankNotifications, приём файлов в MainActivity, навигация в Finance, Options и Portfolio, манифест, ресурсы OCR и зависимости Gradle |
| domain | Bank, BankParser, BankSignal, Book, Billing, CardReview, DebtHistory, Dues, Grace, Overview, Planning, Portfolio, Projection, Updates |
| storage | Local, Cloud, Signals и Backup. Атомарность отмены, очередь и формат копий |
| supabase | 20261230000000_import.sql, tests/import.sql и подключение проверки в run.mjs |
| Тесты | BankTest, ImportStorageTest, QueueTest, BankPreviewTest, BankInputTest, BankFlowTest и пять тестовых PDF |

## Контрольные сценарии

| Пункты ТЗ | Подтверждено | Границы проверки |
|---|---|---|
| I01–I03 | Договор Сбера, точность ПСК, три строки справки, даты и переносы | Сложная вёрстка настоящей справки не проверена |
| I04–I08 | Разбивка, минимум и цели, долг сверх лимита, льготы и база комиссии | Подробная арифметика на тексте. На снимках проверяется подмножество полей |
| I09–I12 | Маски, лимит, льготная часть, формула минимума, пропуски графика и перестановка колонок | Нет гарантии расчёта при неизвестной капитализации |
| I13–I17 | Канонизация, владельцы, повтор, устаревшие снимки, две части за день, сверка, частичный платёж, ошибки | Для слабых совпадений пользователь выбирает договор |
| I18 | Русский OCR для пяти PNG, скан и пять PDF с текстом | Синтетика. Все повороты, разрешения и реальные банковские образцы не проверены |
| I19 | Фильтры кодов, отказов, будущих событий, повторов и похожих покупок | Изолированный парсер и очередь. Реальные PUSH не проверены. Автоприменение не включено |
| I20–I21 | Два клиента Replica, конфликт, отзыв, шифрование, копии, повторное открытие и отмена | Два физических телефона и рабочий сервер не использовались |
| I22–I23 | Откат невалидного пакета, пересоздание экрана, нулевая и неизвестная ставки, календарные границы | Принудительное убийство процесса и отзыв URI во время чтения не воспроизведены |
| I24–I25 | SQL-права, чужие и лишние поля, имитация шлюза, ошибки MIME и файла | Нет полного фаззинга декодеров и теста всех вредоносных документов |
| I26–I27 | Предыдущие условия, история, отсутствие тройного платежа в расчёте | Доставка системных напоминаний после импорта на настоящем телефоне не проверена |

## Воспроизведение

JDK 21, SDK 35, Build Tools 34.0.0, эмулятор Android 9 API 28 x86_64. Сборка без адреса, ключа Supabase и частного CA.

```sh
./gradlew :domain:test :storage:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lint :storage:lint
python3 -B deploy/test_devices.py
node supabase/tests/run.mjs
git diff --check
```

Для PGlite нужна зависимость из DATABASE.md. Для лабораторной проверки используйте отдельный AVD и init-скрипт deploy/lab.init.gradle с заменой суффикса lab132 на lab14 в отдельном файле lab14.gradle вне проекта. В обычной сборке проверка изменения тестовой книги BankFlowTest пропускается намеренно.

```sh
./gradlew -I ../lab14.gradle :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class ru.balance.BankInputTest,ru.balance.BankFlowTest,ru.balance.NavigationTest#tabsAndNestedRoutes ru.balance.lab14.test/androidx.test.runner.AndroidJUnitRunner
```

После лабораторной сборки повторите обычную сборку без init-скрипта. Проверяйте targetPackage перед каждым запуском.

## Результаты

- Финальный запуск задач Gradle успешен. По XML-отчётам domain 93/93, storage 23/25, app 33/33. Всего 149 успешных, 0 упавших, 2 пропуска в LocalSupabaseTest (privateVps, partnersReceiveChangesAndRejectStaleUpdates). Нет изолированных сетевых учётных записей. Lint после исправления доступа API 26 и LocalActivity дал 0 ошибок, 68 предупреждений app и 1 storage.
- Успешны шесть тестов шлюза. PGlite прошёл девять миграций, ledger, family, household, import и повторную загрузку базы. Вторая проверка импорта отклоняет произвольный текст внутри evidence. Полный сетевой Supabase и FamilyDeviceTest не запускались. PrivateDeviceTest ранее прошёл на изолированном локальном TLS-стенде с имитацией сервера и отдельным пакетом lab132.
- Исходники основного APK соответствуют 7911c60. Сборка прошла перед коммитом замены LocalActivity, поэтому встроенная метка Git указывает на родителя b75cfd1. После коммита повторная сборка дала идентичное содержимое всех записей APK кроме метки Git и файлов подписи. Debug и AndroidTest лежат в app/build/outputs/apk/debug/app-debug.apk и app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk. Оба прошли проверку подписи v2. Обычная сборка тестов сама по себе их не запускает. На эмуляторе использовалась отдельная пара с targetPackage ru.balance.lab14. Первый прогон в /tmp/apk14 показал, что тест навигации нажимает кнопку ниже видимой области. В повторной сборке /tmp/latestlab140 использованы LocalActivity и прокрутка к кнопке перед нажатием.
- Подписанный Release в /workspace/shared/downloads/Balance-1.4.0-release.apk, ru.balance, 1.4.0 (16). Проверены zipalign -c -p 4, apksigner verify --verbose --print-certs (v2, v3), aapt dump badging. Прежний отладочный сертификат Android совпадает с подписанной основной 1.2. Подписанный артефакт имеет SHA-256 `aae07189557e36eed47e71e4273bf1d518273e67cc73b23310f80222601258c6`. Это автономная сборка без конфигурации частного сервера. Для DEV следуйте SYNC.md.
- На отдельном verify140 установлена подписанная основная 1.2 (код 12). В демо внесён расход 137 ₽. После pm install -r подписанной 1.4.0 сохранились UID, время первой установки, строка расхода и сумма расходов 53 747 ₽. Удаления, очистки и обращения к реальным телефонам не было.
- Повторный запуск на API 28 завершился за 211,19 с. Пройдено 6 из 6, без пропусков и ошибок. Это NavigationTest#tabsAndNestedRoutes, BankFlowTest и четыре BankInputTest. Остальные инструментальные сценарии в этот прогон не входят.
