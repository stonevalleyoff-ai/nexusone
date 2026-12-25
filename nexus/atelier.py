"""L'atelier : des logiciels libres que NEXUS sait utiliser, par des gestes fermés.

NEXUS ne pilote pas ces logiciels « à la main » : chaque geste est une fonction écrite et vérifiée,
qui lance le programme avec des arguments figés. Le modèle, quand il intervient, ne choisit que le
geste et ses paramètres ; il ne fournit jamais une commande.

- **PDF** (PdfCraft, en ligne de commande) : fusionner, extraire des pages, en retirer, pivoter,
  découper. L'original n'est jamais touché : le résultat est un nouveau fichier, à côté, sous un
  nom qui n'existait pas.
- **Fichiers texte** : en créer un, ajouter des lignes à la fin d'un autre. Dans le dossier de
  documents seulement, en .txt ou .md, jamais par-dessus un fichier existant.
- **Nettoyage** (BleachBit) : une liste courte de nettoyeurs (miniatures, caches des navigateurs,
  corbeille), toujours précédée d'un aperçu, et jamais sans accord : une suppression ne se défait pas.

Ce que NEXUS fait ici passe par son activité (nexus/autonomy.py) : inscrit, annulable quand c'est
possible, avec un niveau par geste. « Annuler » ne supprime rien : le fichier créé part dans le
dossier `annules` des données de NEXUS, et seulement s'il n'a pas été modifié depuis.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tarfile
import tempfile
import unicodedata
import urllib.request
from typing import Any, Callable

from .library import safe_name

Run = Callable[[list[str]], tuple[int, str]]

TEXT_SUFFIXES = ('.txt', '.md')
MAX_TEXT_BYTES = 200_000            # un texte écrit par NEXUS
MAX_APPEND_FILE = 2_000_000         # on n'ajoute pas à un fichier plus gros
MAX_PDF_BYTES = 300_000_000
MAX_PARTS = 200                     # un découpage ne crée pas plus de fichiers
WALK_DEPTH = 6
PDF_TIMEOUT = 300

# PdfCraft : version relue et essayée avec NEXUS, téléchargée à la demande et vérifiée par son empreinte.
PDFCRAFT_VERSION = '0.7.1'
PDFCRAFT_URL = (f'https://github.com/storytold/pdfcraft/releases/download/v{PDFCRAFT_VERSION}/'
                f'pdfcraft-cli-{PDFCRAFT_VERSION}-linux-x86_64.tar.gz')
PDFCRAFT_SHA256 = '1916000d20b1a5252f631e148ffcfed8e5c178e9b5c0cf67da864d2cc33ca00b'
PDFCRAFT_SYSTEM = Path('/opt/nexus/outils/pdfcraft/pdfcraft-cli')      # posé là par l'image Live

# BleachBit propose plus de deux cents nettoyeurs, dont les mots de passe des navigateurs : NEXUS
# n'en connaît que ceux-ci. Tout autre nom est refusé avant même d'appeler le programme.
CLEANERS = {
    'thumbnails.cache': 'miniatures d\'images',
    'firefox.cache': 'cache de Firefox',
    'chromium.cache': 'cache de Chromium',
    'google_chrome.cache': 'cache de Chrome',
    'brave.cache': 'cache de Brave',
    'epiphany.cache': 'cache du navigateur Web',
    'system.trash': 'corbeille',
}
BLEACHBIT_DIRS = (Path('/usr/share/bleachbit'), Path('/usr/lib/bleachbit'))
# Le lanceur « bleachbit » plante sans session graphique ouverte (cas d'un service) : NEXUS appelle
# directement sa partie ligne de commande.
BLEACHBIT_SNIPPET = ('import sys; sys.path.insert(0, sys.argv.pop(1)); import bleachbit.CLI; '
                     'bleachbit.CLI.process_cmd_line()')
EDITORS = ('mousepad', 'featherpad', 'gnome-text-editor', 'gedit', 'xed', 'pluma', 'kate', 'kwrite', 'leafpad')


class AtelierError(Exception):
    """Ce que NEXUS répond quand un geste ne peut pas se faire (fichier introuvable, outil absent…)."""


class NotFound(AtelierError):
    """Aucun fichier de ce nom."""


def fold(text: str) -> str:
    """Minuscules sans accents, de même longueur que le texte : les positions se correspondent."""
    out = []
    for char in unicodedata.normalize('NFC', text):
        base = unicodedata.normalize('NFKD', char)[0].lower()
        out.append(' ' if char in "'’`" else base if len(base) == 1 else char)
    return ''.join(out)


def octets(size: int) -> str:
    for unit, step in (('Go', 1 << 30), ('Mo', 1 << 20), ('Ko', 1 << 10)):
        if size >= step:
            value = size / step
            return f'{value:.1f}'.rstrip('0').rstrip('.').replace('.', ',') + f' {unit}'
    return f'{size} octet' + ('s' if size > 1 else '')


def digest(path: Path) -> str:
    sha = hashlib.sha256()
    with open(path, 'rb') as handle:
        for block in iter(lambda: handle.read(1 << 20), b''):
            sha.update(block)
    return sha.hexdigest()


# ------------------------------------------------------------------------------ pages
def parse_pages(spec: str, count: int | None = None) -> list[int]:
    """« 2 et 5 », « 3 à 7 », « 1,3,5-8 », « la dernière » → numéros triés, sans doublon."""
    text = fold(spec)
    pages: set[int] = set()
    if re.search(r'\bdernieres?\b', text):
        if count is None:
            raise AtelierError('nombre de pages inconnu')
        pages.add(count)
    if re.search(r'\bpremieres?\b', text):
        pages.add(1)
    for first, last in re.findall(r'(\d{1,4})\s*(?:-|–|a|au|jusqu a|jusqu au)\s*(\d{1,4})', text):
        low, high = int(first), int(last)
        if low > high or high - low > 5000:
            raise AtelierError(f'pages « {first} à {last} » : intervalle impossible')
        pages.update(range(low, high + 1))
    rest = re.sub(r'(\d{1,4})\s*(?:-|–|a|au|jusqu a|jusqu au)\s*(\d{1,4})', ' ', text)
    pages.update(int(number) for number in re.findall(r'\d{1,4}', rest))
    if not pages or min(pages) < 1:
        raise AtelierError('je n\'ai pas compris quelles pages')
    if count is not None and max(pages) > count:
        raise AtelierError(f'le document n\'a que {count} page' + ('s' if count > 1 else ''))
    return sorted(pages)


def pages_label(pages: list[int]) -> str:
    """[3,4,5,6,7] → « 3-7 » ; [2,5] → « 2, 5 »."""
    runs, start, last = [], pages[0], pages[0]
    for page in pages[1:] + [None]:           # type: ignore[list-item]
        if page is not None and page == last + 1:
            last = page
            continue
        runs.append(str(start) if start == last else f'{start}-{last}')
        if page is not None:
            start = last = page
    return ', '.join(runs)


# ------------------------------------------------------------------------------ demandes en français
@dataclass
class Command:
    """Une demande reconnue. `kind` : fusionner, extraire, retirer, pivoter, decouper, creer, ajouter,
    rediger, ouvrir, nettoyer, composer (un PDF mis en page : nexus/gabarits.py)."""
    kind: str
    files: list[str] = field(default_factory=list)   # noms tels que dits (résolus ensuite)
    pages: str = ''
    angle: int = 0
    every: int = 0
    out: str = ''
    name: str = ''
    text: str = ''
    subject: str = ''
    cleaners: tuple[str, ...] = ()
    wanted: Any = None              # convertir, doublons : la demande détaillée (nexus/convertir.py, nexus/doublons.py)


_POLITE = re.compile(r"^(?:(?:nexus|dis|s il te plait|stp|merci de|peux tu|tu peux|pourrais tu|tu pourrais|"
                     r"est ce que tu peux|j aimerais que tu|je voudrais que tu|je veux que tu|il faut que tu|"
                     r"il faudrait)\s*,?\s+)+")
_ARTICLE = re.compile(r"^(?:(?:de|du|des|d|dans|sur|le|la|les|l|un|une|mon|ma|mes|ce|cet|cette|ces|fichiers?|documents?|"
                      r"tout)\s+)+")
_PAGES = (r"(?:(?:les?|la|que les?|que la)\s+)?(?:(?P<ord>premiere|derniere)\s+page|"
          r"pages?\s+(?P<spec>\d[\d\s,;et\-–a]*?))(?=\s*,?\s+(?:de|du|des|d|dans|sur)\s|\s*$)")
_NAME = r"[\w][\w .\-']{0,60}?"
_VERBS = {
    'fusionner': r"(?:fusionne[rsz]?|reuni[rstz]{0,2}|rassemble[rsz]?|assemble[rsz]?|combine[rsz]?|regroupe[rsz]?|"
                 r"colle[rsz]?|joins?|joindre|mets?|mettre)",
    'extraire': r"(?:extrai[rest]{0,2}|sor[st]|sortir|garde[rsz]?|recupere[rsz]?|isole[rsz]?|prends?)",
    'retirer': r"(?:enleve[rsz]?|supprime[rsz]?|retire[rsz]?|ote[rsz]?|vire[rsz]?|efface[rsz]?)",
    'pivoter': r"(?:tourne[rsz]?|pivote[rsz]?|retourne[rsz]?|redresse[rsz]?|fais (?:pivoter|tourner)|"
               r"remets?(?: le| la)? a l endroit)",
    'decouper': r"(?:coupe[rsz]?|decoupe[rsz]?|divise[rsz]?|separe[rsz]?|scinde[rsz]?|eclate[rsz]?)",
}


def _slice(original: str, folded: str, match: re.Match, group: str) -> str:
    start, end = match.span(group)
    return original[start:end].strip() if start >= 0 else ''


def _names(original: str) -> list[str]:
    """« a.pdf, b.pdf et le bail » → ['a.pdf', 'b.pdf', 'bail']."""
    parts = re.split(r"\s*(?:,|;|\+|\bet\b|\bavec\b|\bpuis\b)\s*", original)
    names = []
    for part in parts:
        folded = fold(part)
        skipped = _ARTICLE.match(folded)
        name = part[skipped.end():] if skipped else part
        name = name.strip(' .«»"\'')
        if name:
            names.append(name)
    return names


def parse(text: str) -> Command | None:
    """Reconnaît une demande faite à l'atelier ; None si la phrase est autre chose."""
    original = text.strip().rstrip('!').strip()
    # « peux-tu », « écris-moi » : le trait d'union d'un pronom vaut une espace (même longueur : les positions tiennent).
    folded = re.sub(r"(?<=\w)-(?=(?:moi|tu|toi|nous|vous)\b)", ' ', fold(original))
    polite = _POLITE.match(folded)
    if polite:
        original, folded = original[polite.end():], folded[polite.end():]
    from .convertir import parse as parse_conversion
    wanted = parse_conversion(text)
    if wanted is not None:
        return Command('convertir', files=list(wanted.names), wanted=wanted)
    from .doublons import parse as parse_copies
    wanted = parse_copies(text)
    if wanted is not None:
        return Command('doublons', wanted=wanted)
    for parser in (_parse_clean, _parse_text, _parse_pdf):
        command = parser(original, folded)
        if command is not None:
            return command
    return None


def _parse_clean(original: str, folded: str) -> Command | None:
    machine = r"(?:(?:l |mon |cet |ce |le |la |du |de l |de la |sur l |sur le |sur la |dans l |dans le )?" \
              r"(?:ordinateur|ordi|pc|machine|disque|systeme))"
    if re.fullmatch(rf"vide[rsz]?\s+(?:la |ma )?corbeille(?:\s+{machine})?\s*\.?", folded):
        return Command('nettoyer', cleaners=('system.trash',))
    if re.fullmatch(rf"vide[rsz]?\s+(?:le |les )caches?(?:\s+(?:des? navigateurs?|{machine}))?\s*\.?", folded):
        return Command('nettoyer', cleaners=tuple(c for c in CLEANERS if c != 'system.trash'))
    if (re.fullmatch(rf"(?:nettoie[rsz]?|nettoyer)(?:\s+(?:un peu|bien|moi))?(?:\s+{machine})?\s*\.?", folded)
            or re.fullmatch(rf"fai[st]\s+(?:le|un peu de|du|un grand)\s+menage(?:\s+{machine})?\s*\.?", folded)
            or re.fullmatch(rf"libere[rsz]?\s+(?:de la place|de l espace|de l espace disque)(?:\s+{machine})?\s*\.?",
                            folded)):
        return Command('nettoyer', cleaners=tuple(CLEANERS))
    return None


def _parse_text(original: str, folded: str) -> Command | None:
    named = rf"(?P<name>{_NAME}\.(?:txt|md))"
    place = r"(?:a la fin de|a la suite de|dans|au fichier|dans le fichier|sur|a|au)\s+(?:le fichier\s+|mon fichier\s+)?"
    write = r"(?:ajoute[rsz]?|rajoute[rsz]?|ecri[rst]{0,2}|note[rsz]?|mets?|inscri[rst]{0,2}|marque[rsz]?)"
    match = re.match(rf"^ouvre[rsz]?\s+(?:le fichier\s+|mon fichier\s+)?{named}(?:\s+(?:dans|avec)\s+.+)?\s*$", folded)
    if match:
        return Command('ouvrir', name=_slice(original, folded, match, 'name'))
    match = re.match(rf"^{write}\s+{place}{named}\s*[:,]?\s*(?P<content>.+)$", folded, re.S)
    if match:
        return Command('ajouter', name=_slice(original, folded, match, 'name'),
                       text=_slice(original, folded, match, 'content'))
    match = re.match(rf"^{write}\s+(?P<content>.+?)\s+{place}{named}\s*\.?$", folded, re.S)
    if match:
        return Command('ajouter', name=_slice(original, folded, match, 'name'),
                       text=_slice(original, folded, match, 'content').strip('«»" '))
    thing = r"(?:fichier|document|texte|note|memo)(?:\s+texte)?"
    match = re.match(rf"^(?:cree[rsz]?|fai[st]|ecri[rst]{{0,2}}|enregistre[rsz]?|sauvegarde[rsz]?|ouvre[rsz]?)\s+"
                     rf"(?:moi\s+)?(?:un|une|le|ce)?\s*(?:nouveau\s+|nouvelle\s+)?{thing}\s+"
                     rf"(?:(?:nomme|appele|intitule)e?\s+)?(?P<name>{_NAME}(?:\.(?:txt|md))?)\s*"
                     rf"(?:(?:avec(?:\s+comme\s+(?:contenu|texte))?|contenant|qui\s+(?:contient|dit))\s*:?|:)\s*"
                     rf"(?P<content>.+)$", folded, re.S)
    if match:
        return Command('creer', name=_slice(original, folded, match, 'name'),
                       text=_slice(original, folded, match, 'content'))
    match = re.match(rf"^(?:cree[rsz]?|fai[st]|nouveau)\s+(?:moi\s+)?(?:un|une|le)?\s*(?:nouveau\s+|nouvelle\s+)?{thing}\s+"
                     rf"(?:(?:nomme|appele|intitule)e?\s+)?(?P<name>{_NAME}(?:\.(?:txt|md))?)\s*\.?$", folded)
    if match and not re.search(r'\b(?:pour|sur|avec|dans|qui|que)\b', fold(_slice(original, folded, match, 'name'))):
        return Command('creer', name=_slice(original, folded, match, 'name'))
    # « Rédige une lettre de résiliation dans un fichier » : le modèle écrit, le code enregistre.
    match = re.match(rf"^(?:redige[rsz]?|ecri[rst]{{0,2}}|prepare[rsz]?|compose[rsz]?|fai[st])\s+(?:moi\s+)?(?P<subject>.+?)"
                     rf"\s*,?\s+(?:et\s+(?:enregistre|sauvegarde|mets|ecris|range)[rsz]?\s*(?:le|la|les|l)?\s+)?"
                     rf"(?:dans|sous forme de|en)\s+(?:un|le)\s+(?:nouveau\s+)?(?:fichier|document)(?:\s+texte)?"
                     rf"(?:\s+(?:(?:nomme|appele|intitule)e?\s+)?(?P<name>{_NAME}(?:\.(?:txt|md))?))?\s*\.?$", folded, re.S)
    if match and len(_slice(original, folded, match, 'subject')) >= 6:
        return Command('rediger', subject=_slice(original, folded, match, 'subject'),
                       name=_slice(original, folded, match, 'name'))
    return None


def _parse_pdf(original: str, folded: str) -> Command | None:
    # « Le scan relevé.pdf est à l'envers » : une constatation qui vaut demande.
    match = re.match(r"^(?P<file>.+?)\s+est\s+(?:a l envers|tete en bas|retourne)\b", folded)
    if match:
        return Command('pivoter', files=_names(_slice(original, folded, match, 'file'))[:1], angle=180)
    for kind, verb in _VERBS.items():
        match = re.match(rf"^{verb}\s+(?:moi\s+)?(?:juste\s+|seulement\s+|uniquement\s+)?", folded)
        if not match:
            continue
        rest, rest_folded = original[match.end():], folded[match.end():]
        command = _PDF_PARSERS[kind](rest, rest_folded, folded[:match.end()])
        if command is not None:
            return command
    return None


def _file_after(original: str, folded: str, position: int) -> list[str]:
    """Le fichier nommé après la position donnée : « … de bail.pdf », « … du fichier bail.pdf »."""
    tail, tail_folded = original[position:], folded[position:]
    lead = re.match(r"\s*,?\s*", tail_folded)
    tail, tail_folded = tail[lead.end():], tail_folded[lead.end():]
    return _names(tail)[:1]


def _pdf_merge(original: str, folded: str, verb: str) -> Command | None:
    together = re.search(r"\b(?:ensemble|en un seul(?:\s+(?:fichier|pdf|document))?|dans un seul(?:\s+(?:fichier|pdf|document))?"
                         r"|bout a bout|a la suite)\b", folded)
    if verb.strip().startswith(('met', 'colle', 'joi')) and not together:
        return None                 # « mets la table », « colle ce texte » : autre chose
    out = ''
    match = re.search(rf"\s+(?:dans|sous le nom(?: de)?|nomme|appele|vers|en)\s+(?:le fichier\s+|un fichier\s+)?"
                      rf"(?P<out>{_NAME}\.pdf)\s*$", folded)
    if match:
        out = _slice(original, folded, match, 'out')
        original, folded = original[:match.start()], folded[:match.start()]
    for pattern in (r"\b(?:ensemble|en un seul(?:\s+(?:fichier|pdf|document))?|dans un seul(?:\s+(?:fichier|pdf|document))?"
                    r"|bout a bout|a la suite)\b", r"\s+pour\s+.+$"):
        match = re.search(pattern, folded)
        if match:
            original = original[:match.start()] + ' ' * (match.end() - match.start()) + original[match.end():]
            folded = folded[:match.start()] + ' ' * (match.end() - match.start()) + folded[match.end():]
    names = _names(original)
    return Command('fusionner', files=names, out=out) if len(names) >= 2 else None


def _pdf_pages(kind: str) -> Callable[[str, str, str], Command | None]:
    def parser(original: str, folded: str, _verb: str) -> Command | None:
        match = re.match(_PAGES, folded)
        if not match:
            return None
        spec = match.group('ord') or match.group('spec')
        files = _file_after(original, folded, match.end())
        return Command(kind, files=files, pages=spec.strip(' ,;')) if files else None
    return parser


def _pdf_rotate(original: str, folded: str, verb: str) -> Command | None:
    angle = None
    for pattern, value in ((r"\b(?:a l envers|de 180|180\s*(?:degres|°)?|demi tour|tete en bas)\b", 180),
                           (r"\b(?:a gauche|vers la gauche|de 270|270\s*(?:degres|°)?|sens inverse|anti horaire)\b", 270),
                           (r"\b(?:quart de tour|a droite|vers la droite|de 90|90\s*(?:degres|°)?|sens horaire)\b", 90)):
        match = re.search(r"\s*,?\s*(?:d un\s+|d\s+)?" + pattern + r"\s*(?:degres|°)?", folded)
        if match:
            angle = value
            original, folded = original[:match.start()] + original[match.end():], \
                folded[:match.start()] + folded[match.end():]
            break
    if angle is None:
        angle = 180 if 'retourne' in verb or 'endroit' in verb or 'redresse' in verb else None
    pages = ''
    match = re.match(_PAGES, folded)
    if match:
        pages = (match.group('ord') or match.group('spec')).strip(' ,;')
        files = _file_after(original, folded, match.end())
    else:
        files = _names(original)[:1]
    if not files or angle is None:
        return None
    return Command('pivoter', files=files, pages=pages, angle=angle)


def _pdf_split(original: str, folded: str, _verb: str) -> Command | None:
    match = re.search(r"\s+(?:en\s+(?:morceaux|paquets|parties|fichiers|tranches|blocs)|par\s+(?:tranches|paquets|blocs|morceaux)"
                      r"|tou(?:te)?s\s+les)\s*(?:de\s+)?(?P<n>\d{1,4})\s+pages?\b.*$", folded)
    every = int(match.group('n')) if match else 0
    if not match:
        match = re.search(r"\s+(?:page par page|(?:en\s+)?une page par fichier|en pages separees)\b.*$", folded)
        if match:
            every = 1
    if not match:
        match = re.match(r"^chaque page\s+(?:de|du|des|d)\s+(?P<file>.+?)(?:\s+dans\s+.+)?$", folded)
        if match:
            return Command('decouper', files=_names(_slice(original, folded, match, 'file'))[:1], every=1)
        return None
    files = _names(original[:match.start()])[:1]
    return Command('decouper', files=files, every=every) if files and every >= 1 else None


_PDF_PARSERS: dict[str, Callable[[str, str, str], Command | None]] = {
    'fusionner': _pdf_merge, 'extraire': _pdf_pages('extraire'), 'retirer': _pdf_pages('retirer'),
    'pivoter': _pdf_rotate, 'decouper': _pdf_split}

_PDF_HINT = re.compile(r"\bpages?\b|fusion|reuni|rassembl|assembl|combin|regroup|\bcolle|\bensemble\b|tourn|pivot|\benvers\b|"
                       r"\bendroit\b|\bsens\b|tete en bas|decoup|\bcoupe|divis|separ|scind|morceau|\bun seul\b|suivi|"
                       r"a la suite|bout a bout")
_ASKING = re.compile(r"^(?:comment|pourquoi|est ce|qu est ce|peut on|c est quoi|combien|quel|quelle|que|qui|ou)\b")
# Lire n'est pas transformer : « résume les pages 2 à 4 de bail.pdf » ne doit jamais devenir un découpage.
_READING = re.compile(r"\b(?:resum\w*|lis|lire|relis|dis moi|que dit|cherch\w*|trouv\w*|expliqu\w*|tradui\w*|montr\w*|"
                      r"affich\w*|analys\w*|compar\w*|verifi\w*|synthes\w*|imprim\w*)\b")


def wants_pdf(text: str) -> bool:
    """La phrase ressemble à une demande de travail sur un PDF que le code n'a pas reconnue : le modèle
    peut alors proposer un geste (jamais le faire). Une question (« comment fusionner… ? ») n'en est pas une."""
    folded = fold(text.strip()).replace('-', ' ')
    if folded.endswith('?') or _ASKING.match(folded) or _READING.search(folded):
        return False
    return bool(re.search(r"\.pdf\b|\bpdfs?\b", folded)) and bool(_PDF_HINT.search(folded))


PDF_PROMPT = ('La personne demande un travail sur des fichiers PDF. Dis lequel, en JSON.\n'
              'operation :\n'
              '- "fusionner" : réunir plusieurs PDF en un seul ;\n'
              '- "garder_pages" : un nouveau PDF avec seulement les pages citées ;\n'
              '- "enlever_pages" : une copie sans les pages citées (« je ne veux plus de la page 2 ») ;\n'
              '- "tourner" : pages à l\'envers, tête en bas ou à remettre dans le bon sens (angle 180), ou tournées d\'un '
              'quart de tour (angle 90) ;\n'
              '- "decouper" : couper en morceaux de N pages (pages_par_morceau) ;\n'
              '- "aucune" : la demande est autre chose (lire, résumer, chercher, expliquer).\n'
              'fichiers : les noms des PDF, exactement comme ils sont écrits. pages : comme "2,5" ou "3-7", '
              'vide pour tout le document.')
PDF_CHOICE = {'type': 'object', 'required': ['operation', 'fichiers'], 'properties': {
    'operation': {'type': 'string', 'enum': ['fusionner', 'garder_pages', 'enlever_pages', 'tourner', 'decouper', 'aucune']},
    'fichiers': {'type': 'array', 'items': {'type': 'string'}},
    'pages': {'type': 'string'},
    'angle': {'type': 'integer', 'enum': [90, 180, 270]},
    'pages_par_morceau': {'type': 'integer'}}}
DRAFT_PROMPT = ('Tu es un écrivain public. Écris directement le texte demandé, en français, du premier mot au dernier. '
                'N\'explique rien, ne commente rien, n\'annonce pas le texte, pas de mise en forme Markdown. '
                'Pour ce que tu ignores (nom, adresse, date, numéro), mets des crochets : [Nom].')


def draft_name(subject: str) -> str:
    """Un nom de fichier à partir de ce qui est demandé : « une lettre de résiliation pour… » → « Lettre de résiliation »."""
    words = re.sub(r"^(?:un|une|le|la|les|des|mon|ma|mes)\s+", '', subject.strip(), flags=re.I)
    words = re.split(r"\s+(?:pour|à|a|au|aux|sur|concernant|destinée?|adressée?)\s+", words, maxsplit=1)[0]
    words = ' '.join(words.split()[:6])
    return (words[:1].upper() + words[1:]) if words else 'Texte'


def command_from_choice(choice: Any) -> Command | None:
    """Le choix du modèle (JSON), relu par le code : None s'il ne tient pas debout ou s'il vaut « aucune »."""
    if isinstance(choice, str):
        try:
            choice = json.loads(choice or '{}')
        except json.JSONDecodeError:
            return None
    if not isinstance(choice, dict) or not isinstance(choice.get('fichiers'), list):
        return None
    files = [f.strip() for f in choice['fichiers'] if isinstance(f, str) and f.strip()][:12]
    pages = choice.get('pages')
    pages = pages.strip() if isinstance(pages, str) else ''
    operation = choice.get('operation')
    if operation == 'fusionner':
        return Command('fusionner', files=files) if len(files) >= 2 else None
    if not files:
        return None
    if operation == 'garder_pages':
        return Command('extraire', files=files[:1], pages=pages) if pages else None
    if operation == 'enlever_pages':
        return Command('retirer', files=files[:1], pages=pages) if pages else None
    if operation == 'tourner':
        angle = choice.get('angle', 180)
        return Command('pivoter', files=files[:1], pages=pages, angle=angle) if angle in (90, 180, 270) else None
    if operation == 'decouper':
        every = choice.get('pages_par_morceau')
        return Command('decouper', files=files[:1], every=every) if isinstance(every, int) and every >= 1 else None
    return None


def grounded(command: Command, question: str) -> Command | None:
    """Ce que le modèle a choisi doit être écrit dans la demande : un nom de fichier ou un numéro de page
    qu'il aurait inventés ne passent pas. Des pages inventées pour une rotation : on tourne tout le document."""
    asked = fold(question)
    words = set(re.findall(r'\w+', asked))
    for name in command.files:
        stem = re.sub(r'\.pdf$', '', fold(name).strip())
        if not stem or not all(word in words for word in re.findall(r'\w+', stem) if len(word) > 1):
            return None
    numbers = set(re.findall(r'\d+', asked))
    given = set(re.findall(r'\d+', command.pages))
    # Sans chiffre (« dernière »), le mot doit être dans la demande ; avec des chiffres, chacun doit y être écrit.
    named = not given and all(word in words for word in re.findall(r'premiere|derniere', fold(command.pages)))
    if command.pages and not (given <= numbers if given else named and bool(re.search(r'premiere|derniere', fold(command.pages)))):
        if command.kind != 'pivoter':
            return None
        command.pages = ''
    if command.kind == 'pivoter' and re.search(r'\btou(?:te)?s? les pages\b|\btout le (?:document|fichier|pdf)\b', asked):
        command.pages = ''
    if command.kind == 'decouper' and str(command.every) not in numbers and command.every != 1:
        return None
    return command


# ------------------------------------------------------------------------------ l'atelier
class Atelier:
    def __init__(self, root: Path, data: Path, *, run: Run | None = None, pdfcraft: Path | None = None,
                 typst: Path | None = None, places: tuple[Path, ...] = ()):
        self.root = Path(root).expanduser().resolve()
        self.data = Path(data)
        self._run = run
        self._pdfcraft = pdfcraft
        self._typst = typst
        # Images, Vidéos, Musique, Téléchargements… : les conversions y cherchent aussi. Le reste de l'atelier, non.
        self.places = tuple(p for p in (Path(q).expanduser().resolve() for q in places)
                            if p.is_dir() and p != self.root and self.root not in p.parents)
        self._outils: Any = None

    def outils(self) -> Any:
        from .convertir import Outils
        if self._outils is None:
            self._outils = Outils(run=self._run)
        return self._outils

    # -- outils présents ------------------------------------------------------------
    def pdfcraft(self) -> Path | None:
        if self._run is not None:
            return self._pdfcraft or Path('pdfcraft-cli')
        candidates = [self._pdfcraft, os.environ.get('NEXUS_PDFCRAFT'), self.data / 'outils' / 'pdfcraft' / 'pdfcraft-cli',
                      PDFCRAFT_SYSTEM, shutil.which('pdfcraft-cli')]
        for candidate in candidates:
            if candidate and Path(candidate).is_file() and os.access(candidate, os.X_OK):
                return Path(candidate)
        return None

    def typst(self) -> Path | None:
        """Le logiciel de mise en page des gabarits (nexus/gabarits.py)."""
        from .gabarits import TYPST_SYSTEM
        if self._run is not None:
            return self._typst or Path('typst')
        candidates = [self._typst, os.environ.get('NEXUS_TYPST'), self.data / 'outils' / 'typst' / 'typst', TYPST_SYSTEM,
                      shutil.which('typst')]
        for candidate in candidates:
            if candidate and Path(candidate).is_file() and os.access(candidate, os.X_OK):
                return Path(candidate)
        return None

    def sender_file(self) -> Path:
        return self.data / 'coordonnees.txt'

    def sender(self) -> list[str]:
        """Tes nom et adresse pour l'en-tête des lettres : un fichier à toi, une ligne par ligne d'adresse."""
        try:
            lines = self.sender_file().read_text(encoding='utf-8').splitlines()
        except (OSError, UnicodeDecodeError):
            return []
        return [' '.join(line.split())[:120] for line in lines if line.strip() and not line.lstrip().startswith('#')][:7]

    def set_sender(self, lines: list[str]) -> list[str]:
        kept = [' '.join(line.split())[:120] for line in lines if line.strip()][:7]
        self.data.mkdir(parents=True, exist_ok=True)
        path = self.sender_file()
        path.write_text('\n'.join(kept) + ('\n' if kept else ''), encoding='utf-8')
        path.chmod(0o600)
        return kept

    def edit_sender(self) -> str:
        """Ouvre tes coordonnées dans l'éditeur de texte (le fichier est créé au besoin, avec son mode d'emploi)."""
        path = self.sender_file()
        if not path.exists():
            self.data.mkdir(parents=True, exist_ok=True)
            path.write_text('# Tes nom et adresse pour l\'en-tête des lettres : une ligne par ligne d\'adresse.\n'
                            '# Les lignes qui commencent par # ne sont pas imprimées. Ce fichier reste sur cet ordinateur.\n',
                            encoding='utf-8')
            path.chmod(0o600)
        program = self.editor() or shutil.which('xdg-open')
        if program is None or not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
            raise AtelierError(f'pas d\'éditeur de texte ici : le fichier est {path}')
        subprocess.Popen([program, str(path)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,   # noqa: S603
                         stderr=subprocess.DEVNULL, start_new_session=True)
        return f'Ouvert : {path}'

    @staticmethod
    def bleachbit() -> Path | None:
        for folder in BLEACHBIT_DIRS:
            if (folder / 'bleachbit' / 'CLI.py').is_file():
                return folder
        return None

    @staticmethod
    def editor() -> str | None:
        return next((path for path in (shutil.which(name) for name in EDITORS) if path), None)

    def tools(self) -> list[dict[str, Any]]:
        """La liste des logiciels de l'atelier : présents ou non, et ce que NEXUS en fait."""
        pdf, clean, editor, typst = self.pdfcraft(), self.bleachbit(), self.editor(), self.typst()
        return [
            {'nom': 'PdfCraft', 'present': pdf is not None, 'chemin': str(pdf or ''),
             'sert': 'fusionner, extraire, retirer, pivoter, découper des PDF (toujours une copie)',
             'installer': 'nexus atelier installer'},
            {'nom': 'Typst', 'present': typst is not None, 'chemin': str(typst or ''),
             'sert': 'mettre en page un PDF avec un gabarit : lettre, document, liste, planning, affiche',
             'installer': 'nexus atelier installer'},
            {'nom': 'BleachBit', 'present': clean is not None, 'chemin': str(clean or ''),
             'sert': 'nettoyer miniatures, caches des navigateurs et corbeille, après aperçu et accord',
             'installer': 'sudo apt install bleachbit'},
            {'nom': 'Éditeur de texte', 'present': editor is not None, 'chemin': editor or '',
             'sert': 'ouvrir les fichiers texte que NEXUS crée',
             'installer': 'sudo apt install mousepad'},
            *self._free_software()]

    @staticmethod
    def _free_software() -> list[dict[str, Any]]:
        """Les logiciels libres de Debian que NEXUS sait utiliser, dans l'atelier et dans la conversation."""
        from .convertir import FREE_SOFTWARE
        return [{'nom': name, 'present': any(shutil.which(p) for p in programs), 'chemin': next((shutil.which(p) for p in programs if shutil.which(p)), ''),
                 'sert': purpose, 'installer': f'sudo apt install {package}'} for name, programs, package, purpose in FREE_SOFTWARE]

    def install_pdfcraft(self, progress: Callable[[str], None] = lambda message: None) -> Path:
        """Télécharge la version de PdfCraft essayée avec NEXUS, vérifie son empreinte, la pose dans ses données."""
        progress(f'Téléchargement de PdfCraft {PDFCRAFT_VERSION} (30 Mo)…')
        return self._install('pdfcraft', 'pdfcraft-cli', PDFCRAFT_URL, PDFCRAFT_SHA256)

    def install_typst(self, progress: Callable[[str], None] = lambda message: None) -> Path:
        """La même chose pour Typst, qui met en page les gabarits."""
        from .gabarits import TYPST_SHA256, TYPST_URL, TYPST_VERSION
        progress(f'Téléchargement de Typst {TYPST_VERSION} (16 Mo)…')
        return self._install('typst', 'typst', TYPST_URL, TYPST_SHA256)

    def _install(self, folder: str, program: str, url: str, sha256: str) -> Path:
        if os.uname().machine not in ('x86_64', 'amd64'):
            raise AtelierError(f'seule la version PC 64 bits (x86_64) de {program} a été essayée avec NEXUS')
        target = self.data / 'outils' / folder
        with tempfile.TemporaryDirectory(prefix=f'nexus-{folder}-') as tmp:
            archive = Path(tmp) / 'archive'
            request = urllib.request.Request(url, headers={'User-Agent': 'nexus'})
            with urllib.request.urlopen(request, timeout=120) as response, open(archive, 'wb') as out:   # noqa: S310
                shutil.copyfileobj(response, out)
            if digest(archive) != sha256:
                raise AtelierError('le fichier téléchargé n\'a pas l\'empreinte attendue : rien n\'a été installé')
            unpacked = Path(tmp) / 'contenu'
            with tarfile.open(archive) as tar:
                tar.extractall(unpacked, filter='data')
            binary = next(iter(unpacked.glob(f'*/{program}')), None)
            if binary is None:
                raise AtelierError(f'archive inattendue : {program} absent')
            if target.exists():
                shutil.rmtree(target)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(str(binary.parent), str(target))
        (target / program).chmod(0o755)
        return target / program

    def _exec(self, argv: list[str], timeout: int = PDF_TIMEOUT, env: dict[str, str] | None = None) -> tuple[int, str]:
        if self._run is not None:
            return self._run(argv)
        try:
            done = subprocess.run(argv, capture_output=True, timeout=timeout, stdin=subprocess.DEVNULL, check=False,
                                  env={**os.environ, **(env or {})})
        except subprocess.TimeoutExpired:
            return 124, 'délai dépassé'
        except OSError as exc:
            return 127, str(exc)
        return done.returncode, (done.stdout + done.stderr).decode('utf-8', 'replace')

    # -- fichiers -------------------------------------------------------------------
    def _inside(self, path: Path) -> Path:
        resolved = path.resolve()
        if not any(resolved == place or place in resolved.parents for place in (self.root, *self.places)):
            raise AtelierError('ce fichier est hors des dossiers que NEXUS peut ouvrir')
        return resolved

    def shown(self, path: Path | str) -> str:
        try:
            return str(Path(path).resolve().relative_to(self.root))
        except ValueError:
            for place in self.places:
                if place in Path(path).resolve().parents:
                    return f'{place.name}/{Path(path).resolve().relative_to(place)}'
            return Path(path).name

    def _walk(self, suffixes: tuple[str, ...], root: Path | None = None) -> list[Path]:
        found, root = [], root or self.root
        for folder, dirs, files in os.walk(root):
            dirs[:] = [d for d in sorted(dirs) if not d.startswith('.')]
            if len(Path(folder).relative_to(root).parts) >= WALK_DEPTH:
                dirs[:] = []
            for name in sorted(files):
                if not name.startswith('.') and name.lower().endswith(suffixes):
                    found.append(Path(folder) / name)
            if len(found) > 20000:
                break
        return found

    def find_folder(self, name: str) -> Path:
        """Le dossier que désigne ce nom, dans les documents, les images, les vidéos…"""
        wanted = fold(name.strip().strip('«»"')).strip().strip('/')
        found = []
        for place in (self.root, *self.places):
            if fold(place.name) == wanted:
                return place
            for folder, dirs, _files in os.walk(place):
                dirs[:] = [d for d in sorted(dirs) if not d.startswith('.')]
                parts = Path(folder).relative_to(place).parts
                if len(parts) >= WALK_DEPTH:
                    dirs[:] = []
                if parts and (fold(parts[-1]) == wanted or fold('/'.join(parts)) == wanted):
                    found.append(Path(folder))
        if not found:
            raise NotFound(f'je ne trouve pas de dossier « {name} »')
        if len(found) > 1:
            raise AtelierError(f'plusieurs dossiers « {name} » : ' + ', '.join(self.shown(p) for p in found[:5]) + '. Lequel ?')
        return self._inside(found[0])

    def find(self, name: str, suffixes: tuple[str, ...] = ('.pdf',), everywhere: bool = False) -> Path:
        """Le fichier que désigne ce nom : exact d'abord, puis par ses mots. Une ambiguïté est dite, pas tranchée."""
        wanted = fold(name.strip().strip('«»"')).strip()
        if not wanted:
            raise AtelierError('quel fichier ?')
        files = self._walk(suffixes)
        for place in self.places if everywhere else ():
            files += self._walk(suffixes, place)
        if '/' in name:                      # un chemin relatif au dossier de documents
            direct = self.root / name.strip()
            if direct.is_file() and direct.suffix.lower() in suffixes:
                return self._inside(direct)
        # « le scan impots.pdf » : le fichier peut s'appeler « scan impots.pdf » ou « impots.pdf ».
        bare = re.sub(r'^(?:scans?|pdfs?)\s+', '', wanted)
        exact: list[Path] = []
        for candidate in dict.fromkeys((wanted, bare)):
            exact = [p for p in files if fold(p.name) == candidate or fold(p.stem) == candidate]
            if exact:
                break
        if len(exact) == 1:
            return self._inside(exact[0])
        if not exact:
            stem = re.sub(r'\.(?:pdf|txt|md)$' if not everywhere else r'\.[a-z0-9]{2,5}$', '', bare)
            words = [w for w in re.findall(r'\w+', stem) if len(w) > 1]
            if everywhere and re.search(r'\.[a-z0-9]{2,5}$', bare):   # « bail.pdf » ne désigne pas « bail.jpg »
                files = [p for p in files if p.name.lower().endswith(bare[bare.rindex('.'):])]
            exact = [p for p in files if words and all(w in fold(p.stem) for w in words)]
            if len(exact) == 1:
                return self._inside(exact[0])
        if not exact:
            raise NotFound(f'je ne trouve pas « {name} » dans ' + ', '.join(p.name for p in (self.root, *(self.places if everywhere else ()))))
        listed = ', '.join(self.shown(p) for p in exact[:5])
        raise AtelierError(f'plusieurs fichiers correspondent à « {name} » : {listed}. Lequel ?')

    def _fresh(self, folder: Path, stem: str, suffix: str) -> Path:
        stem = safe_name(stem, 90)
        for number in range(1, 1000):
            candidate = folder / (f'{stem}{suffix}' if number == 1 else f'{stem} ({number}){suffix}')
            if not candidate.exists():
                return candidate
        raise AtelierError('trop de fichiers du même nom')

    @staticmethod
    def _publish(temporary: Path, target: Path) -> None:
        """Pose le fichier fini sous son nom, sans jamais écraser : le lien échoue si le nom est pris."""
        try:
            os.link(temporary, target)
        except FileExistsError:
            raise AtelierError(f'« {target.name} » existe déjà') from None
        except OSError:                      # système de fichiers sans liens : création exclusive
            with open(target, 'xb') as out, open(temporary, 'rb') as source:
                shutil.copyfileobj(source, out)
        temporary.unlink(missing_ok=True)

    # -- PDF ------------------------------------------------------------------------
    def _pdf(self, *args: str) -> str:
        program = self.pdfcraft()
        if program is None:
            raise AtelierError('PdfCraft n\'est pas installé. Sur le PC : nexus atelier installer')
        code, output = self._exec([str(program), *args])
        if code != 0:
            last = (output.strip().splitlines() or ['erreur inconnue'])[-1]
            raise AtelierError('PdfCraft n\'a pas pu le faire : ' + re.sub(r'^pdfcraft-cli:\s*', '', last)[:200])
        return output

    def pdf_pages(self, path: Path) -> int:
        try:
            info = json.loads(self._pdf('info', str(path)))
        except json.JSONDecodeError:
            raise AtelierError('PdfCraft n\'a pas su lire ce fichier') from None
        if info.get('encrypted'):
            raise AtelierError(f'« {path.name} » est protégé par un mot de passe : NEXUS n\'y touche pas')
        return int(info.get('pages') or 0)

    def plan_pdf(self, command: Command) -> tuple[dict[str, Any], str]:
        """Vérifie la demande et la décrit, sans rien écrire : (détail du geste, phrase d'annonce)."""
        if self.pdfcraft() is None:
            raise AtelierError('PdfCraft n\'est pas installé. Sur le PC : nexus atelier installer')
        if not command.files:
            raise AtelierError('quel fichier PDF ?')
        sources = [self.find(name) for name in command.files]
        for source in sources:
            if source.stat().st_size > MAX_PDF_BYTES:
                raise AtelierError(f'« {source.name} » est trop gros pour l\'atelier')
        first = sources[0]
        detail: dict[str, Any] = {'operation': command.kind, 'sources': [str(p) for p in sources]}
        if command.kind == 'fusionner':
            if len(set(sources)) < 2:
                raise AtelierError('il faut au moins deux fichiers différents à réunir')
            for source in sources:
                self.pdf_pages(source)
            stem = re.sub(r'\.pdf$', '', command.out.strip(), flags=re.I) or ' + '.join(p.stem for p in sources[:3])
            target = self._fresh(first.parent, stem, '.pdf')
            what = 'réunir ' + ', '.join(f'« {p.name} »' for p in sources) + f' dans « {target.name} »'
        else:
            count = self.pdf_pages(first)
            if command.kind in ('extraire', 'retirer'):
                pages = parse_pages(command.pages, count)
                if command.kind == 'retirer' and len(pages) >= count:
                    raise AtelierError('il ne resterait aucune page')
                label = pages_label(pages)
                detail['pages'] = pages
                plural = 's' if len(pages) > 1 else ''
                if command.kind == 'extraire':
                    target = self._fresh(first.parent, f'{first.stem} - page{plural} {label}', '.pdf')
                    what = f'créer « {target.name} » avec la page{plural} {label} de « {first.name} » ({count} pages)'
                else:
                    target = self._fresh(first.parent, f'{first.stem} - sans page{plural} {label}', '.pdf')
                    what = (f'créer « {target.name} » : « {first.name} » sans {"ses" if plural else "sa"} page{plural} {label} '
                            f'({count - len(pages)} pages sur {count})')
            elif command.kind == 'pivoter':
                if command.angle not in (90, 180, 270):
                    raise AtelierError('de combien tourner : un quart de tour, ou à l\'envers ?')
                pages = parse_pages(command.pages, count) if command.pages else list(range(1, count + 1))
                detail['pages'], detail['angle'] = pages, command.angle
                turn = {90: 'd\'un quart de tour à droite', 180: 'd\'un demi-tour', 270: 'd\'un quart de tour à gauche'}
                scope = 'toutes les pages' if len(pages) == count else f'page{"s" if len(pages) > 1 else ""} {pages_label(pages)}'
                target = self._fresh(first.parent, f'{first.stem} - tourné', '.pdf')
                what = f'créer « {target.name} » : « {first.name} » tourné {turn[command.angle]} ({scope})'
            elif command.kind == 'decouper':
                parts = -(-count // command.every) if command.every >= 1 else 0
                if command.every < 1 or command.every >= count:
                    raise AtelierError(f'« {first.name} » n\'a que {count} page' + ('s' if count > 1 else '')
                                       + ' : rien à découper ainsi')
                if parts > MAX_PARTS:
                    raise AtelierError(f'cela ferait {parts} fichiers : c\'est trop (maximum {MAX_PARTS})')
                detail['toutes_les'] = command.every
                target = self._fresh(first.parent, f'{first.stem} - découpé', '')
                what = (f'couper « {first.name} » ({count} pages) en {parts} fichiers de {command.every} page'
                        + ('s' if command.every > 1 else '') + f', dans le dossier « {target.name} »')
            else:
                raise AtelierError('geste PDF inconnu')
        detail['cible'] = str(target)
        return detail, what[0].upper() + what[1:]

    def do_pdf(self, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
        if detail.get('operation') == 'composer':            # un PDF mis en page par un gabarit
            from .gabarits import compose
            return compose(self, detail)
        sources = [self._inside(Path(p)) for p in detail['sources']]
        if not all(p.is_file() for p in sources):
            raise AtelierError('un des fichiers a été déplacé ou supprimé depuis')
        target = self._inside(Path(detail['cible']))
        operation, numbers = detail['operation'], ','.join(str(p) for p in detail.get('pages', []))
        with tempfile.TemporaryDirectory(prefix='.nexus-atelier-', dir=target.parent) as tmp:
            work = Path(tmp) / 'resultat.pdf'
            if operation == 'decouper':
                parts_dir = Path(tmp) / 'morceaux'
                parts_dir.mkdir()
                self._pdf('split', str(sources[0]), '--every', str(int(detail['toutes_les'])), '--out-dir', str(parts_dir))
                parts = sorted(parts_dir.glob('*.pdf'), key=lambda p: [int(n) for n in re.findall(r'\d+', p.name)][-2:])
                if not parts or len(parts) > MAX_PARTS:
                    raise AtelierError('le découpage n\'a rien donné')
                target = self._fresh(target.parent, target.name, '')
                target.mkdir()
                created = []
                for index, part in enumerate(parts, 1):
                    span = re.search(r'-p(\d+(?:-\d+)?)\.pdf$', part.name)
                    word = 'pages' if span and '-' in span.group(1) else 'page'
                    final = target / (f'{sources[0].stem} - {word} {span.group(1)}.pdf' if span else f'partie {index:03}.pdf')
                    self._publish(part, final)
                    created.append(final)
                summary = f'Découpé : {len(created)} fichiers dans « {self.shown(target)} »'
                return ({**detail, 'cible': str(target), 'crees': [[str(p), digest(p)] for p in created], 'dossier': str(target)},
                        summary)
            if operation == 'fusionner':
                self._pdf('combine', *[str(p) for p in sources], '--out', str(work))
            elif operation == 'extraire':
                self._pdf('extract', str(sources[0]), '--pages', numbers, '--out', str(work))
            elif operation == 'retirer':
                self._pdf('edit', str(sources[0]), '--delete', numbers, '--out', str(work))
            elif operation == 'pivoter':
                self._pdf('edit', str(sources[0]), '--rotate', f'{numbers}:{int(detail["angle"])}', '--out', str(work))
            else:
                raise AtelierError('geste PDF inconnu')
            if not work.is_file() or work.stat().st_size == 0:
                raise AtelierError('PdfCraft n\'a rien produit')
            pages = self.pdf_pages(work)
            target = self._fresh(target.parent, target.stem, '.pdf')
            self._publish(work, target)
        summary = (f'Créé : « {self.shown(target)} » ({pages} page' + ('s' if pages > 1 else '') + ')'
                   + ('. Les originaux n\'ont pas été touchés' if len(sources) > 1 else '. L\'original n\'a pas été touché'))
        return {**detail, 'cible': str(target), 'crees': [[str(target), digest(target)]]}, summary

    # -- fichiers texte ---------------------------------------------------------------
    def text_name(self, name: str) -> str:
        name = name.strip().strip('«»"\'')
        suffix = Path(name).suffix.lower() if Path(name).suffix.lower() in TEXT_SUFFIXES else '.txt'
        stem = name[:-len(Path(name).suffix)] if Path(name).suffix.lower() in TEXT_SUFFIXES else name
        stem = safe_name(stem.replace('/', ' ').replace('\\', ' '), 60)
        if stem.startswith('.'):
            stem = stem.lstrip('.') or 'Note'
        return stem + suffix

    @staticmethod
    def _clean_text(text: str) -> str:
        text = text.replace('\r\n', '\n').replace('\r', '\n').replace('\x00', '')
        if len(text.encode('utf-8')) > MAX_TEXT_BYTES:
            raise AtelierError('ce texte est trop long pour un seul fichier')
        return text.strip('\n') + '\n' if text.strip() else ''

    def plan_text(self, command: Command) -> tuple[dict[str, Any], str]:
        if not command.name.strip():
            raise AtelierError('quel nom donner au fichier ?')
        name = self.text_name(command.name)
        content = self._clean_text(command.text)
        try:
            existing = self.find(name, TEXT_SUFFIXES)
        except NotFound:
            existing = None
        if command.kind == 'ajouter' and existing is not None:
            if not content:
                raise AtelierError('quoi ajouter ?')
            if existing.stat().st_size > MAX_APPEND_FILE:
                raise AtelierError(f'« {existing.name} » est trop gros pour que NEXUS y écrive')
            try:
                existing.read_text(encoding='utf-8')
            except UnicodeDecodeError:
                raise AtelierError(f'« {existing.name} » n\'est pas un fichier texte lisible') from None
            lines = content.count('\n')
            return ({'operation': 'ajouter', 'cible': str(existing), 'texte': content},
                    f'Ajouter {lines} ligne' + ('s' if lines > 1 else '') + f' à la fin de « {self.shown(existing)} »')
        if command.kind == 'creer' and existing is not None and existing.parent == self.root:
            raise AtelierError(f'« {existing.name} » existe déjà. Pour y écrire : « ajoute à {existing.name} : … »')
        target = self._fresh(self.root, Path(name).stem, Path(name).suffix)
        size = f'{content.count(chr(10))} ligne' + ('s' if content.count('\n') > 1 else '') if content else 'vide'
        return ({'operation': 'creer', 'cible': str(target), 'texte': content},
                f'Créer le fichier texte « {target.name} » ({size}) dans {self.root.name}')

    def do_text(self, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
        target = self._inside(Path(detail['cible']))
        if target.suffix.lower() not in TEXT_SUFFIXES:
            raise AtelierError('NEXUS n\'écrit que des fichiers .txt et .md')
        content = self._clean_text(detail.get('texte', ''))
        if detail['operation'] == 'ajouter':
            if not target.is_file():
                raise AtelierError(f'« {target.name} » n\'existe plus')
            before = target.read_bytes()
            if len(before) > MAX_APPEND_FILE:
                raise AtelierError('fichier trop gros')
            glue = b'' if not before or before.endswith(b'\n') else b'\n'
            with open(target, 'ab') as out:
                out.write(glue + content.encode('utf-8'))
                out.flush()
                os.fsync(out.fileno())
            lines = content.count('\n')
            return ({'operation': 'ajouter', 'cible': str(target), 'avant': len(before), 'apres': digest(target),
                     'lignes': lines},
                    f'Ajouté à « {self.shown(target)} » : {lines} ligne' + ('s' if lines > 1 else ''))
        target = self._fresh(target.parent, target.stem, target.suffix)
        with tempfile.NamedTemporaryFile('wb', dir=target.parent, prefix='.nexus-', delete=False) as tmp:
            tmp.write(content.encode('utf-8'))
            tmp.flush()
            os.fsync(tmp.fileno())
        try:
            self._publish(Path(tmp.name), target)
        finally:
            Path(tmp.name).unlink(missing_ok=True)
        lines = content.count('\n')
        return ({'operation': 'creer', 'cible': str(target), 'crees': [[str(target), digest(target)]]},
                f'Créé : « {self.shown(target)} » (' + (f'{lines} ligne' + ('s' if lines > 1 else '') if lines else 'vide') + ')')

    def open_file(self, path: Path | str) -> str:
        """Ouvre un fichier de l'atelier à l'écran : l'éditeur de texte, ou le lecteur par défaut."""
        target = self._inside(Path(path))
        if not target.exists():
            raise AtelierError('ce fichier n\'existe plus')
        if not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
            raise AtelierError(f'pas d\'écran ici : le fichier est dans {target}')
        program = self.editor() if target.suffix.lower() in TEXT_SUFFIXES else None
        program = program or shutil.which('xdg-open')
        if program is None:
            raise AtelierError('aucun éditeur de texte installé (sudo apt install mousepad)')
        subprocess.Popen([program, str(target)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,   # noqa: S603
                         stderr=subprocess.DEVNULL, start_new_session=True)
        return f'Ouvert : {self.shown(target)}'

    # -- nettoyage ------------------------------------------------------------------
    def _bleachbit(self, mode: str, cleaners: list[str]) -> str:
        folder = self.bleachbit() if self._run is None else Path('/usr/share/bleachbit')
        if folder is None:
            raise AtelierError('BleachBit n\'est pas installé. Sur le PC : sudo apt install bleachbit')
        if not cleaners or any(cleaner not in CLEANERS for cleaner in cleaners):
            raise AtelierError('nettoyeur inconnu de NEXUS')
        python = '/usr/bin/python3' if Path('/usr/bin/python3').exists() else shutil.which('python3') or 'python3'
        code, output = self._exec([python, '-I', '-W', 'ignore', '-c', BLEACHBIT_SNIPPET, str(folder), mode, *cleaners],
                                  timeout=600, env={'LC_ALL': 'C', 'LANGUAGE': 'en', 'PYTHONWARNINGS': 'ignore'})
        if code != 0 and 'Delete' not in output and 'Disk space' not in output:
            raise AtelierError('BleachBit n\'a pas pu s\'exécuter : ' + (output.strip().splitlines() or ['?'])[-1][:160])
        return output

    def available_cleaners(self) -> list[str]:
        try:
            listed = set(self._bleachbit_list())
        except AtelierError:
            return []
        return [cleaner for cleaner in CLEANERS if cleaner in listed]

    def _bleachbit_list(self) -> list[str]:
        folder = self.bleachbit() if self._run is None else Path('/usr/share/bleachbit')
        if folder is None:
            raise AtelierError('BleachBit n\'est pas installé. Sur le PC : sudo apt install bleachbit')
        python = '/usr/bin/python3' if Path('/usr/bin/python3').exists() else shutil.which('python3') or 'python3'
        _code, output = self._exec([python, '-I', '-W', 'ignore', '-c', BLEACHBIT_SNIPPET, str(folder), '--list-cleaners'],
                                   timeout=120, env={'LC_ALL': 'C', 'LANGUAGE': 'en', 'PYTHONWARNINGS': 'ignore'})
        return [line.strip() for line in output.splitlines() if re.fullmatch(r'[a-z_0-9]+\.[a-z_0-9]+', line.strip())]

    def preview_clean(self, cleaners: list[str] | tuple[str, ...]) -> dict[str, Any]:
        """Ce qui serait supprimé, nettoyeur par nettoyeur : tailles mesurées par NEXUS sur les fichiers listés."""
        if os.environ.get('NEXUS_SERVICE', '').strip() == '1':
            # Le service (nexus/service.py) ne voit ni les caches ni la corbeille : dire « rien à nettoyer » serait faux.
            raise AtelierError('le service NEXUS est enfermé hors de ton dossier personnel : le nettoyage se demande '
                               'dans la fenêtre NEXUS, sur le PC')
        wanted = [c for c in self.available_cleaners() if c in cleaners]
        if not wanted:
            raise AtelierError('rien de ce que NEXUS sait nettoyer n\'est présent ici')
        lines, total, count = [], 0, 0
        for cleaner in wanted:
            size = files = 0
            for line in self._bleachbit('--preview', [cleaner]).splitlines():
                match = re.match(r'^Delete\s+\S+\s+(.+)$', line.strip())
                if not match:
                    continue
                path = Path(match.group(1))
                try:
                    if path.is_file() and not path.is_symlink():
                        size += path.stat().st_size
                        files += 1
                except OSError:
                    continue
            if files:
                lines.append({'nettoyeur': cleaner, 'nom': CLEANERS[cleaner], 'octets': size, 'fichiers': files})
                total, count = total + size, count + files
        return {'lignes': lines, 'octets': total, 'fichiers': count}

    def plan_clean(self, command: Command) -> tuple[dict[str, Any], str]:
        preview = self.preview_clean(command.cleaners or tuple(CLEANERS))
        if not preview['fichiers']:
            raise AtelierError('rien à nettoyer : miniatures, caches et corbeille sont déjà vides')
        parts = ', '.join(f"{line['nom']} ({octets(line['octets'])}, {line['fichiers']} fichier"
                          + ('s' if line['fichiers'] > 1 else '') + ')' for line in preview['lignes'])
        return ({'operation': 'nettoyer', 'nettoyeurs': [line['nettoyeur'] for line in preview['lignes']], 'apercu': preview},
                f"Nettoyer l'ordinateur : {octets(preview['octets'])} à libérer — {parts}. Définitif : cela ne se défait pas")

    def do_clean(self, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
        cleaners = [c for c in detail.get('nettoyeurs', []) if c in CLEANERS]
        before = self.preview_clean(cleaners)
        if not before['fichiers']:
            raise AtelierError('il n\'y a plus rien à nettoyer')
        self._bleachbit('--clean', [line['nettoyeur'] for line in before['lignes']])
        try:
            left = self.preview_clean(cleaners)['octets']
        except AtelierError:
            left = 0
        freed = max(0, before['octets'] - left)
        names = ', '.join(line['nom'] for line in before['lignes'])
        return ({**detail, 'libere': freed, 'fichiers': before['fichiers']},
                f'Nettoyé : {octets(freed)} libérés ({names})')

    # -- pour l'activité de NEXUS ---------------------------------------------------
    def plan(self, command: Command) -> tuple[str, dict[str, Any], str]:
        """(geste, détail, phrase d'annonce) pour une demande reconnue."""
        if command.kind in ('creer', 'ajouter'):
            detail, what = self.plan_text(command)
            return 'ecrire', detail, what
        if command.kind == 'nettoyer':
            detail, what = self.plan_clean(command)
            return 'nettoyer', detail, what
        if command.kind == 'convertir':
            from .convertir import plan as plan_conversion
            detail, what = plan_conversion(self, command.wanted)
            return 'convertir', detail, what
        if command.kind == 'doublons':
            from .doublons import plan as plan_copies
            detail, what = plan_copies(self, command.wanted)
            return 'doublons', detail, what
        if command.kind == 'composer':
            from .gabarits import plan as plan_layout
            detail, what = plan_layout(self, command)
            return 'pdf', detail, what
        detail, what = self.plan_pdf(command)
        return 'pdf', detail, what

    def do(self, gesture: str, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
        if gesture == 'pdf':
            return self.do_pdf(detail)
        if gesture == 'ecrire':
            return self.do_text(detail)
        if gesture == 'nettoyer':
            return self.do_clean(detail)
        if gesture == 'convertir':
            from .convertir import do as convert
            return convert(self, detail)
        if gesture == 'doublons':
            from .doublons import do as drop_copies
            return drop_copies(self, detail)
        raise AtelierError('geste inconnu')

    def undo(self, gesture: str, detail: dict[str, Any]) -> str:
        """Défait un geste : le fichier créé part dans `annules`, les lignes ajoutées sont retirées.
        Seulement si rien n'a changé depuis : NEXUS ne défait pas par-dessus ton travail."""
        if gesture == 'doublons':
            from .doublons import undo as restore
            return restore(self, detail)
        if gesture == 'nettoyer':
            raise AtelierError('un nettoyage ne se défait pas : les fichiers sont supprimés')
        if detail.get('operation') == 'ajouter':
            target = self._inside(Path(detail['cible']))
            if not target.is_file() or digest(target) != detail.get('apres'):
                raise AtelierError(f'« {target.name} » a changé depuis : NEXUS n\'y touche pas')
            with open(target, 'r+b') as out:
                out.truncate(int(detail['avant']))
            return f'Lignes retirées de « {self.shown(target)} »'
        created = [(self._inside(Path(path)), sha) for path, sha in detail.get('crees', [])]
        if not created:
            raise AtelierError('rien à défaire')
        changed = [path.name for path, sha in created if not path.is_file() or digest(path) != sha]
        if changed:
            raise AtelierError(f'« {changed[0]} » a été modifié ou déplacé depuis : NEXUS n\'y touche pas')
        bin_dir = self.data / 'annules'
        bin_dir.mkdir(parents=True, exist_ok=True)
        for path, _sha in created:
            shutil.move(str(path), str(self._fresh(bin_dir, path.stem, path.suffix)))
        folder = detail.get('dossier')
        if folder and Path(folder).is_dir() and not any(Path(folder).iterdir()):
            Path(folder).rmdir()
        what = f'« {created[0][0].name} »' if len(created) == 1 else f'{len(created)} fichiers'
        return f'Retiré : {what} (gardé dans {bin_dir})'

    def created(self, detail: dict[str, Any]) -> list[str]:
        """Les fichiers qu'un geste fait a laissés (pour les ouvrir d'un clic)."""
        if detail.get('operation') == 'ajouter':
            return [detail['cible']]
        return [path for path, _sha in detail.get('crees', [])][:1]


def request(atelier: Atelier | None, autonomy: Any, command: Command, source: str, *, sure: bool = True) -> dict[str, Any]:
    """Fait ou propose le geste demandé, selon son niveau : {'etat', 'resume', 'id', 'fichiers'} ; 'etat' peut
    aussi valoir 'refus' (avec la raison dans 'resume') ou 'ouvert'."""
    if atelier is None:
        return {'etat': 'refus', 'resume': 'L\'atelier n\'est pas disponible ici (dossier de documents introuvable).'}
    try:
        if command.kind == 'ouvrir':
            return {'etat': 'ouvert', 'resume': atelier.open_file(atelier.find(command.name, TEXT_SUFFIXES)) + '.'}
        if command.kind == 'convertir' and command.wanted.action == 'infos':      # lire ne change rien : pas un geste
            from .convertir import infos
            return {'etat': 'ouvert', 'resume': infos(atelier, command.wanted)}
        if command.kind == 'doublons' and command.wanted['action'] != 'enlever':
            from .doublons import look
            return {'etat': 'ouvert', 'resume': look(atelier, command.wanted)}
        gesture, detail, what = atelier.plan(command)
    except AtelierError as exc:
        text = str(exc)
        return {'etat': 'refus', 'resume': text[0].upper() + text[1:] + ('' if text.endswith(('.', '?', '…')) else '.')}
    if autonomy is None or not hasattr(autonomy, 'handle_workshop'):
        return {'etat': 'refus', 'resume': 'Ces gestes passent par l\'activité de NEXUS, absente ici.'}
    result = autonomy.handle_workshop(gesture, detail, what, source=source, sure=sure and gesture != 'nettoyer')
    if result is None:
        return {'etat': 'refus', 'resume': f'Ce geste est désactivé (« {gesture} » réglé sur « jamais » dans l\'activité de NEXUS).'}
    act = autonomy.get(result['id']) or {}
    result['fichiers'] = atelier.created(act.get('detail', {})) if result['etat'] == 'fait' else []
    result['geste'] = gesture
    return result


def sentence(result: dict[str, Any]) -> str:
    """La réponse de NEXUS dans la conversation, pour un geste fait, proposé ou refusé."""
    state, summary = result['etat'], result['resume']
    if state in ('refus', 'ouvert'):
        return summary
    if state == 'propose':
        return (f'Je te le propose : {summary}. Rien n\'est fait sans ton « Oui » : bouton sous ce message, activité de '
                f'NEXUS dans l\'appli, ou nexus activite valider {result["id"]}.')
    if state == 'fait':
        undo = '' if result.get('geste') == 'nettoyer' else f' Pour défaire : « Annuler », ou nexus activite annuler {result["id"]}.'
        return summary + '.' + undo
    return 'Impossible : ' + (result.get('erreur') or 'le geste a échoué.')
