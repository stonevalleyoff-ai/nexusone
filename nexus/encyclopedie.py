"""Encyclopédie hors ligne : Wikipédia sur le disque, sans Internet.

Un petit modèle connaît mal les faits et les invente avec aplomb. Ici le code cherche les pages, choisit les passages,
et le modèle ne fait que répondre d'après eux ; la page d'où vient la réponse est toujours donnée. Si les pages ne
disent rien, NEXUS le dit.

Les livres sont des fichiers .zim du projet Kiwix. Ils sont lus par nexus/encyclopedie_lecteur.py, dans un processus
à part, avec la bibliothèque du système (sudo apt install python3-libzim). Rien ne sort du PC, sauf le téléchargement
du livre, une fois, quand on le demande.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
from typing import Any, Callable
from urllib import error, parse, request

from .router import normalize

READER = Path(__file__).with_name('encyclopedie_lecteur.py')
PYTHON = '/usr/bin/python3'
MIRROR = 'https://ftp.fau.de/kiwix/zim/'                # miroir officiel de Kiwix, plus rapide que le serveur principal
SUMS = 'https://download.kiwix.org/zim/'                # les empreintes, prises à la source et pas sur le miroir
HOSTS = {'ftp.fau.de', 'download.kiwix.org'}
# Livres proposés : chemin, taille exacte et empreinte relevées et vérifiées une fois ; un fichier différent est refusé.
BOOKS: dict[str, dict[str, Any]] = {
    'essentiel': {'titre': 'Wikipédia, l\'essentiel (débuts d\'articles des sujets les plus lus)', 'fichier': 'wikipedia/wikipedia_fr_top_mini_2026-10.zim',
                  'octets': 153149709, 'sha256': 'a594af26ade685ada0ee8f954ec0c3f15af80afd3e2b5effe982380ffdd6afd6'},
    'wikipedia': {'titre': 'Wikipédia, toutes les pages (débuts d\'articles et encadrés)', 'fichier': 'wikipedia/wikipedia_fr_all_mini_2026-11.zim',
                  'octets': 5669741696, 'sha256': 'd8532260004875b298617509bc1f08ce89b6f635fdef028fa748553db5a69e11'},
    'wikipedia-complet': {'titre': 'Wikipédia, toutes les pages en entier, sans images', 'fichier': 'wikipedia/wikipedia_fr_all_nopic_2026-05.zim',
                          'octets': 12912822846, 'sha256': 'c7c70f2af718455c3ff8a084c95395622d4c137c7fb0cf4f6bf122f362152b0c'},
}
WIKIPEDIAS = ('wikipedia-complet', 'wikipedia', 'essentiel')      # du plus riche au plus léger : un seul est consulté

STOP = set("""a ai ait alors apres as au aussi autre aux avait avant avec avoir bien c ca ce cela celle celui ces cet cette chez combien
comme comment d dans de depuis des deux dis dit donc donne du elle elles en encore entre es est et etaient etait ete etre eu explique
faire fait faut il ils j je jusqu l la le les leur leurs lui m ma mais me mes moi mon n ne ni nom nomme non nos notre nous on ont ou
par parle pas peu peut peux plus pour pourquoi pouvez pouvais qu quand que quel quelle quelles quels qui quoi raconte s sa sais sait sans se
selon sera ses si son sont sous sur t ta te tes toi ton toujours tout toute tous tres tu un une veut vers vos votre vous y
wikipedia encyclopedie cherche recherche regarde trouve ouvre consulte appelle appelait appellent stp plait merci nexus bonjour salut
situe trouve trouvent situee signifie definition definis""".split())
# Mots de la question qui disent ce qu'on veut savoir : utiles pour choisir le passage, pas pour trouver la page.
ASPECTS = {'hauteur', 'altitude', 'longueur', 'largeur', 'superficie', 'surface', 'population', 'habitants', 'capitale', 'date', 'annee', 'age',
           'auteur', 'inventeur', 'invente', 'inventa', 'decouvert', 'decouvreur', 'ecrit', 'realise', 'realisateur', 'peint', 'construit', 'construite',
           'fonde', 'fondateur', 'mort', 'morte', 'ne', 'nee', 'naissance', 'mesure', 'pese', 'poids', 'masse', 'taille', 'prix', 'role', 'origine',
           'vitesse', 'temperature', 'chef', 'lieu', 'prefecture', 'bout', 'bouillir', 'fond', 'fondre', 'distance', 'profondeur', 'duree', 'nombre', 'monnaie', 'langue', 'president', 'pays', 'ville', 'region',
           'departement', 'symbole', 'formule', 'haut', 'haute', 'long', 'longue', 'grand', 'grande', 'siecle', 'epoque', 'debut', 'fin', 'commence',
           'termine', 'fini', 'sert', 'servir', 'fonctionne', 'marche', 'difference', 'cause', 'causes', 'consequences', 'histoire', 'signe'}
# Ce qu'on cherche et les mots par lesquels une page y répond.
SYNONYMS = {'haut': 'hauteur altitude culmine metres', 'hauteur': 'hauteur altitude culmine metres', 'altitude': 'altitude hauteur culmine metres', 'haute': 'hauteur altitude culmine metres', 'mesure': 'hauteur longueur taille metres',
            'habitants': 'population habitants', 'population': 'population habitants', 'invente': 'inventeur invention inventee invente brevet cree',
            'inventa': 'inventeur invention inventee invente', 'inventeur': 'inventeur invente invention inventee', 'decouvert': 'decouverte decouvreur decouvre isole',
            'ecrit': 'auteur ecrivain roman publie ecrit', 'auteur': 'auteur ecrivain ecrit', 'peint': 'peintre artiste peint realise', 'mort': 'mort meurt deces decede',
            'morte': 'mort meurt deces decede', 'ne': 'naissance ne', 'nee': 'naissance nee', 'long': 'longueur kilometres', 'longue': 'longueur kilometres',
            'construit': 'construction construit construite', 'construite': 'construction construit construite', 'fonde': 'fondation fondee fonde fondateur creation',
            'realise': 'realisateur realise', 'annee': 'date annee', 'pese': 'masse poids kilogrammes', 'grand': 'superficie taille diametre',
            'grande': 'superficie taille diametre', 'commence': 'debut date commence', 'debut': 'date debut', 'fini': 'fin date', 'termine': 'fin date',
            'monnaie': 'monnaie devise', 'chef': 'prefecture chef lieu', 'prefecture': 'prefecture chef lieu', 'bout': 'ebullition', 'bouillir': 'ebullition', 'fond': 'fusion', 'fondre': 'fusion', 'capitale': 'capitale', 'sert': 'utilise permet destine', 'langue': 'langue officielle', 'chaud': 'temperature'}

ASKED = re.compile(r"\b(?:sur |dans |d apres |selon |consulte |ouvre |regarde |que dit |avec )?(?:l |le |la |une? )?(?:encyclopedie|wikipedia|wiki)\b")
FACT = re.compile(
    r"^(?:et |dis moi |sais tu |tu sais |est ce que tu sais |nexus |peux tu me dire |au fait )*(?:"
    r"c est quoi |qu est ce (?:que |qu )|qui (?:est|etait|a|sont|etaient|fut) |que veut dire |que signifie |quelle? (?:est|etait|fut|sont) |"
    r"quels? (?:est|etait|fut|sont) |(?:en|a) quel(?:le)? \w+ |de quel(?:le)? \w+ |dans quel(?:le)? \w+ |quel(?:le)?s? \w+ |quand |ou (?:est|se|sont) |combien |"
    r"a quoi (?:sert|servent) |de quoi |d ou vient |pourquoi (?:le |la |les |l |un |une )|comment (?:fonctionne|marche|se forme|s appelle|est ne)|"
    r"parle moi d|explique moi (?:ce qu est |l |la |le |les )|definition d)")
# La question porte sur la personne, son PC, sa maison ou le moment présent : pas une question d'encyclopédie.
PERSONAL = re.compile(
    r"\b(?:mon|ma|mes|moi meme|j ai|j|je|me|nous|nos|notre|mienne?s?|ton|ta|tes|t|es tu|as tu|peux tu|vous|votre|cet ordinateur|ce pc|le pc|cette machine|"
    r"ici|chez nous|aujourd hui|demain|hier|ce soir|ce matin|cette semaine|ce mois|cette annee|maintenant|en ce moment|actuellement|meteo|"
    r"heure est il|temps fait|jour sommes|jour est on|date est on|courriels?|mails?|factures?|rendez vous|agenda|taches?|rappels?|fichiers?|documents?|"
    r"processeur|memoire vive|ram|disque dur|service|services|mise a jour|mises a jour|temperature du|salon|cuisine|chambre|garage|"
    r"faut il|dois|devrais|conseilles?|preferes?|penses?|recettes?|meilleure?s?)\b")


@dataclass
class Passage:
    text: str
    page: str
    book: str
    score: float = 0.0


@dataclass
class Found:
    question: str
    passages: list[Passage] = field(default_factory=list)

    def excerpts(self) -> str:
        blocks: dict[str, list[str]] = {}
        for passage in self.passages:
            blocks.setdefault(passage.page, []).append(passage.text)
        return '\n\n'.join(f'Page « {page} » :\n' + '\n'.join(texts) for page, texts in blocks.items())

    def sources(self, answer: str) -> list[str]:
        """Les pages qui écrivent ce que dit la réponse ; à défaut, la première des extraits."""
        wanted = {w for w in re.findall(r'\w{3,}', normalize(answer)) if w not in STOP} - set(re.findall(r'\w{3,}', normalize(self.question)))
        numbers = set(re.findall(r'\d+', re.sub(r'(?<=\d)[\s\u202f\u00a0.](?=\d{3}\b)', '', answer)))
        scores: dict[str, float] = {}
        for passage in self.passages:
            text = normalize(passage.text)
            words = set(re.findall(r'\w{3,}', text))
            digits = set(re.findall(r'\d+', re.sub(r'(?<=\d)[\s\u202f\u00a0.](?=\d{3}\b)', '', passage.text)))
            label = f'{passage.book}, « {passage.page} »'
            scores[label] = max(scores.get(label, 0.0), len(wanted & words) + 2 * len(numbers & digits))
        best = sorted(scores, key=lambda label: -scores[label])
        return best[:1] if best else []


def follows(question: str, previous: str) -> bool:
    """« Et sa superficie ? », « quand est-il mort ? » après une question sur la Corse ou Victor Hugo : le sujet est au-dessus."""
    text = ' '.join(re.sub(r'[^\w\s]', ' ', normalize(question)).split())
    return (bool(previous) and len(question) < 120 and not PERSONAL.search(text) and wants(previous) is not None
            and not [t for t in _terms(question) if t not in ASPECTS]
            and bool(re.search(r'\b(?:son|sa|ses|il|elle|ils|elles|lui|y|en)\b', text)) and bool(_terms(question)))


def wants(question: str) -> str | None:
    """« explicite » si on nomme l'encyclopédie, « fait » pour une question de culture générale, None sinon."""
    text = ' '.join(re.sub(r'[^\w\s]', ' ', normalize(question)).split())
    if len(question) > 300:
        return None
    if ASKED.search(text) and (FACT.search(text) or re.search(r'\b(?:cherche|recherche|regarde|que dit|d apres|selon|consulte|parle|resume)\w*\b', text)):
        return 'explicite'
    if FACT.search(text + ' ') and not PERSONAL.search(text) and [t for t in _terms(question) if t not in ASPECTS]:
        return 'fait'
    return None


def _terms(question: str) -> list[str]:
    return [w for w in re.findall(r"[\w]+", normalize(question)) if w not in STOP and (len(w) > 1 or w.isdigit())]


def subjects(question: str) -> tuple[list[str], list[str]]:
    """(titres de page possibles, requêtes en texte intégral), du plus précis au plus large."""
    clean = re.sub(r"\s+", ' ', re.sub(r"[?!.,;:«»\"()]+", ' ', question.replace('’', "'"))).strip()
    clean = re.sub(r"(?i)\b(?:sur|dans|d'après|selon|que dit|cherche|recherche|regarde|consulte|ouvre)\s+(?:l'|le |la )?(?:encyclop[ée]die|wikip[ée]dia|wiki)\b", ' ', clean)
    clean = re.sub(r"(?i)\b(?:encyclop[ée]die|wikip[ée]dia)\b", ' ', clean)
    words = re.findall(r"[\w'-]+", clean)
    # Les groupes de mots pleins de la question, avec les petits mots qui les relient : « capitale de l'Italie »,
    # « bataille de Marignan ». Le dernier groupe porte presque toujours le sujet.
    tokens = [(piece, normalize(piece).strip()) for word in words for piece in _pieces(word)]
    links = {'de', 'du', 'des', 'd', 'l', 'la', 'le', 'les', 'a', 'au', 'aux', 'en', 'et', 'sur', 'un', 'une', 'the', 'of', 'sous'}
    groups, current = [], []
    for raw, plain in tokens:
        full = plain not in STOP and plain
        if full or (current and plain in links):
            current.append((raw, plain))
        elif current:
            groups.append(current)
            current = []
    if current:
        groups.append(current)
    titles: list[str] = []

    def add(piece: list[tuple[str, str]]) -> None:
        while piece and piece[-1][1] in links:
            piece = piece[:-1]
        while piece and piece[0][1] in links:
            piece = piece[1:]
        if piece and any(p not in ASPECTS and p not in links for _r, p in piece):
            title = re.sub(r"(?<=')\s", '', ' '.join(r for r, _p in piece))
            if title not in titles:
                titles.append(title)
    for group in reversed(groups):
        add(group)
        for index, (_raw, plain) in enumerate(group):     # « hauteur de la tour Eiffel » → « tour Eiffel »
            if plain in ASPECTS or plain in links:
                rest = group[index + 1:]
                if rest and (plain in ASPECTS or all(p in ASPECTS or p in links for _r, p in group[:index])):
                    add(rest)
        for index in range(len(group) - 1, 0, -1):         # « température bout l'éthanol » → « éthanol »
            if group[index][1] not in links and group[index][1] not in ASPECTS and group[index - 1][1] in links:
                add(group[index:])
    terms = _terms(clean)
    subject = [t for t in terms if t not in ASPECTS]
    queries = [' '.join(terms)]
    if subject and subject != terms:
        queries.append(' '.join(subject))
    for title in list(titles):                             # pluriel → singulier : « les volcans » → « volcan »
        single = ' '.join(w[:-1] if len(w) > 3 and w[-1] in 'sx' else w for w in title.split())
        if single != title and single not in titles:
            titles.append(single)
    return titles[:8], [q for q in dict.fromkeys(queries) if q]


def _pieces(word: str) -> list[str]:
    match = re.fullmatch(r"([A-Za-zÀ-ÿ]{1,2}|[Qq]u|[Jj]usqu|[Ll]orsqu)'(.+)", word)
    return [match[1] + "'", match[2]] if match else [word]


def _stem(word: str) -> str:
    return word[:-1] if len(word) > 4 and word[-1] in 'sx' else word


EXPLAIN = re.compile(r"\b(?:c est quoi|qu est ce|explique|parle moi|comment|pourquoi|que veut dire|que signifie|a quoi|difference|histoire|resume|definition|"
                     r"qui (?:est|etait|sont|etaient|fut))\b")


def precise(question: str) -> bool:
    """La question attend un nom, une date ou un nombre, pas une explication."""
    return not EXPLAIN.search(normalize(question))


def _list_of_namesakes(page: dict[str, Any]) -> bool:
    """« Cantal est un nom porté par : … » : une page d'aiguillage, sans source, où une erreur passe inaperçue."""
    first = page['paragraphes'][0][1] if page['paragraphes'] else ''
    return first.rstrip().endswith(':') and len(first) < 220 and not page['faits']


def _focus(question: str, pages: list[dict[str, Any]], looked: set[str]) -> list[dict[str, Any]]:
    """Les pages d'homonymie s'en vont ; si la page qui porte exactement le nom demandé en parle, ses homonymes entre
    parenthèses aussi (« Tour Eiffel (Delaunay) »). Si elle n'en parle pas, ils restent : « Germinal » est un mois,
    « Germinal (roman) » a un auteur."""
    pages = [p for p in pages if '(homonymie)' not in p['titre'] and not _list_of_namesakes(p)] or pages
    names = {normalize(t) for t in subjects(question)[0]}

    def speaks(page: dict[str, Any]) -> bool:
        body = {_stem(w) for text in [*page['faits'], *(t for _s, t in page['paragraphes'])] for w in re.findall(r'\w+', normalize(text))}
        return not looked or bool(body & looked)
    if any(normalize(p['titre']) in names and speaks(p) for p in pages):
        asked = set(_terms(question))
        pages = [p for p in pages if '(' not in p['titre'] or set(_terms(p['titre'].partition('(')[2])) & asked]
    return pages


def choose(question: str, pages: list[dict[str, Any]], budget: int = 3600) -> list[Passage]:
    """Les passages qui parlent de ce qu'on demande, dans la limite de ce que le modèle peut lire."""
    terms = {_stem(t) for t in _terms(question)}
    aspects = {t for t in _terms(question) if t in ASPECTS}
    looked = {_stem(s) for a in aspects for s in SYNONYMS.get(a, a).split()} | {_stem(a) for a in aspects}
    if re.search(r'\b(?:quand|en quelle annee|date)\b', normalize(question)):
        looked |= {'date', 'annee', 'debut'}
    candidates: list[tuple[float, int, Passage]] = []
    counts: dict[str, int] = {}
    prepared = []
    pages = _focus(question, pages, looked)
    for rank, page in enumerate(pages):
        rows = [(-1, line) for line in page['faits']] + [(i, text) for i, (_section, text) in enumerate(page['paragraphes'])]
        for position, text in rows:
            words = {_stem(w) for w in re.findall(r'\w+', normalize(text))}
            prepared.append((rank, page, position, text, words))
            for w in words & (terms | looked):
                counts[w] = counts.get(w, 0) + 1
    total = len(prepared) or 1
    for rank, page, position, text, words in prepared:
        title = {_stem(w) for w in re.findall(r'\w+', normalize(page['titre']))}
        weight = lambda w: math.log(1 + total / (1 + counts.get(w, 0)))          # un mot rare compte plus
        score = sum(weight(w) for w in words & terms) + 1.4 * sum(weight(w) for w in words & looked)
        subject = {t for t in terms if t not in ASPECTS}
        score += 2.5 * len(title & subject) / max(1, len(title | subject)) * 2
        score += 2.0 if position == 0 else 0.6 if position in (1, 2) else 0
        score -= 0.35 * rank
        if position == -1:                                  # l'encadré de la page : la ligne demandée, et elle seule
            score += 3.0 if words & looked else -3.0
        candidates.append((score, rank * 1000 + position, Passage(text, page['titre'], page['livre'], score)))
    chosen, size = [], 0
    for score, order, passage in sorted(candidates, key=lambda c: -c[0]):
        if score <= 1.0 or len(chosen) >= 12 or (chosen and score < 0.35 * chosen[0][1].score):
            break                                           # le reste est loin derrière : il ferait broder le modèle
        text = passage.text if len(passage.text) <= 1400 else passage.text[:1400].rsplit(' ', 1)[0] + '…'
        if size + len(text) > budget:
            continue
        size += len(text)
        chosen.append((order, Passage(text, passage.page, passage.book, score)))
    return [passage for _order, passage in sorted(chosen, key=lambda c: c[0])]


def unknown_names(answer: str, excerpts: str, question: str) -> list[str]:
    """Les noms propres de la réponse que les pages n'écrivent pas : un petit modèle recopie parfois « Auriac » pour « Aurillac »."""
    known = set(re.findall(r'\w+', normalize(excerpts + ' ' + question)))
    found = []
    for sentence in re.split(r'(?<=[.!?:])\s+|\n+', answer):
        words = re.findall(r"[A-Za-zÀ-ÿŒœ]+", sentence)
        for index, word in enumerate(words):
            plain = normalize(word)
            if len(word) > 3 and word[0].isupper() and plain not in known and _stem(plain) not in {_stem(k) for k in known}:
                if (index > 0 or len(words) <= 3) and word not in found:       # en tête de phrase, la majuscule ne dit rien
                    found.append(word)
    return found


class EncyclopedieError(Exception):
    pass


class _Gone(Exception):
    """Cette édition n'est plus sur le serveur."""


def size(octets: float) -> str:
    return f'{octets / 1e9:.1f} Go'.replace('.', ',') if octets >= 1e9 else f'{octets / 1e6:.0f} Mo'


def latest(path: str, opener: Callable[..., Any] = request.urlopen) -> dict[str, Any] | None:
    """La dernière édition d'un livre sur le miroir, avec l'empreinte publiée par Kiwix."""
    folder, _sep, name = path.rpartition('/')
    stem = re.sub(r'_\d{4}-\d\d\.zim$', '', name)

    def get(url: str, method: str = 'GET') -> Any:
        return opener(request.Request(url, headers={'User-Agent': 'telechargement-livre'}, method=method), timeout=60)
    try:
        with get(f'{MIRROR}{folder}/') as response:
            listing = response.read(4_000_000).decode('utf-8', 'replace')
        found = sorted(set(re.findall(re.escape(stem) + r'_\d{4}-\d\d\.zim', listing)))
        if not found:
            return None
        chosen = f'{folder}/{found[-1]}'
        with get(f'{SUMS}{chosen}.sha256') as response:
            digest = response.read(200).decode('ascii', 'replace').split()[0].lower()
        with get(MIRROR + chosen, 'HEAD') as response:
            octets = int(response.headers['Content-Length'])
    except (OSError, ValueError, IndexError, TypeError):
        return None
    return {'fichier': chosen, 'sha256': digest, 'octets': octets} if re.fullmatch(r'[0-9a-f]{64}', digest) else None


Run = Callable[[dict[str, Any]], Any]


class Encyclopedie:
    def __init__(self, folder: Path, run: Run | None = None, python: str = PYTHON, shared: Path = Path('/opt/nexus/encyclopedies')):
        self.folder, self._run, self.python, self.shared = Path(folder), run, python, Path(shared)
        self._known: dict[str, dict[str, Any]] = {}

    # -- livres -------------------------------------------------------------------------------
    def files(self) -> list[Path]:
        found: dict[str, Path] = {}
        for folder in (self.shared, self.folder):          # le livre livré avec la clé Live, puis ceux de la personne
            try:
                found.update({p.name: p for p in folder.glob('*.zim') if p.is_file()})
            except OSError:
                continue
        return [found[name] for name in sorted(found)]

    def remove(self, name: str) -> str:
        """Supprime un livre téléchargé (il se retélécharge) ; celui du système reste."""
        target = self.folder / Path(name).name
        if target.suffix != '.zim' or not target.is_file():
            raise EncyclopedieError(f'« {name} » n\'est pas un livre téléchargé')
        target.unlink()
        return target.name

    def _read(self, asked: dict[str, Any], timeout: int = 40) -> Any:
        if self._run is not None:
            return self._run(asked)
        try:
            done = subprocess.run([self.python, '-I', str(READER)], input=json.dumps(asked).encode(), capture_output=True,
                                  timeout=timeout, check=False, env={'PATH': '/usr/bin:/bin', 'LANG': 'C.UTF-8'})
        except (OSError, subprocess.SubprocessError) as exc:
            raise EncyclopedieError(f'lecture impossible ({type(exc).__name__})') from exc
        if done.returncode != 0:
            text = done.stderr.decode('utf-8', 'replace')
            if 'libzim' in text and 'ModuleNotFoundError' in text:
                raise EncyclopedieError('il manque la bibliothèque de lecture : sudo apt install python3-libzim')
            raise EncyclopedieError('livre illisible : ' + (text.strip().splitlines() or ['?'])[-1][:150])
        try:
            return json.loads(done.stdout)
        except ValueError as exc:
            raise EncyclopedieError('réponse illisible du lecteur') from exc

    def describe(self, path: Path) -> dict[str, Any]:
        key = f'{path}:{path.stat().st_mtime_ns}'
        if key not in self._known:
            self._known[key] = self._read({'action': 'decrire', 'livre': str(path)})
        return self._known[key]

    def available(self) -> bool:
        return bool(self.files())

    def books(self) -> list[dict[str, Any]]:
        found = []
        for path in self.files():
            try:
                found.append({**self.describe(path), 'fichier': path.name, 'octets': path.stat().st_size})
            except (EncyclopedieError, OSError) as exc:
                found.append({'titre': path.name, 'fichier': path.name, 'erreur': str(exc)})
        return found

    # -- téléchargement -----------------------------------------------------------------------
    def install(self, name: str, say: Callable[[str], None] = print, opener: Callable[..., Any] = request.urlopen) -> Path:
        """Télécharge un livre, en reprenant là où un essai précédent s'est arrêté ; refusé si l'empreinte diffère."""
        book = BOOKS.get(name)
        if book is None:
            raise EncyclopedieError('livre inconnu ; au choix : ' + ', '.join(BOOKS))
        try:
            return self._fetch(book, say, opener)
        except _Gone:                                     # le miroir ne garde que les deux dernières éditions
            newer = latest(book['fichier'], opener)
            if newer is None:
                raise EncyclopedieError('cette édition n\'est plus proposée et je n\'en trouve pas de plus récente') from None
            say(f'Édition plus récente : {Path(newer["fichier"]).name}')
            return self._fetch({**book, **newer}, say, opener)

    def _fetch(self, book: dict[str, Any], say: Callable[[str], None], opener: Callable[..., Any]) -> Path:
        target = self.folder / Path(book['fichier']).name
        if target.is_file() and target.stat().st_size == book['octets']:
            say(f'{target.name} est déjà là.')
            return target
        self.folder.mkdir(parents=True, exist_ok=True, mode=0o700)
        partial = target.with_name(target.name + '.partiel')
        done = partial.stat().st_size if partial.is_file() else 0
        if done > book['octets']:
            partial.unlink()
            done = 0
        free = shutil.disk_usage(self.folder).free
        if free < book['octets'] - done + (1 << 30):
            raise EncyclopedieError(f'pas assez de place : il faut {size(book["octets"] - done)} et 1 Go de marge, il reste {size(free)}')
        if done < book['octets']:
            say(f'{book["titre"]} : {size(book["octets"])}' + (f', reprise à {size(done)}' if done else ''))
            asked = request.Request(MIRROR + book['fichier'], headers={'User-Agent': 'telechargement-livre', 'Range': f'bytes={done}-'})
            try:
                with opener(asked, timeout=60) as response:
                    if parse.urlsplit(response.geturl()).hostname not in HOSTS:
                        raise EncyclopedieError('adresse inattendue, téléchargement refusé')
                    if response.status != 206:            # le serveur renvoie tout depuis le début
                        done = 0
                    with partial.open('ab' if done else 'wb') as out:
                        step = done
                        while block := response.read(1 << 20):
                            out.write(block)
                            done += len(block)
                            if done > book['octets']:
                                raise EncyclopedieError('le fichier est plus gros qu\'annoncé, refusé')
                            if done - step >= max(book['octets'] // 10, 50_000_000):
                                step = done
                                say(f'  {100 * done // book["octets"]} %')
            except error.HTTPError as exc:
                if exc.code in (404, 410):
                    raise _Gone from exc
                raise EncyclopedieError(f'le serveur répond {exc.code}') from exc
            except OSError as exc:
                raise EncyclopedieError(f'téléchargement interrompu à {size(done)} ({type(exc).__name__}) ; relance la même '
                                        'commande, il reprendra là') from exc
        if done != book['octets']:
            raise EncyclopedieError(f'téléchargement interrompu à {size(done)} ; relance la même commande, il reprendra là')
        say('Vérification…')
        sha = hashlib.sha256()
        with partial.open('rb') as handle:
            while block := handle.read(1 << 22):
                sha.update(block)
        if sha.hexdigest() != book['sha256']:
            partial.unlink()
            raise EncyclopedieError('le fichier n\'a pas l\'empreinte attendue, il a été effacé')
        os.replace(partial, target)
        return target

    def consulted(self) -> list[Path]:
        """Un seul Wikipédia, le plus riche, et les autres livres .zim que tu as déposés dans le dossier."""
        files, chosen, known = self.files(), [], []
        for name in WIKIPEDIAS:
            stem = re.sub(r'_\d{4}-\d\d$', '', Path(BOOKS[name]['fichier']).stem)
            editions = [p for p in files if p.stem.startswith(stem)]
            known += editions
            chosen = chosen or editions[-1:]
        return chosen + [p for p in files if p not in known]

    # -- recherche ----------------------------------------------------------------------------
    def lookup(self, question: str, budget: int = 3600, previous: str = '') -> Found:
        """`previous` : la question d'avant, quand celle-ci n'a pas de sujet à elle (voir follows)."""
        titles, queries = subjects(question)
        if previous:
            question = f'{question} {(subjects(previous)[0] or [""])[-1]}'
            titles, queries = subjects(previous)
        if not titles and not queries:
            return Found(question)
        pages, problem = [], None
        for path in self.consulted():
            try:
                name = str(self.describe(path).get('titre') or path.stem)
                for page in self._read({'action': 'chercher', 'livre': str(path), 'titres': titles, 'requetes': queries, 'nombre': 5, 'taille': 30000}):
                    pages.append({**page, 'livre': name})
            except EncyclopedieError as exc:
                problem = exc
        if not pages and problem is not None:
            raise problem
        return Found(question, choose(question, pages, budget))
