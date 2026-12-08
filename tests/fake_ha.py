"""Faux Home Assistant, calqué sur la version 2026.12.0 essayée avec NEXUS (conteneur officiel, intégration « demo »).

Il reproduit ce dont NEXUS se sert : /api/config, /api/states, /api/states/<entité>, /api/services/<domaine>/<service>,
l'installation d'un Home Assistant neuf (/api/onboarding…, /auth/token) et le WebSocket qui délivre la clé longue
durée (auth, auth/long_lived_access_token). Une clé inconnue reçoit 401, comme le vrai.
"""
from __future__ import annotations

import base64
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import secrets
import struct
import threading
from urllib import parse

DEVICES = [
    ('light.salon', 'on', {'friendly_name': 'Lumière du salon'}),
    ('light.cuisine', 'off', {'friendly_name': 'Lumière de la cuisine'}),
    ('switch.cafetiere', 'on', {'friendly_name': 'Prise cafetière'}),
    ('cover.volet_chambre', 'open', {'friendly_name': 'Volet de la chambre', 'device_class': 'shutter'}),
    ('cover.garage', 'closed', {'friendly_name': 'Porte du garage', 'device_class': 'garage'}),
    ('lock.entree', 'locked', {'friendly_name': 'Porte d\'entrée'}),
    ('alarm_control_panel.maison', 'armed_away', {'friendly_name': 'Alarme'}),
    ('climate.sejour', 'heat', {'friendly_name': 'Chauffage du séjour', 'current_temperature': 19.5, 'temperature': 20}),
    ('sensor.temperature_chambre', '18.2', {'friendly_name': 'Température chambre', 'device_class': 'temperature',
                                            'unit_of_measurement': '°C'}),
    ('sensor.pile_detecteur', '9', {'friendly_name': 'Pile détecteur de fumée', 'device_class': 'battery',
                                    'unit_of_measurement': '%'}),
    ('binary_sensor.fenetre_cuisine', 'on', {'friendly_name': 'Fenêtre de la cuisine', 'device_class': 'window'}),
    ('light.terrasse', 'unavailable', {'friendly_name': 'Lumière de la terrasse'}),
]
SERVICES = {('light', 'turn_on'): 'on', ('light', 'turn_off'): 'off', ('switch', 'turn_on'): 'on',
            ('switch', 'turn_off'): 'off', ('cover', 'open_cover'): 'open', ('cover', 'close_cover'): 'closed',
            ('climate', 'turn_off'): 'off', ('lock', 'unlock'): 'unlocked'}


class FakeHomeAssistant:
    def __init__(self, onboarded: bool = False):
        self.states = {e: {'entity_id': e, 'state': s, 'attributes': dict(a)} for e, s, a in DEVICES}
        self.calls: list[tuple[str, dict]] = []          # services appelés
        self.keys: set[str] = set()
        self.onboarded = onboarded
        self.codes: dict[str, str] = {}
        self.access: set[str] = set()
        self.down = False
        fake = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = 'HTTP/1.1'

            def log_message(self, *args):
                pass

            def _send(self, code, obj):
                body = json.dumps(obj).encode()
                self.send_response(code)
                self.send_header('Content-Type', 'application/json')
                self.send_header('Content-Length', str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def _body(self):
                length = int(self.headers.get('Content-Length') or 0)
                return self.rfile.read(length) if length else b''

            def _authorized(self) -> bool:
                header = self.headers.get('Authorization', '')
                return header.startswith('Bearer ') and header[7:] in fake.keys | fake.access

            def do_GET(self):
                if fake.down:
                    return self._send(503, {'message': 'arrêté'})
                if self.path == '/api/onboarding':
                    return self._send(200, [{'step': 'user', 'done': fake.onboarded},
                                            {'step': 'core_config', 'done': fake.onboarded}])
                if self.path == '/api/websocket':
                    return self._websocket()
                if not self._authorized():
                    return self._send(401, {'message': 'Unauthorized'})
                if self.path == '/api/config':
                    return self._send(200, {'location_name': 'Maison des tests', 'version': '2026.12.0'})
                if self.path == '/api/states':
                    return self._send(200, list(fake.states.values()))
                if self.path.startswith('/api/states/'):
                    state = fake.states.get(self.path.rsplit('/', 1)[1])
                    return self._send(200, state) if state else self._send(404, {'message': 'Entity not found.'})
                self._send(404, {'message': 'introuvable'})

            def do_POST(self):
                raw = self._body()
                if self.path == '/api/onboarding/users':
                    if fake.onboarded:
                        return self._send(403, {'message': 'User step already done'})
                    fake.onboarded = True
                    code = secrets.token_hex(8)
                    fake.codes[code] = json.loads(raw)['username']
                    return self._send(200, {'auth_code': code})
                if self.path == '/auth/token':
                    form = dict(parse.parse_qsl(raw.decode()))
                    if form.get('code') not in fake.codes:
                        return self._send(400, {'error': 'invalid_request'})
                    token = secrets.token_hex(16)
                    fake.access.add(token)
                    return self._send(200, {'access_token': token, 'token_type': 'Bearer', 'expires_in': 1800})
                if not self._authorized():
                    return self._send(401, {'message': 'Unauthorized'})
                if self.path.startswith('/api/onboarding/'):
                    return self._send(200, {})
                if self.path.startswith('/api/services/'):
                    domain, service = self.path.split('/')[3:5]
                    body = json.loads(raw or b'{}')
                    fake.calls.append((f'{domain}.{service}', body))
                    entity = fake.states.get(body.get('entity_id', ''))
                    if entity is None:
                        return self._send(400, {'message': 'entité inconnue'})
                    if (domain, service) in SERVICES:
                        entity['state'] = SERVICES[(domain, service)]
                    if service == 'set_temperature':
                        entity['attributes']['temperature'] = body['temperature']
                    return self._send(200, [entity])
                self._send(404, {'message': 'introuvable'})

            # -- WebSocket : juste ce que fait le vrai pour une clé longue durée --------------------
            def _websocket(self):
                accept = base64.b64encode(hashlib.sha1(
                    (self.headers['Sec-WebSocket-Key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').encode()).digest()).decode()
                self.send_response(101)
                self.send_header('Upgrade', 'websocket')
                self.send_header('Connection', 'Upgrade')
                self.send_header('Sec-WebSocket-Accept', accept)
                self.end_headers()
                self.wfile.flush()
                self._ws_send({'type': 'auth_required', 'ha_version': '2026.12.0'})
                auth = self._ws_read()
                if auth.get('access_token') not in fake.access:
                    self._ws_send({'type': 'auth_invalid'})
                    return
                self._ws_send({'type': 'auth_ok'})
                request = self._ws_read()
                if request.get('type') == 'auth/long_lived_access_token':
                    key = 'llat-' + secrets.token_hex(24)
                    fake.keys.add(key)
                    self._ws_send({'id': request['id'], 'type': 'result', 'success': True, 'result': key})
                self.close_connection = True

            def _ws_send(self, message):
                data = json.dumps(message).encode()
                header = bytes([0x81, len(data)]) if len(data) < 126 else bytes([0x81, 126]) + struct.pack('!H', len(data))
                self.wfile.write(header + data)
                self.wfile.flush()

            def _ws_read(self):
                first, second = self.rfile.read(2)
                size = second & 0x7F
                if size == 126:
                    size = struct.unpack('!H', self.rfile.read(2))[0]
                mask = self.rfile.read(4)
                data = bytes(b ^ mask[i % 4] for i, b in enumerate(self.rfile.read(size)))
                return json.loads(data)

        self.httpd = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        self.url = f'http://127.0.0.1:{self.httpd.server_port}'
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    def __enter__(self) -> 'FakeHomeAssistant':
        self.thread.start()
        return self

    def __exit__(self, *_) -> None:
        self.httpd.shutdown()
        self.httpd.server_close()

    def new_key(self) -> str:
        key = 'llat-' + secrets.token_hex(24)
        self.keys.add(key)
        return key
