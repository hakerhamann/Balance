"""Проверка семейной сборки 2.1.0 без вывода адресов, содержимого и ключей."""
import argparse
import hashlib
import http.client
import os
from pathlib import Path
import re
import shutil
import ssl
import subprocess
from urllib.parse import urlsplit
from zipfile import ZipFile


class VerificationError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise VerificationError(message)


def tool(name, *args):
    exe = shutil.which(name)
    require(exe, f"Добавьте {name} из Android Build Tools в PATH")
    result = subprocess.run([exe, *args], capture_output=True, check=False)
    require(result.returncode == 0, f"Проверка {name} не пройдена")
    return result.stdout.decode("utf-8", "replace")


def check_apk(path, version, code, endpoint, public_key, root):
    require(path.is_file(), "Нет APK для проверки")
    info = tool("aapt", "dump", "badging", str(path))
    require(f"package: name='ru.balance' versionCode='{code}' versionName='{version}'" in info,
            "Несовместимый пакет или версия. Не устанавливать и не удалять приложение")
    require("application-debuggable" not in info and "application-testOnly" not in info,
            "Отладочная сборка или тестовый пакет")
    signed = tool("apksigner", "verify", "--verbose", "--print-certs", str(path))
    fingerprints = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})", signed, re.M)
    require(len(fingerprints) == 1, "Не удалось однозначно определить сертификат APK")
    with ZipFile(path) as apk:
        table = tool("aapt", "dump", "--values", "resources", str(path))
        names = re.findall(r'ru.balance:raw/balance_ca: [^\n]*\n\s*\(string(?:8|16)\) "(res/[^"]+)"', table)
        require(len(names)==1 and names[0] in apk.namelist(), "Нет корня частной сборки")
        require(apk.read(names[0]) == root, "Корень отличается от указанного BALANCE_CA")
        values = {endpoint.encode(), public_key.encode()}
        for name in apk.namelist():
            if re.fullmatch(r"classes[0-9]*\.dex", name):
                dex = apk.read(name)
                values = {v for v in values if v not in dex}
        require(not values, "Не совпали параметры VPS или отсутствуют настройки в APK")
    return fingerprints[0].lower()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("previous", type=Path)
    parser.add_argument("--candidate", type=Path)
    parser.add_argument("--from-22", action="store_true")
    args = parser.parse_args()
    endpoint = os.environ.get("SUPABASE_URL", "").strip().rstrip("/")
    public_key = os.environ.get("SUPABASE_PUBLISHABLE_KEY", "").strip()
    ca = Path(os.environ.get("BALANCE_CA", ""))
    require(endpoint and public_key and ca.is_file(), "Не заданы три параметра семейной сборки")
    address = urlsplit(endpoint)
    require(address.scheme == "https" and address.hostname and address.port and
            not (address.path or address.username or address.password or address.query or address.fragment),
            "Нужен адрес действующего HTTPS-шлюза с портом")
    raw = ca.read_bytes()
    root = ssl.PEM_cert_to_DER_cert(raw.decode("ascii").strip()) if b"-----BEGIN CERTIFICATE" in raw else raw
    cert = check_apk(args.previous, "1.5.1" if args.from_22 else "2.0.0", 22 if args.from_22 else 23, endpoint, public_key, root)
    if args.candidate:
        new = check_apk(args.candidate, "2.1.0", 24, endpoint, public_key, root)
        with ZipFile(args.candidate) as apk:
            require(all(f"balance-import-v{v}.schema.json" in apk.namelist() for v in (1, 2)), "Нет схемы импорта")
            require(not any(re.search(r"traineddata|tessdata|tesseract|liblept|pdfbox", name, re.I)
                            for name in apk.namelist()), "Остались ресурсы распознавания")
            for name in apk.namelist():
                if name.endswith(".dex"):
                    require(not re.search(rb"tesseract4android|com/tom_roush/pdfbox|leptonica|BankParser;|BankInput;", apk.read(name), re.I),
                            "Остался код распознавания")
        require(new == cert, "Сертификаты не совпали")
        tool("zipalign", "-c", "-p", "4", str(args.candidate))
    # Trust only the matched private root. No redirects, no secrets and no requests to bind a role.
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.load_verify_locations(cadata=root)
    conn = http.client.HTTPSConnection(address.hostname, address.port, context=ctx, timeout=12)
    try:
        conn.request("GET", "/auth/v1/signup")
        require(conn.getresponse().status == 403, "Проверьте запрет регистрации на частном шлюзе")
    finally:
        conn.close()
    # The first mode prints only the public signing fingerprint for the Gradle environment.
    print(hashlib.sha256(args.candidate.read_bytes()).hexdigest() if args.candidate else cert)


if __name__ == "__main__":
    try:
        main()
    except VerificationError as error:
        raise SystemExit(str(error)) from None
    except Exception:
        raise SystemExit("Ошибка чтения APK, доверенного корня или подключения к VPS") from None
