"""Смена клиентов на синтетической паре. Сервер моделируется через Replica."""
from test_upgrade_21 import ROOT, TEST, run_storage
from pathlib import Path
import tempfile
import zipfile
import subprocess
import shutil

if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="balance-pair-") as directory:
        old = Path(directory)
        archive = old / "old.zip"
        subprocess.run(["git", "archive", "69fd19b", "-o", str(archive)], cwd=ROOT, check=True)
        with zipfile.ZipFile(archive) as source:
            source.extractall(old)
        (old / "gradlew").chmod(0o755)
        shutil.copyfile(ROOT / TEST / "QueueTest.kt", old / TEST / "QueueTest.kt")
        for step, project in enumerate([old, ROOT, ROOT]):
            run_storage(project, "QueueTest.rollingUpgrade", BALANCE_PAIR_DIR=directory, BALANCE_PAIR_STEP=str(step))
            results = project / "storage/build/test-results/testDebugUnitTest"
            xml = next(results.glob("*QueueTest.xml")).read_text(encoding="utf-8")
            if f"Фаза обмена {step} пройдена" not in xml:
                raise RuntimeError("Нет подтверждения фазы")
            print(("23 + 23", "24 + очередь 23", "24 + 24")[step], "OK", flush=True)
