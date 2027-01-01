"""Изолированное обновление Room из двух настоящих деревьев. Не обращается к adb."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
TEST = Path("storage/src/test/java/ru/balance/storage")
GRADLE = ["gradlew.bat" if os.name == "nt" else "./gradlew",
          "--offline", "--max-workers=2", "-PbalanceDev=true",
          "-Pkotlin.compiler.execution.strategy=in-process"]


def run_storage(root, pattern, **extra):
    env = {k:v for k,v in os.environ.items()
           if not k.startswith(("BALANCE_", "SUPABASE_"))}
    subprocess.run(GRADLE + [":storage:testDebugUnitTest", "--tests", "*" + pattern],
                   cwd=root, env={**env, **extra}, check=True)


def check(version, tree):
    archive = tree / "tree.zip"
    subprocess.run(["git", "archive", version, "-o", str(archive)], cwd=ROOT, check=True)
    with zipfile.ZipFile(archive) as source:
        source.extractall(tree)
    (tree / "gradlew").chmod(0o755)
    sample = tree / "examples/import/family-portfolio.json"
    data = json.loads(sample.read_text(encoding="utf-8"))
    schedule = next(p for p in data["products"] if p["type"] == "AUTO")["schedule"]["rows"]
    for i, date in enumerate(("2025-03-14", "2025-04-14")):
        schedule.insert(i+1, dict(schedule[0], id=f"defer-{i}", date=date, status="DEFERRED"))
    schedule[-1]["date"] = "2025-05-19"
    for i, row in enumerate(schedule, 1):
        row["number"] = i
    sample.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    generator = (ROOT / TEST / "UpgradeFixtureTest.kt").read_text(encoding="utf-8")
    if version == "69fd19b":
        generator = generator.replace("val result=current", """val day=LocalDate.of(2025,2,3)
        val scheduled=current.scheduleContributions(day,mapOf(manual.id to 1100L),1,day)
        val result=scheduled.recordContribution(manual,account.id,1100,100,day,day,
            "Муж","step",scheduled.savedPlans.single().id)""")
    (tree / TEST / "UpgradeFixtureTest.kt").write_text(generator, encoding="utf-8")
    run_storage(tree, "UpgradeFixtureTest")
    folder = tree / "storage/build/upgrade"
    (folder / "version").write_text(version, encoding="ascii")
    run_storage(ROOT, "UpgradeReadTest", BALANCE_UPGRADE_SOURCE=str(folder))
    xml = next((ROOT / "storage/build/test-results/testDebugUnitTest").glob("*UpgradeReadTest.xml"))
    if version not in xml.read_text(encoding="utf-8"):
        raise RuntimeError("Gradle не выполнил чтение указанной версии")
    print(version, "→ 24. Room, очередь, итоги и копия совпали", flush=True)


if __name__ == "__main__":
    for tag in ("15ed3a7", "69fd19b"):
        with tempfile.TemporaryDirectory(prefix="balance-") as directory:
            check(tag, Path(directory))
