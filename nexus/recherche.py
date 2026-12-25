"""Recherche sur Internet, seulement quand on la demande (« cherche sur internet… »).

NEXUS reste une IA locale : rien ne part de lui-même. Quand la personne le demande, le code (jamais le modèle) envoie sa
phrase, et elle seule, à SearXNG, un moteur libre installé sur ce PC, qui interroge des moteurs publics sans compte ni
cookie. Ces moteurs voient donc la phrase et l'adresse Internet de la maison : ce n'est pas anonyme, et c'est dit.

Le code lit ensuite deux ou trois pages et n'en garde que le texte. Une page peut contenir n'importe quoi, y compris
de faux ordres pour l'IA : pendant cette réponse le modèle n'a aucun outil, et les adresses de la maison sont refusées.
"""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from datetime import date
from html.parser import HTMLParser
import http.client
import ipaddress
import json
from pathlib import Path
import re
import secrets
import ssl
from typing import Any, Callable
from urllib import error, parse as urlparse, request

from .encyclopedie import STOP, Found, Passage
from .router import normalize

PORT = 8899
UNIT_NAME = 'nexus-recherche'
# Version relue et essayée avec NEXUS, figée par son empreinte, jamais « la dernière ».
IMAGE_VERSION = '2026.12.25-9d6818d9a'
IMAGE = 'docker.io/searxng/searxng@sha256:a49d5072fcdf5a5b3e907815e65103e44a155be986a8d92d617a5f6f38b39cf2'
ENGINES = ('duckduckgo', 'bing', 'brave', 'qwant', 'mojeek')      # Google rend des adresses de pistage, inutilisables
AGENT = 'Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0'
MAX_PAGE = 2_000_000
PAGES = 4
Opener = Callable[..., Any]


class RechercheError(Exception):
    """Message lisible par l'utilisateur."""


# ------------------------------------------------------------------------------ la demande
_NET = r"(?:sur|dans|via|avec) (?:l )?(?:internet|le (?:web|net)|google|la toile)|en ligne"
_VERB = r"(?:re)?cherche\w*|regarde\w*|trouve\w*|verifie\w*|renseigne toi|va voir|consulte\w*|jette un oeil|demande\w*"
_POLITE = r"(?:(?:ok |dis |hey )?nexus |s il te plait |stp |est ce que tu peux |tu peux |peux tu |pourrais tu |tu pourrais |je veux que tu |j aimerais que tu )*"
_ASKED = (
    re.compile(rf"^{_POLITE}(?:{_VERB})(?: moi)? (?:{_NET})(?: (?:si|pour savoir|pour|ce que|des infos? sur|des informations sur|a propos de|sur))?\s+(?P<q>.+)$"),
    re.compile(rf"^{_POLITE}(?:{_VERB})(?: moi)? (?P<q>.+?) (?:{_NET})$"),
    re.compile(rf"^{_POLITE}(?:{_NET}) (?P<q>.+)$"),
    re.compile(r"^(?:fais |fais moi |lance )?(?:une )?recherche (?:internet|web|google|en ligne|sur (?:internet|le web|google))(?: (?:sur|pour|a propos de|de))?\s+(?P<q>.+)$"),
    re.compile(rf"^(?P<q>(?:quel|qui|quand|combien|comment|pourquoi|ou |est ce|que |qu ).+?) (?:{_NET})$"),
)
_NOT = re.compile(r"\b(?:fichiers?|documents?|pdf|dossier|mails?|connexion|debit|vitesse d internet|paiement|payer|commande|acheter en ligne|vendre)\b")


def wants(question: str) -> str | None:
    """La phrase à chercher (« cherche sur internet le prix du timbre » → « le prix du timbre »), ou None."""
    original = ' '.join(re.sub(r"[^\w\s%€$.,+-]", ' ', question).split()).strip(' .,')
    folded = normalize(original)
    if len(original) > 300 or len(folded) != len(original) or _NOT.search(folded):
        return None
    plain = re.sub(r'[^\w\s%€$+]', ' ', folded)            # même longueur : les positions restent valables
    for pattern in _ASKED:
        match = pattern.match(plain)
        if match:
            query = re.sub(r'(?i),?\s+(?:regarde|cherche|v[ée]rifie)$', '', original[match.start('q'):match.end('q')]).strip(' .,')
            return query if len(query) > 2 else None
    return None


# ------------------------------------------------------------------------------ lire une page
class _Public:
    """Refuse d'envoyer la demande si le serveur atteint n'est pas sur l'Internet public."""
    def connect(self) -> None:
        super().connect()                                                        # type: ignore[misc]
        peer = ipaddress.ip_address(self.sock.getpeername()[0].split('%')[0])     # type: ignore[attr-defined]
        peer = getattr(peer, 'ipv4_mapped', None) or peer
        if not peer.is_global or peer.is_multicast:
            self.close()                                                         # type: ignore[attr-defined]
            raise OSError('adresse de la maison refusée')


class _Http(_Public, http.client.HTTPConnection):
    pass


class _Https(_Public, http.client.HTTPSConnection):
    pass


class _HttpHandler(request.HTTPHandler):
    def http_open(self, req: request.Request) -> Any:
        return self.do_open(_Http, req)


class _HttpsHandler(request.HTTPSHandler):
    def https_open(self, req: request.Request) -> Any:
        return self.do_open(_Https, req, context=ssl.create_default_context())


def _public_opener() -> Opener:
    # Ni proxy, ni cookie, ni identifiant : une lecture nue. La vérification se refait à chaque redirection.
    return request.build_opener(request.ProxyHandler({}), _HttpHandler, _HttpsHandler).open


_SKIP = {'script', 'style', 'noscript', 'template', 'svg', 'nav', 'footer', 'form', 'button', 'select', 'aside', 'iframe', 'dialog'}
_BLOCK = {'p', 'li', 'h1', 'h2', 'h3', 'h4', 'td', 'th', 'tr', 'div', 'section', 'article', 'br', 'dt', 'dd', 'blockquote', 'figcaption', 'main', 'table', 'ul', 'ol'}


class _Text(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.lines: list[str] = []
        self.title, self._in_title = '', False
        self._skipped: list[str] = []
        self._buffer: list[str] = []

    def _flush(self) -> None:
        line = ' '.join(''.join(self._buffer).split())
        self._buffer = []
        if line:
            self.lines.append(line)

    def handle_starttag(self, tag: str, attrs: list) -> None:
        if tag in _SKIP or dict(attrs).get('aria-hidden') == 'true' and tag in ('div', 'span', 'section'):
            self._flush()
            self._skipped.append(tag)
        elif self._skipped and tag == self._skipped[-1]:
            self._skipped.append(tag)
        elif tag == 'title':
            self._in_title = True
        elif tag in ('td', 'th'):
            self._buffer.append(' | ' if self._buffer else '')          # une ligne de tableau reste une ligne
        elif tag in _BLOCK:
            self._flush()

    def handle_endtag(self, tag: str) -> None:
        if self._skipped:
            if tag == self._skipped[-1]:
                self._skipped.pop()
        elif tag == 'title':
            self._in_title = False
        elif tag in _BLOCK and tag not in ('td', 'th'):
            self._flush()

    def handle_data(self, data: str) -> None:
        if self._in_title:
            self.title += data
        elif not self._skipped:
            self._buffer.append(data)


def page_text(html: str) -> tuple[str, list[str]]:
    """Titre et lignes utiles d'une page (menus, scripts et formulaires écartés)."""
    parser = _Text()
    try:
        parser.feed(html)
        parser.close()
    except (ValueError, AssertionError):
        pass
    parser._flush()
    seen, lines = set(), []
    for line in parser.lines:
        if len(line) >= 25 and line not in seen or re.search(r'\d', line) and len(line) >= 8 and line not in seen:
            seen.add(line)
            lines.append(line[:700])
    return ' '.join(parser.title.split())[:120], lines[:1500]


# ------------------------------------------------------------------------------ chercher
@dataclass
class Web:
    """SearXNG sur ce PC, et la lecture des pages qu'il indique."""
    config_dir: Path                       # ~/.config/nexus/recherche : settings.yml
    local: Opener | None = None            # pour les tests
    pages: Opener | None = None

    @property
    def settings(self) -> Path:
        return self.config_dir / 'settings.yml'

    def available(self) -> bool:
        return self.settings.is_file()

    def search(self, query: str) -> list[dict[str, str]]:
        """Les résultats (titre, adresse, résumé) ; la phrase de la personne, rien d'autre, sort d'ici."""
        url = f'http://127.0.0.1:{PORT}/search?' + urlparse.urlencode({'q': query[:300], 'format': 'json', 'language': 'fr'})
        opener = self.local or request.build_opener(request.ProxyHandler({})).open
        try:
            with opener(request.Request(url, headers={'Accept': 'application/json'}), timeout=20) as answer:
                data = json.loads(answer.read(4_000_000))
        except (OSError, ValueError, error.URLError) as exc:
            raise RechercheError('le moteur de recherche de ce PC ne répond pas (nexus internet etat)') from exc
        found, hosts = [], {}
        for item in data.get('results') or []:
            address = str(item.get('url') or '')
            host = urlparse.urlsplit(address).hostname or ''
            if not host or not address.startswith(('https://', 'http://')) or hosts.get(host, 0) >= 2:
                continue
            hosts[host] = hosts.get(host, 0) + 1
            found.append({'titre': ' '.join(str(item.get('title') or host).split())[:120], 'adresse': address,
                          'resume': ' '.join(str(item.get('content') or '').split())[:500], 'site': host.removeprefix('www.')})
        if not found and data.get('unresponsive_engines'):
            raise RechercheError('les moteurs de recherche n\'ont pas répondu : réessaie dans quelques minutes')
        return found[:10]

    def read(self, address: str) -> list[str]:
        """Le texte d'une page publique ; [] si elle n'est pas lisible."""
        if urlparse.urlsplit(address).scheme not in ('http', 'https'):
            return []
        opener = self.pages or _public_opener()
        try:
            with opener(request.Request(address, headers={'User-Agent': AGENT, 'Accept': 'text/html', 'Accept-Language': 'fr'}), timeout=8) as answer:
                if 'html' not in str(answer.headers.get('Content-Type') or ''):
                    return []
                raw = answer.read(MAX_PAGE)
                charset = answer.headers.get_content_charset() or 'utf-8'
        except (OSError, ValueError, error.URLError, http.client.HTTPException):
            return []
        try:
            html = raw.decode(charset, 'replace')
        except LookupError:
            html = raw.decode('utf-8', 'replace')
        return page_text(html)[1]

    def lookup(self, question: str, budget: int = 4200) -> 'WebFound':
        """Cherche, lit les premières pages en parallèle, garde les passages qui parlent de la question."""
        results = self.search(question)
        with ThreadPoolExecutor(max_workers=PAGES) as pool:
            texts = list(pool.map(lambda r: self.read(r['adresse']), results[:PAGES]))
        return choose(question, results, texts, budget)


@dataclass
class WebFound(Found):
    """Les passages, et l'adresse de chaque site (la source affichée est cliquable)."""
    links: dict[str, str] | None = None

    def excerpts(self) -> str:
        return super().excerpts().replace('Page « ', 'Site « ')

    def sources(self, answer: str) -> list[str]:
        """Les sites qui disent ce que dit la réponse, deux au plus."""
        best = []
        remaining = list(self.passages)
        for _ in range(2):
            chosen = Found(self.question, remaining).sources(answer)
            if not chosen:
                break
            page = chosen[0].rsplit('« ', 1)[-1].rstrip(' »')
            best.append(f"{page} : {(self.links or {}).get(page, '')}")
            remaining = [p for p in remaining if p.page != page]
        return best


def _stems(text: str) -> set[str]:
    return {w[:6] for w in re.findall(r'\w{2,}', normalize(text)) if w not in STOP}


def choose(question: str, results: list[dict[str, str]], texts: list[list[str]], budget: int) -> WebFound:
    wanted = _stems(question)
    candidates: list[Passage] = []
    links: dict[str, str] = {}
    for rank, result in enumerate(results):
        page = f"{result['titre'][:70]} ({result['site']})"
        links[page] = result['adresse']
        blocks = ([result['resume']] if result['resume'] else []) + (texts[rank] if rank < len(texts) else [])
        for place, text in enumerate(blocks):
            common = len(wanted & _stems(text))
            if place and not common:
                continue
            # Le résumé du moteur d'abord, puis les lignes qui partagent le plus de mots avec la question ; un nombre aide.
            score = common / max(len(wanted), 1) + (0.5 if place == 0 else 0) + (0.15 if re.search(r'\d', text) else 0) - 0.06 * rank - min(len(text), 700) / 7000
            candidates.append(Passage(text, page, 'Internet', score))
    chosen, used, per_page = [], 0, {}
    for passage in sorted(candidates, key=lambda p: -p.score):
        if used + len(passage.text) > budget or per_page.get(passage.page, 0) >= 6 or any(passage.text in c.text for c in chosen):
            continue
        chosen.append(passage)
        used += len(passage.text)
        per_page[passage.page] = per_page.get(passage.page, 0) + 1
    order = {page: i for i, page in enumerate(links)}
    chosen.sort(key=lambda p: order[p.page])
    return WebFound(question, chosen, links)


def today() -> str:
    from .agenda import MONTHS
    now = date.today()
    return f'{now.day} {MONTHS[now.month - 1]} {now.year}'


# ------------------------------------------------------------------------------ installation
def settings_yaml(key: str) -> str:
    lines = ['# Écrit par NEXUS (nexus internet installer).', 'use_default_settings:', '  engines:', f'    keep_only: [{", ".join(ENGINES)}]',
             'general:', '  instance_name: NEXUS', '  enable_metrics: false',
             'search:', '  safe_search: 1', '  default_lang: fr', '  formats: [html, json]',
             'server:', f'  secret_key: "{key}"', '  limiter: false', '  image_proxy: false',
             'outgoing:', '  request_timeout: 6.0', 'engines:']
    for name in ENGINES:
        lines += [f'  - name: {name}', '    disabled: false', '    inactive: false']
    return '\n'.join(lines) + '\n'


def quadlet(config_dir: Path) -> str:
    """Le conteneur, décrit à systemd (Podman), sous le compte de la personne ; joignable de ce PC seulement."""
    return '\n'.join([f'# Écrit par NEXUS (nexus internet installer). SearXNG, version figée : {IMAGE_VERSION}',
                      '[Unit]', 'Description=Recherche Internet de NEXUS (SearXNG)', 'After=network-online.target', 'Wants=network-online.target', '',
                      '[Container]', f'Image={IMAGE}', f'ContainerName={UNIT_NAME}', f'PublishPort=127.0.0.1:{PORT}:8080',
                      'Environment=GRANIAN_HOST=0.0.0.0',             # sans quoi il refuse de démarrer sur un PC sans IPv6
                      f'Volume={config_dir}:/etc/searxng:ro,Z', 'Tmpfs=/var/cache/searxng', 'Tmpfs=/tmp', 'ReadOnly=true',
                      'NoNewPrivileges=true', 'DropCapability=all', '',
                      '[Service]', 'Restart=always', 'RestartSec=10', 'TimeoutStartSec=900', '', '[Install]', 'WantedBy=default.target', ''])


def install(web: Web, units_dir: Path, run: Callable[[list[str]], tuple[int, str]]) -> Path:
    """Écrit la configuration et le service, puis le démarre. Rien n'est envoyé sur Internet à part le téléchargement."""
    if run(['podman', '--version'])[0] != 0:
        raise RechercheError('Podman manque : sudo apt install podman')
    web.config_dir.mkdir(parents=True, exist_ok=True)
    units_dir.mkdir(parents=True, exist_ok=True)
    if not web.settings.exists():
        web.settings.write_text(settings_yaml(secrets.token_hex(24)), encoding='utf-8')
    unit = units_dir / f'{UNIT_NAME}.container'
    unit.write_text(quadlet(web.config_dir), encoding='utf-8')
    for argv in (['systemctl', '--user', 'daemon-reload'], ['systemctl', '--user', 'restart', f'{UNIT_NAME}.service']):
        code, output = run(argv)
        if code != 0:
            raise RechercheError(f'{" ".join(argv)} : {output.strip()[-300:]}')
    return unit


def remove(web: Web, units_dir: Path, run: Callable[[list[str]], tuple[int, str]]) -> None:
    run(['systemctl', '--user', 'stop', f'{UNIT_NAME}.service'])
    (units_dir / f'{UNIT_NAME}.container').unlink(missing_ok=True)
    web.settings.unlink(missing_ok=True)
    run(['systemctl', '--user', 'daemon-reload'])
