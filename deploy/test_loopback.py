"""Одноразовый TLS-стенд для PrivateDeviceTest. Только синтетическая книга."""
import asyncio
import ssl
import sys
import tempfile
from pathlib import Path
from aiohttp import web
from aiohttp.test_utils import TestServer
import devices as d


async def serve(cert, key):
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert,key)
    family = '10000000-0000-0000-0000-000000000001'
    state = dict(slot=2,version=0,book=None)
    profile = dict(slot=2,role='wife',family=family,theme=None)

    async def revoke():
        await asyncio.sleep(3)
        await asyncio.to_thread(d.control,'release','wife',d.control('status','wife')['lease'])

    async def rpc(request):
        name = request.match_info['name']
        args = await request.json()
        if name == 'device_profile':
            return web.json_response(profile)
        if name == 'device_theme':
            profile['theme'] = args['value']
            if args['value'] == 'Тёмная':
                asyncio.create_task(revoke())
            return web.Response(status=204)
        if name == 'save_book':
            if args['expected'] != state['version']:
                return web.json_response({'code':'40001'},status=409)
            state.update(book=args['book'],version=state['version']+1)
            return web.json_response(state['version'])
        return web.json_response(state)

    async def socket(request):
        ws = web.WebSocketResponse()
        await ws.prepare(request)
        async for _ in ws:
            pass
        return ws

    api = web.Application()
    api.router.add_post('/rest/v1/rpc/{name}',rpc)
    api.router.add_get('/realtime/v1/websocket',socket)
    with tempfile.TemporaryDirectory() as tmp:
        async with TestServer(api) as upstream:
            d.ROOT = Path(tmp)
            d.KONG = str(upstream.make_url('')).rstrip('/')
            d.credentials = lambda: {'key':'test'}
            d.authenticate = lambda role: ('jwt',role,3600)
            d.initialize()
            runner = web.AppRunner(d.application(),access_log=None)
            await runner.setup()
            await web.TCPSite(runner,'127.0.0.1',48632,ssl_context=tls).start()
            try:
                await asyncio.Event().wait()
            finally:
                await runner.cleanup()


if __name__ == '__main__':
    asyncio.run(serve(*sys.argv[1:]))
