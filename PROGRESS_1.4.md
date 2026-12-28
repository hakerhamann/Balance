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
