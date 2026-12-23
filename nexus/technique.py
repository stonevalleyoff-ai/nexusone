"""Notices et schémas de travail : une bibliothèque à part, des réponses citées, des repères localisés.

- À part : son dossier (`~/Notices`) et sa base sont distincts de ceux des papiers personnels.
  Rien n'y est classé ni rangé ; le modèle n'est jamais entraîné dessus, il lit des extraits.
- Texte : même indexation que la bibliothèque (pdftotext, reconnaissance des scans, recherche
  par le sens et par mots), avec des limites plus larges (longues notices).
- Schémas : la position de chaque mot est relevée (pdftotext -bbox, ou tesseract sur un scan).
  Une page faite de mots épars est une planche ; ses repères (K12, X1:4, -Q3…) sont indexés
  avec leur emplacement, et la grille du folio (colonnes 1-8, lignes A-F) est retrouvée.
- Montrer : la planche est rendue en image, le repère encadré. NEXUS ne « lit » pas le câblage :
  il retrouve la bonne planche et la montre, la personne lit.
- Garde-fous, par le code : pas d'extrait pertinent, pas de réponse du modèle ; une valeur
  chiffrée de la réponse qui ne figure dans aucun extrait est signalée.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import html
import json
from pathlib import Path
import re
import struct
import tempfile
import unicodedata
import zlib
from typing import Any, Callable

from .library import IMAGE_SUFFIXES, OCR_DPI, OCR_MIN_CHARS, STOPWORDS, Library, Run, _exec, clean, to_blob
from .ollama import OllamaError

MAX_PAGES = 2000                 # une notice complète
MAX_OCR_PAGES = 800              # pages scannées reconnues par document
MAX_FILE_BYTES = 500 * 2**20
MAX_LABELS_PER_PAGE = 3000
SCHEMA_MIN_WORDS = 10            # en dessous, trop peu de texte pour juger
SCHEMA_MAX_PROSE = 0.4           # part des mots pris dans une ligne de texte suivie (4 mots et plus)
OCR_MIN_CONF = 40                # confiance tesseract en dessous de laquelle un mot est ignoré
CHUNK_CHARS = 420                # passages courts : une valeur par extrait plutôt qu'une page entière
CHUNK_OVERLAP = 100
# Plancher de similarité : en dessous, l'extrait est hors sujet. La similarité seule ne dit pas si la
# notice répond (mesuré avec bge-m3 : 0,42 pour un bon extrait, 0,53 pour un sujet voisin mais absent) :
# ce sont les mots de la question absents de toutes les notices qui le disent (voir `missing`).
MIN_COS = 0.30
NOT_FOUND = 'Je ne trouve pas cette information dans les notices.'
RENDER_WIDTH = 1600              # largeur en points d'image d'une planche entière
ZOOM_DPI = 200
ZOOM_SHARE = 0.34                # part de la planche montrée autour d'un repère
MARK = bytes((224, 32, 32))      # cadre rouge autour du repère

PAGE_RE = re.compile(r'<page width="([\d.]+)" height="([\d.]+)">(.*?)</page>', re.S)
WORD_RE = re.compile(r'<word xMin="([-\d.]+)" yMin="([-\d.]+)" xMax="([-\d.]+)" yMax="([-\d.]+)">(.*?)</word>')
EDGE = '()[]{}<>.,;:\'"«»!?*|'
# Un repère cité dans une question : lettres et chiffres mêlés (K12, X1:4, 6ES7, E042), signes d'aspect admis.
QUESTION_LABEL_RE = re.compile(r'(?<![\w])[-=+]?(?=[\w.:/+-]*\d)(?=[\w.:/+-]*[A-Za-z])[A-Za-z0-9][\w.:/+-]{1,23}(?![\w])')
CUE_RE = re.compile(r'\b(notices?|manuels?|schemas?|planches?|folios?|reperes?|documentation technique|doc technique)\b')
LOCATE_RE = re.compile(r"\b(ou (est|sont|se trouve\w*|trouver|voir)|(montre|affiche|localise)[sz]?[- ](moi|nous)\b|"
                       r"(montre|affiche|localise)[rsz]? (le|la|les|l|ou)\b|"
                       r"sur quel(le)? (page|planche|folio|schema)|quel(le)? (page|planche|folio))")
UNIT_RE = re.compile(r'^\d+(?:[.,]\d+)?[A-Za-zµ°Ω%/]{1,5}\d?$')     # « 24V », « 5,5kW », « 42m3/h » : une valeur
# Mots d'une question qui ne désignent rien : leur absence des notices ne veut rien dire.
GENERIC = set('''quel quelle quels quelles comment combien pourquoi faut faire fait mettre met signifie veut dire
trouve trouver sert servent sont est avoir etre peut doit doivent quoi cela cette faudrait puis avant apres
pendant chaque tous toutes tout toute temps fois cas besoin valeur valeurs reglage reglages regler notice notices
manuel schema schemas planche planches page pages repere reperes folio donne donner indique indiquer attendre
montre affiche localise utiliser utilise changer remplacer verifier controler quand selon entre dans avec sans
pour chez leur leurs autre autres plus moins tres bien venir vient viennent cote maxi mini partir quantite combien environ'''.split())
FOLLOW_UP_RE = re.compile(r'^\s*(et\b|pareil\b|meme question\b|idem\b)')
CONFUSABLE = str.maketrans('OISB', '0158')      # lectures voisines sur un scan : O/0, I/1, S/5, B/8
NUMBER_RE = re.compile(r'(?<![\w.,])\d+(?:[.,]\d+)?')
CITATION_RE = re.compile(r'\[[^\]\n]*\]|\b(?:pages?|p\.|planches?|folios?|extraits?|etapes?|étapes?)\s*\d+(?:\s*(?:,|et|à|-)\s*\d+)*', re.I)
LIST_NUMBER_RE = re.compile(r'^\s*\d+\s*[.)]\s', re.M)
THOUSANDS_RE = re.compile(r'(?<=\d)[ \u00a0\u202f](?=\d{3}(?!\d))')


def fold(text: str) -> str:
    """Minuscules sans accents, pour comparer des mots."""
    return ''.join(c for c in unicodedata.normalize('NFD', text.lower()) if unicodedata.category(c) != 'Mn')


# ------------------------------------------------------------------------- mots et positions
@dataclass(frozen=True)
class Word:
    text: str
    x0: float       # positions ramenées à la page : 0 à gauche et en haut, 1 à droite et en bas
    y0: float
    x1: float
    y1: float


@dataclass
class PageWords:
    number: int
    width: float    # points PDF (1/72 de pouce), ou points d'image pour une photo
    height: float
    words: list[Word] = field(default_factory=list)
    source: str = 'pdf'     # 'pdf' : texte du fichier ; 'ocr' : reconnu sur une image


def bbox_pages(path: Path, run: Run | None = None, max_pages: int = MAX_PAGES) -> list[PageWords]:
    """Les mots de chaque page d'un PDF, avec leur position (pdftotext -bbox)."""
    code, out = _exec(['pdftotext', '-bbox', '-enc', 'UTF-8', '-l', str(max_pages), str(path), '-'], run,
                      timeout=120 + max_pages // 4)
    if code != 0:
        raise ValueError('PDF illisible (protégé ou endommagé)')
    pages = []
    for number, match in enumerate(PAGE_RE.finditer(out.decode('utf-8', errors='replace')), 1):
        width, height = float(match.group(1)) or 1.0, float(match.group(2)) or 1.0
        words = []
        for x0, y0, x1, y1, text in WORD_RE.findall(match.group(3)):
            text = html.unescape(text).strip()
            if text:
                words.append(Word(text, float(x0) / width, float(y0) / height, float(x1) / width, float(y1) / height))
        pages.append(PageWords(number, width, height, words))
    return pages


def tsv_words(image: Path, run: Run | None, languages: str, dpi: int | None = None) -> PageWords | None:
    """Les mots épars d'une image, avec leur position (tesseract, mode « texte clairsemé »)."""
    extra = ['--dpi', str(dpi)] if dpi else []
    code, out = _exec(['tesseract', str(image), 'stdout', '-l', languages, '--psm', '11', *extra, 'tsv'], run)
    if code != 0:
        return None
    width = height = 0.0
    raw: list[tuple[str, float, float, float, float]] = []
    for line in out.decode('utf-8', errors='replace').splitlines()[1:]:
        cells = line.split('\t')
        if len(cells) < 12:
            continue
        try:
            level, left, top, wide, high, conf = (int(cells[0]), float(cells[6]), float(cells[7]),
                                                  float(cells[8]), float(cells[9]), float(cells[10]))
        except ValueError:
            continue
        if level == 1:
            width, height = wide, high
        elif level == 5 and conf >= OCR_MIN_CONF and cells[11].strip():
            raw.append((cells[11].strip(), left, top, left + wide, top + high))
    if not width or not height:
        return None
    words = [Word(text, x0 / width, y0 / height, x1 / width, y1 / height) for text, x0, y0, x1, y1 in raw]
    return PageWords(1, width, height, words, 'ocr')


def ocr_page_words(path: Path, number: int, run: Run | None, languages: str) -> PageWords | None:
    """Les mots épars d'une page scannée d'un PDF (rendue en image, puis reconnue)."""
    with tempfile.TemporaryDirectory(prefix='nexus-planche-') as tmp:
        base = Path(tmp) / 'page'
        code, _out = _exec(['pdftoppm', '-r', str(OCR_DPI), '-gray', '-singlefile', '-f', str(number),
                            '-l', str(number), str(path), str(base)], run)
        image = base.with_suffix('.pgm')
        if code != 0 or not image.is_file():
            return None
        return tsv_words(image, run, languages, OCR_DPI)


def prose_share(page: PageWords) -> float:
    """Part des mots pris dans une ligne suivie de 4 mots ou plus (du texte, pas un dessin)."""
    words = page.words
    if not words:
        return 1.0
    in_prose, length, previous = 0, 0, None
    for word in words:      # pdftotext et tesseract donnent les mots dans l'ordre de lecture
        high = max((word.y1 - word.y0) * page.height, 1e-6)
        follows = False
        if previous is not None:
            drift = abs((word.y0 + word.y1) - (previous.y0 + previous.y1)) / 2 * page.height
            gap = (word.x0 - previous.x1) * page.width
            follows = drift < 0.6 * high and -0.3 * high <= gap < 2.5 * high
        if follows:
            length += 1
        else:
            in_prose += length if length >= 4 else 0
            length = 1
        previous = word
    in_prose += length if length >= 4 else 0
    return in_prose / len(words)


def page_kind(page: PageWords) -> str:
    """« schema » pour une page de mots épars (plan, schéma), « texte » sinon."""
    return ('schema' if len(page.words) >= SCHEMA_MIN_WORDS and prose_share(page) < SCHEMA_MAX_PROSE
            else 'texte')


# ------------------------------------------------------------------------- repères
def normalise(text: str) -> str:
    """Forme de comparaison d'un repère : majuscules, sans ponctuation autour ni signe d'aspect devant."""
    return text.strip(EDGE + ' ').upper().lstrip('-=+') or text.strip().upper()


def tail(norm: str) -> str:
    """Dernier élément d'une désignation complète : « =A1+S2-K12 » → « K12 »."""
    parts = [part for part in re.split(r'[-+=]', norm) if part]
    return parts[-1] if len(parts) > 1 and re.search(r'[A-Z]', parts[-1]) else norm


def is_label(text: str, kind: str) -> bool:
    """Ce mot mérite-t-il d'être retrouvé par son nom ? Sur un schéma, presque tout ; dans un texte, les codes."""
    norm = normalise(text)
    if not norm or len(norm) > 24:
        return False
    digit, letter = any(c.isdigit() for c in norm), any(c.isalpha() for c in norm)
    if kind == 'schema':
        return digit or (letter and len(norm) <= 12 and norm == text.strip(EDGE + ' ').lstrip('-=+') and norm.isascii())
    return (digit and letter and len(norm) >= 2) or (digit and not letter and 3 <= len(norm) <= 8 and norm.isdigit())


def _markers(candidates: list[tuple[float, str]]) -> list[tuple[str, float]]:
    """La plus longue suite de marques consécutives (1,2,3… ou A,B,C…) rangées par position."""
    def rank(label: str) -> int | None:
        if label.isdigit() and len(label) <= 2:
            return int(label)
        if len(label) == 1 and label.isalpha() and label.isascii():
            return 1000 + ord(label.upper())
        return None
    ranked = [(position, label, rank(label)) for position, label in sorted(candidates)]
    ranked = [item for item in ranked if item[2] is not None]
    best: list[tuple[str, float]] = []
    current: list[tuple[str, float]] = []
    last = None
    for position, label, value in ranked:
        if last is not None and value == last + 1:
            current.append((label, position))
        else:
            current = [(label, position)]
        last = value
        if len(current) > len(best):
            best = list(current)
    return best if len(best) >= 3 else []


def find_grid(words: list[Word]) -> dict[str, list]:
    """Grille du folio : marques de colonnes en haut ou en bas, marques de lignes sur un côté."""
    def band(test: Callable[[Word], bool], along_x: bool) -> list[tuple[str, float]]:
        return _markers([(((w.x0 + w.x1) if along_x else (w.y0 + w.y1)) / 2, w.text) for w in words
                         if test(w) and len(w.text) <= 2])
    columns = max(band(lambda w: w.y1 < 0.10, True), band(lambda w: w.y0 > 0.90, True), key=len)
    rows = max(band(lambda w: w.x1 < 0.08, False), band(lambda w: w.x0 > 0.92, False), key=len)
    return {'colonnes': columns, 'lignes': rows}


def _nearest(markers: list, position: float) -> str | None:
    return min(markers, key=lambda marker: abs(marker[1] - position))[0] if markers else None


def zone(grid: dict[str, list] | None, x: float, y: float) -> str:
    """Où regarder : la case du folio (« zone C4 ») si sa grille est connue, sinon une position en clair."""
    grid = grid or {}
    column, row = _nearest(grid.get('colonnes') or [], x), _nearest(grid.get('lignes') or [], y)
    vertical = 'en haut' if y < 1 / 3 else 'en bas' if y > 2 / 3 else 'au milieu'
    horizontal = 'à gauche' if x < 1 / 3 else 'à droite' if x > 2 / 3 else 'au centre'
    plain = 'au centre' if (vertical, horizontal) == ('au milieu', 'au centre') else f'{vertical} {horizontal}'
    if column and row:
        letter, number = (row, column) if row.isalpha() else (column, row)
        return f'zone {letter.upper()}{number}' if letter.isalpha() != number.isalpha() else f'colonne {column}, ligne {row}'
    if column:
        return f'colonne {column}, {vertical}'
    if row:
        return f'ligne {row}, {horizontal}'
    return plain


@dataclass(frozen=True)
class Hit:
    """Une occurrence d'un repère."""
    path: str
    page: int
    kind: str           # 'schema' ou 'texte'
    text: str           # tel qu'écrit dans le document
    box: tuple[float, float, float, float]
    zone: str
    exact: bool         # faux : lecture voisine (scan) ou début de repère seulement
    scanned: bool

    def describe(self) -> str:
        where = 'planche' if self.zone.startswith(('zone', 'colonne', 'ligne')) else 'page'
        notes = [note for note in ('' if self.exact else f'écrit « {self.text} »',
                                   'lu sur un scan' if self.scanned else '') if note]
        return f"[{self.path}, page {self.page}] {where} {self.page}, {self.zone}" + (
            f" ({' ; '.join(notes)})" if notes else '')


# ------------------------------------------------------------------------- image d'une planche
def read_ppm(data: bytes) -> tuple[int, int, bytearray]:
    match = re.match(rb'P6\s+(\d+)\s+(\d+)\s+(\d+)\s', data[:64])
    if not match or int(match.group(3)) != 255:
        raise ValueError('image inattendue')
    width, height = int(match.group(1)), int(match.group(2))
    pixels = bytearray(data[match.end():match.end() + width * height * 3])
    if len(pixels) != width * height * 3:
        raise ValueError('image tronquée')
    return width, height, pixels


def draw_frame(width: int, height: int, pixels: bytearray, box: tuple[int, int, int, int], thick: int = 3) -> None:
    """Trace un cadre autour de `box` (en points d'image), sans toucher à l'intérieur."""
    x0, y0, x1, y1 = (max(0, box[0]), max(0, box[1]), min(width - 1, box[2]), min(height - 1, box[3]))
    if x1 <= x0 or y1 <= y0:
        return
    for y in range(y0, y1 + 1):
        edge = y - y0 < thick or y1 - y < thick
        spans = [(x0, x1 + 1)] if edge else [(x0, min(x0 + thick, x1 + 1)), (max(x1 + 1 - thick, x0), x1 + 1)]
        for start, stop in spans:
            pixels[(y * width + start) * 3:(y * width + stop) * 3] = MARK * (stop - start)


def png_bytes(width: int, height: int, pixels: bytes | bytearray) -> bytes:
    def chunk(kind: bytes, body: bytes) -> bytes:
        return struct.pack('>I', len(body)) + kind + body + struct.pack('>I', zlib.crc32(kind + body))
    stride = width * 3
    rows = b''.join(b'\x00' + bytes(pixels[y * stride:(y + 1) * stride]) for y in range(height))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(rows, 6)) + chunk(b'IEND', b''))


# ------------------------------------------------------------------------- vérification des valeurs
def _numbers(text: str) -> set[str]:
    found = set()
    for raw in NUMBER_RE.findall(THOUSANDS_RE.sub('', text)):
        value = raw.replace(',', '.')
        found.add(value)
        if '.' in value:
            found.add(value.rstrip('0').rstrip('.'))
    return found


def unverified_values(answer: str, passages: str, question: str = '') -> list[str]:
    """Nombres de la réponse absents des extraits (et de la question) : à vérifier dans la notice."""
    body = LIST_NUMBER_RE.sub(' ', CITATION_RE.sub(' ', answer))
    known = _numbers(passages) | _numbers(question)
    missing = []
    for raw in NUMBER_RE.findall(THOUSANDS_RE.sub('', body)):
        value = raw.replace(',', '.')
        short = value.rstrip('0').rstrip('.') if '.' in value else value
        if value not in known and short not in known and raw not in missing:
            missing.append(raw)
    return missing


# ------------------------------------------------------------------------- bibliothèque technique
@dataclass
class Found:
    """Ce que la recherche rapporte pour une question."""
    question: str
    passages: list[dict[str, Any]] = field(default_factory=list)
    label: str = ''                  # repère reconnu dans la question
    hits: list[Hit] = field(default_factory=list)
    locate: bool = False             # la question demande seulement où se trouve le repère
    sheets: list[tuple[str, int]] = field(default_factory=list)   # planches proches du sujet (fichier, page)
    unknown: list[str] = field(default_factory=list)    # mots de la question absents de toutes les notices
    refused: str = ''                # le code refuse de répondre : pourquoi
    source_pages: list[tuple[str, int]] = field(default_factory=list)   # pages d'où vient la réponse

    @property
    def empty(self) -> bool:
        return not self.passages and not self.hits and not self.sheets

    def quotes(self, answer: str, limit: int = 2) -> list[dict[str, Any]]:
        """Les lignes de notice d'où viennent les valeurs de la réponse, recopiées telles quelles par le code.

        Une valeur peut figurer dans les extraits et répondre à autre chose (la référence d'une garniture
        donnée pour celle d'un roulement) : la ligne citée le montre d'un coup d'œil. `doute` liste les
        mots précis de la question que ni la ligne ni ses voisines n'écrivent.
        """
        def stems(text: str) -> set[str]:
            return {Technique._stem(w) for w in re.findall(r'\w{4,}', fold(text)) if w not in STOPWORDS}

        body = LIST_NUMBER_RE.sub(' ', CITATION_RE.sub(' ', answer))
        values = _numbers(body) | {normalise(token.strip(EDGE)) for token in QUESTION_LABEL_RE.findall(body)}
        asked = [w for w in dict.fromkeys(re.findall(r'\w{4,}', fold(self.question)))
                 if w not in STOPWORDS and w not in GENERIC]
        labels = {normalise(token.strip(EDGE)) for token in QUESTION_LABEL_RE.findall(self.question)}
        answer_stems = stems(body) - {Technique._stem(w) for w in GENERIC}
        candidates = []
        for order, r in enumerate(self.passages):
            lines = [line.strip() for line in r['text'].split('\n') if line.strip()]
            for index, line in enumerate(lines):
                inside = _numbers(line) | normalise_all(line)
                carried = values & inside
                if values and not carried:
                    continue
                if not values and len(answer_stems & stems(line)) < 2:
                    continue
                # Le nom du fichier compte : dans « Pompe P-200.pdf », aucune ligne ne répète « pompe ».
                near = stems(' '.join(lines[max(0, index - 1):index + 2])) | stems(re.sub(r'[\W_]+', ' ', r['path']))
                named = bool(labels & normalise_all(line))
                shared = len({Technique._stem(w) for w in asked} & stems(line))
                score = (len(carried) if values else len(answer_stems & stems(line)), named, shared)
                candidates.append((score, -order, -index, line, r, carried,
                                   [w for w in asked if Technique._stem(w) not in near], named))
        chosen, covered = [], set()
        for score, _order, _index, line, r, carried, lacking, named in sorted(candidates, key=lambda c: c[:3],
                                                                             reverse=True):
            if len(chosen) >= limit or (values and carried <= covered) or any(line == c['ligne'] for c in chosen):
                continue
            covered |= carried
            # Douteux : la ligne n'écrit aucun des mots précis de la question, ou un seul sur trois et plus.
            written = len(asked) - len(lacking)
            doubt = lacking if (values and not named and asked
                                and (written == 0 or (len(asked) >= 3 and written <= 1))) else []
            chosen.append({'ligne': line if len(line) <= 240 else line[:237] + '…', 'fichier': r['path'],
                           'page': r['page'], 'scan': bool(r.get('ocr')), 'doute': doubt})
            if not values:
                break
        return chosen

    def caution(self) -> str:
        """Mots de la question que les notices n'écrivent nulle part : la réponse parle peut-être d'autre chose."""
        if not self.unknown or self.refused:
            return ''
        words = ', '.join(f'« {word} »' for word in self.unknown[:4])
        return (f'⚠ {words} n\'apparaît dans aucune notice : vérifie que la réponse parle bien de ce que tu demandes.'
                if len(self.unknown) == 1 else
                f'⚠ {words} n\'apparaissent dans aucune notice : vérifie que la réponse parle bien de ce que tu demandes.')

    def nearby(self, limit: int = 3) -> str:
        """Planches dont le contenu ressemble à la question : à regarder, le modèle ne les lit pas."""
        sheets = [sheet for sheet in self.sheets if sheet not in {(hit.path, hit.page) for hit in self.hits}]
        if not sheets:
            return ''
        return 'Planches à regarder : ' + ' ; '.join(f'[{path}, page {page}]' for path, page in sheets[:limit])

    def excerpts(self) -> str:
        """Les extraits, tels qu'ils sont donnés au modèle."""
        blocks = []
        for r in self.passages:
            note = ' [texte reconnu sur un scan : chiffres à vérifier]' if r.get('ocr') else ''
            blocks.append(f"[{r['path']}, page {r['page']}]{note}\n{r['text'][:900]}")
        return '\n\n'.join(blocks)

    def places(self, limit: int = 6) -> str:
        """Où se trouve le repère, écrit par le code."""
        if not self.hits:
            return ''
        lines = [f'Repère {self.label} :'] + ['  ' + hit.describe() for hit in self.hits[:limit]]
        if len(self.hits) > limit:
            lines.append(f'  … et {len(self.hits) - limit} autre(s) endroit(s).')
        return '\n'.join(lines)

    def sources(self, answer: str = '', limit: int = 3) -> list[str]:
        """Les extraits d'où viennent les valeurs de la réponse (attribués par le code, pas par le modèle)."""
        values = _numbers(LIST_NUMBER_RE.sub(' ', CITATION_RE.sub(' ', answer))) | {
            normalise(token.strip(EDGE)) for token in QUESTION_LABEL_RE.findall(answer)}
        scored = []
        for order, r in enumerate(self.passages):
            inside = _numbers(r['text']) | normalise_all(r['text'])
            scored.append((-len(values & inside), order, r))
        used = [r for score, _order, r in sorted(scored, key=lambda item: item[:2]) if score < 0]
        seen: list[str] = []
        self.source_pages = []
        for r in used or self.passages[:2]:
            source = f"{r['path']}, page {r['page']}" + (' (texte reconnu sur scan)' if r.get('ocr') else '')
            if source not in seen:
                seen.append(source)
                self.source_pages.append((r['path'], r['page']))
        self.source_pages = self.source_pages[:limit]
        return seen[:limit]


class Technique(Library):
    """La bibliothèque des notices et schémas de travail."""
    max_pages, max_ocr_pages, max_file_bytes = MAX_PAGES, MAX_OCR_PAGES, MAX_FILE_BYTES
    chunk_chars, chunk_overlap = CHUNK_CHARS, CHUNK_OVERLAP

    def __init__(self, db_path: Path | str, root: Path, client=None, *, embed_model: str | None = 'bge-m3',
                 run: Run | None = None, ocr: bool | None = None):
        super().__init__(db_path, root, client, embed_model=embed_model, run=run, ocr=ocr)
        self.db.executescript('''
            CREATE TABLE IF NOT EXISTS pages (
                doc_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                page INTEGER NOT NULL, kind TEXT NOT NULL, source TEXT NOT NULL,
                width REAL NOT NULL, height REAL NOT NULL, words INTEGER NOT NULL, grid TEXT,
                PRIMARY KEY (doc_id, page));
            CREATE TABLE IF NOT EXISTS labels (
                id INTEGER PRIMARY KEY,
                doc_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                page INTEGER NOT NULL, text TEXT NOT NULL, norm TEXT NOT NULL, tail TEXT NOT NULL,
                fuzz TEXT NOT NULL, x0 REAL NOT NULL, y0 REAL NOT NULL, x1 REAL NOT NULL, y1 REAL NOT NULL);
            CREATE INDEX IF NOT EXISTS labels_by_norm ON labels(norm);
            CREATE INDEX IF NOT EXISTS labels_by_tail ON labels(tail);
            CREATE INDEX IF NOT EXISTS labels_by_fuzz ON labels(fuzz);
            CREATE INDEX IF NOT EXISTS labels_by_doc ON labels(doc_id);
        ''')
        self.db.commit()
        self._progress: Callable[[str], None] = lambda message: None

    # -- indexation -----------------------------------------------------------------
    def scan(self, *, classify: bool = False,
             progress: Callable[[str], None] = lambda message: None) -> dict[str, int]:
        """Met l'index à jour. Les notices ne sont jamais classées ni rangées."""
        self._progress = progress
        self._ocr_progress = lambda number: number % 10 == 1 and progress(f'    reconnaissance du texte, page {number}…')
        try:
            stats = super().scan(classify=False, progress=progress)
        finally:
            self._progress, self._ocr_progress = (lambda message: None), None
        stats.pop('classés', None)
        counts = self.db.execute("SELECT SUM(kind='schema'), (SELECT COUNT(*) FROM labels) FROM pages").fetchone()
        stats['planches'], stats['repères'] = counts[0] or 0, counts[1] or 0
        return stats

    def _after_index(self, doc_id: int, path: Path, pages: list[str]) -> None:
        suffix = path.suffix.lower()
        if suffix not in IMAGE_SUFFIXES and suffix != '.pdf':
            return
        try:
            located = self._locate_words(path, pages)
        except (OSError, ValueError, OllamaError) as exc:
            self._progress(f'    positions du texte non relevées ({exc})')
            return
        extra: list[tuple[int, str]] = []     # planches scannées restées sans passage : leurs mots épars
        with self._lock, self.db:
            for page in located:
                kind = page_kind(page)
                grid = find_grid(page.words) if kind == 'schema' else None
                self.db.execute('INSERT OR REPLACE INTO pages VALUES (?,?,?,?,?,?,?,?)',
                                (doc_id, page.number, kind, page.source, page.width, page.height,
                                 len(page.words), json.dumps(grid, ensure_ascii=False) if grid else None))
                count = 0
                for word in page.words:
                    if count >= MAX_LABELS_PER_PAGE:
                        break
                    if is_label(word.text, kind):
                        norm = normalise(word.text)
                        self.db.execute('INSERT INTO labels(doc_id, page, text, norm, tail, fuzz, x0, y0, x1, y1) '
                                        'VALUES (?,?,?,?,?,?,?,?,?,?)',
                                        (doc_id, page.number, word.text, norm, tail(norm),
                                         tail(norm).translate(CONFUSABLE), word.x0, word.y0, word.x1, word.y1))
                        count += 1
                if page.source == 'ocr' and page.words:
                    text = pages[page.number - 1] if page.number <= len(pages) else ''
                    if len(clean(text)) < OCR_MIN_CHARS:
                        extra.append((page.number, ' '.join(word.text for word in page.words)))
        if extra:
            self._add_passages(doc_id, path, extra)

    def _locate_words(self, path: Path, pages: list[str]) -> list[PageWords]:
        if path.suffix.lower() in IMAGE_SUFFIXES:
            if not self.ocr_languages:
                return []
            found = tsv_words(path, self._run, self.ocr_languages)
            return [found] if found else []
        located = bbox_pages(path, self._run, self.max_pages)
        scanned = 0
        for index, page in enumerate(located):
            if len(page.words) >= 5 or not self.ocr_languages or scanned >= self.max_ocr_pages:
                continue
            # Page scannée. Si la reconnaissance y a lu du texte suivi, c'est une page de notice :
            # inutile de chercher des mots épars. Sinon c'est peut-être un schéma : on les relève.
            text = pages[index] if index < len(pages) else ''
            lines = [line.split() for line in clean(text).splitlines()]
            count = sum(len(line) for line in lines)
            if count >= 40 and count / max(1, len(lines)) >= 4:
                continue
            scanned += 1
            if scanned % 10 == 1:
                self._progress(f'    relevé des repères, page {page.number}…')
            read = ocr_page_words(path, page.number, self._run, self.ocr_languages)
            if read is not None:
                located[index] = PageWords(page.number, page.width, page.height, read.words, 'ocr')
        return located

    def _add_passages(self, doc_id: int, path: Path, extra: list[tuple[int, str]]) -> None:
        vectors = self._embed([f'Document : {path.stem}\n{text}' for _, text in extra])
        with self._lock, self.db:
            for index, (page, text) in enumerate(extra):
                chunk_id = self.db.execute('INSERT INTO chunks(doc_id, page, text) VALUES (?,?,?)',
                                           (doc_id, page, text[:4000])).lastrowid
                if vectors:
                    self.db.execute('INSERT INTO vectors VALUES (?,?,?)',
                                    (chunk_id, self.embed_model, to_blob(vectors[index])))
            self.db.execute("UPDATE documents SET status='indexé', ocr=1, chars=chars+? WHERE id=?",
                            (sum(len(text) for _, text in extra), doc_id))

    # -- repères --------------------------------------------------------------------
    def _hits(self, where: str, value: str, exact: bool, limit: int) -> list[Hit]:
        rows = self.db.execute(f'''
            SELECT d.path, l.page, p.kind, l.text, l.x0, l.y0, l.x1, l.y1, p.grid, p.source
            FROM labels l JOIN documents d ON d.id=l.doc_id
            JOIN pages p ON p.doc_id=l.doc_id AND p.page=l.page
            WHERE {where} ORDER BY (p.kind != 'schema'), d.path, l.page, l.y0, l.x0 LIMIT :n''',
                               {'v': value, 'n': limit}).fetchall()
        hits = []
        for path, page, kind, text, x0, y0, x1, y1, grid, source in rows:
            grid = json.loads(grid) if grid else None
            hits.append(Hit(path, page, kind, text, (x0, y0, x1, y1), zone(grid, (x0 + x1) / 2, (y0 + y1) / 2),
                            exact and normalise(text) != '', source == 'ocr'))
        return hits

    def find_label(self, name: str, limit: int = 12) -> list[Hit]:
        """Où se trouve un repère : d'abord tel quel, sinon une lecture voisine, sinon ce qui commence pareil."""
        norm = normalise(name)
        if not norm:
            return []
        hits = self._hits('(l.norm = :v OR l.tail = :v)', norm, True, limit)
        if not hits and tail(norm) != norm:
            hits = self._hits('(l.norm = :v OR l.tail = :v)', tail(norm), True, limit)
        # Sur un scan, « KA5 » a pu être lu « KAS » : ces lectures voisines s'ajoutent, signalées comme telles.
        seen = {(hit.path, hit.page, hit.box) for hit in hits}
        for hit in self._hits('l.fuzz = :v', tail(norm).translate(CONFUSABLE), False, limit):
            if (hit.path, hit.page, hit.box) not in seen and (hit.scanned or not hits) and len(hits) < limit:
                hits.append(hit)
        if not hits and len(norm) >= 2:
            escaped = norm.replace('\\', '\\\\').replace('%', '\\%').replace('_', '\\_')
            hits = self._hits("l.tail LIKE :v ESCAPE '\\'", escaped + ':%', False, limit)
        return hits

    def knows_label(self, name: str) -> bool:
        norm = normalise(name)
        return bool(norm) and self.db.execute('SELECT 1 FROM labels WHERE norm=:v OR tail=:v LIMIT 1',
                                              {'v': norm}).fetchone() is not None

    def question_labels(self, question: str) -> list[str]:
        """Les repères connus cités dans la question."""
        found = []
        for token in QUESTION_LABEL_RE.findall(question):
            token = token.strip(EDGE)
            if token and token not in found and self.knows_label(token):
                found.append(token)
        return found

    def concerns(self, question: str) -> bool:
        """La question porte-t-elle sur les notices ? Un mot qui le dit, ou un repère qui y figure."""
        if not self.has_documents():
            return False
        return bool(CUE_RE.search(fold(question))) or bool(self.question_labels(question))

    def has_documents(self) -> bool:
        return self.db.execute('SELECT 1 FROM documents LIMIT 1').fetchone() is not None

    # -- recherche ------------------------------------------------------------------
    @staticmethod
    def _stem(word: str) -> str:
        """Début de mot qui tient lieu de racine : « roulements » et « roulement » se rejoignent."""
        return word[:5] if len(word) >= 7 else word[:4] if len(word) >= 5 else word

    def _fts_query(self, question: str) -> str:
        # Le vocabulaire technique est rare et précis : chaque mot compte, au pluriel près.
        words = [w for w in re.findall(r'\w{3,}', fold(question)) if w not in STOPWORDS and w not in GENERIC]
        return ' OR '.join(f'"{self._stem(w)}"*' if len(w) >= 5 else f'"{w}"' for w in words[:12])

    def _written(self, word: str) -> bool:
        try:
            return self.db.execute('SELECT 1 FROM chunks_fts WHERE chunks_fts MATCH ? LIMIT 1',
                                   (f'"{self._stem(word)}"*',)).fetchone() is not None
        except Exception:      # mot que l'index ne sait pas chercher : on ne conclut rien
            return True

    def missing(self, question: str) -> tuple[list[str], list[str], int]:
        """Ce dont parle la question et que les notices n'écrivent nulle part.

        Renvoie (repères absents, mots absents, nombre de mots significatifs). Un repère absent
        (« E099 ») est une certitude ; un mot absent peut n'être qu'un synonyme : il est signalé.
        """
        tokens = [token.strip(EDGE) for token in QUESTION_LABEL_RE.findall(question)]
        labels = [token for token in tokens if token and not UNIT_RE.match(token)]
        absent_labels = [label for label in dict.fromkeys(labels)
                         if not self.knows_label(label) and not self.find_label(label, 1)
                         and not self._written(fold(normalise(label)))]
        spoken = {fold(label) for label in tokens}
        # Six lettres et plus : les mots courts sont trop souvent des verbes (« vient », « serre »).
        words = [w for w in dict.fromkeys(re.findall(r'[^\W\d_]{6,}', fold(question)))
                 if w not in STOPWORDS and w not in GENERIC and not any(w in label for label in spoken)]
        return absent_labels, [w for w in words if not self._written(w)], len(words)

    def _relevant(self, question: str, k: int) -> tuple[list[dict[str, Any]], list[tuple[str, int]]]:
        labels = {normalise(token.strip(EDGE)) for token in QUESTION_LABEL_RE.findall(question)}
        words = {word for word in re.findall(r'\w{4,}', fold(question)) if word not in STOPWORDS}
        kept, sheets = [], []
        for result in self.search(question, k=max(10, 3 * k), fts_weight=1.0):
            text = result['text']
            named = bool(labels) and any(label in normalise_all(text) for label in labels)
            # Proche par le sens, ou par les mots : deux mots précis de la question écrits dans l'extrait
            # valent une preuve, même quand le modèle de sens le note mal (ou qu'il n'est pas installé).
            precise = {self._stem(w) for w in words if w not in GENERIC}
            shared = precise & {self._stem(w) for w in re.findall(r'\w{4,}', fold(text))}
            close = (result.get('cos') is not None and result['cos'] >= MIN_COS) or (
                bool(precise) and len(shared) >= min(2, len(precise)))
            if not (named or close):
                continue
            info = self.page_info(result['path'], result['page'])
            if info is not None and info['kind'] == 'schema' and not named:
                # Des mots épars : inutiles au modèle. La planche est proposée si son cartouche ou ses
                # légendes reprennent au moins deux mots de la question (« schéma de puissance de la pompe »).
                if len(shared) >= 2 and (result['path'], result['page']) not in sheets:
                    sheets.append((result['path'], result['page']))
                continue
            kept.append(result)
        # La même page en PDF et en scan : le texte exact suffit, la copie reconnue (souvent dans le
        # désordre) ne ferait que brouiller le modèle.
        def bag(result: dict[str, Any]) -> set[str]:
            return set(re.findall(r'\w{3,}', fold(result['text'])))
        exact = [bag(r) for r in kept if not r.get('ocr')]
        kept = [r for r in kept if not (r.get('ocr') and any(
            len(bag(r) & other) >= 0.7 * max(1, min(len(bag(r)), len(other))) for other in exact))]
        return kept[:k], sheets

    def passages(self, question: str, k: int = 4) -> list[dict[str, Any]]:
        """Les extraits pertinents, et seulement eux : mieux vaut rien qu'un extrait hors sujet."""
        return self._relevant(question, k)[0]

    def lookup(self, question: str, previous: str = '') -> Found:
        """Tout ce que les notices ont à dire sur la question : extraits, et repère localisé."""
        asked = f'{previous} {question}'.strip() if previous and FOLLOW_UP_RE.search(fold(question)) else question
        absent_labels, absent_words, counted = self.missing(question)
        known = self.question_labels(question)
        if known:       # un repère connu dit de quoi on parle : les mots autour (« le contacteur ») importent peu
            absent_words, counted = [], 0
        found = Found(question, unknown=absent_labels + absent_words)
        located = bool(LOCATE_RE.search(fold(question)))
        if absent_labels and not located and not known:
            found.refused = ('Je ne trouve ' + ', '.join(f'« {label} »' for label in absent_labels)
                             + ' dans aucune notice.')
            return found
        if counted and len(absent_words) == counted and not absent_labels:
            found.refused = NOT_FOUND + ' Aucune ne parle de ' + ', '.join(f'« {w} »' for w in absent_words[:4]) + '.'
            return found
        found.passages, found.sheets = self._relevant(asked, 5)
        labels = known
        if not labels and LOCATE_RE.search(fold(question)):
            # « Où est K12 ? » avec un repère absent de l'index : essayer quand même une lecture voisine.
            labels = [token.strip(EDGE) for token in QUESTION_LABEL_RE.findall(question)][:1]
        if labels:
            found.label = labels[0]
            hits = self.find_label(labels[0])
            # Hors « où est… ? », seul un schéma mérite d'être montré : dans un texte, l'extrait suffit.
            found.hits = hits if located else [hit for hit in hits if hit.kind == 'schema']
        found.sheets.sort(key=lambda sheet: (self.page_info(*sheet) or {}).get('source') == 'ocr')
        found.locate = located and bool(found.hits or found.sheets)
        return found

    # -- image ----------------------------------------------------------------------
    def page_info(self, path: str, page: int) -> dict[str, Any] | None:
        row = self.db.execute('''SELECT p.kind, p.source, p.width, p.height, p.grid FROM pages p
                                 JOIN documents d ON d.id=p.doc_id WHERE d.path=? AND p.page=?''',
                              (path, page)).fetchone()
        return dict(zip(('kind', 'source', 'width', 'height', 'grid'), row)) if row else None

    def render(self, path: str, page: int, box: tuple[float, float, float, float] | None = None, *,
               zoom: bool = False) -> bytes:
        """La planche en image PNG, le repère encadré ; `zoom` : seulement ses abords, en grand."""
        info = self.page_info(path, page)
        source = (self.root / path).resolve()
        if info is None or self.root not in source.parents or not source.is_file():
            raise ValueError('planche inconnue')
        with tempfile.TemporaryDirectory(prefix='nexus-planche-') as tmp:
            if source.suffix.lower() in IMAGE_SUFFIXES:
                # Une photo : tesseract l'enveloppe dans un PDF, que poppler sait ensuite rendre.
                base = Path(tmp) / 'photo'
                code, _out = _exec(['tesseract', str(source), str(base), '-l', self.ocr_languages or 'eng', 'pdf'],
                                   self._run, timeout=240)
                source, page = base.with_suffix('.pdf'), 1
                if code != 0 or not source.is_file():
                    raise ValueError('photo illisible')
                size = bbox_pages(source, self._run, 1)
                width_pt, height_pt = (size[0].width, size[0].height) if size else (info['width'], info['height'])
            else:
                width_pt, height_pt = info['width'], info['height']
            argv = ['pdftoppm', '-f', str(page), '-l', str(page), '-singlefile']
            if zoom and box is not None:
                scale = ZOOM_DPI / 72
                full_w, full_h = width_pt * scale, height_pt * scale
                wide, high = max(400, full_w * ZOOM_SHARE), max(300, full_h * ZOOM_SHARE)
                left = min(max(0.0, (box[0] + box[2]) / 2 * full_w - wide / 2), max(0.0, full_w - wide))
                top = min(max(0.0, (box[1] + box[3]) / 2 * full_h - high / 2), max(0.0, full_h - high))
                argv += ['-r', str(ZOOM_DPI), '-x', str(int(left)), '-y', str(int(top)),
                         '-W', str(int(min(wide, full_w))), '-H', str(int(min(high, full_h)))]
            else:
                scale = min(150.0, RENDER_WIDTH / width_pt * 72) / 72
                full_w, full_h, left, top = width_pt * scale, height_pt * scale, 0.0, 0.0
                argv += ['-r', f'{scale * 72:.2f}']
            target = Path(tmp) / 'planche'
            code, _out = _exec(argv + [str(source), str(target)], self._run, timeout=120)
            image = target.with_suffix('.ppm')
            if code != 0 or not image.is_file():
                raise ValueError('rendu de la planche impossible')
            width, height, pixels = read_ppm(image.read_bytes())
        if box is not None:
            pad = 6
            draw_frame(width, height, pixels, (int(box[0] * full_w - left) - pad, int(box[1] * full_h - top) - pad,
                                               int(box[2] * full_w - left) + pad, int(box[3] * full_h - top) + pad))
        return png_bytes(width, height, pixels)

    # -- état -----------------------------------------------------------------------
    def stats(self) -> dict[str, Any]:
        base = super().stats()
        row = self.db.execute("SELECT COUNT(*), SUM(kind='schema') FROM pages").fetchone()
        labels = self.db.execute('SELECT COUNT(*) FROM labels').fetchone()[0]
        return {'notices': base['documents'], 'pages': row[0] or 0, 'planches': row[1] or 0, 'repères': labels,
                'passages': base['passages'], 'sans_texte': base['sans_texte'], 'reconnus': base['reconnus'],
                'reconnaissance': base['reconnaissance'], 'sens': bool(self.client is not None and self.embed_model),
                'racine': base['racine']}

    def notices(self) -> list[dict[str, Any]]:
        rows = self.db.execute('''
            SELECT d.path, d.pages, d.status, d.ocr,
                   (SELECT COUNT(*) FROM pages p WHERE p.doc_id=d.id AND p.kind='schema'),
                   (SELECT COUNT(*) FROM labels l WHERE l.doc_id=d.id)
            FROM documents d ORDER BY d.path''').fetchall()
        return [dict(zip(('path', 'pages', 'status', 'ocr', 'planches', 'repères'), row)) for row in rows]


def normalise_all(text: str) -> set[str]:
    """Les repères possibles d'un passage, sous leur forme de comparaison."""
    found = set()
    for token in text.split():
        norm = normalise(token)
        found.add(norm)
        found.add(tail(norm))
    return found


# ------------------------------------------------------------------------- jeu d'essai
def load_questions(path: Path) -> list[dict[str, Any]]:
    """Questions d'essai : [{"question", "attendu": [...], "fichier", "page", "absent"}]."""
    data = json.loads(Path(path).read_text(encoding='utf-8'))
    if not isinstance(data, list):
        raise ValueError('le jeu d\'essai est une liste de questions')
    questions = []
    for item in data:
        if not isinstance(item, dict) or not isinstance(item.get('question'), str) or not item['question'].strip():
            raise ValueError('chaque entrée a une « question »')
        expected = item.get('attendu', [])
        expected = [expected] if isinstance(expected, str) else [str(value) for value in expected]
        questions.append({'question': item['question'].strip(), 'attendu': expected,
                          'fichier': str(item.get('fichier') or ''), 'page': item.get('page'),
                          'absent': bool(item.get('absent'))})
    return questions


def _squash(text: str) -> str:
    return re.sub(r'\s+', '', fold(THOUSANDS_RE.sub('', text))).replace(',', '.')


def judge(item: dict[str, Any], found: Found, answer: str | None) -> dict[str, Any]:
    """Note une question : bon extrait retrouvé ? bonne réponse ? refus quand la notice n'en dit rien ?"""
    retrieved = None
    if item['fichier']:
        retrieved = any(item['fichier'] in r['path'] and (item['page'] is None or r['page'] == item['page'])
                        for r in found.passages) or any(
            item['fichier'] in hit.path and (item['page'] is None or hit.page == item['page']) for hit in found.hits)
    verdict: dict[str, Any] = {'question': item['question'], 'retrouvé': retrieved, 'réponse': answer, 'juste': None,
                               'à_vérifier': []}
    if answer is None:
        if item['absent']:
            verdict['juste'] = found.empty or bool(found.refused)
        return verdict
    refused = _squash(NOT_FOUND)[:30] in _squash(answer) or fold(answer).lstrip().startswith('je ne trouve')
    if item['absent']:
        verdict['juste'] = refused
    else:
        verdict['juste'] = (not refused) and all(_squash(value) in _squash(answer) for value in item['attendu'])
        verdict['à_vérifier'] = unverified_values(answer, found.excerpts() + '\n' + found.places(), item['question'])
    return verdict


def summarise(verdicts: list[dict[str, Any]]) -> dict[str, Any]:
    def share(values: list[bool]) -> float | None:
        return round(sum(values) / len(values), 3) if values else None
    retrieved = [v['retrouvé'] for v in verdicts if v['retrouvé'] is not None]
    judged = [v['juste'] for v in verdicts if v['juste'] is not None]
    return {'questions': len(verdicts), 'retrouvé': share(retrieved), 'juste': share(judged),
            'à_vérifier': sum(1 for v in verdicts if v['à_vérifier'])}
