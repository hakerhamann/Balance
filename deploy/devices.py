"""Подтверждение телефонов. Внешний доступ только через Caddy."""
from contextlib import contextmanager
import hashlib
import json
import os
import re
import secrets
import sqlite3
import sys
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(os.environ.get("STATE_DIRECTORY", "/var/lib/balance-devices"))
ROLES = ("husband", "wife")


def digest(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


@contextmanager
def connect():
    db = sqlite3.connect(ROOT / "devices.db", timeout=5)
    db.executescript("""
        create table if not exists paired(role text primary key, phone text unique not null);
        create table if not exists requests(code text primary key, role text, phone text unique, expires integer);
        create table if not exists sessions(token text primary key, phone text, expires integer);
    """)
    try:
        with db:
            yield db
    finally:
        db.close()


def control(action, role, code=""):
    assert role in ROLES
    with connect() as db:
        db.execute("begin immediate")
        current = db.execute("select phone from paired where role=?", (role,)).fetchone()
        if action == "status":
            return "paired" if current else "free"
        if action == "release":
            if current:
                db.execute("delete from sessions where phone=?", current)
            db.execute("delete from paired where role=?", (role,))
            db.execute("delete from requests where role=?", (role,))
            return "released"
        if action != "approve" or current:
            return "occupied"
        row = db.execute("select phone from requests where role=? and code=? and expires>?",
                         (role, code, time.time())).fetchone()
        if not row:
            return "expired"
        db.execute("insert into paired values (?,?)", (role, row[0]))
        db.execute("delete from requests where role=? or phone=?", (role, row[0]))
        return "approved"


def login(role, token):
    if role not in ROLES or not isinstance(token, str) or not re.fullmatch("[a-f0-9]{64}", token):
        return 400, {}
    phone = digest(token)
    now = int(time.time())
    with connect() as db:
        db.execute("begin immediate")
        db.execute("delete from requests where expires<=?", (now,))
        db.execute("delete from sessions where expires<=?", (now,))
        current = db.execute("select role,phone from paired where role=? or phone=?", (role, phone)).fetchall()
        if not current:
            existing = db.execute("select role,code from requests where phone=?", (phone,)).fetchone()
            if existing and existing[0] == role:
                return 200, {"pairing": existing[1]}
            if db.execute("select count(*) from requests").fetchone()[0] >= 100:
                return 429, {}
            code = str(10000000 + secrets.randbelow(90000000))
            while db.execute("select 1 from requests where code=?", (code,)).fetchone():
                code = str(10000000 + secrets.randbelow(90000000))
            db.execute("delete from requests where phone=?", (phone,))
            db.execute("insert into requests values (?,?,?,?)", (code, role, phone, now+600))
            return 200, {"pairing": code}
        if current != [(role, phone)]:
            return 403, {}
    config = json.loads((Path(os.environ["CREDENTIALS_DIRECTORY"]) / "accounts").read_text())
    user = config[role]
    req = urllib.request.Request("http://172.30.113.13:8000/auth/v1/token?grant_type=password",
        json.dumps({"email": user[0], "password": user[1]}).encode(),
        {"Content-Type": "application/json", "apikey": config["key"]})
    with urllib.request.urlopen(req, timeout=10) as response:
        data = json.load(response)
    if data["user"]["id"] != user[2]:
        return 403, {}
    with connect() as db:
        db.execute("begin immediate")
        if not db.execute("select 1 from paired where role=? and phone=?", (role, phone)).fetchone():
            return 403, {}
        db.execute("insert or replace into sessions values (?,?,?)",
                   (digest(data["access_token"]), phone, now + data["expires_in"]))
    return 200, {"access_token": data["access_token"], "refresh_token": "device",
                 "expires_in": data["expires_in"], "user": {"id": user[2]}}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, value):
        body = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        header = self.headers.get("Authorization", "")
        if self.path == "/check" and header.startswith("Bearer ") and header.isascii():
            with connect() as db:
                if db.execute("select 1 from sessions where token=? and expires>?",
                              (digest(header[7:]), time.time())).fetchone():
                    return self.reply(200, {})
            return self.reply(403, {"code":"42501"})
        self.reply(403, {})

    def do_POST(self):
        try:
            self.connection.settimeout(8)
            size = int(self.headers.get("Content-Length", 0))
            if self.path != "/device/v1/login" or not 1 <= size <= 512:
                return self.reply(400, {})
            body = json.loads(self.rfile.read(size))
            result = login(body.get("role"), body.get("token"))
        except (ValueError, AttributeError):
            result = 400, {}
        except Exception:
            result = 503, {}
        self.reply(*result)


if __name__ == "__main__":
    if len(sys.argv) > 1:
        print(control(*sys.argv[1:]))
    else:
        with connect():
            pass
        ThreadingHTTPServer(("127.0.0.1", 38679), Handler).serve_forever()
