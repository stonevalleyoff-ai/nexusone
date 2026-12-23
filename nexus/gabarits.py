"""Gabarits : des PDF mis en page (lettre, document, liste à cocher, planning, affiche).

Le modèle ne fait pas la mise en page. Il écrit le contenu (un titre, des paragraphes, des points, un
tableau) dans une sortie contrainte ; le code le relit, le borne, et un logiciel libre, Typst, applique un
gabarit écrit à l'avance (nexus/gabarits/*.typ) : marges, couleurs, traits, formes, tableaux. Un petit
modèle place mal des éléments sur une page ; il sait remplir des cases.

Deux chemins :
- « Mets en page courses.txt en liste orange » : le fichier texte est lu par le code (titres « # »,
  points « - », tableaux « a | b »), sans modèle. C'est le chemin qu'on corrige : on retouche le texte,
  on redemande la mise en page.
- « Fais-moi une lettre de résiliation pour ma salle de sport en PDF » : le modèle écrit le contenu.
  Ce qu'il ne peut pas savoir (ton adresse, celle du destinataire) est laissé entre crochets, jamais
  inventé : une adresse n'est gardée que si elle est écrite dans la demande.

Le contenu arrive dans le gabarit comme des données (donnees.json), pas comme du code Typst : un
« #import » ou un « $ » écrit dans un texte s'imprime tel quel. Le PDF est toujours un nouveau fichier
du dossier de documents (geste « pdf » de l'atelier : niveau, journal, annulation).
"""
from __future__ import annotations

import json
import re
import shutil
import tempfile
import unicodedata
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path
from typing import Any

from .atelier import TEXT_SUFFIXES, AtelierError, Command, digest, fold
from .library import safe_name

# Typst : version essayée avec NEXUS, téléchargée à la demande et vérifiée par son empreinte.
TYPST_VERSION = '0.14.2'
TYPST_URL = (f'https://github.com/typst/typst/releases/download/v{TYPST_VERSION}/'
             'typst-x86_64-unknown-linux-musl.tar.xz')
TYPST_SHA256 = 'a6044cbad2a954deb921167e257e120ac0a16b20339ec01121194ff9d394996d'
TYPST_SYSTEM = Path('/opt/nexus/outils/typst/typst')        # posé là par l'image Live
FOLDER = Path(__file__).parent / 'gabarits'
COMPOSE_TIMEOUT = 120

TEMPLATES = {
    'lettre': 'expéditeur, destinataire, objet, corps, signature',
    'document': 'un bandeau de titre, des sections, des paragraphes, des listes, des tableaux',
    'liste': 'une liste à cocher, avec des cases dessinées',
    'planning': 'une page en paysage avec un grand tableau coloré',
    'affiche': 'un grand titre, des formes, peu de mots, lisible de loin',
}
STYLES = ('sobre', 'bleu', 'vert', 'rouge', 'violet', 'orange')
DEFAULT_STYLE = {'lettre': 'sobre', 'document': 'bleu', 'liste': 'vert', 'planning': 'violet', 'affiche': 'rouge'}

MAX_SOURCE = 200_000            # un fichier texte à mettre en page
MAX_BLOCKS = 200
MAX_POINTS = 80
MAX_ROWS = 60
MAX_COLUMNS = 8
SENDER_HOLE = '[Tes nom et adresse]'
RECIPIENT_HOLE = '[Nom et adresse du destinataire]'
MONTHS = ('janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre',
          'novembre', 'décembre')
EXAMPLES = ('« Mets en page courses.txt en liste orange »', '« Fais-moi une lettre de résiliation pour ma salle de '
            'sport en PDF »', '« Prépare une affiche pour le vide-grenier du 14 juin »',
            '« Fais un planning des repas de la semaine en PDF, en vert »')


@dataclass
class Layout:
    """Une demande de mise en page reconnue. `source` : un fichier texte à mettre en page ; sinon `subject` :
    ce que le modèle doit écrire."""
    template: str = ''              # vide : à déduire du contenu (fichier texte)
    style: str = ''
    source: str = ''
    subject: str = ''
    assumed: list[str] = field(default_factory=list)


# ------------------------------------------------------------------------------ lire la demande
_NAME = r"[\w][\w .\-']{0,60}?\.(?:txt|md)"
_POLITE = re.compile(r"^(?:(?:nexus|dis|s il te plait|stp|merci de|peux tu|tu peux|pourrais tu|tu pourrais|"
                     r"est ce que tu peux|j aimerais que tu|je voudrais que tu|je veux que tu|il faut que tu|"
                     r"il faudrait)\s*,?\s+)+")
_MAKE = (r"(?:(?:me\s+|m\s+)?(?:fai[st]|faire|cree[rsz]?|genere[rsz]?|prepare[rsz]?|redige[rsz]?|ecri[rst]{0,2}|ecrire|"
         r"compose[rsz]?|fabrique[rsz]?|sor[st]|sortir))")
_PDF_MARK = re.compile(r"\s*,?\s*\b(?:(?:en|au format|sous forme de|dans un|en un|comme)\s+(?:fichier\s+)?pdf|"
                       r"(?:a|pour)\s+imprimer|imprimable|(?:bien\s+)?mise?\s+en\s+page|avec\s+une\s+(?:belle\s+|vraie\s+)?"
                       r"mise\s+en\s+page)\b")
_COLOURS = (
    ('sobre', r"sobre|noir et blanc|en noir|gris|sans couleur"),
    ('bleu', r"bleue?s?"), ('vert', r"verte?s?"), ('rouge', r"rouges?"),
    ('violet', r"violet(?:te)?s?|mauves?"), ('orange', r"oranges?"),
)
_ANY_COLOUR = '|'.join(words for _n, words in _COLOURS)
_STYLE = re.compile(r"\s*,?\s*\b(?:en|avec du|avec le style|style|couleur|de couleur|ton|dans les tons?)\s+(?P<c>"
                    + _ANY_COLOUR + r")\b")
_STYLE_AFTER = re.compile(r"\b(?:lettre|liste|affiche|planning|document|tableau|pdf)\s+(?P<c>" + _ANY_COLOUR + r")\b")
_STYLE_LOOSE = re.compile(r"\b(?P<c>" + _ANY_COLOUR + r")\b")
_TEMPLATE_WORDS = (
    ('lettre', r"lettres?|courriers?|mise en demeure|recommandee?"),
    ('affiche', r"affiches?|affichettes?|pancartes?|panneaux?|flyers?|tracts?|annonces?"),
    ('planning', r"plannings?|emplois? du temps|menus?|programmes?|calendriers?|tableaux?|roulements?|grilles?"),
    ('liste', r"listes?|check ?lists?|a cocher|inventaires?|pense betes?"),
    ('document', r"documents?|comptes? rendus?|rapports?|fiches?|notes?|resumes?|memos?|recettes?|modes? d emploi"),
)
_AS_TEMPLATE = re.compile(r"\s*,?\s*\b(?:en|comme|avec le gabarit|au gabarit|gabarit|facon|format)\s+(?:une?\s+)?(?P<t>"
                          r"lettre|document|liste(?:\s+a\s+cocher)?|planning|affiche|tableau)\b")
_EXISTING_PDF = re.compile(r"[\w)]\.pdf\b")


def _style_of(folded: str, loose: bool = False) -> str:
    """La couleur demandée. `loose` : après le nom du fichier il n'y a que des réglages, tout mot de couleur compte ;
    dans une phrase libre il faut « en vert » ou « affiche rouge » (une liste de courses peut contenir des oranges)."""
    match = _STYLE.search(folded) or _STYLE_AFTER.search(folded) or (_STYLE_LOOSE.search(folded) if loose else None)
    if not match:
        return ''
    word = match.group('c')
    return next(name for name, words in _COLOURS if re.fullmatch(words, word))


def _template_of(folded: str) -> str:
    """Le gabarit que les mots désignent : le premier nommé l'emporte (« une lettre avec un tableau » : lettre)."""
    found = []
    for name, words in _TEMPLATE_WORDS:
        match = re.search(rf"\b(?:{words})\b", folded)
        if match:
            found.append((match.start(), name))
    return min(found)[1] if found else ''


def _cut(original: str, folded: str, pattern: re.Pattern, group: int | str = 0) -> tuple[str, str]:
    """Retire ce que le motif reconnaît, aux mêmes positions dans le texte et dans sa forme pliée."""
    while True:
        match = pattern.search(folded)
        if not match:
            return original, folded
        start, end = match.span(group)
        original = original[:start] + ' ' + original[end:]
        folded = folded[:start] + ' ' + folded[end:]


def parse(question: str) -> Layout | None:
    """Reconnaît une demande de PDF mis en page ; None si la phrase est autre chose."""
    original = unicodedata.normalize('NFC', question).strip().rstrip('!.').strip()
    folded = re.sub(r"(?<=\w)-(?=(?:moi|tu|toi|nous|vous|le|la|les)\b)", ' ', fold(original))
    polite = _POLITE.match(folded)
    if polite:                       # « Peux-tu me faire… ? » : une demande, pas une question
        original, folded = original[polite.end():].rstrip(' ?'), folded[polite.end():].rstrip(' ?')
    if _EXISTING_PDF.search(folded) or '?' in folded:
        return None                  # un PDF qui existe : fusionner, extraire… (nexus/atelier.py) ; ou une question
    style = _style_of(folded)

    # 1. Un fichier texte à mettre en page : le code le lit, sans modèle.
    for pattern in (rf"^(?:mets?|mettre|remets?)\s+(?:moi\s+)?(?:en\s+page|au\s+propre)\s+(?:le\s+fichier\s+|mon\s+fichier\s+)?"
                    rf"(?P<name>{_NAME})(?P<rest>.*)$",
                    rf"^(?:transforme[rsz]?|converti[rstz]{{0,2}}|exporte[rsz]?|passe[rsz]?|imprime[rsz]?|sor[st])\s+(?:moi\s+)?"
                    rf"(?:le\s+fichier\s+|mon\s+fichier\s+)?(?P<name>{_NAME})\s+(?:en|au\s+format)\s+(?:un\s+)?pdf(?P<rest>.*)$",
                    rf"^{_MAKE}\s+(?:moi\s+)?(?:un|le)\s+pdf\s+(?:de|du|d|a\s+partir\s+de|a\s+partir\s+du|avec|depuis)\s+"
                    rf"(?:le\s+fichier\s+|mon\s+fichier\s+)?(?P<name>{_NAME})(?P<rest>.*)$",
                    rf"^{_MAKE}\s+(?:moi\s+)?(?P<kind>une?\s+[\w ]{{3,30}}?)\s+(?:(?:en\s+pdf\s+)?(?:a\s+partir\s+de|a\s+partir\s+du|"
                    rf"avec|depuis|de|du))\s+(?:le\s+fichier\s+|mon\s+fichier\s+)?(?P<name>{_NAME})(?P<rest>.*)$"):
        match = re.match(pattern, folded)
        if match:
            start, end = match.span('name')
            rest = match.group('rest') + ' ' + (match.groupdict().get('kind') or '')
            named = _AS_TEMPLATE.search(rest)
            template = (named.group('t').split()[0] if named else '') or _template_of(rest)
            return Layout(template={'tableau': 'planning'}.get(template, template),
                          style=_style_of(match.group('rest'), loose=True) or style, source=original[start:end].strip())

    # 2. Un contenu à écrire : il faut un verbe de fabrication, et que le PDF soit demandé (ou une affiche).
    if not re.match(rf"^{_MAKE}\b", folded):
        return None
    wants_pdf = bool(_PDF_MARK.search(folded)) or bool(re.match(rf"^{_MAKE}\s+(?:moi\s+)?un\s+pdf\b", folded))
    poster = bool(re.match(rf"^{_MAKE}\s+(?:moi\s+)?(?:une?|l|des)\s*(?:belle\s+|jolie\s+|petite\s+|grande\s+)?"
                           r"(?:affiche|affichette|pancarte)\b", folded))
    if not (wants_pdf or poster):
        return None
    template = _template_of(folded) or 'document'
    original, folded = _cut(original, folded, _STYLE)
    original, folded = _cut(original, folded, _STYLE_AFTER, 'c')
    original, folded = _cut(original, folded, _PDF_MARK)
    lead = re.match(rf"^{_MAKE}\s+(?:moi\s+)?(?:un\s+pdf\b\s*(?:(?:de|d|pour|avec|sur|qui\s+\w+)\s+)?)?", folded)
    subject = re.sub(r'\s+', ' ', original[lead.end():] if lead else original).strip(' ,;:')
    if len(subject) < 4:
        return None
    return Layout(template=template, style=style, subject=subject)


# ------------------------------------------------------------------------------ nettoyer le contenu
def clean(value: Any, limit: int) -> str:
    """Une chaîne sûre à poser sur la page : pas de caractères de commande, pas de balisage Markdown resté là."""
    if not isinstance(value, str):
        value = '' if value is None or isinstance(value, (dict, list)) else str(value)
    value = unicodedata.normalize('NFC', value)
    value = ''.join(' ' if unicodedata.category(char) in ('Cc', 'Cf', 'Co', 'Cs', 'Zl', 'Zp') else char for char in value)
    value = re.sub(r'\*\*|__|`+', '', value)
    value = re.sub(r'^\s{0,3}#{1,6}\s+', '', value)
    value = re.sub(r'^\s*(?:[-*•–]|\[[ xX]?\])\s+', '', value)
    return re.sub(r'\s+', ' ', value).strip()[:limit].strip()


def _points(values: Any) -> list[str]:
    points = [clean(value, 300) for value in (values if isinstance(values, list) else [])]
    return [point for point in points if point][:MAX_POINTS]


def _table(rows: Any) -> list[list[str]]:
    table = []
    for row in rows if isinstance(rows, list) else []:
        if isinstance(row, list):
            cells = [clean(cell, 200) for cell in row][:MAX_COLUMNS]
            if any(cells):
                table.append(cells)
    return table[:MAX_ROWS] if len(table) >= 2 and max(len(row) for row in table) >= 2 else []


def french_date(day: date) -> str:
    return f"{'1er' if day.day == 1 else day.day} {MONTHS[day.month - 1]} {day.year}"


def _letter_meta(sender: list[str], recipient: list[str], subject: str, signature: str, today: date,
                 dated: str = '') -> dict[str, Any]:
    town = ''
    for line in reversed(sender):
        match = re.match(r"^\d{5}\s+(.+)$", line)
        if match:
            town = match.group(1).strip()
            break
    return {'expediteur': sender or [SENDER_HOLE], 'destinataire': recipient or [RECIPIENT_HOLE],
            'objet': subject, 'signature': signature or (sender[0] if sender else ''),
            'lieu_date': dated or ((town + ', ' if town else '') + 'le ' + french_date(today))}


def holes(data: dict[str, Any]) -> list[str]:
    """Ce qui reste à compléter à la main dans une lettre."""
    meta = data.get('meta') or {}
    left = []
    if meta.get('expediteur') == [SENDER_HOLE]:
        left.append('tes coordonnées')
    if meta.get('destinataire') == [RECIPIENT_HOLE]:
        left.append('le destinataire')
    text = json.dumps(data.get('blocs', []), ensure_ascii=False) + str(meta.get('objet', ''))
    if re.search(r'\[[^\]\n]{2,40}\]', text):
        left.append('les passages entre crochets')
    return left


# ------------------------------------------------------------------------------ depuis un fichier texte
_HEADER = re.compile(r"^(?P<key>de|expediteur|a|pour|destinataire|objet|date|lieu et date|signature|titre|sous titre|pied)"
                     r"\s*:\s*(?P<value>.+)$")
_HEADER_KEYS = {'de': 'expediteur', 'expediteur': 'expediteur', 'a': 'destinataire', 'pour': 'destinataire',
                'destinataire': 'destinataire', 'objet': 'objet', 'date': 'lieu_date', 'lieu et date': 'lieu_date',
                'signature': 'signature', 'titre': 'titre', 'sous titre': 'sous_titre', 'pied': 'pied'}
_POINT = re.compile(r"^\s*(?:[-*•–]|\[[ xX]?\]|\d{1,2}[.)])\s+(?P<text>.+)$")
_RULE = re.compile(r"^[\s|:+\-=]+$")


def _cells(line: str) -> list[str]:
    parts = line.split('\t') if '\t' in line and '|' not in line else line.strip().strip('|').split('|')
    return [part.strip() for part in parts]


def read_text(text: str, fallback_title: str = '') -> dict[str, Any]:
    """Un fichier texte simple devient un contenu : en-têtes (« Objet : … »), « # Titre », « - point »,
    « a | b | c », paragraphes. Renvoie {'titre', 'sous_titre', 'pied', 'entetes', 'blocs'}."""
    lines = unicodedata.normalize('NFC', text.replace('\r\n', '\n').replace('\r', '\n')).split('\n')
    headers: dict[str, str] = {}
    index = 0
    while index < len(lines):                     # les en-têtes, tant qu'il y en a en haut du fichier
        line = lines[index].strip()
        match = _HEADER.match(fold(line).replace('-', ' ')) if line else None
        if line and not match:
            break
        if match:
            headers[_HEADER_KEYS[match.group('key')]] = line.split(':', 1)[1].strip()
        index += 1
    title, subtitle = headers.get('titre', ''), headers.get('sous_titre', '')
    blocks: list[dict[str, Any]] = []
    paragraph: list[str] = []

    def flush() -> None:
        if paragraph:
            blocks.append({'genre': 'texte', 'texte': clean(' '.join(paragraph), 4000)})
            paragraph.clear()

    for raw in lines[index:]:
        line = raw.rstrip()
        stripped = line.strip()
        heading = re.match(r"^(#{1,6})\s+(.+?)\s*#*$", stripped)
        point = _POINT.match(line)
        tabular = ('|' in stripped and len(_cells(stripped)) >= 2) or ('\t' in stripped and len(_cells(line)) >= 2)
        if not stripped:
            flush()
        elif heading:
            flush()
            if len(heading.group(1)) == 1 and not title and not blocks:
                title = clean(heading.group(2), 120)
            elif not subtitle and title and not blocks and len(heading.group(1)) == 1:
                subtitle = clean(heading.group(2), 160)
            else:
                blocks.append({'genre': 'titre', 'texte': clean(heading.group(2), 120)})
        elif tabular:
            flush()
            if _RULE.match(stripped):
                continue
            cells = [clean(cell, 200) for cell in _cells(line)][:MAX_COLUMNS]
            if blocks and blocks[-1]['genre'] == 'tableau':
                blocks[-1]['lignes'].append(cells)
            else:
                blocks.append({'genre': 'tableau', 'lignes': [cells]})
        elif point:
            flush()
            item = clean(point.group('text'), 300)
            if blocks and blocks[-1]['genre'] == 'points':
                blocks[-1]['points'].append(item)
            else:
                blocks.append({'genre': 'points', 'points': [item]})
        else:
            paragraph.append(stripped)
    flush()
    kept = []
    for block in blocks[:MAX_BLOCKS]:
        if block['genre'] == 'tableau':
            block['lignes'] = block['lignes'][:MAX_ROWS]
            if len(block['lignes']) < 2:          # une seule ligne avec des barres : un texte, pas un tableau
                block = {'genre': 'texte', 'texte': ' | '.join(block['lignes'][0])}
        if block['genre'] == 'points':
            block['points'] = [p for p in block['points'] if p][:MAX_POINTS]
        if block.get('texte') or block.get('points') or block.get('lignes'):
            kept.append(block)
    return {'titre': title or clean(fallback_title, 120), 'sous_titre': subtitle, 'pied': clean(headers.get('pied', ''), 160),
            'entetes': headers, 'blocs': kept}


def guess_template(content: dict[str, Any]) -> str:
    """Le gabarit qui va à un contenu, quand la demande ne le dit pas."""
    headers, kinds = content['entetes'], [block['genre'] for block in content['blocs']]
    if {'expediteur', 'destinataire', 'objet'} & set(headers):
        return 'lettre'
    if kinds and 'tableau' in kinds and 'texte' not in kinds and kinds.count('tableau') == 1:
        return 'planning'
    if kinds and 'points' in kinds and not {'texte', 'tableau'} & set(kinds):
        return 'liste'
    return 'document'


def _lines(value: str) -> list[str]:
    return [line for line in (clean(part, 120) for part in re.split(r"\s*(?:;|\s/\s|\\n)\s*", value)) if line][:7]


def data_from_text(text: str, layout: Layout, *, name: str, sender: list[str], today: date) -> tuple[str, dict[str, Any]]:
    """(gabarit, données) pour un fichier texte."""
    if len(text.encode('utf-8')) > MAX_SOURCE:
        raise AtelierError('ce fichier est trop long pour une mise en page')
    content = read_text(text, Path(name).stem)
    if not content['blocs']:
        raise AtelierError(f'« {name} » est vide : rien à mettre en page')
    template = layout.template or guess_template(content)
    headers = content['entetes']
    meta: dict[str, Any] = {}
    if template == 'lettre':
        own = _lines(headers.get('expediteur', '')) or list(sender)
        meta = _letter_meta(own, _lines(headers.get('destinataire', '')), clean(headers.get('objet', ''), 160),
                            clean(headers.get('signature', ''), 80), today, clean(headers.get('lieu_date', ''), 80))
    return template, {'style': layout.style or DEFAULT_STYLE[template], 'titre': content['titre'],
                      'sous_titre': content['sous_titre'], 'pied': content['pied'], 'meta': meta, 'blocs': content['blocs']}


# ------------------------------------------------------------------------------ depuis le modèle
_TEXT = {'type': 'string'}
_LIST = {'type': 'array', 'items': _TEXT}
CHOICES: dict[str, dict[str, Any]] = {
    'lettre': {'type': 'object', 'required': ['objet', 'destinataire', 'paragraphes'], 'properties': {
        'objet': _TEXT, 'destinataire': _LIST, 'paragraphes': _LIST}},
    'document': {'type': 'object', 'required': ['titre', 'sections'], 'properties': {
        'titre': _TEXT, 'sous_titre': _TEXT, 'sections': {'type': 'array', 'items': {
            'type': 'object', 'required': ['titre'], 'properties': {'titre': _TEXT, 'paragraphes': _LIST, 'points': _LIST}}}}},
    'liste': {'type': 'object', 'required': ['titre', 'groupes'], 'properties': {
        'titre': _TEXT, 'sous_titre': _TEXT, 'groupes': {'type': 'array', 'items': {
            'type': 'object', 'required': ['points'], 'properties': {'titre': _TEXT, 'points': _LIST}}}}},
    'planning': {'type': 'object', 'required': ['titre', 'colonnes', 'lignes'], 'properties': {
        'titre': _TEXT, 'sous_titre': _TEXT, 'colonnes': _LIST, 'lignes': {'type': 'array', 'items': _LIST}}},
    'affiche': {'type': 'object', 'required': ['titre', 'accroche', 'points'], 'properties': {
        'titre': _TEXT, 'sous_titre': _TEXT, 'accroche': _TEXT, 'points': _LIST, 'pied': _TEXT}},
}
_RULES = ('Écris en français correct. Réponds seulement par le JSON demandé. N\'invente aucun nom, adresse, date, prix ni '
          'numéro : ce que la demande ne dit pas se met entre crochets, comme [date]. Pas de Markdown.')
PROMPTS = {
    'lettre': 'Tu rédiges une lettre que la personne va signer et envoyer : elle parle à la première personne (« je »), '
              'vouvoie le destinataire, reste courte et précise. « objet » : l\'objet en une ligne. « destinataire » : son '
              'nom et son adresse ligne par ligne, seulement s\'ils sont écrits dans la demande, sinon une liste vide. '
              '« paragraphes » : d\'abord « Madame, Monsieur, », puis le corps en 2 ou 3 paragraphes, puis une formule de '
              'politesse. ' + _RULES,
    'document': 'Tu rédiges un document clair et utile. « titre », « sous_titre » court (ou vide), puis 2 à 5 « sections », '
                'chacune avec un « titre » sans numéro, des « paragraphes » et, si utile, des « points » courts. ' + _RULES,
    'liste': 'Tu prépares une liste à cocher. « titre » : le sujet de la liste. « groupes » : 2 à 5 familles, chacune avec un '
             '« titre » et ses « points ». Un point est une chose précise à cocher (« Lampe frontale », « Sac de '
             'couchage »), pas une catégorie. Ne répète aucun point. ' + _RULES,
    'planning': 'Tu prépares un tableau de planning. « titre », « sous_titre » (la période, ou vide). « colonnes » : les '
                'en-têtes ; la première est « Jour » (ou « Heure »), les suivantes les moments ou les personnes (par '
                'exemple « Midi », « Soir »). « lignes » : une liste par jour, qui commence par le jour, avec autant de '
                'cases que de colonnes ; quelques mots par case, des cases variées. ' + _RULES,
    'affiche': 'Tu prépares une affiche lisible de loin. « titre » : le nom de l\'événement ou de l\'annonce, très court '
               '(« Vide-grenier », « Chat perdu »). « sous_titre » : une précision en une ligne (ou vide). « accroche » : '
               'la date, l\'heure et le lieu. « points » : 2 à 4 informations pratiques tirées de la demande, sans répéter '
               'l\'accroche. « pied » : le contact, s\'il est donné, sinon vide. ' + _RULES,
}
_MONTH_WORDS = 'janvier|février|fevrier|mars|avril|mai|juin|juillet|août|aout|septembre|octobre|novembre|décembre|decembre'
_DATE = re.compile(rf"\b(?:\d{{1,2}}(?:er)?\s+(?:{_MONTH_WORDS})(?:\s+\d{{4}})?|(?:{_MONTH_WORDS})\s+\d{{4}}|"
                   r"\d{1,2}/\d{1,2}(?:/\d{2,4})?|(?:19|20)\d{2})\b", re.I)
_NUMBER = re.compile(r"(?<![\w\[])\d[\d .,/:h-]*\d(?![\w\]])|(?<![\w\[])\d{2,}(?![\w\]])")


def no_invented_figures(text: str, question: str) -> str:
    """Une date ou un nombre que la demande ne contient pas n'a pas à être dans une lettre : le modèle l'a inventé.
    Le code le remplace par des crochets, que la personne remplit."""
    asked = re.sub(r'\D', '', question)
    asked_folded = fold(question)

    def keep(match: re.Match, hole: str) -> str:
        digits = re.sub(r'\D', '', match.group(0))
        said = fold(match.group(0)) in asked_folded or (len(digits) >= 2 and digits in asked)
        return match.group(0) if said else hole

    text = _DATE.sub(lambda m: keep(m, '[date]'), text)
    return _NUMBER.sub(lambda m: keep(m, '[à préciser]'), text)


def _short_title(subject: str, words: int = 4) -> str:
    """Un titre tiré de la demande, quand celui du modèle ne vaut rien."""
    text = re.sub(r"^(?:une?|le|la|les|des)\s+(?:belle\s+|jolie\s+|petite\s+|grande\s+)?(?:affiche|affichette|pancarte|"
                  r"lettre|liste|planning|document)\s*(?:pour|sur|de|du|des|d'|:|,)?\s*", '', subject.strip(), flags=re.I)
    text = re.sub(r"^(?:une?|le|la|les|l'|mon|ma|mes)\s*", '', text, flags=re.I)
    kept = ' '.join(re.split(r"[,;:.]", text)[0].split()[:words])
    return (kept[:1].upper() + kept[1:]) if kept else 'Affiche'


def _grounded(lines: list[str], question: str) -> list[str]:
    """Garde une adresse seulement si ses mots sont écrits dans la demande : le modèle n'en invente pas."""
    asked = set(re.findall(r'\w+', fold(question)))
    kept = []
    for line in lines:
        words = [word for word in re.findall(r'\w+', fold(line)) if len(word) > 1]
        if words and all(word in asked for word in words):
            kept.append(line)
    return kept


_STREET = (r"\d{1,4}(?:\s*(?:bis|ter))?,?\s+(?:rue|avenue|av\.?|boulevard|bd|place|chemin|allée|allee|impasse|route|quai|cours|"
           r"square|passage|faubourg|voie|lotissement|résidence|residence)\b[^,;\n]{2,60}")
_ADDRESS = re.compile(rf"(?P<street>{_STREET})\s*[,;]?\s*(?P<town>\d{{5}}\s+[^\W\d][\w' -]{{1,40}}?)(?=\s*(?:[,;.]|$|\ben\b))", re.I)
GREETING = re.compile(r"^(?:madame|monsieur|mesdames|messieurs|cher|chère|chere|bonjour|maître|maitre|docteur)\b", re.I)
CLOSING = re.compile(r"salutations|agréer|agreer|cordialement|sentiments|respectueusement|bien à vous", re.I)
DEFAULT_GREETING = 'Madame, Monsieur,'
DEFAULT_CLOSING = 'Je vous prie d\'agréer, Madame, Monsieur, l\'expression de mes salutations distinguées.'


def address_in(question: str) -> list[str]:
    """L'adresse écrite dans la demande (« Tonic Forme, 3 avenue du Lac, 74000 Annecy »), lue par le code : le nom
    qui précède la rue s'il porte une majuscule, la rue, le code postal et la ville."""
    match = _ADDRESS.search(question)
    if not match:
        return []
    name = []
    for word in reversed(re.findall(r"[\w'’-]+", question[:match.start('street')])):
        if not word[:1].isupper() or len(name) >= 5:
            break
        name.insert(0, word)
    lines = ([' '.join(name)] if name else []) + [match.group('street').strip(' ,'), match.group('town').strip(' ,')]
    return [clean(line, 120) for line in lines]


def loads_cut(raw: str) -> Any:
    """Lit le JSON du modèle, même coupé net (il s'est répété jusqu'à sa limite de longueur) : on garde ce qui
    était complet avant la coupure, et on referme. None si rien n'est lisible."""
    try:
        return json.loads(raw)
    except ValueError:
        pass
    ends = [index for index, char in enumerate(raw) if char == '"'][-80:]
    for end in reversed(ends):
        head, stack, inside, escaped = raw[:end + 1], [], False, False
        for char in head:
            if inside:
                escaped = char == '\\' and not escaped
                inside = not (char == '"' and not escaped) if char == '"' else inside
                if char != '\\':
                    escaped = False
            elif char == '"':
                inside = True
            elif char in '{[':
                stack.append('}' if char == '{' else ']')
            elif char in '}]' and stack:
                stack.pop()
        if inside:
            continue
        try:
            return json.loads(head + ''.join(reversed(stack)))
        except ValueError:
            continue
    return None


def data_from_choice(template: str, raw: Any, layout: Layout, question: str, *, sender: list[str],
                     today: date) -> dict[str, Any] | None:
    """Le contenu écrit par le modèle, relu et borné par le code ; None s'il ne tient pas debout."""
    if isinstance(raw, str):
        raw = loads_cut(raw)
    if not isinstance(raw, dict) or template not in TEMPLATES:
        return None
    title, subtitle = clean(raw.get('titre'), 120), clean(raw.get('sous_titre'), 160)
    blocks: list[dict[str, Any]] = []
    meta: dict[str, Any] = {}
    foot = ''
    if template == 'lettre':
        paragraphs = [no_invented_figures(clean(p, 3000), question) for p in raw.get('paragraphes') or []
                      if isinstance(p, str)]
        paragraphs = [p for p in paragraphs if p]
        if paragraphs and not GREETING.match(paragraphs[0]):          # une lettre commence par s'adresser à quelqu'un
            paragraphs.insert(0, DEFAULT_GREETING)
        if paragraphs and not CLOSING.search(paragraphs[-1]):         # et finit par une formule de politesse
            paragraphs.append(DEFAULT_CLOSING)
        blocks = [{'genre': 'texte', 'texte': p} for p in paragraphs]
        written = address_in(question)
        recipient = written or _grounded([clean(l, 120) for l in raw.get('destinataire') or [] if isinstance(l, str)][:6],
                                         question)
        subject = no_invented_figures(clean(raw.get('objet'), 160), question)
        meta = _letter_meta(list(sender), recipient, subject, '', today)
        title = subject or 'Lettre'
    elif template == 'document':
        for section in raw.get('sections') if isinstance(raw.get('sections'), list) else []:
            if not isinstance(section, dict):
                continue
            head = re.sub(r"^\d{1,2}[.)]\s+", '', clean(section.get('titre'), 120))
            body = [{'genre': 'texte', 'texte': clean(p, 3000)} for p in section.get('paragraphes') or [] if isinstance(p, str)]
            body = [block for block in body if block['texte']]
            points = _points(section.get('points'))
            if points:
                body.append({'genre': 'points', 'points': points})
            if body:
                blocks += ([{'genre': 'titre', 'texte': head}] if head else []) + body
    elif template == 'liste':
        seen: set[str] = set()
        for group in raw.get('groupes') if isinstance(raw.get('groupes'), list) else []:
            points = _points(group.get('points')) if isinstance(group, dict) else []
            points = [p for p in points if not (fold(p) in seen or seen.add(fold(p)))]       # jamais deux fois le même
            head = clean(group.get('titre'), 120) if isinstance(group, dict) else ''
            if points:
                blocks += ([{'genre': 'titre', 'texte': head}] if head else []) + [{'genre': 'points', 'points': points}]
    elif template == 'planning':
        columns = [clean(c, 60) for c in raw.get('colonnes') or [] if isinstance(c, str)][:MAX_COLUMNS]
        rows = _table([columns] + [row for row in raw.get('lignes') or [] if isinstance(row, list)])
        if rows:
            width = len(rows[0])
            rows = [row[:width] + [''] * (width - len(row)) for row in rows]
            blocks = [{'genre': 'tableau', 'lignes': rows}]
    elif template == 'affiche':
        hook = no_invented_figures(clean(raw.get('accroche'), 160), question)
        points = [no_invented_figures(p, question) for p in _points(raw.get('points'))[:6]]
        points = [p for p in points if fold(p) != fold(hook)]
        blocks = ([{'genre': 'titre', 'texte': hook}] if hook else []) + ([{'genre': 'points', 'points': points}] if points else [])
        foot = no_invented_figures(clean(raw.get('pied'), 120), question)
        foot = '' if re.fullmatch(r'\[[^\]]*\]', foot) else foot            # un pied « [contact] » ne s'affiche pas
        echoed = re.search(r'\bmots?\b|\btitre\b', fold(title)) and not re.search(r'\bmots?\b|\btitre\b', fold(question))
        if not re.search(r'[^\W\d]{3}', title) or echoed or len(title.split()) > 6:
            title = _short_title(layout.subject or question)
    if not blocks or not (title or template == 'lettre'):
        return None
    return {'style': layout.style or DEFAULT_STYLE[template], 'titre': title, 'sous_titre': subtitle, 'pied': foot,
            'meta': meta, 'blocs': blocks[:MAX_BLOCKS]}


# ------------------------------------------------------------------------------ le geste
def command(template: str, data: dict[str, Any], *, source: str = '') -> Command:
    """La demande faite à l'atelier : créer un PDF mis en page (geste « pdf », opération « composer »)."""
    if template not in TEMPLATES or data.get('style') not in STYLES:
        raise AtelierError('gabarit ou style inconnu')
    made = Command('composer', name=data.get('titre') or Path(source).stem or 'Document')
    made.text = json.dumps({'gabarit': template, 'donnees': data, 'source': source}, ensure_ascii=False)
    return made


def plan(atelier: Any, wanted: Command) -> tuple[dict[str, Any], str]:
    """Vérifie et décrit, sans rien écrire : (détail du geste, phrase d'annonce)."""
    if atelier.typst() is None:
        raise AtelierError('Typst (la mise en page) n\'est pas installé. Sur le PC : nexus atelier installer')
    spec = json.loads(wanted.text)
    template, data = spec['gabarit'], spec['donnees']
    target = atelier._fresh(atelier.root, safe_name(wanted.name, 70), '.pdf')
    origin = f', à partir de « {spec["source"]} »' if spec.get('source') else ''
    return ({'operation': 'composer', 'gabarit': template, 'style': data['style'], 'donnees': data, 'cible': str(target),
             'source': spec.get('source', '')},
            f'Créer « {target.name} », mis en page en {template} (style {data["style"]}){origin}')


def _pages(path: Path) -> int:
    """Le nombre de pages, lu dans le fichier (Typst écrit un /Count par arbre de pages)."""
    try:
        counts = [int(n) for n in re.findall(rb'/Type\s*/Pages\b[^>]*?/Count\s+(\d+)', path.read_bytes())]
    except OSError:
        return 0
    return max(counts, default=0)


def compose(atelier: Any, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
    """Fabrique le PDF dans un dossier provisoire, puis le pose sous un nom neuf : rien n'est écrasé."""
    template, data = detail.get('gabarit'), detail.get('donnees')
    if template not in TEMPLATES or not isinstance(data, dict) or data.get('style') not in STYLES:
        raise AtelierError('gabarit ou style inconnu')
    program = atelier.typst()
    if program is None:
        raise AtelierError('Typst (la mise en page) n\'est pas installé. Sur le PC : nexus atelier installer')
    target = atelier._inside(Path(detail['cible']))
    with tempfile.TemporaryDirectory(prefix='.nexus-atelier-', dir=target.parent) as tmp:
        work = Path(tmp)
        for name in ('commun.typ', f'{template}.typ'):
            shutil.copyfile(FOLDER / name, work / name)
        (work / 'donnees.json').write_text(json.dumps(data, ensure_ascii=False), encoding='utf-8')
        result = work / 'resultat.pdf'
        # --root : le gabarit ne peut lire que ce dossier provisoire. Aucun paquet n'est importé : pas de réseau.
        code, output = atelier._exec([str(program), 'compile', '--root', str(work), str(work / f'{template}.typ'), str(result)],
                                     timeout=COMPOSE_TIMEOUT)
        if code != 0 or not result.is_file() or result.stat().st_size == 0:
            errors = [line for line in output.splitlines() if line.startswith('error')]
            raise AtelierError('la mise en page a échoué' + (f' : {errors[0][:160]}' if errors else ''))
        pages = _pages(result)
        target = atelier._fresh(target.parent, target.stem, '.pdf')
        atelier._publish(result, target)
    count = f'{pages} page' + ('s' if pages > 1 else '') + ', ' if pages else ''
    summary = f'Créé : « {atelier.shown(target)} » ({count}gabarit {template}, style {data["style"]})'
    left = holes(data) if template == 'lettre' else []
    if left:
        summary += '. À compléter à la main : ' + ', '.join(left)
    kept = {key: value for key, value in detail.items() if key != 'donnees'}     # le journal garde le geste, pas le texte
    return {**kept, 'cible': str(target), 'crees': [[str(target), digest(target)]], 'pages': pages}, summary


def from_file(atelier: Any, layout: Layout, today: date | None = None) -> Command:
    """« Mets en page courses.txt » : lit le fichier, choisit le gabarit, prépare la demande."""
    source = atelier.find(layout.source, TEXT_SUFFIXES)
    if source.stat().st_size > MAX_SOURCE:
        raise AtelierError(f'« {source.name} » est trop long pour une mise en page')
    try:
        text = source.read_text(encoding='utf-8')
    except UnicodeDecodeError:
        raise AtelierError(f'« {source.name} » n\'est pas un fichier texte lisible') from None
    template, data = data_from_text(text, layout, name=source.name, sender=atelier.sender(), today=today or date.today())
    return command(template, data, source=atelier.shown(source))


def catalogue() -> str:
    lines = ['Gabarits :'] + [f'  {name:9} {what}' for name, what in TEMPLATES.items()]
    lines += ['Styles : ' + ', '.join(STYLES), 'Exemples : ' + ' ; '.join(EXAMPLES)]
    return '\n'.join(lines)
