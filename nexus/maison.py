"""La maison : NEXUS branché sur Home Assistant.

Home Assistant connaît les appareils de la maison (lumières, prises, volets, chauffage, capteurs) ;
NEXUS les lit et peut les commander, toujours dans son cadre :

- **Lire** : l'état de tous les appareils, résumé pour le dialogue, le journal du matin et l'appli.
- **Commander, seulement ce que la personne a choisi** : une liste d'appareils autorisés
  (`nexus maison autoriser light.salon`), vide au départ. Une commande venue du modèle n'est
  jamais un appel direct : c'est un geste de nexus/autonomy.py (« appareil »), « demander avant »
  par défaut, inscrit dans l'activité, annulable quand c'est possible.
- **Jamais** les serrures, alarmes, sirènes, portails, portes de garage et vannes : ces appareils
  ne se commandent pas d'ici, même autorisés, même depuis le téléphone. Une erreur de modèle ou un
  téléphone volé ne doit pas pouvoir ouvrir la maison.
- Un appui sur le téléphone appairé est une décision de la personne : il agit tout de suite (hors
  appareils interdits), sans passer par le modèle.

Tout passe par l'API de Home Assistant, avec une clé longue durée gardée dans un fichier lisible
par son seul propriétaire. Le module ne dépend que de la bibliothèque standard de Python.
"""
from __future__ import annotations

import base64
from dataclasses import dataclass
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import socket
import ssl
import struct
from typing import Any, Callable
import unicodedata
from urllib import parse

# Ce qui ne se commande jamais d'ici : ouvrir la maison, couper une alarme, l'eau ou le gaz.
FORBIDDEN_DOMAINS = {'lock', 'alarm_control_panel', 'siren', 'valve', 'camera', 'update', 'button', 'script',
                     'automation', 'scene', 'remote', 'vacuum', 'lawn_mower', 'water_heater'}
FORBIDDEN_COVERS = {'garage', 'gate', 'door'}
# Les commandes possibles, domaine par domaine : (action en français) → service de Home Assistant.
ACTIONS: dict[str, dict[str, str]] = {
    'light': {'allumer': 'turn_on', 'eteindre': 'turn_off'},
    'switch': {'allumer': 'turn_on', 'eteindre': 'turn_off'},
    'fan': {'allumer': 'turn_on', 'eteindre': 'turn_off'},
    'input_boolean': {'allumer': 'turn_on', 'eteindre': 'turn_off'},
    'media_player': {'eteindre': 'turn_off'},
    'cover': {'ouvrir': 'open_cover', 'fermer': 'close_cover'},
    'climate': {'regler': 'set_temperature', 'eteindre': 'turn_off'},
}
MODES = {'heat': 'chauffe', 'cool': 'refroidit', 'heat_cool': 'automatique', 'auto': 'automatique', 'off': 'arrêté',
         'dry': 'déshumidifie', 'fan_only': 'ventile', 'unavailable': 'injoignable'}
CONTRAIRE = {'allumer': 'eteindre', 'eteindre': 'allumer', 'ouvrir': 'fermer', 'fermer': 'ouvrir'}
VERBES = {'allumer': 'Allumer', 'eteindre': 'Éteindre', 'ouvrir': 'Ouvrir', 'fermer': 'Fermer', 'regler': 'Régler'}
CONSIGNE_MIN, CONSIGNE_MAX = 7, 25        # °C : en dehors, un chauffage ne se règle pas d'ici
BATTERY_LOW = 20                           # % : en dessous, le journal du matin le dit
TIMEOUT = 10.0
CLIENT_ID = 'http://nexus.maison/'        # identifiant de NEXUS auprès de Home Assistant (une URL, par convention)
DOMAINES = {'light': 'lumière', 'switch': 'prise', 'fan': 'ventilateur', 'input_boolean': 'interrupteur',
            'media_player': 'lecteur', 'cover': 'volet', 'climate': 'chauffage', 'sensor': 'capteur',
            'binary_sensor': 'détecteur', 'lock': 'serrure', 'alarm_control_panel': 'alarme'}


def _same_word(a: str, b: str) -> bool:
    """« lumiere » et « lumieres », « cuisine » et « cuisines » ; pas « en » et « entree »."""
    return a == b or (len(a) >= 4 and len(b) >= 4 and (a.startswith(b[:5]) or b.startswith(a[:5])))


STOP_WORDS = {'la', 'le', 'les', 'du', 'de', 'des', 'l', 'd', 'mon', 'ma', 'mes', 'un', 'une', 'dans', 'en', 'a', 'au',
              'aux', 'tout', 'toute', 'toutes', 'tous', 'on', 'stp', 'svp'}
# Ce que la personne dit pour désigner un genre d'appareil, pas un appareil précis.
KINDS = {'light': {'lumiere', 'lampe', 'eclairage', 'lustre', 'plafonnier'}, 'switch': {'prise', 'interrupteur'},
         'fan': {'ventilateur', 'ventilo'}, 'input_boolean': {'interrupteur'}, 'media_player': {'tele', 'television', 'enceinte'},
         'cover': {'volet', 'store', 'rideau'}, 'climate': {'chauffage', 'radiateur', 'thermostat', 'clim', 'climatisation'},
         'lock': {'serrure', 'porte'}, 'alarm_control_panel': {'alarme'}}
GENERIC = set().union(*KINDS.values())


class MaisonError(Exception):
    """Ce qui empêche de lire ou de commander, dit en clair."""


def plain(text: str) -> str:
    """Minuscules sans accents ni ponctuation : pour retrouver « Lumière du salon » dans « la lumiere salon »."""
    text = unicodedata.normalize('NFKD', str(text)).encode('ascii', 'ignore').decode().lower()
    return ' '.join(re.sub(r'[^a-z0-9]+', ' ', text).split())


@dataclass(frozen=True)
class Device:
    entity_id: str
    name: str
    domain: str
    state: str
    attributes: dict

    @property
    def unit(self) -> str:
        return str(self.attributes.get('unit_of_measurement') or '')

    @property
    def device_class(self) -> str:
        return str(self.attributes.get('device_class') or '')

    def forbidden(self) -> bool:
        return self.domain in FORBIDDEN_DOMAINS or (self.domain == 'cover' and self.device_class in FORBIDDEN_COVERS)

    def actions(self) -> list[str]:
        """Les commandes que cet appareil accepte d'ici (aucune s'il est interdit ou injoignable)."""
        if self.forbidden() or self.state == 'unavailable':
            return []
        return list(ACTIONS.get(self.domain, {}))

    def describe(self) -> str:
        if self.domain == 'climate':
            current, target = self.attributes.get('current_temperature'), self.attributes.get('temperature')
            parts = [MODES.get(self.state, self.state)]
            if current is not None:
                parts.append(f'{current} °C')
            if target is not None:
                parts.append(f'consigne {target} °C')
            return ', '.join(parts)
        if self.domain == 'sensor' and self.unit:
            return f'{self.state} {self.unit}'
        return {'on': 'allumé', 'off': 'éteint', 'open': 'ouvert', 'closed': 'fermé', 'unavailable': 'injoignable',
                'locked': 'verrouillé', 'unlocked': 'déverrouillé', 'opening': 'en ouverture',
                'closing': 'en fermeture', 'playing': 'en lecture', 'idle': 'au repos'}.get(self.state, self.state)


def device_of(raw: dict) -> Device | None:
    entity_id = raw.get('entity_id')
    if not isinstance(entity_id, str) or '.' not in entity_id:
        return None
    attributes = raw.get('attributes') if isinstance(raw.get('attributes'), dict) else {}
    name = str(attributes.get('friendly_name') or entity_id.split('.', 1)[1].replace('_', ' '))
    return Device(entity_id, name[:80], entity_id.split('.', 1)[0], str(raw.get('state', '')), attributes)


class Maison:
    """NEXUS et un Home Assistant : où le joindre, avec quelle clé, ce qu'il a le droit de commander."""

    def __init__(self, settings_path: Path, key_path: Path, *, opener: Callable[..., Any] | None = None):
        self.settings_path, self.key_path = Path(settings_path), Path(key_path)
        self._opener = opener or _http

    # -- réglages -----------------------------------------------------------------------------
    def settings(self) -> dict[str, Any]:
        try:
            data = json.loads(self.settings_path.read_text(encoding='utf-8'))
        except (OSError, ValueError):
            return {}
        return data if isinstance(data, dict) else {}

    def _save(self, data: dict[str, Any]) -> None:
        self.settings_path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.settings_path.with_suffix('.tmp')
        temporary.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding='utf-8')
        os.replace(temporary, self.settings_path)

    def url(self) -> str | None:
        value = self.settings().get('url')
        return value if isinstance(value, str) and value else None

    def key(self) -> str | None:
        try:
            return self.key_path.read_text(encoding='utf-8').strip() or None
        except OSError:
            return None

    def configured(self) -> bool:
        return self.url() is not None and self.key() is not None

    def allowed(self) -> list[str]:
        value = self.settings().get('autorises')
        return sorted({v for v in value if isinstance(v, str)}) if isinstance(value, list) else []

    def allow(self, entity_id: str, allowed: bool = True) -> Device:
        """Ajoute (ou retire) un appareil de ceux que NEXUS peut commander."""
        device = self.device(entity_id)
        if allowed and device.forbidden():
            kind = {'garage': 'porte de garage', 'gate': 'portail', 'door': 'porte'}.get(device.device_class) \
                if device.domain == 'cover' else DOMAINES.get(device.domain, device.domain)
            raise MaisonError(f'« {device.name} » ne se commande jamais depuis NEXUS ({kind}).')
        if allowed and not ACTIONS.get(device.domain):
            raise MaisonError(f'« {device.name} » ne se commande pas : c\'est un {DOMAINES.get(device.domain, device.domain)}.')
        data = self.settings()
        current = set(self.allowed())
        current = current | {entity_id} if allowed else current - {entity_id}
        self._save({**data, 'autorises': sorted(current)})
        return device

    def connect(self, url: str, key: str) -> dict[str, Any]:
        """Retient l'adresse et la clé, après avoir vérifié qu'elles ouvrent bien l'API."""
        url = normalized_url(url)
        key = key.strip()
        if not re.fullmatch(r'[A-Za-z0-9._\-]{20,2000}', key):
            raise MaisonError('Clé d\'accès illisible : la copier depuis Home Assistant (Profil → Sécurité → Jetons d\'accès longue durée).')
        config = self._call('GET', '/api/config', url=url, key=key)
        self.key_path.parent.mkdir(parents=True, exist_ok=True)
        descriptor = os.open(self.key_path.with_suffix('.tmp'), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(descriptor, 'w', encoding='utf-8') as handle:
            handle.write(key + '\n')
        os.replace(self.key_path.with_suffix('.tmp'), self.key_path)
        self._save({**self.settings(), 'url': url, 'nom': str(config.get('location_name') or '')[:80],
                    'version': str(config.get('version') or '')[:20]})
        return config

    # -- API de Home Assistant -------------------------------------------------------------
    def _call(self, method: str, path: str, body: Any = None, *, url: str | None = None, key: str | None = None) -> Any:
        url, key = url or self.url(), key or self.key()
        if not url or not key:
            raise MaisonError('Home Assistant n\'est pas branché : nexus maison brancher')
        status, data = self._opener(method, url + path, body, {'Authorization': f'Bearer {key}'})
        if status == 401:
            raise MaisonError('Home Assistant refuse la clé de NEXUS (révoquée ?) : nexus maison brancher')
        if status >= 400:
            raise MaisonError(f'Home Assistant a répondu {status}' + (f' : {str(data)[:160]}' if data else ''))
        return data

    def devices(self) -> list[Device]:
        raw = self._call('GET', '/api/states')
        if not isinstance(raw, list):
            raise MaisonError('Réponse inattendue de Home Assistant')
        return sorted((d for d in map(device_of, raw) if d is not None), key=lambda d: (d.domain, plain(d.name)))

    def device(self, entity_id: str) -> Device:
        if not isinstance(entity_id, str) or not re.fullmatch(r'[a-z_]+\.[a-z0-9_]+', entity_id):
            raise MaisonError('Nom d\'appareil invalide (attendu : light.salon, switch.prise…)')
        raw = self._call('GET', f'/api/states/{entity_id}')
        device = device_of(raw) if isinstance(raw, dict) else None
        if device is None:
            raise MaisonError(f'Appareil inconnu : {entity_id}')
        return device

    def find(self, wanted: str, only_allowed: bool = True) -> Device | None:
        """L'appareil que désigne une phrase (« la lumière du salon »).

        L'appareil le mieux désigné est cherché parmi TOUS ceux de la maison, puis on regarde s'il est autorisé :
        « allume la lumière de la cuisine » ne doit jamais allumer celle du salon, seule autorisée. Un mot qui
        distingue l'appareil (« cuisine ») doit correspondre ; « lumière », « volet », « chauffage » ne suffisent
        seuls que si un seul appareil de ce genre convient. None si rien n'est clairement désigné."""
        words = set(plain(wanted).split()) - STOP_WORDS
        if not words:
            return None
        specific = {w for w in words if not any(_same_word(w, g) for g in GENERIC)}
        scored: list[tuple[float, Device]] = []
        for device in self.devices():
            if device.domain not in ACTIONS and not device.forbidden():
                continue                       # capteurs, synthèse vocale… : rien à désigner pour une commande
            if device.entity_id == wanted.strip():
                scored.append((2.0, device))
                continue
            names = set(plain(device.name).split()) | set(plain(device.entity_id.split('.', 1)[1]).split())
            names |= KINDS.get(device.domain, set())
            if device.domain == 'cover' and device.device_class in ('window',):
                names.add('fenetre')
            matched = {w for w in words if any(_same_word(w, n) for n in names)}
            if specific and not matched & specific:
                continue                       # aucun mot distinctif ne correspond : ce n'est pas lui
            kind = bool(words - specific) and bool(matched - specific)
            score = (len(matched & specific) / len(specific) if specific else 0.0) + (0.25 if kind else 0.0)
            if not specific and not kind:
                continue
            scored.append((score, device))
        if not scored:
            return None
        scored.sort(key=lambda item: -item[0])
        best_score = scored[0][0]
        best = [d for s, d in scored if s == best_score]
        if len(best) > 1 or (specific and best_score < 0.5):
            return None                        # ambigu (« la lumière » parmi cinq) : ne rien deviner
        device = best[0]
        if only_allowed and device.entity_id not in self.allowed():
            return None
        return device

    def act(self, entity_id: str, action: str, value: float | None = None) -> tuple[str, dict[str, Any]]:
        """Exécute une commande vérifiée. Renvoie (phrase de compte rendu, de quoi la défaire)."""
        device = self.device(entity_id)
        if device.forbidden():
            raise MaisonError(f'« {device.name} » ne se commande jamais depuis NEXUS.')
        services = ACTIONS.get(device.domain, {})
        if action not in services:
            possible = ', '.join(services) or 'aucune'
            raise MaisonError(f'« {device.name} » ne sait pas « {action} » (possible : {possible}).')
        if device.state == 'unavailable':
            raise MaisonError(f'« {device.name} » est injoignable en ce moment.')
        body: dict[str, Any] = {'entity_id': entity_id}
        undo: dict[str, Any] = {'entite': entity_id, 'etat_avant': device.state}
        if action == 'regler':
            if value is None or not CONSIGNE_MIN <= float(value) <= CONSIGNE_MAX:
                raise MaisonError(f'Consigne refusée : entre {CONSIGNE_MIN} et {CONSIGNE_MAX} °C seulement.')
            body['temperature'] = round(float(value) * 2) / 2
            undo['consigne_avant'] = device.attributes.get('temperature')
        self._call('POST', f'/api/services/{device.domain}/{services[action]}', body)
        what = f'{VERBES[action]} « {device.name} »' + (f' à {body["temperature"]:g} °C' if action == 'regler' else '')
        return what, undo

    def undo(self, detail: dict[str, Any]) -> str:
        """Défait une commande : l'action contraire, ou l'ancienne consigne."""
        entity_id, action = detail.get('entite'), detail.get('action')
        if action == 'regler':
            before = detail.get('consigne_avant')
            if not isinstance(before, (int, float)):
                raise MaisonError('Ancienne consigne inconnue : rien à remettre.')
            return self.act(entity_id, 'regler', before)[0]
        if action not in CONTRAIRE:
            raise MaisonError('Cette commande ne se défait pas.')
        return self.act(entity_id, CONTRAIRE[action])[0]

    # -- ce qu'on en dit -------------------------------------------------------------------------
    def summary(self, devices: list[Device] | None = None) -> dict[str, list[str]]:
        """L'essentiel de la maison, par rubrique : ce qui mérite d'être lu le matin ou au téléphone."""
        devices = self.devices() if devices is None else devices
        out: dict[str, list[str]] = {'temperatures': [], 'allumes': [], 'ouverts': [], 'batteries': [], 'injoignables': []}
        for d in devices:
            if d.state == 'unavailable':
                out['injoignables'].append(d.name)
            elif d.domain == 'sensor' and d.device_class == 'temperature' and d.unit in ('°C', '°F'):
                out['temperatures'].append(f'{d.name} : {d.state} {d.unit}')
            elif d.domain == 'climate':
                out['temperatures'].append(f'{d.name} : {d.describe()}')
            elif d.domain in ('light', 'switch', 'fan') and d.state == 'on':
                out['allumes'].append(d.name)
            elif (d.domain == 'cover' and d.state == 'open') or \
                    (d.domain == 'binary_sensor' and d.device_class in ('door', 'window', 'garage_door', 'opening') and d.state == 'on'):
                out['ouverts'].append(d.name)
            if d.domain == 'sensor' and d.device_class == 'battery':
                try:
                    if float(d.state) < BATTERY_LOW:
                        out['batteries'].append(f'{d.name} : {float(d.state):g} %')
                except ValueError:
                    pass
        return out

    def overview(self) -> str:
        """Pour le dialogue : l'état de la maison et ce que NEXUS a le droit d'y faire."""
        devices = self.devices()
        parts = self.summary(devices)
        allowed = set(self.allowed())
        lines = [f"Maison (Home Assistant, {len(devices)} entités) — lecture ; une commande n'est jamais faite sans "
                 "l'accord de l'utilisateur, et seulement sur les appareils qu'il a autorisés."]
        titles = {'temperatures': 'Températures', 'allumes': 'Allumés', 'ouverts': 'Ouverts',
                  'batteries': 'Piles faibles', 'injoignables': 'Injoignables'}
        for key, title in titles.items():
            if parts[key]:
                lines.append(f'{title} : ' + ' ; '.join(parts[key][:15]) + (' …' if len(parts[key]) > 15 else ''))
        controllable = [d for d in devices if d.actions()]
        if controllable:
            lines.append('Appareils commandables :')
            for d in controllable[:40]:
                mark = 'autorisé' if d.entity_id in allowed else 'non autorisé'
                lines.append(f'- {d.name} ({d.entity_id}) : {d.describe()} — {mark}')
        forbidden = [d.name for d in devices if d.forbidden() and d.domain in ('lock', 'alarm_control_panel', 'cover')]
        if forbidden:
            lines.append('Jamais commandés d\'ici : ' + ', '.join(forbidden[:10]))
        return '\n'.join(lines)

    def morning_lines(self) -> list[str]:
        """Pour le journal du matin : seulement ce qui demande un coup d'œil."""
        parts = self.summary()
        lines = []
        if parts['temperatures']:
            lines.append('Températures : ' + ' ; '.join(parts['temperatures'][:6]))
        if parts['allumes']:
            lines.append('Encore allumé : ' + ', '.join(parts['allumes'][:8]))
        if parts['ouverts']:
            lines.append('Ouvert : ' + ', '.join(parts['ouverts'][:8]))
        if parts['batteries']:
            lines.append('Piles à changer : ' + ' ; '.join(parts['batteries'][:8]))
        if parts['injoignables']:
            lines.append(f"Injoignables : {len(parts['injoignables'])} ({', '.join(parts['injoignables'][:4])})")
        return lines

    def cards(self) -> list[dict[str, Any]]:
        """Pour l'appli : chaque appareil, son état, ce qu'on peut en faire."""
        allowed = set(self.allowed())
        cards = []
        for d in self.devices():
            if d.domain not in ACTIONS and d.domain not in ('sensor', 'binary_sensor', 'lock', 'alarm_control_panel'):
                continue
            if d.domain == 'sensor' and d.device_class not in ('temperature', 'humidity', 'battery', 'power', 'energy'):
                continue
            cards.append({'entite': d.entity_id, 'nom': d.name, 'type': DOMAINES.get(d.domain, d.domain),
                          'domaine': d.domain, 'etat': d.state, 'texte': d.describe(), 'actions': d.actions(),
                          'autorise': d.entity_id in allowed, 'interdit': d.forbidden(),
                          'consigne': d.attributes.get('temperature') if d.domain == 'climate' else None})
        return cards

    # -- premier branchement d'un Home Assistant neuf --------------------------------------------
    def onboard(self, url: str, name: str, username: str, password: str, language: str = 'fr') -> str:
        """Finit l'installation d'un Home Assistant neuf (compte propriétaire), puis crée la clé de NEXUS.
        Renvoie la clé longue durée. Ne marche qu'une fois : ensuite, Home Assistant refuse (403)."""
        url = normalized_url(url)
        status, data = self._opener('POST', url + '/api/onboarding/users',
                                    {'client_id': CLIENT_ID, 'name': name, 'username': username,
                                     'password': password, 'language': language}, {})
        if status == 403:
            raise MaisonError('Ce Home Assistant a déjà un propriétaire : créer une clé dans son profil, puis nexus maison brancher')
        if status >= 400 or not isinstance(data, dict) or not data.get('auth_code'):
            raise MaisonError(f'Création du compte refusée par Home Assistant ({status})')
        status, token = self._opener('POST', url + '/auth/token', parse.urlencode(
            {'grant_type': 'authorization_code', 'code': data['auth_code'], 'client_id': CLIENT_ID}).encode(),
            {'Content-Type': 'application/x-www-form-urlencoded'})
        access = token.get('access_token') if isinstance(token, dict) else None
        if status >= 400 or not access:
            raise MaisonError(f'Connexion au compte refusée par Home Assistant ({status})')
        auth = {'Authorization': f'Bearer {access}'}
        for step, body in (('core_config', {}), ('analytics', {}),
                           ('integration', {'client_id': CLIENT_ID, 'redirect_uri': CLIENT_ID})):
            self._opener('POST', f'{url}/api/onboarding/{step}', body, auth)     # étapes de confort : un refus ne bloque pas
        return long_lived_key(url, access)


# ------------------------------------------------------------------------------------- transport
def normalized_url(url: str) -> str:
    url = (url or '').strip().rstrip('/')
    if '://' not in url:
        url = 'http://' + url
    parts = parse.urlsplit(url)
    if parts.scheme not in ('http', 'https') or not parts.hostname or parts.path not in ('', '/') or parts.query:
        raise MaisonError('Adresse de Home Assistant invalide (attendu : http://192.168.1.20:8123)')
    return f'{parts.scheme}://{parts.netloc}'


def _connection(url: str, timeout: float) -> http.client.HTTPConnection:
    parts = parse.urlsplit(url)
    if parts.scheme == 'https':
        return http.client.HTTPSConnection(parts.hostname, parts.port or 443, timeout=timeout,
                                           context=ssl.create_default_context())
    return http.client.HTTPConnection(parts.hostname, parts.port or 80, timeout=timeout)


def _http(method: str, url: str, body: Any, headers: dict[str, str], timeout: float = TIMEOUT) -> tuple[int, Any]:
    """Un appel à Home Assistant, sans mandataire : il est sur le réseau de la maison."""
    parts = parse.urlsplit(url)
    data = body if isinstance(body, bytes) else (json.dumps(body).encode() if body is not None else None)
    headers = {'Accept': 'application/json', **({'Content-Type': 'application/json'} if data is not None and
                                                 not isinstance(body, bytes) else {}), **headers}
    connection = _connection(url, timeout)
    try:
        connection.request(method, parts.path + (f'?{parts.query}' if parts.query else ''), body=data, headers=headers)
        response = connection.getresponse()
        raw = response.read(8 * 1024 * 1024)
    except (OSError, http.client.HTTPException) as exc:
        raise MaisonError(f'Home Assistant ne répond pas ({parts.netloc}) : {type(exc).__name__}') from None
    finally:
        connection.close()
    try:
        return response.status, json.loads(raw.decode('utf-8')) if raw else None
    except (UnicodeDecodeError, ValueError):
        return response.status, raw.decode('utf-8', errors='replace')[:300]


def long_lived_key(url: str, access_token: str, *, name: str = 'NEXUS', days: int = 3650,
                   timeout: float = TIMEOUT) -> str:
    """Demande à Home Assistant une clé longue durée pour NEXUS (WebSocket : seule voie prévue)."""
    with _WebSocket(url + '/api/websocket', timeout) as ws:
        if ws.receive().get('type') != 'auth_required':
            raise MaisonError('WebSocket de Home Assistant inattendu')
        ws.send({'type': 'auth', 'access_token': access_token})
        if ws.receive().get('type') != 'auth_ok':
            raise MaisonError('Home Assistant refuse la connexion WebSocket')
        ws.send({'id': 1, 'type': 'auth/long_lived_access_token', 'client_name': name, 'lifespan': days})
        while True:
            message = ws.receive()
            if message.get('id') == 1:
                break
    if not message.get('success') or not isinstance(message.get('result'), str):
        raise MaisonError(f"Clé refusée par Home Assistant : {message.get('error')}")
    return message['result']


class _WebSocket:
    """Juste assez de WebSocket (RFC 6455) pour parler à Home Assistant : texte, trames masquées."""

    def __init__(self, url: str, timeout: float):
        parts = parse.urlsplit(url)
        raw = socket.create_connection((parts.hostname, parts.port or (443 if parts.scheme == 'https' else 80)), timeout)
        self.sock = ssl.create_default_context().wrap_socket(raw, server_hostname=parts.hostname) \
            if parts.scheme == 'https' else raw
        nonce = base64.b64encode(secrets.token_bytes(16)).decode()
        self.sock.sendall((f'GET {parts.path} HTTP/1.1\r\nHost: {parts.netloc}\r\nUpgrade: websocket\r\n'
                           f'Connection: Upgrade\r\nSec-WebSocket-Key: {nonce}\r\nSec-WebSocket-Version: 13\r\n\r\n').encode())
        head = b''
        while b'\r\n\r\n' not in head:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise MaisonError('WebSocket de Home Assistant fermé')
            head += chunk
        if not head.startswith(b'HTTP/1.1 101'):
            self.sock.close()
            raise MaisonError('Home Assistant refuse le WebSocket')
        self.buffer = head.split(b'\r\n\r\n', 1)[1]

    def __enter__(self) -> '_WebSocket':
        return self

    def __exit__(self, *_) -> None:
        self.sock.close()

    def send(self, message: dict) -> None:
        data = json.dumps(message).encode()
        mask = secrets.token_bytes(4)
        if len(data) < 126:
            header = bytes([0x81, 0x80 | len(data)])
        elif len(data) < 65536:
            header = bytes([0x81, 0x80 | 126]) + struct.pack('!H', len(data))
        else:
            header = bytes([0x81, 0x80 | 127]) + struct.pack('!Q', len(data))
        self.sock.sendall(header + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

    def _exact(self, size: int) -> bytes:
        while len(self.buffer) < size:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise MaisonError('WebSocket de Home Assistant fermé')
            self.buffer += chunk
        data, self.buffer = self.buffer[:size], self.buffer[size:]
        return data

    def receive(self) -> dict:
        payload = b''
        while True:
            first, second = self._exact(2)
            size = second & 0x7F
            if size == 126:
                size = struct.unpack('!H', self._exact(2))[0]
            elif size == 127:
                size = struct.unpack('!Q', self._exact(8))[0]
            if size > 16 * 1024 * 1024:
                raise MaisonError('Message WebSocket trop long')
            data = self._exact(size)
            if first & 0x0F == 0x8:
                raise MaisonError('WebSocket de Home Assistant fermé')
            if first & 0x0F in (0x9, 0xA):      # ping, pong : rien à lire
                continue
            payload += data
            if first & 0x80:
                break
        try:
            message = json.loads(payload.decode('utf-8'))
        except (UnicodeDecodeError, ValueError):
            raise MaisonError('Message WebSocket illisible') from None
        return message if isinstance(message, dict) else {}


# ------------------------------------------------------------------------- commandes dites en français
_VERBS = (
    (r'(?:rallume|allume|allumer|mets en marche|demarre|active)', 'allumer'),
    (r'(?:eteins|eteint|eteindre|coupe|couper|arrete|arreter|desactive)', 'eteindre'),
    (r'(?:ouvre|ouvrir|monte|monter|leve|lever)', 'ouvrir'),
    (r'(?:ferme|fermer|baisse|baisser|descends|descendre)', 'fermer'),
)
_POLITE = r'(?:(?:est ce que )?(?:tu )?(?:peux|pourrais|veux) (?:tu )?)?(?:s il te plait |stp |svp )?'
_SET_RE = re.compile(rf'^{_POLITE}(?:mets|met|mettre|regle|regler|passe|passer|monte|baisse)\s+(?P<quoi>.+?)\s+'
                     r'(?:a|sur)\s+(?P<valeur>\d{1,2}(?:[.,]\d)?)\s*(?:degres?|°|c)?\b')


def parse_command(text: str) -> tuple[str, str, float | None] | None:
    """Une demande explicite de commande (« éteins la lumière du salon », « mets le chauffage à 19 ») :
    (action, appareil désigné, valeur). None si la phrase n'en est pas une : c'est alors au modèle de répondre."""
    raw = unicodedata.normalize('NFKD', text).encode('ascii', 'ignore').decode().lower()
    raw = re.sub(r'[^a-z0-9.,° ]+', ' ', raw).replace('°', ' degres')
    words = ' '.join(raw.split())
    match = _SET_RE.match(words)
    if match:
        return 'regler', match['quoi'], float(match['valeur'].replace(',', '.'))
    for pattern, action in _VERBS:
        match = re.match(rf'^{_POLITE}{pattern}\s+(?P<quoi>.{{3,80}})$', words)
        if match:
            what = re.sub(r'\b(s il te plait|stp|svp|merci)\b', '', match['quoi']).strip(' .,')
            return action, what, None
    return None


def apply_command(maison: 'Maison | None', autonomy: Any, text: str) -> str | None:
    """Exécute ou propose (selon le niveau du geste « appareil ») une commande dite en français.
    C'est le code qui reconnaît la phrase et l'appareil ; le modèle n'intervient pas. None si ce n'est pas une commande."""
    parsed = parse_command(text)
    if parsed is None or maison is None:
        return None
    action, wanted, value = parsed
    if not maison.configured():
        return None if action != 'regler' and not re.search(r'lumi|lampe|prise|volet|chauff|store|ventil', plain(wanted)) \
            else 'Home Assistant n\'est pas branché à NEXUS. Sur le PC : nexus maison brancher (ou nexus maison installer).'
    try:
        device = maison.find(wanted)
        if device is None:
            other = maison.find(wanted, only_allowed=False)
            if other is None:
                return None          # « ferme la parenthèse », « allume ton cerveau » : pas un appareil, le modèle répond
            if other.forbidden():
                return f'« {other.name} » ne se commande jamais depuis NEXUS : serrures, alarmes, portails et portes de garage restent à toi.'
            return (f'« {other.name} » ne fait pas partie des appareils que NEXUS peut commander. Pour l\'ajouter : '
                    f'onglet Maison de l\'appli, ou sur le PC : nexus maison autoriser {other.entity_id}')
        if device.state == 'unavailable':
            return f'« {device.name} » est injoignable en ce moment (éteint au mur, hors de portée ?) : rien n\'a été fait.'
        if action not in device.actions():
            return f'« {device.name} » ne sait pas « {VERBES.get(action, action).lower()} » (possible : {", ".join(device.actions()) or "rien"}).'
        if autonomy is None or not hasattr(autonomy, 'handle_device'):
            return 'Les commandes passent par l\'activité de NEXUS, absente ici : utiliser l\'appli, ou nexus maison commander sur le PC.'
        result = autonomy.handle_device(device.entity_id, action, value, source=f'demande : {text[:120]}')
    except MaisonError as exc:
        return f'Maison : {exc}'
    if result is None:
        return 'Les commandes d\'appareils sont désactivées (geste « appareil » réglé sur « jamais »).'
    if result['etat'] == 'propose':
        return (f'Je te le propose : {result["resume"]}. Réponds « Oui » dans l\'activité de NEXUS (onglet Maison de l\'appli, '
                f'ou nexus activite valider {result["id"]}). Sans réponse, la proposition est oubliée dans une demi-heure.')
    if result['etat'] == 'fait':
        return result['resume'] + '.'
    return 'Impossible : ' + (result.get('erreur') or 'Home Assistant n\'a pas pu le faire.')


# ------------------------------------------------------------------------------ installation sur le PC
# Home Assistant demande Python 3.14, que Debian 13 n'a pas : il tourne dans son conteneur officiel, à une
# version figée par son empreinte (relue, essayée avec NEXUS), jamais « la dernière ». Podman, sans root.
IMAGE_VERSION = '2026.12.0'
IMAGE = ('docker.io/homeassistant/home-assistant@'
         'sha256:c9919da0a62f34530d1c640e15c4ec145e86360e22c30d6c55fb59304824f6b6')   # amd64 et arm64
UNIT_NAME = 'home-assistant'
PORT = 8123


def quadlet(config_dir: Path, *, timezone: str = 'Europe/Paris', devices: list[str] | None = None) -> str:
    """Le fichier qui décrit le conteneur à systemd (Podman « quadlet »), sous le compte de la personne."""
    lines = ['# Écrit par NEXUS (nexus maison installer). Home Assistant, version figée : ' + IMAGE_VERSION,
             '[Unit]', 'Description=Home Assistant (branché à NEXUS)', 'After=network-online.target',
             'Wants=network-online.target', '',
             '[Container]', f'Image={IMAGE}', f'ContainerName={UNIT_NAME}',
             # Le réseau de la maison tel quel : Home Assistant y découvre les appareils (mDNS, SSDP).
             'Network=host', f'Volume={config_dir}:/config:Z', f'Environment=TZ={timezone}',
             'NoNewPrivileges=true',
             # Une clé Zigbee ou Z-Wave est dans le groupe « dialout » : le conteneur garde ce droit, pas plus.
             'PodmanArgs=--group-add keep-groups']
    lines += [f'AddDevice={device}' for device in devices or []]
    lines += ['', '[Service]', 'Restart=always', 'RestartSec=10', 'TimeoutStartSec=900', '',
              '[Install]', 'WantedBy=default.target', '']
    return '\n'.join(lines)


def usb_radios(root: Path = Path('/dev/serial/by-id')) -> list[str]:
    """Les clés radio domotiques branchées (Zigbee, Z-Wave, Thread), par leur nom stable."""
    try:
        names = sorted(p for p in root.iterdir())
    except OSError:
        return []
    wanted = re.compile(r'zigbee|zwave|z-wave|conbee|sonoff|skyconnect|zbt|cc2652|efr32|silicon_labs|nabu|texas_instruments',
                        re.I)
    return [str(p) for p in names if wanted.search(p.name)]


@dataclass
class Installer:
    """Pose Home Assistant en conteneur, le démarre, puis le branche à NEXUS (compte propriétaire et clé)."""
    maison: Maison
    config_dir: Path                   # les données de Home Assistant (sauvegardées avec celles de NEXUS)
    units_dir: Path                    # ~/.config/containers/systemd
    run: Callable[[list[str]], tuple[int, str]]
    timezone: str = 'Europe/Paris'

    def missing(self) -> str | None:
        code, _out = self.run(['podman', '--version'])
        if code != 0:
            return 'Podman manque : sudo apt install podman'
        return None

    def write(self, devices: list[str] | None = None) -> Path:
        self.config_dir.mkdir(parents=True, exist_ok=True)
        self.units_dir.mkdir(parents=True, exist_ok=True)
        path = self.units_dir / f'{UNIT_NAME}.container'
        path.write_text(quadlet(self.config_dir, timezone=self.timezone, devices=devices), encoding='utf-8')
        return path

    def start(self) -> str | None:
        for argv in (['systemctl', '--user', 'daemon-reload'], ['systemctl', '--user', 'restart', f'{UNIT_NAME}.service']):
            code, out = self.run(argv)
            if code != 0:
                return f'{" ".join(argv)} : {out.strip()[-300:]}'
        return None

    def wait(self, url: str, seconds: float = 900, sleep: Callable[[float], None] | None = None) -> list | None:
        """Attend que Home Assistant réponde (le premier démarrage télécharge et prépare : plusieurs minutes)."""
        import time
        sleep = sleep or time.sleep
        waited = 0.0
        while waited <= seconds:
            try:
                status, data = self.maison._opener('GET', url + '/api/onboarding', None, {})
                if status == 200 and isinstance(data, list):
                    return data
            except MaisonError:
                pass
            sleep(5)
            waited += 5
        return None

    def connect(self, url: str, owner: str, username: str) -> tuple[str, str | None]:
        """Branche NEXUS sur le Home Assistant qui vient de démarrer. Renvoie (message, mot de passe créé ou None)."""
        steps = self.wait(url)
        if steps is None:
            raise MaisonError('Home Assistant ne répond pas après quinze minutes : journalctl --user -u home-assistant')
        if any(s.get('step') == 'user' and s.get('done') for s in steps if isinstance(s, dict)):
            return ('Ce Home Assistant a déjà un propriétaire. Dans son profil (Sécurité → Jetons d\'accès longue durée), '
                    f'créer un jeton nommé NEXUS, puis : nexus maison brancher {url}'), None
        password = secrets.token_urlsafe(12)
        key = self.maison.onboard(url, owner, username, password)
        self.maison.connect(url, key)
        return 'NEXUS est branché à Home Assistant.', password
