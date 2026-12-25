"""Conversions de fichiers : vidéos, sons, photos, documents bureautiques et PDF, avec des logiciels libres.

Le code comprend la demande (« convertis film.avi en mp4 », « allège vacances.mp4 pour l'envoyer par mail »,
« enlève la localisation de photo.jpg »), choisit le logiciel et ses réglages, puis contrôle le résultat. Le modèle
n'intervient pas. L'original n'est jamais modifié : le résultat est un nouveau fichier, posé à côté, qu'on peut annuler.

Un fichier reçu peut être piégé : chaque logiciel tourne dans le bac à sable (nexus/bac.py) quand il fonctionne, sans
réseau, et ne voit que le fichier à convertir (en lecture seule) et un dossier de travail vide.

FFmpeg (vidéo et son), ImageMagick (photos), ExifTool (informations cachées des photos), LibreOffice (documents),
Ghostscript et Poppler (PDF), OCRmyPDF (scans).
"""
from __future__ import annotations

from dataclasses import dataclass, field
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import tempfile
import time
from typing import Any, Callable

VIDEO = ('.mp4', '.mkv', '.avi', '.mov', '.webm', '.m4v', '.mpg', '.mpeg', '.wmv', '.flv', '.3gp', '.mts', '.m2ts', '.ts', '.vob', '.ogv')
AUDIO = ('.mp3', '.wav', '.flac', '.ogg', '.oga', '.opus', '.m4a', '.aac', '.wma', '.amr', '.aiff')
IMAGE = ('.jpg', '.jpeg', '.png', '.webp', '.heic', '.heif', '.avif', '.tif', '.tiff', '.bmp', '.gif')
TEXTE = ('.docx', '.doc', '.odt', '.rtf', '.txt', '.html', '.htm', '.md')
TABLEUR = ('.xlsx', '.xls', '.ods', '.csv')
DIAPOS = ('.pptx', '.ppt', '.odp')
PDF = ('.pdf',)
EVERY = VIDEO + AUDIO + IMAGE + TEXTE + TABLEUR + DIAPOS + PDF

FORMATS = {'jpeg': 'jpg', 'word': 'docx', 'writer': 'odt', 'libreoffice': 'odt', 'texte': 'txt', 'excel': 'xlsx', 'calc': 'ods', 'powerpoint': 'pptx',
           'impress': 'odp', 'tif': 'tiff', 'image': 'jpg', 'images': 'jpg', 'photo': 'jpg', 'photos': 'jpg', 'audio': 'mp3', 'son': 'mp3', 'video': 'mp4',
           **{f: f for f in ('mp4', 'mkv', 'webm', 'gif', 'mp3', 'wav', 'flac', 'ogg', 'opus', 'm4a', 'jpg', 'png', 'webp', 'tiff', 'pdf', 'docx', 'odt',
                             'rtf', 'txt', 'html', 'xlsx', 'ods', 'csv', 'pptx', 'odp')}}
TO_VIDEO, TO_AUDIO, TO_IMAGE = ('mp4', 'mkv', 'webm', 'gif'), ('mp3', 'wav', 'flac', 'ogg', 'opus', 'm4a'), ('jpg', 'png', 'webp', 'tiff')
# Ce qu'on peut faire de chaque famille de fichiers.
TARGETS = {'video': TO_VIDEO + TO_AUDIO, 'audio': TO_AUDIO, 'image': TO_IMAGE + ('pdf',), 'texte': ('pdf', 'docx', 'odt', 'rtf', 'txt', 'html'),
           'tableur': ('pdf', 'xlsx', 'ods', 'csv'), 'diapos': ('pdf', 'pptx', 'odp'), 'pdf': ('jpg', 'png', 'txt')}
NOUNS = {'video': VIDEO, 'videos': VIDEO, 'film': VIDEO, 'films': VIDEO, 'clip': VIDEO, 'photo': IMAGE, 'photos': IMAGE, 'image': IMAGE, 'images': IMAGE,
         'capture': IMAGE, 'musique': AUDIO, 'musiques': AUDIO, 'chanson': AUDIO, 'chansons': AUDIO, 'morceau': AUDIO, 'morceaux': AUDIO,
         'enregistrement': AUDIO, 'enregistrements': AUDIO, 'memo': AUDIO, 'memos': AUDIO, 'son': AUDIO, 'sons': AUDIO, 'audio': AUDIO,
         'tableur': TABLEUR, 'tableau': TABLEUR, 'feuille': TABLEUR, 'presentation': DIAPOS, 'diaporama': DIAPOS, 'scan': PDF + IMAGE, 'scans': PDF + IMAGE,
         'pdf': PDF, 'document': TEXTE + TABLEUR + DIAPOS + PDF, 'documents': TEXTE + TABLEUR + DIAPOS + PDF, 'lettre': TEXTE, 'fichier': EVERY, 'fichiers': EVERY}
MAIL_BYTES = 20_000_000             # la plupart des messageries refusent au-delà de 20 à 25 Mo
MAX_BATCH = 500
LONG = 3 * 3600                     # une longue vidéo demande des heures sur un petit PC
# Pour les personnes : (programme, paquet Debian, ce qu'il fait)
TOOLS = (('ffmpeg', 'ffmpeg', 'convertir, couper et alléger les vidéos et les sons'), ('magick', 'imagemagick', 'convertir et redimensionner les photos'),
         ('exiftool', 'libimage-exiftool-perl', 'voir et enlever les informations cachées des photos'),
         ('soffice', 'libreoffice-writer-nogui libreoffice-calc-nogui libreoffice-impress-nogui', 'convertir les documents Word, Excel et LibreOffice'),
         ('gs', 'ghostscript', 'alléger les PDF'), ('pdftoppm', 'poppler-utils', 'sortir les pages d\'un PDF en images ou en texte'),
         ('ocrmypdf', 'ocrmypdf tesseract-ocr-fra', 'rendre cherchable un document scanné'))

# Tout ce que NEXUS sait utiliser dès que c'est installé : (nom, programmes, paquets Debian, usage).
FREE_SOFTWARE = (
    ('Qalculate!', ('qalc',), 'qalc', 'calculs et unités exacts, sans modèle'),
    ('FFmpeg', ('ffmpeg',), 'ffmpeg', 'convertir, couper, alléger une vidéo ou un son'),
    ('ImageMagick', ('magick', 'convert'), 'imagemagick libheif-plugin-libde265', 'convertir, redimensionner, alléger des photos (HEIC compris)'),
    ('ExifTool', ('exiftool',), 'libimage-exiftool-perl', 'voir et enlever le lieu et les informations cachées des photos'),
    ('LibreOffice', ('soffice',), 'libreoffice-writer-nogui libreoffice-calc-nogui libreoffice-impress-nogui', 'convertir les documents Word, Excel, PowerPoint'),
    ('Ghostscript', ('gs',), 'ghostscript', 'alléger les PDF'),
    ('OCRmyPDF', ('ocrmypdf',), 'ocrmypdf tesseract-ocr-fra', 'rendre cherchable un document scanné'),
    ('Czkawka', ('czkawka_cli',), 'czkawka-cli', 'trouver les copies réduites d\'une même photo'),
    ('OpenSCAD', ('openscad',), 'openscad', 'construire et mesurer une pièce à imprimer en 3D'),
    ('UDisks', ('udisksctl',), 'udisks2', 'lire la santé des disques, sans droits d\'administrateur'),
    ('Podman', ('podman',), 'podman', 'faire tourner la recherche Internet et Home Assistant, isolés'),
)


@dataclass
class Conversion:
    """Une demande comprise. `action` : format, son, couper, alleger, redimensionner, anonymiser, cherchable, assembler, infos."""
    action: str
    names: list[str] = field(default_factory=list)       # noms tels que dits
    suffixes: tuple[str, ...] = EVERY
    to: str = ''
    start: float = 0.0
    end: float = 0.0
    pixels: int = 0
    limit: int = 0                  # taille à ne pas dépasser, en octets
    folder: str = ''                # « toutes les photos du dossier … »
    everything: bool = False        # enlever toutes les informations, pas seulement la position


# ------------------------------------------------------------------------------------------- comprendre la phrase
_FORMAT = '|'.join(sorted(FORMATS, key=len, reverse=True))
_KNOWN = re.compile(r'\.(' + '|'.join(sorted({s[1:] for s in EVERY}, key=len, reverse=True)) + r')\b')
_ARTICLES = r"(?:(?:le|la|les|l|mon|ma|mes|ce|cet|cette|ces|un|une|du|de|des|d|toutes?|tous|fichiers?)\s+)*"
_TIME = r"(?:\d+\s*(?:h|heures?)\s*)?(?:\d+\s*(?:min(?:utes?)?|mn|m)\s*)?\d+\s*(?:s|sec(?:ondes?)?)?|\d+\s*(?:h|heures?|min(?:utes?)?|mn)|\d{1,2}:\d{2}(?::\d{2})?"
_BATCH = re.compile(r"^(?:toutes?\s+|tous\s+)?(?:les|mes)\s+(?P<noun>photos|images|videos|films|musiques|chansons|morceaux|enregistrements|memos|documents|scans|fichiers|pdf)"
                    r"(?:\s+(?:en\s+|au format\s+)?\.?(?P<only>[a-z0-9]{2,5}))??\s+(?:du dossier|dans le dossier|qui sont dans(?: le dossier)?|de mon dossier|dans|du|de)\s+(?P<folder>.+)$")
_CONVERT = re.compile(r"^(?:converti(?:r|s|ssez|t)?|transforme[rsz]?|passe[rsz]?|exporte[rsz]?|mets?|mettre|change[rsz]?|enregistre[rsz]?)\s+(?P<what>.+?)\s+"
                      r"(?:en|au format|vers|dans le format)\s+(?:(?:un|une|des|du|de|fichiers?|formats?|documents?|vrai)\s+)*\.?(?P<to>" + _FORMAT + r")(?:\s+(?P<to2>" + _FORMAT + r"))?\s*$")
_SOUND = re.compile(r"^(?:extrai(?:s|re|t|ts)?|recupere[rsz]?|garde[rsz]?|sor(?:s|t|tir)|prends?|enregistre[rsz]?)\s+(?:seulement |juste |uniquement )?(?:le son|l audio|la bande son|la musique|la piste audio)\s+"
                    r"(?:de|du|des|d)\s+(?P<what>.+?)(?:\s+en\s+(?P<to>" + '|'.join(TO_AUDIO) + r"))?$")
_CUT = re.compile(r"^(?:coupe[rsz]?|garde[rsz]?|extrai(?:s|re|t)|decoupe[rsz]?|prends?)\s+(?:(?:seulement |juste )?(?:un |l )?(?:extrait|passage|morceau) (?:de|du|d)\s+)?(?P<what>.+?)\s+"
                  r"(?:de|entre|depuis)\s+(?P<a>debut|" + _TIME + r")\s+(?:a|et|jusqu a|jusqu au)\s+(?:la\s+)?(?P<b>fin|" + _TIME + r")$")
_HEAD = re.compile(r"^(?:garde[rsz]?|extrai(?:s|re|t)|prends?)\s+(?:seulement |juste |que )?(?:les?|la)\s+(?P<n>\d+)?\s*(?P<which>premieres?|dernieres?)\s+(?P<n2>\d+)?\s*(?P<unit>secondes?|minutes?)\s+(?:de|du|d)\s+(?P<what>.+)$")
_TRIM = re.compile(r"^(?:coupe[rsz]?|enleve[rsz]?|retire[rsz]?|supprime[rsz]?)\s+(?:les?|la)\s+(?P<n>\d+)?\s*(?P<which>premieres?|dernieres?)\s+(?P<n2>\d+)?\s*(?P<unit>secondes?|minutes?)\s+(?:de|du|d)\s+(?P<what>.+)$")
_LIGHT = re.compile(r"^(?:allege[rsz]?|compresse[rsz]?|redui(?:s|re|t|sez)|diminue[rsz]?)\s+(?:(?:la taille|le poids)\s+(?:de|du|des|d)\s+)?(?P<what>.+?)"
                    r"(?:\s+(?:a|sous|a moins de|en dessous de|pour faire moins de|pour qu (?:il|elle|ils|elles) fass?e?n?t? moins de|moins de)\s+(?P<mo>\d+)\s*(?:mo|megas?|mega octets?|megaoctets?))?"
                    r"(?P<mail>\s+(?:pour|afin de|avant de)\s+.*(?:mail|courriel|message|whatsapp|envoyer|envoi).*)?$")
_SIZE = re.compile(r"^(?:redimensionne[rsz]?|redui(?:s|re|t|sez)|agrandi[rst]?|mets?|passe[rsz]?|retaille[rsz]?)\s+(?P<what>.+?)\s+(?:a|en|sur)\s+(?P<px>\d{2,5})(?:\s*(?:x|par|sur)\s*\d{2,5})?\s*(?P<unit>px|pixels?)?(?:\s+de (?:large|largeur|cote|haut|hauteur))?$")
_HIDE = re.compile(r"^(?:enleve[rsz]?|retire[rsz]?|supprime[rsz]?|efface[rsz]?|vire[rsz]?|nettoie|nettoyer)\s+(?P<which>(?:la |les |l )?(?:localisation|geolocalisation|position(?: gps)?|donnees gps|coordonnees gps|gps|lieu|"
                   r"metadonnees|donnees exif|exif|informations cachees|infos cachees|donnees cachees|donnees personnelles))\s+(?:de|du|des|d|sur|dans)\s+(?P<what>.+)$")
_OCR = re.compile(r"^(?:(?:rends?|rendre)\s+(?P<a>.+?)\s+(?:cherchables?|lisibles?|consultables?|selectionnables?)(?: .*)?|"
                  r"(?:reconnais|reconnaitre|recupere|extrais|lis)\s+le texte (?:du|de|des|d)\s+(?P<b>.+)|(?:fais|lance|passe)\s+(?:l |un |une )?(?:ocr|reconnaissance de texte)\s+(?:sur|de|du|d)\s+(?P<c>.+))$")
_JOIN = re.compile(r"^(?:fais|cree[rsz]?|fabrique[rsz]?|prepare[rsz]?)(?: moi)?\s+un (?:seul )?pdf\s+(?:avec|a partir de|des?|de)\s+(?P<a>.+)$|"
                   r"^(?:assemble[rsz]?|reuni[rst]*|regroupe[rsz]?|mets?|rassemble[rsz]?|convertis?|combine[rsz]?)\s+(?P<b>.+?)\s+(?:en|dans)\s+un (?:seul )?pdf$")
_INFOS = re.compile(r"^(?:(?:quelles sont |donne(?: moi)? |montre(?: moi)? |affiche(?: moi)? )?(?:les )?(?:infos?|informations|details|proprietes|caracteristiques|metadonnees)\s+(?:de|du|des|d|sur)\s+(?P<a>.+)|"
                    r"(?:ou|quand|avec quoi|avec quel appareil) (?:a ete|a t elle ete) prise?\s+(?P<b>.+)|(?:combien de temps dure|quelle est la duree (?:de|du|d))\s+(?P<c>.+))$")


def _fold(text: str) -> str:
    from .atelier import fold
    return re.sub(r"(?<=\w)-(?=(?:moi|tu|toi|nous|vous)\b)", ' ', fold(text))


def seconds(text: str) -> float:
    """« 1:20 », « 1 min 20 », « 90 secondes », « 1h02m03 » → secondes."""
    text = text.strip()
    if ':' in text:
        total = 0
        for part in text.split(':'):
            total = total * 60 + int(part)
        return float(total)
    total, rest = 0, re.sub(r'(\d+)\s*h\s*(\d{1,2})$', r'\1 h \2 min', text)       # « 1h02 »
    for pattern, factor in ((r'(\d+)\s*h(?:eures?)?', 3600), (r'(\d+)\s*m(?:in(?:utes?)?|n)?(?![a-z])', 60)):
        match = re.search(pattern, rest)
        if match:
            total += int(match[1]) * factor
            rest = rest.replace(match[0], ' ', 1)
    match = re.search(r'\d+', rest)
    return float(total + (int(match[0]) if match else 0))


def clock(value: float) -> str:
    value = int(round(value))
    hours, minutes, rest = value // 3600, value % 3600 // 60, value % 60
    return f'{hours} h {minutes:02} min' if hours else f'{minutes} min {rest:02} s' if minutes else f'{rest} s'


def _object(original: str, folded: str, span: tuple[int, int]) -> tuple[list[str], tuple[str, ...], str] | None:
    """(noms, suffixes possibles, dossier) désignés par ce morceau de phrase ; None si ce n'est pas un fichier."""
    said, plain = original[span[0]:span[1]].strip(' .«»"'), folded[span[0]:span[1]].strip(' .«»"')
    batch = _BATCH.match(plain)
    if batch and not _KNOWN.search(batch['folder']):
        only = FORMATS.get(batch['only'] or '', batch['only'] or '')
        suffixes = NOUNS[batch['noun']]
        if only:
            suffixes = tuple(s for s in suffixes if s[1:] == only or FORMATS.get(s[1:]) == only or (only in ('heic', 'heif') and s in ('.heic', '.heif')))
        if not suffixes:
            return None
        start = batch.start('folder')
        return [], suffixes, original[span[0]:span[1]].strip(' .«»"')[start:].strip(' «»"\'')
    head = re.match(_ARTICLES, plain)
    said, plain = said[head.end():], plain[head.end():]
    noun = re.match(r"(?P<n>" + '|'.join(sorted(NOUNS, key=len, reverse=True)) + r")\b(?!\.)\s*", plain)
    if _KNOWN.search(plain):
        # « a.jpg, b.jpg et c.jpg » ; un nom peut contenir des espaces : « photo de vacances.jpg »
        parts, names = re.split(r"\s*(?:,|;|\s+et\s+|\s+puis\s+)\s*", said), []
        for part in parts:
            part = re.sub(r"(?i)^(?:(?:le|la|les|mon|ma|mes|fichier|document)\s+|l')+", '', part.strip(' «»"\''))
            if part and not _KNOWN.search(_fold(part)) and names:
                return None
            names.append(part) if part else None
        return names, EVERY, ''
    if noun:
        rest = said[noun.end():].strip()
        rest = re.sub(r"(?i)^(?:(?:de|du|des|la|le|les|qui s'appelle|appel[ée]e?|nomm[ée]e?)\s+|d'|l')+", '', rest)
        if rest and len(rest) < 80:
            return [rest], NOUNS[noun['n']], ''
    return None


def parse(original: str) -> Conversion | None:
    """Reconnaît une demande de conversion ; None si la phrase est autre chose."""
    from .atelier import _POLITE
    original = ' '.join(original.split()).rstrip('!?. ').strip()
    if len(original) > 400:
        return None
    folded = _fold(original)
    polite = _POLITE.match(folded)
    if polite:
        original, folded = original[polite.end():], folded[polite.end():]
    original = re.sub(r"(?i)[\s,]+(?:s'il te pla[iî]t|stp|merci)$", '', original)
    folded = folded[:len(original)]

    def target(match: re.Match, *groups: str) -> tuple[list[str], tuple[str, ...], str] | None:
        group = next((g for g in groups if match[g]), None)
        return _object(original, folded, match.span(group)) if group else None

    match = _JOIN.match(folded)
    if match and (found := target(match, 'a', 'b')) and (found[2] or len(found[0]) > 1 or found[1] == IMAGE):
        names, suffixes, folder = found
        if all(Path(n).suffix.lower() in IMAGE or not Path(n).suffix for n in names):
            return Conversion('assembler', names, IMAGE if suffixes in (EVERY, IMAGE) else suffixes, 'pdf', folder=folder)
    match = _HIDE.match(folded)
    if match and (found := target(match, 'what')):
        everything = not re.search(r'localisation|position|gps|lieu', match['which'])
        return Conversion('anonymiser', found[0], found[1] if found[1] != EVERY else IMAGE + VIDEO + AUDIO + PDF, folder=found[2], everything=everything)
    match = _SOUND.match(folded)
    if match and (found := target(match, 'what')):
        return Conversion('son', found[0], VIDEO if found[1] in (EVERY, VIDEO) else found[1], match['to'] or 'mp3', folder=found[2])
    match = _TRIM.match(folded)
    if match and (match['n'] or match['n2']) and (found := target(match, 'what')) and not found[2]:
        length = float(match['n'] or match['n2']) * (60 if match['unit'].startswith('min') else 1)
        last = match['which'].startswith('dern')
        return Conversion('couper', found[0], VIDEO + AUDIO, start=0 if last else length, end=-length if last else 0)
    match = _HEAD.match(folded)
    if match and (found := target(match, 'what')) and not found[2]:
        length = float(match['n'] or match['n2'] or 1) * (60 if match['unit'].startswith('min') else 1)
        last = match['which'].startswith('dern')
        return Conversion('couper', found[0], VIDEO + AUDIO, start=-length if last else 0, end=0 if last else length)
    match = _CUT.match(folded)
    if match and (found := target(match, 'what')) and not found[2]:
        start, end = 0 if match['a'] == 'debut' else seconds(match['a']), 0 if match['b'] == 'fin' else seconds(match['b'])
        if set(found[1]) & set(VIDEO + AUDIO) and not any(n.lower().endswith('.pdf') for n in found[0]):
            return Conversion('couper', found[0], VIDEO + AUDIO, start=start, end=end)
    match = _SIZE.match(folded)
    if match and (match['unit'] or folded.startswith(('redim', 'retail'))) and (found := target(match, 'what')):
        return Conversion('redimensionner', found[0], IMAGE if found[1] in (EVERY, IMAGE) else found[1], pixels=int(match['px']), folder=found[2])
    match = _CONVERT.match(folded)
    if match and (found := target(match, 'what')):
        to = FORMATS[match['to2'] or match['to']]
        if folded.startswith(('met', 'chang', 'enregistr', 'passe')) and not found[2] and not any(_KNOWN.search(_fold(n)) for n in found[0]):
            return None                       # « mets la photo en fond d'écran », « passe la musique en… »
        return Conversion('format', found[0], found[1], to, folder=found[2])
    match = _OCR.match(folded)
    if match and (found := target(match, 'a', 'b', 'c')) and not found[2]:
        return Conversion('cherchable', found[0], PDF + IMAGE, 'pdf')
    match = _LIGHT.match(folded)
    if match and (found := target(match, 'what')):
        limit = int(match['mo']) * 1_000_000 if match['mo'] else MAIL_BYTES if match['mail'] else 0
        return Conversion('alleger', found[0], found[1] if found[1] != EVERY else VIDEO + AUDIO + IMAGE + PDF, folder=found[2], limit=limit)
    match = _INFOS.match(folded)
    if match and (found := target(match, 'a', 'b', 'c')) and not found[2]:
        return Conversion('infos', found[0], VIDEO + AUDIO + IMAGE if found[1] == EVERY else found[1])
    return None


def family(path: Path | str) -> str:
    suffix = Path(path).suffix.lower()
    for name, suffixes in (('video', VIDEO), ('audio', AUDIO), ('image', IMAGE), ('texte', TEXTE), ('tableur', TABLEUR), ('diapos', DIAPOS), ('pdf', PDF)):
        if suffix in suffixes:
            return name
    return ''


# ------------------------------------------------------------------------------------------- faire
class Outils:
    """Lance les logiciels de conversion, enfermés quand c'est possible, et contrôle ce qu'ils rendent."""

    def __init__(self, box: Any = None, run: Callable[[list[str]], tuple[int, str]] | None = None):
        self._box, self._run = box, run
        self.cancelled: Callable[[], bool] = lambda: False

    @staticmethod
    def program(name: str) -> str | None:
        if name == 'magick':
            return shutil.which('magick') or shutil.which('convert')
        return shutil.which(name)

    def need(self, name: str) -> str:
        found = name if self._run is not None else self.program(name)
        if found is None:
            package = next((p for n, p, _w in TOOLS if n == name), name)
            raise _error(f'il manque un logiciel. Sur le PC : sudo apt install {package}')
        return found

    def _enclosed(self) -> bool:
        if self._run is not None:
            return False
        if self._box is None:
            from .bac import Sandbox
            self._box = Sandbox()
        return not self._box.available()

    def run(self, argv: list[str], sources: list[Path], work: Path, timeout: int = 900) -> tuple[int, str]:
        """Lance `argv`. Le fichier source numéro N s'écrit « {N} » et le dossier de travail « {} »."""
        if self._enclosed():
            shown = {f'{{{i}}}': f'/entree/{i}{p.suffix.lower()}' for i, p in enumerate(sources)}
            folder = '/travail'
        else:
            # Un nom qui commence par un tiret passerait pour une option : les chemins sont toujours absolus.
            shown = {f'{{{i}}}': str(p) for i, p in enumerate(sources)}
            folder = str(work)

        def fill(argument: str) -> str:
            for mark, path in shown.items():
                argument = argument.replace(mark, path)
            return argument.replace('{}', folder)
        command, env = [fill(a) for a in argv], {**os.environ, 'LC_ALL': 'C.UTF-8'}
        if self._run is not None:
            return self._run(command)
        if self._enclosed():
            command, env = self._box.enclose(work, command, {str(p): f'/entree/{i}{p.suffix.lower()}' for i, p in enumerate(sources)}), {}
        output = tempfile.TemporaryFile()
        try:
            process = subprocess.Popen(['/usr/bin/nice', '-n', '10', *command], stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT,   # noqa: S603
                                       env=env, start_new_session=True, cwd=work)
        except OSError as exc:
            return 127, str(exc)
        start, code = time.monotonic(), None
        while code is None:
            try:
                code = process.wait(0.3)
            except subprocess.TimeoutExpired:
                if self.cancelled() or time.monotonic() - start > timeout:
                    os.killpg(process.pid, signal.SIGKILL)
                    process.wait()
                    code = -9
                    if self.cancelled():
                        raise _error('conversion arrêtée à ta demande') from None
        output.seek(max(0, output.seek(0, os.SEEK_END) - 60_000))
        return (code, output.read().decode('utf-8', 'replace')) if code != -9 else (124, 'délai dépassé')

    # -- lire un fichier ------------------------------------------------------------------------
    def probe(self, path: Path) -> dict[str, Any]:
        """Durée, image et son d'une vidéo ou d'un enregistrement."""
        self.need('ffmpeg')
        with tempfile.TemporaryDirectory(prefix='nexus-lire-') as work:
            code, output = self.run(['ffprobe', '-v', 'error', '-protocol_whitelist', 'file', '-show_format', '-show_streams', '-of', 'json', '{0}'],
                                    [path], Path(work), 60)
        try:
            data = json.loads(output[output.index('{'):]) if code == 0 else {}
        except ValueError:
            data = {}
        streams = data.get('streams') or []
        if not streams:
            raise _error(f'« {path.name} » est illisible : fichier abîmé, ou pas une vidéo ni un son')
        video = next((s for s in streams if s.get('codec_type') == 'video' and not (s.get('disposition') or {}).get('attached_pic')), None)
        audio = next((s for s in streams if s.get('codec_type') == 'audio'), None)
        turned = any(abs(int(side.get('rotation') or 0)) % 180 == 90 for side in (video or {}).get('side_data_list') or [])
        size = (int((video or {}).get('width') or 0), int((video or {}).get('height') or 0))
        return {'duree': float((data.get('format') or {}).get('duration') or 0), 'video': (video or {}).get('codec_name', ''),
                'audio': (audio or {}).get('codec_name', ''), 'taille': size[::-1] if turned else size, 'pixels': (video or {}).get('pix_fmt', '')}

    def tags(self, path: Path) -> dict[str, Any]:
        """Les informations cachées d'un fichier (ExifTool)."""
        self.need('exiftool')
        with tempfile.TemporaryDirectory(prefix='nexus-lire-') as work:
            code, output = self.run(['exiftool', '-json', '-n', '-G0', '-a', '{0}'], [path], Path(work), 60)
        try:
            return json.loads(output[output.index('['):output.rindex(']') + 1])[0]
        except (ValueError, IndexError):
            return {}

    # -- produire -------------------------------------------------------------------------------
    def make(self, detail: dict[str, Any], source: Path, work: Path) -> list[Path]:
        """Le ou les fichiers produits, dans `work`, contrôlés."""
        operation, to, kind = detail['operation'], detail.get('vers', ''), family(source)
        if operation == 'cherchable':
            return [self._ocr(source, work)]
        if operation == 'anonymiser':
            return [self._strip(source, work, bool(detail.get('tout')))]
        if kind in ('video', 'audio'):
            return [self._media(detail, source, work)]
        if kind == 'image':
            return [self._image(detail, source, work)]
        if kind == 'pdf':
            return [self._light_pdf(source, work)] if operation == 'alleger' else self._pdf_out(source, work, to)
        return [self._office(source, work, to)]

    def _finish(self, code: int, output: str, produced: Path, what: str) -> Path:
        if code != 0 or not produced.is_file() or produced.stat().st_size == 0:
            lines = [line.strip() for line in output.strip().splitlines() if line.strip()]
            reason = next((line for line in reversed(lines) if re.search(r'(?i)error|invalid|not |fail|denied|no such', line)), lines[-1] if lines else '?')
            raise _error(f'{what} n\'y est pas arrivé : {reason[:160]}')
        return produced

    def _media(self, detail: dict[str, Any], source: Path, work: Path) -> Path:
        info, operation, to = self.probe(source), detail['operation'], detail.get('vers', '')
        audio_only = operation == 'son' or family('x.' + to) == 'audio' or (not to and family(source) == 'audio')
        if audio_only and not info['audio']:
            raise _error(f'« {source.name} » n\'a pas de son')
        if not audio_only and not info['video']:
            raise _error(f'« {source.name} » n\'a pas d\'image')
        to = to or {'audio': source.suffix.lower()[1:] if source.suffix.lower()[1:] in TO_AUDIO else 'mp3'}.get(family(source), 'mp4')
        base = ['ffmpeg', '-hide_banner', '-nostdin', '-v', 'error', '-protocol_whitelist', 'file', '-y']
        length = info['duree']
        start, end = float(detail.get('debut') or 0), float(detail.get('fin') or 0)
        if operation == 'couper':
            start = max(0.0, length + start) if start < 0 else start
            end = length + end if end <= 0 else min(end, length)
            if not length or start >= length or end - start < 0.2:
                raise _error(f'« {source.name} » dure {clock(length)} : ce passage n\'existe pas')
            base += ['-ss', f'{start:.3f}', '-t', f'{end - start:.3f}']
            length = end - start
        base += ['-i', '{0}']
        out = work / f'resultat.{to}'
        sound = {'mp3': ['-c:a', 'libmp3lame', '-q:a', '2'], 'wav': ['-c:a', 'pcm_s16le'], 'flac': ['-c:a', 'flac'], 'ogg': ['-c:a', 'libvorbis', '-q:a', '5'],
                 'opus': ['-c:a', 'libopus', '-b:a', '96k'], 'm4a': ['-c:a', 'aac', '-b:a', '192k']}
        even = 'scale=trunc(iw/2)*2:trunc(ih/2)*2'
        attempts: list[list[str]] = []
        if audio_only:
            light = ['-c:a', 'libopus', '-b:a', '48k'] if to == 'opus' else ['-c:a', 'libmp3lame', '-b:a', '96k']
            if operation == 'alleger' and to not in ('opus', 'mp3'):
                to, out = 'mp3', work / 'resultat.mp3'
            attempts.append(['-map', '0:a:0', '-vn', *(light if operation == 'alleger' else sound[to])])
        elif operation == 'alleger':
            limit, fit = int(detail.get('limite') or 0), "scale='if(gt(iw,ih),min(1280,iw),-2)':'if(gt(iw,ih),-2,min(1280,ih))'," + even
            quality = ['-crf', '28']
            if limit:
                rate = int(limit * 8 * 0.92 / max(length, 1)) - 80_000
                if rate < 180_000:
                    raise _error(f'« {source.name} » dure {clock(length)} : à moins de {_size(limit)} l\'image serait illisible. Coupe un passage plus court')
                quality = ['-crf', '26', '-maxrate', str(min(rate, 6_000_000)), '-bufsize', str(min(rate, 6_000_000))]   # au mieux, sans dépasser
                if rate < 700_000:
                    fit = "scale='if(gt(iw,ih),min(854,iw),-2)':'if(gt(iw,ih),-2,min(854,ih))'," + even
            common = ['-map', '0:v:0', '-map', '0:a:0?', '-c:v', 'libx264', *quality, '-preset', 'medium', '-pix_fmt', 'yuv420p', '-vf', fit]
            attempts.append([*common, '-c:a', 'aac', '-b:a', '80k' if limit else '96k', '-movflags', '+faststart'])
        elif to == 'gif':
            if length > 60:
                raise _error(f'« {source.name} » dure {clock(length)} : une image animée se limite à 60 s. Coupe d\'abord le passage voulu')
            attempts.append(['-an', '-vf', "fps=12,scale='min(480,iw)':-2:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse"])
        elif to == 'webm':
            attempts.append(['-map', '0:v:0', '-map', '0:a:0?', '-c:v', 'libvpx-vp9', '-crf', '32', '-b:v', '0', '-deadline', 'good', '-cpu-used', '4',
                             '-row-mt', '1', '-pix_fmt', 'yuv420p', '-c:a', 'libopus', '-b:a', '128k'])
        else:
            # Quand l'image et le son conviennent déjà, on change seulement la boîte : immédiat et sans perte.
            if operation == 'format' and to == 'mkv':
                attempts.append(['-map', '0:v', '-map', '0:a?', '-map', '0:s?', '-c', 'copy'])
            elif operation == 'format' and info['video'] == 'h264' and info['pixels'] in ('yuv420p', 'yuvj420p') and info['audio'] in ('aac', 'mp3', ''):
                attempts.append(['-map', '0:v:0', '-map', '0:a:0?', '-c', 'copy', '-movflags', '+faststart'])
            attempts.append(['-map', '0:v:0', '-map', '0:a:0?', '-c:v', 'libx264', '-crf', '20', '-preset', 'medium', '-pix_fmt', 'yuv420p', '-vf', even,
                             '-c:a', 'aac', '-b:a', '160k', *(['-movflags', '+faststart'] if to == 'mp4' else [])])
        problem: Exception | None = None
        for options in attempts:
            code, output = self.run([*base, *options, '{}/' + out.name], [source], work, LONG)
            try:
                self._finish(code, output, out, 'FFmpeg')
                made = self.probe(out)
                if to != 'gif' and length and abs(made['duree'] - length) > max(1.0, 0.03 * length):
                    raise _error(f'le résultat dure {clock(made["duree"])} au lieu de {clock(length)} : fichier d\'origine sans doute abîmé')
                return out
            except Exception as exc:                       # la copie directe a échoué : on ré-encode
                problem = exc
        raise problem or _error('FFmpeg n\'a rien rendu')

    def _image(self, detail: dict[str, Any], source: Path, work: Path) -> Path:
        tool, operation = self.need('magick'), detail['operation']
        to = detail.get('vers') or {'.jpeg': 'jpg', '.jpg': 'jpg', '.png': 'png', '.webp': 'webp', '.tif': 'tiff', '.tiff': 'tiff'}.get(source.suffix.lower(), 'jpg')
        if to == 'pdf':
            return self.join([source], work)
        reader = {'jpg': 'jpeg', 'tif': 'tiff', 'heif': 'heic'}.get(source.suffix.lower()[1:], source.suffix.lower()[1:])
        out = work / f'resultat.{to}'
        # Le format d'entrée est imposé : ImageMagick ne devine pas d'après le contenu, un faux « .jpg » est refusé.
        argv = [tool, '-limit', 'memory', '1GiB', '-limit', 'map', '2GiB', f'{reader}:{{0}}[0]', '-auto-orient']
        if operation == 'redimensionner':
            argv += ['-resize', f'{int(detail["pixels"])}x{int(detail["pixels"])}>', '-quality', '90']
        elif operation == 'alleger':
            argv += ['-resize', '1920x1920>', '-quality', '80']
        else:
            argv += ['-quality', '92']
        if to == 'jpg':
            argv += ['-background', 'white', '-flatten']
        code, output = self.run([*argv, f'{ {"jpg": "jpeg"}.get(to, to)}:{{}}/{out.name}'], [source], work, 300)
        return self._finish(code, output, out, 'ImageMagick')

    def join(self, sources: list[Path], work: Path) -> Path:
        """Des images, une par page A4, dans un PDF. Les JPEG y entrent tels quels, sans perte."""
        ready, tool = [], self.need('magick')
        for index, source in enumerate(sources):
            reader = {'jpg': 'jpeg', 'tif': 'tiff', 'heif': 'heic'}.get(source.suffix.lower()[1:], source.suffix.lower()[1:])
            page = work / f'page{index:04}.jpg'
            code, output = self.run([tool, f'{reader}:{{0}}[0]', '-auto-orient', '-resize', '3000x3000>', '-background', 'white', '-flatten', '-quality', '88',
                                     f'jpeg:{{}}/{page.name}'], [source], work, 300)
            ready.append(self._finish(code, output, page, 'ImageMagick'))
        out = work / 'resultat.pdf'
        script = ('import sys, img2pdf; a4 = (img2pdf.mm_to_pt(210), img2pdf.mm_to_pt(297)); '
                  'open(sys.argv[1], "wb").write(img2pdf.convert(sys.argv[2:], layout_fun=img2pdf.get_layout_fun(a4, None, (28, 28), img2pdf.FitMode.into, True)))')
        code, output = self.run(['/usr/bin/python3', '-I', '-c', script, '{}/resultat.pdf', *['{}/' + p.name for p in ready]], [], work, 300)
        return self._finish(code, output, out, 'La mise en PDF')

    def _strip(self, source: Path, work: Path, everything: bool) -> Path:
        """Une copie sans la position GPS (ou sans aucune information cachée), relue pour en être sûr."""
        kind, out = family(source), work / f'resultat{source.suffix.lower()}'
        if kind in ('video', 'audio'):
            self.need('ffmpeg')
            code, output = self.run(['ffmpeg', '-hide_banner', '-nostdin', '-v', 'error', '-protocol_whitelist', 'file', '-i', '{0}', '-map', '0:v?', '-map', '0:a?', '-c', 'copy',
                                     '-map_metadata', '-1', '-map_metadata:s', '-1', '-map_chapters', '-1', '-fflags', '+bitexact', '{}/' + out.name], [source], work, 1800)
            self._finish(code, output, out, 'FFmpeg')
        elif kind == 'image':
            self.need('exiftool')
            shutil.copyfile(source, out)
            wipe = ['-all=', '-tagsfromfile', '@', '-Orientation', '-ICC_Profile'] if everything else ['-gps:all=', '-xmp:geotag=', '-XMP-exif:GPS*=', '-IPTC:City=', '-IPTC:Sub-location=',
                                                                                                       '-XMP-photoshop:City=', '-XMP-iptcCore:Location=', '-XMP-iptcExt:all=']
            code, output = self.run(['exiftool', '-overwrite_original', '-m', *wipe, '{}/' + out.name], [], work, 120)
            self._finish(code, output, out, 'ExifTool')
        else:
            raise _error('je sais enlever ces informations d\'une photo, d\'une vidéo ou d\'un son, pas de ce type de fichier')
        left = [key for key in self.tags(out) if re.search(r'(?i)gps|location|geotag', key.partition(':')[2])]
        if left:
            raise _error('il reste une position dans le fichier : je préfère ne pas te le donner comme propre')
        return out

    def _light_pdf(self, source: Path, work: Path) -> Path:
        self.need('gs')
        out = work / 'resultat.pdf'
        code, output = self.run(['gs', '-dSAFER', '-dBATCH', '-dNOPAUSE', '-dQUIET', '-sDEVICE=pdfwrite', '-dCompatibilityLevel=1.6', '-dPDFSETTINGS=/ebook',
                                 '-dDetectDuplicateImages=true', '-sOutputFile={}/resultat.pdf', '{0}'], [source], work, 1800)
        self._finish(code, output, out, 'Ghostscript')
        if self.pages(out) != self.pages(source):
            raise _error('le PDF allégé n\'a pas le même nombre de pages : je ne le garde pas')
        return out

    def pages(self, path: Path) -> int:
        self.need('pdftoppm')
        with tempfile.TemporaryDirectory(prefix='nexus-lire-') as work:
            _code, output = self.run(['pdfinfo', '{0}'], [path], Path(work), 60)
        match = re.search(r'(?m)^Pages:\s+(\d+)', output)
        if not match:
            raise _error(f'« {path.name} » est illisible' + (' : il est protégé par un mot de passe' if 'password' in output.lower() else ''))
        return int(match[1])

    def _pdf_out(self, source: Path, work: Path, to: str) -> list[Path]:
        pages = self.pages(source)
        if to == 'txt':
            out = work / 'resultat.txt'
            code, output = self.run(['pdftotext', '-layout', '-enc', 'UTF-8', '{0}', '{}/resultat.txt'], [source], work, 300)
            self._finish(code, output, out, 'Poppler')
            if len(out.read_text('utf-8', 'replace').split()) < 3:
                raise _error(f'« {source.name} » ne contient que des images. Dis d\'abord : « rends {source.name} cherchable »')
            return [out]
        if pages > 200:
            raise _error(f'« {source.name} » a {pages} pages : je m\'arrête à 200 images')
        code, output = self.run(['pdftoppm', '-r', '150', *(['-jpeg', '-jpegopt', 'quality=90'] if to == 'jpg' else ['-png']), '{0}', '{}/page'], [source], work, 1800)
        made = sorted(work.glob('page*.jpg' if to == 'jpg' else 'page*.png'))
        if code != 0 or len(made) != pages:
            raise _error('Poppler n\'a pas pu sortir toutes les pages')
        return made

    def _ocr(self, source: Path, work: Path) -> Path:
        self.need('ocrmypdf')
        before = 0
        if family(source) == 'image':
            source, before = self.join([source], work).rename(work / 'scan.pdf'), 1
        else:
            before = self.pages(source)
        out = work / 'resultat.pdf'
        code, output = self.run(['ocrmypdf', '-l', 'fra+eng', '--skip-text', '--rotate-pages', '--deskew', '--output-type', 'pdf', '--jobs', str(max(1, (os.cpu_count() or 2) - 1)),
                                 '--quiet', '{0}', '{}/resultat.pdf'], [source], work, LONG)
        self._finish(code, output, out, 'OCRmyPDF')
        if self.pages(out) != before:
            raise _error('le PDF rendu n\'a pas le même nombre de pages : je ne le garde pas')
        code, output = self.run(['pdftotext', '{0}', '-'], [out], work, 300)
        if len(output.split()) < 3:
            raise _error(f'je ne lis aucun texte dans « {source.name} »')
        return out

    def _office(self, source: Path, work: Path, to: str) -> Path:
        self.need('soffice')
        code, output = self.run(['soffice', '-env:UserInstallation=file://{}/profil', '--headless', '--norestore', '--nolockcheck', '--convert-to',
                                 {'txt': 'txt:Text (encoded):UTF8', 'csv': 'csv:Text - txt - csv (StarCalc):59,34,76,1'}.get(to, to), '--outdir', '{}/sortie', '{0}'], [source], work, 300)
        made = [p for p in (work / 'sortie').glob('*') if p.is_file()] if (work / 'sortie').is_dir() else []
        out = self._finish(code, output, made[0] if made else work / 'rien', 'LibreOffice')
        if to == 'pdf':
            self.pages(out)
        return out

    # -- renseigner -----------------------------------------------------------------------------
    def describe(self, path: Path) -> str:
        """« film.mp4 : vidéo de 12 min 05 s, 1920 × 1080, 350 Mo… », écrit par le code."""
        kind, facts = family(path), [_size(path.stat().st_size)]
        if kind in ('video', 'audio'):
            info = self.probe(path)
            facts.insert(0, ('vidéo' if info['video'] else 'son') + f' de {clock(info["duree"])}')
            if info['video']:
                facts.insert(1, f'{info["taille"][0]} × {info["taille"][1]}')
                facts.append(f'image {info["video"]}, ' + (f'son {info["audio"]}' if info['audio'] else 'sans son'))
        elif kind == 'pdf':
            facts.insert(0, f'{self.pages(path)} page(s)')
        tags = {}
        if kind in ('image', 'video'):
            try:
                tags = {key.partition(':')[2]: value for key, value in self.tags(path).items()}
            except Exception as exc:                       # ExifTool absent : la photo a au moins sa taille
                if kind == 'image':
                    raise exc
        if kind == 'image' and tags.get('ImageWidth'):
            facts.insert(0, f'photo de {tags["ImageWidth"]} × {tags.get("ImageHeight", "?")}')
        taken = re.match(r'(\d{4}):(\d\d):(\d\d) (\d\d):(\d\d)', str(tags.get('DateTimeOriginal') or tags.get('CreateDate') or ''))
        if taken and taken[1] > '1980':
            facts.append(f'prise le {taken[3]}/{taken[2]}/{taken[1]} à {taken[4]} h {taken[5]}')
        camera = ' '.join(dict.fromkeys(str(tags.get(k) or '').strip() for k in ('Make', 'Model'))).strip()
        if camera:
            facts.append(f'avec {camera[:60]}')
        text = f'{path.name} : ' + ', '.join(facts) + '.'
        try:
            latitude, longitude = float(tags['GPSLatitude']), float(tags['GPSLongitude'])
            text += (f'\nElle contient l\'endroit exact où elle a été prise ({latitude:.4f}, {longitude:.4f}). Pour la partager sans, dis : '
                     f'« enlève la localisation de {path.name} ».')
        except (KeyError, TypeError, ValueError):
            if kind == 'image':
                text += '\nElle ne contient pas de position GPS.'
        return text


def _error(text: str) -> Exception:
    from .atelier import AtelierError
    return AtelierError(text)


def _size(value: float) -> str:
    from .atelier import octets
    return octets(int(value))


# ------------------------------------------------------------------------------------------- le geste de l'atelier
def _sources(atelier: Any, wanted: Conversion) -> tuple[list[Path], Path | None]:
    if wanted.folder:
        folder = atelier.find_folder(wanted.folder)
        files = sorted((p for p in folder.iterdir() if p.is_file() and not p.is_symlink() and not p.name.startswith('.') and p.suffix.lower() in wanted.suffixes),
                       key=lambda p: [int(x) if x.isdigit() else x for x in re.split(r'(\d+)', p.name.lower())])
        if not files:
            raise _error(f'aucun fichier de ce type dans « {atelier.shown(folder)} »')
        if len(files) > MAX_BATCH:
            raise _error(f'{len(files)} fichiers d\'un coup : je m\'arrête à {MAX_BATCH}')
        return files, folder
    found = []
    for name in wanted.names:
        bare = re.sub(r'(?i)^(?:' + '|'.join(NOUNS) + r'|vid[ée]os?|pr[ée]sentation)\s+(?:de\s+|du\s+|des\s+)?', '', name)
        try:
            found.append(atelier.find(name, wanted.suffixes, everywhere=True))
        except Exception:
            if bare == name or not bare:
                raise
            found.append(atelier.find(bare, wanted.suffixes, everywhere=True))
    return found, None


def infos(atelier: Any, wanted: Conversion) -> str:
    return '\n'.join(atelier.outils().describe(path) for path in _sources(atelier, wanted)[0][:5])


def plan(atelier: Any, wanted: Conversion) -> tuple[dict[str, Any], str]:
    """Le détail du geste et la phrase qui l'annonce. Refuse tout de suite ce qui n'a pas de sens."""
    sources, folder = _sources(atelier, wanted)
    action, to = wanted.action, wanted.to
    for path in sources:
        kind = family(path)
        if action == 'format':
            if kind == 'pdf' and to in ('docx', 'odt', 'rtf', 'html'):
                raise _error('un PDF ne se retransforme pas proprement en document à modifier. Je peux en sortir le texte : '
                             f'« convertis {path.name} en txt »')
            if to not in TARGETS.get(kind, ()):
                raise _error(f'je ne sais pas transformer « {path.name} » en {to}. Possible : {", ".join(TARGETS.get(kind, ())) or "rien"}')
            if FORMATS.get(path.suffix.lower()[1:], path.suffix.lower()[1:]) == to:
                raise _error(f'« {path.name} » est déjà en {to}')
        elif action in ('son', 'couper') and kind not in ('video', 'audio'):
            raise _error(f'« {path.name} » n\'est ni une vidéo ni un son')
        elif action in ('redimensionner', 'assembler') and kind != 'image':
            raise _error(f'« {path.name} » n\'est pas une image')
        elif action == 'alleger' and kind not in ('video', 'audio', 'image', 'pdf'):
            raise _error(f'je sais alléger une vidéo, un son, une photo ou un PDF, pas « {path.name} »')
    if action == 'redimensionner' and not 16 <= wanted.pixels <= 20000:
        raise _error('taille en pixels hors limites')
    detail = {'operation': action, 'sources': [str(p) for p in sources], 'vers': to, 'debut': wanted.start, 'fin': wanted.end, 'pixels': wanted.pixels,
              'limite': wanted.limit, 'tout': wanted.everything, 'lot': str(folder) if folder else ''}
    name = f'« {atelier.shown(sources[0])} »' if len(sources) == 1 else f'{len(sources)} fichiers' + (f' de « {atelier.shown(folder)} »' if folder else '')
    total = _size(sum(p.stat().st_size for p in sources))
    what = {'format': f'convertir {name} en {to}', 'son': f'extraire le son de {name} en {to or "mp3"}', 'couper': f'couper {name}', 'alleger': f'alléger {name} ({total})',
            'redimensionner': f'redimensionner {name} à {wanted.pixels} pixels au plus', 'anonymiser': f'faire une copie de {name} sans ' + ('ses informations cachées' if wanted.everything else 'sa localisation'),
            'cherchable': f'reconnaître le texte de {name}', 'assembler': f'réunir {name} dans un PDF'}[action]
    return detail, what


def _label(detail: dict[str, Any]) -> str:
    return {'alleger': ' (allégé)', 'redimensionner': f' ({detail.get("pixels")} px)', 'anonymiser': ' (sans infos)' if detail.get('tout') else ' (sans position)',
            'couper': ' (extrait)', 'cherchable': ' (texte)'}.get(detail['operation'], '')


def do(atelier: Any, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
    from .atelier import AtelierError, digest
    tools, sources = atelier.outils(), [atelier._inside(Path(p)) for p in detail['sources']]
    if not sources or not all(p.is_file() for p in sources):
        raise _error('un des fichiers a été déplacé ou supprimé depuis')
    home, made, kept, failed, folder = sources[0].parent, [], [], [], None
    try:
        with tempfile.TemporaryDirectory(prefix='.nexus-atelier-', dir=home) as tmp:
            if detail['operation'] == 'assembler':
                target = atelier._fresh(home, sources[0].stem if not detail.get('lot') else Path(detail['lot']).name, '.pdf')
                atelier._publish(tools.join(sources, Path(tmp)), target)
                made.append(target)
            else:
                if detail.get('lot') and len(sources) > 1:
                    folder = atelier._fresh(home, home.name + (_label(detail) or f' ({detail["vers"]})'), '')
                for index, source in enumerate(sources):
                    work = Path(tmp) / str(index)
                    work.mkdir()
                    try:
                        results = tools.make(detail, source, work)
                        if detail['operation'] == 'alleger' and results[0].stat().st_size > 0.9 * source.stat().st_size:
                            kept.append(source.name)          # déjà léger : une copie moins belle et à peine plus petite n'aide pas
                            continue
                        place = folder or home
                        if len(results) > 1:
                            place = folder = atelier._fresh(home, source.stem + ' (images)', '')
                        place.mkdir(exist_ok=True)
                        for number, result in enumerate(results, 1):
                            stem = source.stem + _label(detail) + (f' - page {number}' if len(results) > 1 else '')
                            target = atelier._fresh(place, stem, result.suffix)
                            atelier._publish(result, target)
                            made.append(target)
                    except AtelierError as exc:
                        if len(sources) == 1 or tools.cancelled():
                            raise
                        failed.append(f'{source.name} ({exc})')
                    finally:
                        shutil.rmtree(work, ignore_errors=True)
    except PermissionError:
        raise _error(f'je n\'ai pas le droit d\'écrire dans « {home.name} »') from None
    except OSError as exc:
        raise _error('il n\'y a plus de place sur le disque' if exc.errno == 28 else f'écriture impossible ({exc.strerror})') from None
    if not made:
        if kept:
            raise _error(f'« {kept[0]} » est déjà léger ({_size(sources[0].stat().st_size)}) : je ne gagne presque rien' if len(kept) == 1 else 'ces fichiers sont déjà légers : je ne gagne presque rien')
        raise _error('rien n\'a pu être converti : ' + '; '.join(failed)[:300])
    before, after = sum(p.stat().st_size for p in sources), sum(p.stat().st_size for p in made)
    if len(made) == 1:
        summary = f'Créé : « {atelier.shown(made[0])} » ({_size(after)}' + (f' au lieu de {_size(before)}' if detail['operation'] in ('alleger', 'redimensionner') else '') + ')'
    else:
        summary = f'Créé : {len(made)} fichiers dans « {atelier.shown(made[0].parent)} » ({_size(after)}' + (f' au lieu de {_size(before)}' if detail['operation'] in ('alleger', 'redimensionner') else '') + ')'
    limit = int(detail.get('limite') or 0)
    if limit and after > limit:
        summary += f'. Attention, c\'est encore plus que les {_size(limit)} voulus'
    if kept:
        summary += f'. {len(kept)} fichier(s) déjà léger(s) laissé(s) de côté'
    if failed:
        summary += f'. {len(failed)} en échec : ' + '; '.join(failed)[:300]
    summary += '. L\'original n\'a pas été touché' if len(sources) == 1 else '. Les originaux n\'ont pas été touchés'
    return {**detail, 'crees': [[str(p), digest(p)] for p in made], 'dossier': str(folder) if folder else ''}, summary
