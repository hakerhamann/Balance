"""Локальный шлюз двух телефонов. Внешний TLS завершает Caddy."""
import asyncio
import base64
import hashlib
import json
import os
import re
import secrets
import sqlite3
import sys
import time
import urllib.error
import urllib.request
from contextlib import contextmanager
from pathlib import Path

from aiohttp import ClientSession, WSMsgType, web
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

ROOT = Path(os.environ.get("STATE_DIRECTORY", "/var/lib/balance-devices"))
ROLES = ("husband", "wife")
KONG = "http://172.30.113.13:8000"
RPC = ("family_devices","set_avatar","unlink_partner","unlink_phone","current_family","device_profile", "device_theme", "read_book", "save_book")
# Внешние сессии непрозрачны. JWT и refresh_token Auth не выдаются телефону.
tickets = {}


def digest(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


@contextmanager
def connect():
    db = sqlite3.connect(ROOT / "devices.db", timeout=20)
    db.row_factory = sqlite3.Row
    try:
        with db:
            yield db
    finally:
        db.close()


def initialize():
    with connect() as db:
        db.execute("begin immediate")
        db.execute("create table if not exists avatars(role text primary key, image text not null)")
        db.execute("create table if not exists paired(role text primary key, phone text unique not null)")
        columns = {r["name"] for r in db.execute("pragma table_info(paired)")}
        for name, kind in (("model","text"), ("bound","integer"), ("seen","integer"),
                           ("legacy","integer default 1"), ("pub","text"), ("lease","text"), ("install","text")):
            if name not in columns:
                db.execute(f"alter table paired add column {name} {kind}")
        db.execute("create unique index if not exists device_id on paired(install)")
        db.execute("create unique index if not exists device_pub on paired(pub)")
        for role in ROLES:
            db.execute("update paired set lease=? where role=? and lease is null", (secrets.token_hex(16), role))
        for table in ("sessions", "requests"):
            if db.execute("select 1 from sqlite_master where type='table' and name=?", (table,)).fetchone():
                db.execute(f"delete from {table}")
        db.execute("create table if not exists transfers(role text, pub text primary key, phone text, install text, expires integer, lease text)")
        db.execute("create table if not exists challenges(nonce text primary key, role text, expires integer)")
        db.execute("delete from challenges")


def control(action, role, lease=None):
    if role not in ROLES or action not in ("status", "release"):
        raise ValueError()
    with connect() as db:
        db.execute("begin immediate")
        row = db.execute("select model,bound,seen,lease from paired where role=?", (role,)).fetchone()
        if action == "status":
            return dict(row) if row else {}
        if not row or lease != row["lease"]:
            raise ValueError("Статус изменился")
        db.execute("delete from paired where role=?", (role,))
        db.execute("delete from challenges where role=?", (role,))
        return {}


def transfer(role, prefix):
    if role not in ROLES or not re.fullmatch("[0-9a-f]{16}",prefix):
        raise ValueError()
    with connect() as db:
        db.execute("begin immediate")
        rows=db.execute("select * from transfers where role=? and substr(pub,1,16)=? and expires>?",(role,prefix,time.time())).fetchall()
        if len(rows)!=1:
            raise ValueError()
        r=rows[0]
        if db.execute("update paired set pub=?,phone=?,install=?,legacy=0,lease=?,bound=? where role=? and legacy=1 and pub is null and lease=?",
            (r["pub"],r["phone"],r["install"],secrets.token_hex(16),int(time.time()),role,r["lease"])).rowcount!=1:
            raise ValueError()
        db.execute("delete from transfers where role=?",(role,))


def legacy_login(body):
    role=body.get("role")
    token=body.get("token","")
    if role not in ROLES or not re.fullmatch("[0-9a-f]{64}",token):
        raise ValueError()
    with connect() as db:
        db.execute("begin immediate")
        row=db.execute("select lease from paired where role=? and phone=? and legacy=1 and pub is null",(role,digest(token))).fetchone()
        if not row:
            return 403, {}
        jwt,user,ttl=authenticate(role)
        ticket=secrets.token_hex(32)
        for k,item in list(tickets.items()):
            if item[0]==role or item[2]<=time.time():
                tickets.pop(k,None)
        tickets[digest(ticket)]=(role,row["lease"],time.time()+ttl,jwt)
        return 200,{"access_token":ticket,"refresh_token":"device","expires_in":ttl,"user":{"id":user}}


def challenge(role):
    if role not in ROLES:
        raise ValueError()
    nonce = secrets.token_hex(32)
    with connect() as db:
        db.execute("begin immediate")
        db.execute("delete from challenges where expires<=?", (time.time(),))
        if db.execute("select count(*) from challenges").fetchone()[0] >= 128:
            raise web.HTTPTooManyRequests()
        db.execute("insert into challenges values(?,?,?)", (nonce, role, int(time.time())+60))
    return {"nonce":nonce}


def credentials():
    return json.loads((Path(os.environ["CREDENTIALS_DIRECTORY"]) / "accounts").read_text())


def authenticate(role):
    config = credentials()
    user = config[role]
    req = urllib.request.Request(KONG + "/auth/v1/token?grant_type=password",
        json.dumps({"email":user[0], "password":user[1]}).encode(),
        {"Content-Type":"application/json", "apikey":config["key"]})
    with urllib.request.urlopen(req, timeout=10) as response:
        data = json.load(response)
    if data["user"]["id"] != user[2]:
        raise RuntimeError()
    req = urllib.request.Request(KONG + "/rest/v1/rpc/device_profile", b"{}",
        {"Content-Type":"application/json","Authorization":"Bearer "+data["access_token"],"apikey":config["key"]})
    with urllib.request.urlopen(req,timeout=6) as response:
        if json.load(response)["role"] != role:
            raise RuntimeError()
    return data["access_token"], user[2], min(3600, int(data["expires_in"]))


def login(body):
    role, token, nonce, mode, install, pub, signature, model = (
        body.get(k, "") for k in ("role","token","nonce","mode","install","pub","signature","model"))
    if role not in ROLES or mode not in ("claim","resume") or not all(
            isinstance(s,str) and re.fullmatch("[a-f0-9]{64}",s) for s in (token,nonce,install)):
        raise ValueError()
    if not isinstance(model,str) or not model.isprintable() or not 1 <= len(model) <= 80:
        raise ValueError()
    key = serialization.load_der_public_key(base64.b64decode(pub, validate=True))
    if not isinstance(key,ec.EllipticCurvePublicKey) or not isinstance(key.curve,ec.SECP256R1):
        raise ValueError()
    key.verify(base64.b64decode(signature,validate=True),
        f"balance-v2|{nonce}|{mode}|{role}|{install}|{token}".encode(), ec.ECDSA(hashes.SHA256()))
    pub = digest(base64.b64encode(key.public_bytes(serialization.Encoding.DER,
        serialization.PublicFormat.SubjectPublicKeyInfo)).decode())
    phone = digest(token)
    now = int(time.time())
    with connect() as db:
        # Отзыв и все операции сессии упорядочены одной блокировкой SQLite.
        db.execute("begin immediate")
        if not db.execute("delete from challenges where role=? and nonce=? and expires>?",
                          (role,nonce,now)).rowcount:
            return 403, {"code":"expired_challenge"}
        rows = db.execute("select * from paired where role=? or phone=? or pub=? or install=?",
                          (role,phone,pub,install)).fetchall()
        if rows:
            r = rows[0]
            if (len(rows)!=1 or r["role"]!=role or r["phone"]!=phone or
                    r["pub"] not in (None,pub) or r["install"] not in (None,install) or
                    (mode=="resume" and r["pub"] and body.get("lease")!=r["lease"] and not (r["legacy"] and not body.get("lease")))):
                if mode=="claim" and len(rows)==1 and r["role"]==role and r["legacy"] and not r["pub"]:
                    db.execute("delete from transfers where expires<=?",(now,))
                    db.execute("insert or replace into transfers values(?,?,?,?,?,?)",(role,pub,phone,install,now+600,r["lease"]))
                    return 403, {"code":"transfer_"+pub[:16]}
                return 403, {"code":"occupied" if mode=="claim" else "42501"}
            lease = r["lease"]
        elif mode == "resume":
            return 403, {"code":"42501"}
        else:
            lease = secrets.token_hex(16)
        jwt, user, ttl = authenticate(role)
        if not rows:
            db.execute("insert into paired(role,phone,lease,bound,legacy) values(?,?,?,?,0)",(role,phone,lease,now))
        db.execute("update paired set model=?,seen=?,pub=?,install=? where role=?",
                   (model,now,pub,install,role))
        ticket = secrets.token_hex(32)
        for k, item in list(tickets.items()):
            if item[0] == role or item[2] <= now:
                tickets.pop(k,None)
        tickets[digest(ticket)] = (role,lease,now+ttl,jwt)
        return 200, {"access_token":ticket,"refresh_token":"device","expires_in":ttl,
                     "user":{"id":user},"lease":lease}


def authorize(db, ticket, touch=False):
    data = tickets.get(digest(ticket))
    if not data or data[2] <= time.time():
        raise web.HTTPUnauthorized()
    role, lease, _, jwt = data
    if not db.execute("select 1 from paired where role=? and lease=?",(role,lease)).fetchone():
        tickets.pop(digest(ticket),None)
        raise web.HTTPForbidden()
    if touch:
        db.execute("update paired set seen=? where role=?", (int(time.time()),role))
    return jwt


def forward(ticket, name, payload):
    if name not in RPC:
        raise web.HTTPForbidden()
    with connect() as db:
        db.execute("begin immediate")
        jwt = authorize(db,ticket,True)
        if name in ("family_devices","set_avatar","unlink_partner"):
            role = tickets[digest(ticket)][0]
            other = next(r for r in ROLES if r != role)
            params = json.loads(payload)
            row = db.execute("select lease from paired where role=?", (other,)).fetchone()
            version = digest(row["lease"]) if row else ""
            if name == "unlink_partner":
                if not version or params != {"version":version}:
                    raise web.HTTPConflict()
                db.execute("delete from paired where role=?", (other,))
                db.execute("delete from challenges where role=?", (other,))
                db.execute("delete from transfers where role=?", (other,))
                version = ""
            if name == "set_avatar":
                image = params.get("image")
                if not isinstance(image,str) or len(image)>100000:
                    raise web.HTTPBadRequest()
                if image:
                    raw = base64.b64decode(image,validate=True)
                    if not raw.startswith(bytes.fromhex("ffd8ff")) or not raw.endswith(bytes.fromhex("ffd9")):
                        raise web.HTTPBadRequest()
                    db.execute("insert or replace into avatars values (?,?)",(role,image))
                else:
                    db.execute("delete from avatars where role=?", (role,))
            return 200,json.dumps(dict(version=version,avatars=dict(db.execute("select role,image from avatars")))).encode()
        if name == "unlink_phone":
            if json.loads(payload) != {}:
                raise web.HTTPBadRequest()
            role, lease = tickets[digest(ticket)][:2]
            db.execute("delete from paired where role=? and lease=?", (role,lease))
            db.execute("delete from challenges where role=?", (role,))
            db.execute("delete from transfers where role=?", (role,))
            return 200,b'{}'
        req = urllib.request.Request(KONG+"/rest/v1/rpc/"+("device_profile" if name=="current_family" else name), payload,
            {"Content-Type":"application/json","Authorization":"Bearer "+jwt,"apikey":credentials()["key"]})
        try:
            with urllib.request.urlopen(req,timeout=12) as res:
                if name=="current_family":
                    return res.status,json.dumps(json.load(res)["family"]).encode()
                return res.status,res.read()
        except urllib.error.HTTPError as error:
            return error.code,error.read()


def bearer(request):
    value = request.headers.get("Authorization","")
    if not re.fullmatch("Bearer [0-9a-f]{64}",value):
        raise web.HTTPUnauthorized()
    return value[7:]


async def realtime(request):
    ticket = bearer(request)
    def check():
        with connect() as db:
            return authorize(db,ticket)
    jwt = check()
    client = web.WebSocketResponse(max_msg_size=8192)
    async with ClientSession() as session:
        async with session.ws_connect(KONG+"/realtime/v1/websocket", params={
                "vsn":"1.0.0","apikey":credentials()["key"]}, headers={"Authorization":"Bearer "+jwt}) as upstream:
            await client.prepare(request)

            async def monitor():
                while True:
                    await asyncio.sleep(1)
                    check()

            async def receive():
                joined = False
                async for msg in client:
                    check()
                    if msg.type != WSMsgType.TEXT:
                        return
                    frame = msg.json()
                    if frame["event"] == "phx_join" and not joined:
                        joined = True
                        family = frame["topic"].removeprefix("realtime:balance-")
                        if not re.fullmatch("[0-9a-f-]{36}",family):
                            return
                        frame["payload"] = {"access_token":jwt,"config":{"postgres_changes":[{
                            "event":"*","schema":"public","table":"book_versions","filter":"family_id=eq."+family}]}}
                    elif frame["event"] != "heartbeat" or frame["topic"] != "phoenix":
                        return
                    await upstream.send_json(frame)

            async def send():
                async for msg in upstream:
                    check()
                    if msg.type != WSMsgType.TEXT:
                        return
                    await client.send_str(msg.data)

            tasks = [asyncio.create_task(fn()) for fn in (monitor,receive,send)]
            try:
                await asyncio.wait(tasks,return_when=asyncio.FIRST_COMPLETED)
            finally:
                for task in tasks:
                    task.cancel()
                await asyncio.gather(*tasks,return_exceptions=True)
                await client.close()
    return client


@web.middleware
async def errors(request, handler):
    try:
        result = await handler(request)
    except web.HTTPException as e:
        result = web.json_response({},status=e.status)
    except (ValueError,TypeError,AttributeError,InvalidSignature):
        result = web.json_response({},status=400)
    except Exception:
        result = web.json_response({},status=503)
    result.headers["Cache-Control"]="no-store"
    return result


async def device(request):
    now = time.monotonic()
    hits = request.app["hits"]
    while hits and hits[0] < now-60:
        hits.pop(0)
    if len(hits)>=60:
        raise web.HTTPTooManyRequests()
    hits.append(now)
    raw = await asyncio.wait_for(request.read(),8)
    if len(raw)>2048:
        raise ValueError()
    body = json.loads(raw)
    if request.path.endswith("/challenge"):
        return web.json_response(await asyncio.to_thread(challenge,body["role"]))
    status,data = await asyncio.to_thread(legacy_login if request.path=="/device/v1/login" else login,body)
    return web.json_response(data,status=status)


async def rpc(request):
    ticket = bearer(request)
    raw = await asyncio.wait_for(request.read(),20)
    status, data = await asyncio.to_thread(forward,ticket,request.match_info["name"],raw)
    return web.Response(body=data,status=status,content_type="application/json")


def application():
    app = web.Application(middlewares=[errors],client_max_size=2*1024*1024)
    app["hits"]=[]
    app.router.add_post("/device/v1/login",device)
    app.router.add_post("/device/v2/challenge",device)
    app.router.add_post("/device/v2/login",device)
    app.router.add_post("/rest/v1/rpc/{name}",rpc)
    app.router.add_get("/realtime/v1/websocket",realtime)
    return app


if __name__ == "__main__":
    if len(sys.argv)>1:
        print(json.dumps(control(*sys.argv[1:])))
    else:
        # Потеря реестра не должна автоматически открывать обе роли.
        if not (ROOT / "devices.db").is_file():
            raise SystemExit("Нет реестра устройств")
        with connect() as db:
            db.execute("select role,phone from paired limit 1")
        initialize()
        web.run_app(application(),host="127.0.0.1",port=38679,access_log=None)
