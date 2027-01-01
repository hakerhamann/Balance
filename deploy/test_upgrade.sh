#!/usr/bin/env bash
# Только синтетическая база. Временный каталог не содержит локальной конфигурации.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
old=$(mktemp -d)
trap 'rm -rf "$old"' EXIT
[[ $(git rev-parse --short=7 v1.5.1^{commit}) == 15ed3a7 ]]
git archive v1.5.1 | tar -x -C "$old"
fixture=storage/src/test/java/ru/balance/storage/UpgradeFixtureTest.kt
cp "$fixture" "$old/$fixture"
(cd "$old" && ./gradlew -PbalanceDev=true :storage:testDebugUnitTest --tests '*UpgradeFixtureTest')
mkdir -p storage/build/previous
cp "$old"/storage/build/upgrade/{old.db,old.bala,expected.sha256,totals} storage/build/previous/
echo 15ed3a7 >storage/build/previous/version
BALANCE_REQUIRE_151=1 ./gradlew -PbalanceDev=true :storage:testDebugUnitTest --tests '*UpgradeReadTest' --rerun-tasks
grep -q 'Чтение Room из v1.5.1' storage/build/test-results/testDebugUnitTest/TEST-*.UpgradeReadTest.xml
# Новые условия внутри пакета v2 сохраняются при изменении книги старым клиентом.
# Книга с историей ответов должна быть отклонена его строгим декодером.
./gradlew -PbalanceDev=true :domain:test --tests '*AdvisorTest.patchAndRevision' --rerun-tasks
# Используем только пару из одного прогона. Повторный запуск тестов
# создаёт другие UUID партий и метки времени в domain/build/fixtures.
export B2_FIXTURES="$old/roundtrip"
mkdir "$B2_FIXTURES"
cp domain/build/fixtures/{compatible,rules-v2}.json "$B2_FIXTURES/"
cp deploy/tests/MixedTest.kt "$old/domain/src/test/kotlin/ru/balance/domain/"
(cd "$old" && ./gradlew -PbalanceDev=true :domain:test --tests '*MixedTest')
python3 - "$B2_FIXTURES" <<'PY'
import json, pathlib, sys
root = pathlib.Path(sys.argv[1])
expected = json.loads((root / "compatible.json").read_text())
expected["incomePlan"] = 1001
if expected != json.loads((root / "returned.json").read_text()):
    raise SystemExit("Старая версия потеряла поля книги")
PY
