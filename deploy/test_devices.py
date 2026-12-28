"""Изолированная проверка шлюза и восстановления без доступа к VPS."""
from contextlib import closing
import asyncio
import json
import base64
import concurrent.futures
import secrets
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from aiohttp import web, WSMsgType
from aiohttp.test_utils import TestClient, TestServer
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

import devices as d
from snapshot import snapshot


class Phone:
    def __init__(self):
        self.token = secrets.token_hex(32)
        self.install = secrets.token_hex(32)
        self.key = ec.generate_private_key(ec.SECP256R1())

    def request(self, role='wife', mode='claim', lease='', nonce=None):
        nonce = nonce or d.challenge(role)['nonce']
        proof = f'balance-v2|{nonce}|{mode}|{role}|{self.install}|{self.token}'.encode()
        signature = self.key.sign(proof,ec.ECDSA(hashes.SHA256()))
        pub = self.key.public_key().public_bytes(serialization.Encoding.DER,
            serialization.PublicFormat.SubjectPublicKeyInfo)
        return dict(role=role,nonce=nonce,mode=mode,token=self.token,lease=lease,
                    signature=base64.b64encode(signature).decode(),install=self.install,
                    pub=base64.b64encode(pub).decode(),model='Тест')


class Gateway(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        for key,value in dict(ROOT=Path(tmp.name),tickets={},
                              authenticate=lambda role: ('jwt',role,3600)).items():
            mock = patch.object(d,key,value)
            mock.start()
            self.addCleanup(mock.stop)
        d.initialize()

    def test_transfer(self):
        old,new=Phone(),Phone()
        with d.connect() as db:
            db.execute("insert into paired(role,phone,legacy,lease) values('wife',?,1,'prior')",(d.digest(old.token),))
        body=dict(role='wife',token=old.token)
        self.assertEqual(d.legacy_login(body)[0],200)
        code,answer=d.login(new.request())
        self.assertEqual(code,403)
        self.assertEqual(d.legacy_login(body)[0],200)
        prefix=answer['code'].removeprefix('transfer_')
        with self.assertRaises(ValueError):
            d.transfer('husband',prefix)
        d.transfer('wife',prefix)
        self.assertEqual(d.legacy_login(body)[0],403)
        self.assertEqual(d.login(new.request())[0],200)
        with self.assertRaises(ValueError):
            d.transfer('wife',prefix)

    def test_unlink(self):
        wife, husband = Phone(), Phone()
        ticket = d.login(wife.request())[1]['access_token']
        other = d.login(husband.request('husband'))[1]['access_token']
        with self.assertRaises(web.HTTPBadRequest):
            d.forward(ticket,'unlink_phone',b'{"role":"husband"}')
        self.assertEqual(d.forward(ticket,'unlink_phone',b'{}')[0],200)
        self.assertFalse(d.control('status','wife'))
        self.assertEqual(d.login(wife.request(mode='resume'))[0],403)
        self.assertEqual(d.login(Phone().request())[0],200)
        with self.assertRaises(web.HTTPUnauthorized):
            d.forward(ticket,'unlink_phone',b'{}')
        with d.connect() as db:
            self.assertTrue(d.authorize(db,other))

    def test_partner(self):
        wife = d.login(Phone().request())[1]['access_token']
        husband = d.login(Phone().request("husband"))[1]['access_token']
        def call(token,name,**args):
            return json.loads(d.forward(token,name,json.dumps(args).encode())[1])
        v = call(wife,"family_devices")["version"]
        call(husband,"set_avatar",image="/9j/2Q==")
        self.assertIn("husband",call(wife,"family_devices")["avatars"])
        call(wife,"unlink_partner",version=v)
        with self.assertRaises(web.HTTPForbidden):
            call(husband,"family_devices")
        second=d.login(Phone().request("husband"))[1]['access_token']
        with self.assertRaises(web.HTTPConflict):
            call(wife,"unlink_partner",version=v)
        self.assertIn("husband",call(second,"family_devices")["avatars"])
        call(second,"unlink_partner",version=call(second,"family_devices")["version"])
        self.assertFalse(d.control("status","wife"))

    def test_orders(self):
        for order in (d.ROLES, d.ROLES[::-1]):
            for role in order:
                phone = Phone()
                first = phone.request(role)
                code,result = d.login(first)
                self.assertEqual(code,200)
                self.assertEqual(d.login(first)[0],403)
                self.assertEqual(d.login(phone.request(role))[1]['lease'],result['lease'])
                self.assertEqual(d.login(Phone().request(role))[1]['code'],'occupied')
                other = 'wife' if role=='husband' else 'husband'
                self.assertEqual(d.login(phone.request(other))[0],403)
                clone = Phone()
                clone.install = phone.install
                self.assertEqual(d.login(clone.request(other))[0],403)
                self.assertEqual(d.control('status',role)['model'],'Тест')
            for role in order:
                d.control('release',role,d.control('status',role)['lease'])

    def test_race_and_failed_auth(self):
        req = [Phone().request() for _ in range(6)]
        with patch.object(d,'authenticate',side_effect=TimeoutError):
            self.assertRaises(TimeoutError,d.login,req[0])
        self.assertFalse(d.control('status','wife'))
        with concurrent.futures.ThreadPoolExecutor(6) as pool:
            codes = sorted(status for status,_ in pool.map(d.login,req))
        self.assertEqual(codes,[200]+[403]*5)

    def test_legacy_and_restore(self):
        old = Phone()
        with d.connect() as db:
            db.executescript('''drop table paired;
                create table paired(role text primary key, phone text unique not null);
                create table sessions(token text);
                insert into sessions values('old');
                create table requests(code text);
                insert into requests values('old');''')
            db.execute("insert into paired values('wife',?)",(d.digest(old.token),))
        snapshot(d.ROOT/'devices.db',d.ROOT/'copy.db')
        with closing(sqlite3.connect(d.ROOT/'copy.db')) as copy:
            self.assertEqual(copy.execute('pragma integrity_check').fetchone()[0],'ok')
            self.assertEqual(copy.execute('select phone from paired').fetchone()[0],d.digest(old.token))
        d.initialize()
        lease = d.control('status','wife')['lease']
        d.initialize()
        self.assertEqual(d.login(Phone().request())[0],403)
        self.assertEqual(d.login(old.request(mode='resume'))[1]['lease'],lease)
        with d.connect() as db:
            for table in ('sessions','requests'):
                self.assertFalse(db.execute('select * from '+table).fetchall())

    def test_replacement(self):
        old = Phone()
        wife = d.login(old.request())[1]
        husband = d.login(Phone().request('husband'))[1]
        delayed = old.request()
        d.control('release','wife',wife['lease'])
        self.assertEqual(d.login(delayed)[0],403)
        self.assertEqual(d.login(old.request(mode='resume',lease=wife['lease']))[0],403)
        self.assertFalse(d.control('status','wife'))
        self.assertRaises(web.HTTPForbidden,d.forward,wife['access_token'],'save_book',b'{}')
        fresh = d.login(Phone().request())[1]
        self.assertNotEqual(fresh['lease'],wife['lease'])
        self.assertRaises(ValueError,d.control,'release','wife',wife['lease'])
        self.assertEqual(d.login(old.request(mode='resume',lease=wife['lease']))[0],403)
        with d.connect() as db:
            for current in (fresh,husband):
                self.assertEqual(d.authorize(db,current['access_token']),'jwt')

    def test_ui_and_routes(self):
        self.assertIn("unlink_phone", d.RPC)
        self.assertNotIn("/device/v1/login", Path(__file__).with_name('Caddyfile').read_text())
        routes = Path(__file__).with_name('Caddyfile').read_text()
        self.assertIn('respond 403',routes)
        self.assertNotIn('/auth/',routes)
        for rpc in d.RPC:
            self.assertIn('/rpc/'+rpc,routes)

    def test_transport(self):
        asyncio.run(self.transport())

    async def transport(self):
        async def socket(request):
            ws = web.WebSocketResponse()
            await ws.prepare(request)
            msg = await ws.receive_json()
            await ws.send_json({'ok':msg['payload']['access_token']=='jwt'})
            async for _ in ws:
                pass
            return ws

        async def read(request):
            return web.json_response({'authenticated':request.headers['Authorization']=='Bearer jwt'})

        upstream = web.Application()
        upstream.router.add_get('/realtime/v1/websocket',socket)
        upstream.router.add_post('/rest/v1/rpc/read_book',read)
        async with TestServer(upstream) as kong, TestClient(TestServer(d.application())) as client:
            with patch.object(d,'KONG',str(kong.make_url('')).rstrip('/')), \
                    patch.object(d,'credentials',return_value={'key':'test'}):
                challenge = await client.post('/device/v2/challenge',json={'role':'wife'})
                body = Phone().request(nonce=(await challenge.json())['nonce'])
                bad = await client.post('/device/v2/login',json=dict(body,install='0'*64))
                self.assertEqual(bad.status,400)
                session = await (await client.post('/device/v2/login',json=body)).json()
                headers = {'Authorization':'Bearer '+session['access_token']}
                url = '/rest/v1/rpc/'
                self.assertEqual((await client.post(url+'read_book')).status,401)
                self.assertEqual((await client.post(url+'invite_partner',headers=headers)).status,403)
                result = await client.post(url+'read_book',headers=headers,json={})
                self.assertTrue((await result.json())['authenticated'])
                ws = await client.ws_connect('/realtime/v1/websocket',headers=headers)
                await ws.send_json({'topic':'realtime:balance-'+'1'*36,'event':'phx_join'})
                self.assertTrue((await ws.receive_json(timeout=3))['ok'])
                d.control('release','wife',session['lease'])
                self.assertEqual((await ws.receive(timeout=4)).type,WSMsgType.CLOSE)
                self.assertIn((await client.post(url+'read_book',headers=headers)).status,(401,403))


if __name__ == '__main__':
    unittest.main()
