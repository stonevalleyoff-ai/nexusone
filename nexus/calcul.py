"""Les calculs : la phrase est lue par le code, le résultat vient de Qalculate!, jamais de la tête du modèle.

Un petit modèle de langue ne calcule pas : il écrit un nombre plausible. « Combien font 17 % de 2 345 ? »,
« convertis 12 pouces en cm » ou « 3 ampères sous 230 volts, ça fait combien de watts ? » ont une réponse
exacte. NEXUS la fait donner par `qalc` (Qalculate!, un logiciel libre qui connaît les unités).

`qalc` sait aussi lire des fichiers et lancer des commandes (fonctions `load` et `command`, essayées) : il ne
reçoit donc jamais une phrase, ni ce qu'écrit le modèle. Le code découpe la demande en nombres, opérations et
unités d'une liste fermée, et recompose lui-même l'expression. Un seul mot inconnu : ce n'est pas un calcul
pour lui, la question suit son chemin habituel.

Pas de monnaies : leur cours change, et celui que `qalc` a en mémoire est vieux de plusieurs années.
"""
from __future__ import annotations

from dataclasses import dataclass
import re
import shutil
import subprocess
from typing import Any, Callable
import unicodedata

Run = Callable[[list[str]], tuple[int, str]]
MAX_LENGTH = 300                    # une phrase plus longue n'est pas une opération
SECONDS = 5

# --------------------------------------------------------------------------------- unités
# nom dans l'expression : (façons de le dire ou de l'écrire, façon de l'afficher). Sans accents, en minuscules.
_UNITS: dict[str, tuple[str, str]] = {
    'mm': ('mm millimetre millimetres', 'mm'), 'cm': ('cm centimetre centimetres', 'cm'),
    'm': ('m metre metres', 'm'), 'km': ('km kilometre kilometres', 'km'),
    'inch': ('pouce pouces', 'pouces'), 'ft': ('pied pieds', 'pieds'), 'yard': ('yard yards', 'yards'),
    'mile': ('mile miles', 'miles'), 'nautical_mile': ('mille_marin milles_marins', 'milles marins'),
    'mm^2': ('mm2 millimetre_carre millimetres_carres', 'mm²'), 'cm^2': ('cm2 centimetre_carre centimetres_carres', 'cm²'),
    'm^2': ('m2 metre_carre metres_carres', 'm²'), 'km^2': ('km2 kilometre_carre kilometres_carres', 'km²'),
    'ha': ('ha hectare hectares', 'ha'), 'cm^3': ('cm3 centimetre_cube centimetres_cubes', 'cm³'),
    'm^3': ('m3 metre_cube metres_cubes', 'm³'), 'L': ('l litre litres', 'L'), 'dL': ('dl decilitre decilitres', 'dL'),
    'cL': ('cl centilitre centilitres', 'cL'), 'mL': ('ml millilitre millilitres', 'mL'), 'hL': ('hl hectolitre hectolitres', 'hL'),
    'gallon': ('gallon gallons', 'gallons américains'),
    'mg': ('mg milligramme milligrammes', 'mg'), 'g': ('g gramme grammes', 'g'), 'kg': ('kg kilo kilos kilogramme kilogrammes', 'kg'),
    'tonne': ('t tonne tonnes', 't'), 'lb': ('lb lbs livre livres', 'livres'), 'oz': ('oz once onces', 'onces'),
    's': ('s sec seconde secondes', 's'), 'min': ('min mn minute minutes', 'min'), 'h': ('h heure heures', 'h'),
    'day': ('j jour jours', 'jours'), 'week': ('semaine semaines', 'semaines'), 'year': ('an ans annee annees', 'ans'),
    'km/h': ('km/h kmh kilometre_heure kilometres_heure kilometres_par_heure kilometre_par_heure', 'km/h'),
    'm/s': ('m/s metre_par_seconde metres_par_seconde', 'm/s'), 'mile/h': ('mph miles_par_heure', 'miles/h'),
    'knot': ('noeud noeuds', 'nœuds'),
    'oC': ('°c c celsius degre degres degre_celsius degres_celsius', '°C'),
    'oF': ('°f f fahrenheit degre_fahrenheit degres_fahrenheit', '°F'), 'K': ('k kelvin kelvins', 'K'),
    'mW': ('milliwatt milliwatts', 'mW'), 'W': ('w watt watts', 'W'), 'kW': ('kw kilowatt kilowatts', 'kW'),
    'MW': ('megawatt megawatts', 'MW'), 'Wh': ('wh wattheure wattheures watt_heure watts_heure watt_heures', 'Wh'),
    'kWh': ('kwh kilowattheure kilowattheures kilowatt_heure kilowatts_heure kilowatt_heures', 'kWh'), 'MWh': ('mwh megawattheure megawattheures', 'MWh'),
    'J': ('joule joules', 'J'), 'kJ': ('kj kilojoule kilojoules', 'kJ'), 'MJ': ('mj megajoule megajoules', 'MJ'),
    'cal': ('cal calorie calories', 'cal'), 'kcal': ('kcal kilocalorie kilocalories', 'kcal'), 'Btu': ('btu', 'BTU'),
    'hp_M': ('ch cheval chevaux cheval_vapeur chevaux_vapeur', 'ch'),
    'mV': ('mv millivolt millivolts', 'mV'), 'V': ('v volt volts', 'V'), 'kV': ('kv kilovolt kilovolts', 'kV'),
    'mA': ('ma milliampere milliamperes', 'mA'), 'A': ('a ampere amperes amp amps', 'A'), 'Ah': ('ah ampere_heure amperes_heure', 'Ah'),
    'mAh': ('mah milliampere_heure milliamperes_heure', 'mAh'),
    'ohm': ('ohm ohms ω', 'Ω'), 'kohm': ('kohm kohms kiloohm kiloohms kω', 'kΩ'), 'Mohm': ('megaohm megaohms megohm megohms', 'MΩ'),
    'uF': ('µf μf uf microfarad microfarads', 'µF'), 'Hz': ('hz hertz', 'Hz'), 'kHz': ('khz kilohertz', 'kHz'), 'MHz': ('mhz megahertz', 'MHz'),
    'Pa': ('pa pascal pascals', 'Pa'), 'hPa': ('hpa hectopascal hectopascals', 'hPa'), 'kPa': ('kpa kilopascal kilopascals', 'kPa'),
    'MPa': ('mpa megapascal megapascals', 'MPa'), 'mbar': ('mbar millibar millibars', 'mbar'), 'bar': ('bar bars', 'bar'), 'psi': ('psi', 'psi'),
    'N': ('n newton newtons', 'N'), 'N*m': ('nm n.m newton_metre newtons_metre newton_metres newtons_metres', 'N·m'),
    'B': ('o octet octets', 'octets'), 'kB': ('ko kilooctet kilooctets', 'ko'), 'MB': ('mo megaoctet megaoctets', 'Mo'),
    'GB': ('go gigaoctet gigaoctets', 'Go'), 'TB': ('to teraoctet teraoctets', 'To'),
    'Mbit/s': ('mbit/s mbits/s mb/s megabits_par_seconde', 'Mbit/s'), 'MB/s': ('mo/s megaoctets_par_seconde', 'Mo/s'),
    'L/min': ('l/min litres_par_minute', 'L/min'), 'm^3/h': ('m3/h metres_cubes_par_heure', 'm³/h'),
}
UNITS = {spoken: symbol for symbol, (words, _shown) in _UNITS.items() for spoken in words.split()}
SHOWN = {symbol: shown for symbol, (_words, shown) in _UNITS.items()}
# `qalc` lit de travers un nom qu'il ne connaît pas, sans le dire (« 150 hp_M » vaut zéro pour lui) : les unités
# dont le nom change d'une version à l'autre sont écrites avec leur définition.
_DEFINED = {'hp_M': '735.49875 W', 'cal': '4.184 J', 'kcal': '4184 J', 'year': '365 day', 'nautical_mile': '1852 m', 'knot': '0.514444444444 m/s',
            'gallon': '3.785411784 L', 'Btu': '1055.05585262 J', 'mile/h': '0.44704 m/s', 'km/h': '1000 m/(3600 s)', 'psi': '6894.757293168 Pa',
            'kohm': '1000 ohm', 'Mohm': '1000000 ohm', 'mbar': '100 Pa', 'hPa': '100 Pa', 'mAh': '3.6 A*s', 'Ah': '3600 A*s', 'uF': '0.000001 F',
            'Mbit/s': '125000 B/s', 'MB/s': '1000000 B/s', 'L/min': '1 L/(60 s)', 'm^3/h': '1 m^3/(3600 s)'}
# Quand la personne ne demande pas d'unité, celles qu'on essaie pour lire le résultat (la première qui convient).
_READABLE = ('W', 'kWh', 'V', 'A', 'ohm', 'Ah', 'm^2', 'm^3', 'km/h', 'h', 'N*m', 'Pa', 'kg', 'm', 'MB', 'MB/s', 'L/min', 'Hz')
_TEMPERATURES = {'oC', 'oF', 'K'}
# Des mots courants du français : ils ne sont une unité que juste après un nombre (« 3 a », « l'an »…).
_AMBIGUOUS = {'a', 'c', 'f', 'g', 'h', 'j', 'k', 'l', 'm', 'n', 'o', 's', 't', 'v', 'w', 'an', 'ans', 'to', 'go', 'ma', 'livre', 'livres', 'once'}

# --------------------------------------------------------------------------------- nombres dits en toutes lettres
_SMALL = {'zero': 0, 'un': 1, 'une': 1, 'deux': 2, 'trois': 3, 'quatre': 4, 'cinq': 5, 'six': 6, 'sept': 7, 'huit': 8, 'neuf': 9,
          'dix': 10, 'onze': 11, 'douze': 12, 'treize': 13, 'quatorze': 14, 'quinze': 15, 'seize': 16, 'vingt': 20, 'vingts': 20,
          'trente': 30, 'quarante': 40, 'cinquante': 50, 'soixante': 60, 'septante': 70, 'huitante': 80, 'octante': 80, 'nonante': 90}
_BIG = {'mille': 1000, 'million': 10 ** 6, 'millions': 10 ** 6, 'milliard': 10 ** 9, 'milliards': 10 ** 9}


def words_to_number(words: list[str]) -> int | None:
    """« quatre vingt dix sept » → 97 ; None si ce n'est pas un nombre bien formé."""
    total = group = 0
    previous: int | None = None         # le dernier petit nombre lu : « vingt trois » s'ajoute, « trois vingt » non
    for index, word in enumerate(words):
        if word == 'et':
            if previous is None or index + 1 == len(words) or words[index + 1] not in ('un', 'une', 'onze'):
                return None
            continue
        if word in _BIG:
            if word == 'mille' and not group and not total:
                group = 1
            if not group:
                return None
            total, group, previous = total + group * _BIG[word], 0, None
        elif word in ('cent', 'cents'):
            if group % 100 > 9 or group >= 10:
                return None
            group, previous = (group or 1) * 100, 100
        elif word in _SMALL:
            value = _SMALL[word]
            if word in ('vingt', 'vingts') and previous == 4:
                group, previous = group - 4 + 80, 80
            elif previous is None or previous >= 100 or (previous in (20, 30, 40, 50, 70, 90) and 0 < value < 10) \
                    or (previous in (60, 80) and 0 < value < 20) or (previous == 10 and value in (7, 8, 9)):
                group, previous = group + value, (previous if previous == 10 else value)
            else:
                return None
        else:
            return None
    return total + group


# --------------------------------------------------------------------------------- lecture de la phrase
def fold(text: str) -> str:
    text = unicodedata.normalize('NFKD', text.replace('²', '2').replace('³', '3').replace('°', '\u0001').lower())
    text = ''.join(c for c in text if not unicodedata.combining(c)).replace('\u0001', '°')
    return re.sub(r"[’'`\u00a0\u202f]", ' ', text)


_LEAD = re.compile(
    r"^(?:(?:dis(?: moi)?|nexus|s il te plait|stp|alors|et|ok|peux tu(?: me)?|tu peux(?: me)?|donne(?: moi)?|je voudrais savoir|sais tu)\s*,?\s+)*"
    r"(?:(?:ca|cela|c)\s+(?:fait|donne|est)\s+(?:combien|quoi)\s*,?\s*(?:de\s+)?|combien\s+(?:ca\s+)?(?:font|fait|donnent|donne|valent|vaut|est ce que ca fait|represente(?:nt)?)\s+|"
    r"combien\s+(?:y a t il|il y a)\s+(?:de\s+|d\s+)?|calcul(?:e|er|es|ez)?(?: moi)?\s*:?\s+|convert(?:i|is|ir|issez|it)(?: moi)?\s+|quel(?:le)?\s+est\s+(?:le\s+resultat\s+(?:de|du)\s+)?|"
    r"que\s+(?:font|fait|vaut|valent)\s+|(?:c est|ca fait)\s+(?:quoi|combien)\s+|resultat\s+de\s+)?")
_TAIL = re.compile(r"(?:\s*,?\s*(?:s il te plait|stp|svp|merci|ca fait combien|ca donne (?:combien|quoi)|egal(?:e|ent)?(?:\s+combien)?|(?:ca )?fait combien|font combien|=)\s*)+$")
_HOW_MANY = re.compile(r"^combien\s+(?:de\s+|d\s+)(?P<unit>[\w°µ/ ]{1,40}?)\s+(?:(?:y a t il|il y a|ca fait|cela fait|est ce que ca fait|font|fait|represente(?:nt)?)\s+)?(?:dans|pour|en|sont|a|avec)?\s*(?P<rest>\d.*|(?:un|une|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|cent|mille)\b.*)$")
_WORD_OPS = [(r"multiplie(?:s|e|es)?\s+par", ' * '), (r"divise(?:s|e|es)?\s+par", ' / '), (r"\bfois\b", ' * '), (r"\bplus\b", ' + '),
             (r"\bmoins\b", ' - '), (r"\bau\s+carre\b", ' ^2 '), (r"\bau\s+cube\b", ' ^3 '), (r"\b(?:a\s+la\s+)?puissance\b", ' ^ '),
             (r"\b(?:la\s+)?racine(?:\s+carree)?\s+(?:de\s+|d\s+)?", ' sqrt '), (r"\b(?:le\s+)?cosinus\s+de\b", ' cos '), (r"\b(?:le\s+)?sinus\s+de\b", ' sin '),
             (r"\bpour\s*cents?\b", ' % '), (r"\b(?:la\s+)?moitie\s+(?:de\s+|d\s+)", ' 0.5 * '), (r"\b(?:le\s+)?double\s+(?:de\s+|d\s+)", ' 2 * '),
             (r"\b(?:le\s+)?triple\s+(?:de\s+|d\s+)", ' 3 * '), (r"\b(?:le\s+|un\s+)?tiers\s+(?:de\s+|d\s+)", ' (1/3) * '), (r"\b(?:le\s+|un\s+)?quart\s+(?:de\s+|d\s+)", ' 0.25 * '),
             (r"\bsous\b", ' * '), (r"\bpendant\b", ' * ')]
_NUMBER = r"\d+(?:\.\d+)?"


@dataclass(frozen=True)
class Calcul:
    expression: str                 # ce que reçoit qalc, fait de nombres, d'opérations et d'unités connues
    target: str = ''                # l'unité demandée
    percent: bool = False           # le résultat est un pourcentage
    euros: bool = False             # des prix : le résultat aussi, arrondi au centime


def _numbers(text: str) -> str:
    """Les nombres à la française deviennent des nombres simples : « 1 234,5 » → « 1234.5 » ; les mots, des chiffres."""
    text = re.sub(r"(?<=\d)[ ](?=\d{3}(?!\d))", '', text)
    text = re.sub(r"(?<=\d),(?=\d)", '.', text)
    out: list[str] = []
    words: list[str] = []

    def flush() -> None:
        while words:
            tail = []
            while words and (words[-1] == 'et' or words_to_number(words) is None):
                tail.insert(0, words.pop())
            if words:
                out.append(str(words_to_number(words)))
            out.extend(tail)
            words.clear()

    for token in re.findall(r"[a-z]+|[^a-z]+", text.replace('-', ' - ') if not re.search(r'[a-z]-[a-z]', text) else re.sub(r'(?<=[a-z])-(?=[a-z])', ' ', text)):
        word = token.strip()
        if word in _SMALL or word in _BIG or word in ('cent', 'cents') or (word == 'et' and words):
            words.append(word)
        elif not word:
            if not words:
                out.append(token)
        else:
            if words:
                flush()
                out.append(' ')
            out.append(token)
    flush()
    joined = ' '.join(''.join(out).split())
    joined = re.sub(rf"({_NUMBER})\s+virgule\s+(\d+)", r"\1.\2", joined)
    return re.sub(r"(\d+)\s+(\S+)\s+et demie?\b", r"\1.5 \2", joined)


def _unit(text: str) -> str | None:
    """L'unité que désigne ce bout de phrase, ou None."""
    words = re.sub(r'^(?:de|d|en|des|les)\s+', '', text.strip()).strip(' ?.')
    return UNITS.get(re.sub(r'\s+', '_', words))


_BY_LENGTH = sorted((u for u in UNITS if '_' in u), key=len, reverse=True)


def _expression(text: str) -> str | None:
    """Recompose l'expression à partir des seuls morceaux connus ; None au premier mot étranger."""
    for spoken in _BY_LENGTH:
        text = re.sub(rf"\b{re.escape(spoken).replace('_', ' ')}\b", spoken, text)
    parts, position, previous, functions = [], 0, '', 0
    token = re.compile(rf"\s*(?:(?P<number>{_NUMBER})|(?P<op>\*|/|\+|-|\^|\(|\))|(?P<function>sqrt|cos|sin)\b|(?P<percent>%)|(?P<word>[a-z°µμω][\w°/.]*))")
    while position < len(text.rstrip()):
        match = token.match(text, position)
        if match is None:
            return None
        position = match.end()
        if match['number']:
            if previous == 'number':
                return None
            parts.append(match['number'])
            previous = 'number'
        elif match['op']:
            parts.append(match['op'])
            previous = match['op']
        elif match['function']:
            following = re.match(rf"\s*(?P<n>{_NUMBER})", text[position:])
            if following is None:
                return None
            degrees = ' deg' if match['function'] != 'sqrt' else ''
            parts.append(f"{match['function']}({following['n']}{degrees})")
            position += following.end()
            previous, functions = ')', functions + 1
        elif match['percent']:
            if previous != 'number':
                return None
            parts[-1] = f"({parts[-1]}/100)"
            previous = 'percent'
        else:
            word = match['word'].rstrip('.')
            if word in ('x', '×') and previous in ('number', ')', 'unit'):
                parts.append('*')
                previous = '*'
                continue
            symbol = UNITS.get(word)
            if word in ('de', 'd', 'sur') and previous == 'percent':
                parts.append('*')
                previous = '*'
                continue
            if symbol is None or previous not in ('number', ')', 'unit') or (word in _AMBIGUOUS and previous != 'number'):
                return None
            # « 5 pieds 11 » n'est pas repris ; « 230 V » vaut (230 V) pour que les divisions tombent juste.
            if previous == 'number':
                parts[-1] = f'({parts[-1]} {symbol})'
            else:
                return None
            previous = 'unit'
    text = ' '.join(parts)
    text = re.sub(r"^- (?=[\d(])", '-', text)
    return text if text and previous not in ('*', '/', '+', '-', '^', '(', '') and text.count('(') == text.count(')') else None


# Un problème énoncé, posé une seconde fois dans une fiche : le modèle n'écrit que l'opération, la calculatrice la fait.
PROBLEM_FORM = {'type': 'object', 'required': ['donnees', 'operation'], 'properties': {
    'donnees': {'type': 'string', 'maxLength': 300},
    'operation': {'type': 'string', 'pattern': '^[0-9(][0-9,.()+*/ -]{2,90}$'}}}


def problem_prompt(question: str) -> str:
    """La consigne de la fiche. Un indice n'est donné que si la question en parle : « un an = 12 mois », dit à chaque
    fois, faisait multiplier par douze une facture partagée entre quatre personnes."""
    text = fold(question)
    lines = ["Tu poses l'opération qui répond au problème, sans la calculer. « donnees » : en une phrase, ce qu'on cherche et "
             "comment on l'obtient avec les nombres du problème. « operation » : l'opération complète, en une seule ligne, avec "
             "les nombres du problème et + - * / ( )."]
    if '%' in text or 'pour cent' in text:
        lines.append("p % de X s'écrit X * p / 100.")
    if re.search(r'\ban(?:s|nees?)?\b|\bannuel', text):
        lines.append('Un an compte 12 mois.')
    if 'kwh' in text.lower():
        lines.append('Énergie en kWh = kW * heures.')
    return ' '.join(lines)


def parse(question: str) -> Calcul | None:
    """Reconnaît une opération ou une conversion entièrement comprise ; None sinon."""
    text = ' '.join(fold(question.strip()).split())
    if not text or len(text) > MAX_LENGTH:
        return None
    text = text.rstrip(' ?!.').replace('×', '*').replace('÷', '/').replace('·', '*').replace('\u2212', '-').replace('€', ' euros ')
    text = re.sub(r"(?<=[a-z])-(?=(?:moi|tu|t|il)\b)", ' ', text)
    # Des euros qu'on additionne ou multiplie : l'opération est la même, « € » est remis au résultat.
    euros = bool(re.search(r"\beuros?\b", text)) and not re.search(r"\b(?:en|combien d[e ]?)\s*euros?\b|/\s*euros?|euros?\s*/", text)
    if euros:
        text = re.sub(r"(?<=\d)\s*euros?\b", '', text)
    text = _TAIL.sub('', text)
    target = ''
    many = _HOW_MANY.match(text)
    if many is not None and _unit(many['unit']):
        target, text = _unit(many['unit']) or '', many['rest']
    else:
        lead = _LEAD.match(text)
        text = text[lead.end():] if lead else text
        asked = re.search(r"\s*,?\s*(?:ca\s+(?:fait|donne)\s+)?combien\s+(?:de\s+|d\s+|en\s+)(?P<unit>[\w°µ/ ]{1,40})$", text)
        into = asked or re.search(r"\s+en\s+(?P<unit>[\w°µ/ ]{1,40})$", text)
        if into is not None:
            unit = _unit(into['unit'])
            if unit is None and into['unit'].strip() not in ('pourcentage', 'pourcent', 'pour cent'):
                return None
            target, text = unit or '%', text[:into.start()]
    text = _numbers(text)
    share = re.fullmatch(rf"(?:que represente(?:nt)?\s+|represente(?:nt)?\s+)?({_NUMBER})\s+(?:sur|par rapport a|de|/)\s+({_NUMBER})", text)
    if target == '%':
        return Calcul(f'{share[1]} / {share[2]} * 100', percent=True) if share else None
    # « 230 plus 15 % », « augmente 230 de 15 % », « 15 % de remise sur 80 »
    for pattern, sign in ((r"(?P<a>N)\s+(?:plus|\+)\s+(?P<p>N)\s*(?:%|pour\s*cents?)", '+'), (r"(?P<a>N)\s+(?:moins|-)\s+(?P<p>N)\s*(?:%|pour\s*cents?)", '-'),
                          (r"(?:augmente[rsz]?|ajoute[rsz]?|majore[rsz]?)\s+(?P<a>N)\s+de\s+(?P<p>N)\s*(?:%|pour\s*cents?)", '+'),
                          (r"(?:diminue[rsz]?|baisse[rsz]?|reduis|reduire)\s+(?P<a>N)\s+de\s+(?P<p>N)\s*(?:%|pour\s*cents?)", '-'),
                          (r"(?P<p>N)\s*(?:%|pour\s*cents?)\s+de\s+(?:remise|reduction|rabais|promo\w*)\s+sur\s+(?P<a>N)", '-')):
        match = re.fullmatch(pattern.replace('N', _NUMBER), text)
        if match:
            return Calcul(f"{match['a']} * (1 {sign} {match['p']}/100)", euros=euros)
    for pattern, symbol in _WORD_OPS:
        text = re.sub(pattern, symbol, text)
    expression = _expression(' '.join(text.split()))
    if expression is None:
        return None
    # Un nombre seul n'est pas une question ; une grandeur seule ne se convertit que vers une unité demandée.
    if not target and not re.search(r"[*/+^]|\s-\s|sqrt|cos|sin", expression.replace('/100)', ')')):
        return None
    if euros and (target or re.search(r"\(\d+(?:\.\d+)? [A-Za-z]", expression)):
        return None                 # des euros et des kWh mêlés : ce n'est plus une simple opération
    return Calcul(expression, target, euros=euros)


# --------------------------------------------------------------------------------- calcul
class CalculError(Exception):
    """Pas de résultat : la raison, en français."""


_SAFE = re.compile(r"[\d\s.+\-*/^()a-zA-Z_]+")
_ALLOWED = set(re.findall(r"[A-Za-z_]+", ' '.join([*_UNITS, *_DEFINED.values()]))) | {'sqrt', 'cos', 'sin', 'deg', 'to'}


def check(expression: str) -> str:
    """Dernier contrôle avant qalc : rien d'autre que des nombres, des opérations et des noms de la liste."""
    if not _SAFE.fullmatch(expression) or len(expression) > 400 \
            or any(name not in _ALLOWED for name in re.findall(r"[A-Za-z_]+", expression)):
        raise CalculError('ce calcul contient autre chose que des nombres et des unités connues')
    if re.search(r"\^\s*\(?\s*\d{4,}", expression):
        raise CalculError('une puissance aussi grande ne tient pas sur une ligne')
    return expression


def french(number: str, keep: bool = False) -> str:
    """« 142857.142857 » → « 142 857,1429 »."""
    sign, number = ('-', number[1:]) if number.startswith(('-', '−')) else ('', number)
    whole, _dot, decimals = number.partition('.')
    decimals = decimals if keep else decimals.rstrip('0')
    grouped = re.sub(r"(?<=\d)(?=(?:\d{3})+$)", '\u202f', whole) if len(whole) > 4 else whole
    return sign + grouped + (',' + decimals if decimals else '')


def rounded(number: str, places: int | None = None) -> tuple[str, bool]:
    """Le nombre à lire, et s'il a été arrondi : quatre décimales, plus pour un très petit nombre."""
    from decimal import Decimal, ROUND_HALF_UP
    value = Decimal(number)
    if value == 0:
        return '0', False
    if places is None:
        places = 2 if abs(value) >= 10_000 else 4 if abs(value) >= 1 else 5 - value.adjusted()
    kept = value.quantize(Decimal(1).scaleb(-places), rounding=ROUND_HALF_UP)
    text = format(kept, 'f')
    return (text.rstrip('0').rstrip('.') if '.' in text else text), kept != value


class Calculator:
    def __init__(self, run: Run | None = None, program: str | None = None):
        self._run = run
        self._program = program

    def program(self) -> str | None:
        return self._program or ('qalc' if self._run is not None else shutil.which('qalc', path='/usr/bin:/usr/local/bin'))

    def available(self) -> bool:
        return self.program() is not None

    def _exec(self, argv: list[str]) -> tuple[int, str]:
        if self._run is not None:
            return self._run(argv)
        try:
            done = subprocess.run(argv, capture_output=True, stdin=subprocess.DEVNULL, timeout=SECONDS, check=False,
                                  env={'PATH': '/usr/bin:/bin', 'LC_ALL': 'C.UTF-8', 'HOME': '/nonexistent'})
        except (OSError, subprocess.TimeoutExpired):
            raise CalculError('le calcul n\'a pas abouti à temps') from None
        return done.returncode, done.stdout.decode('utf-8', 'replace')

    def _number(self, expression: str) -> str | None:
        """Le résultat s'il est un nombre pur, None sinon (il reste une unité, division par zéro…)."""
        code, output = self._exec([str(self.program()), '-t', '-nocurrencies', '-m', '3000', '-s', 'precision 20', '-s', 'max decimals 14',
                                   '-s', 'exp 0', '-s', 'unicode off', '-s', 'exact off', check(expression)])
        line = (output.strip().splitlines() or [''])[-1].strip().replace('\u2212', '-')
        match = re.fullmatch(r"(-?\d+(?:\.\d+)?)(?:E([+-]?\d+))?", line)
        if code != 0 or match is None:
            return None
        if match.group(2):
            from decimal import Decimal
            return format(Decimal(line), 'f')
        return match.group(1)

    def _in(self, expression: str, unit: str) -> str | None:
        """L'expression mesurée dans cette unité : divisée par elle, il ne doit rester qu'un nombre."""
        return self._number(f'({expression}) / (1 {unit})' if unit not in _DEFINED else f'({expression}) / ({_DEFINED[unit]})')

    def compute(self, calcul: Calcul) -> tuple[str, str, bool]:
        """(nombre lisible, unité affichée, arrondi ?)."""
        if self.program() is None:
            raise CalculError('Qalculate! n\'est pas installé. Sur le PC : sudo apt install qalc')
        used = re.findall(r"\(\d+(?:\.\d+)? ([A-Za-z][\w^*/]*)\)", calcul.expression)
        used = [unit for unit in used if unit in SHOWN]
        if _TEMPERATURES & {*used, calcul.target}:
            return self._temperature(calcul, used)
        expression = re.sub(r"\((\d+(?:\.\d+)?) ([A-Za-z][\w^*/]*)\)",
                            lambda m: f'({m[1]} * {_DEFINED[m[2]]})' if m[2] in _DEFINED else m[0], calcul.expression)
        if not used:
            number, unit = (self._number(expression) if not calcul.target else None), ''
            if number is None:
                raise CalculError('ce calcul n\'a pas de résultat' if not calcul.target else 'il manque l\'unité de départ')
        elif calcul.target:
            number, unit = self._in(expression, calcul.target), calcul.target
            if number is None:
                raise CalculError(f'cela ne se mesure pas en {SHOWN[unit]}')
        else:
            number, unit = self._number(expression), ''                 # deux longueurs divisées : un simple rapport
            for candidate in [] if number is not None else dict.fromkeys([*used, *_READABLE]):
                number, unit = self._in(expression, candidate), candidate
                if number is not None:
                    break
            if number is None:
                raise CalculError('ces unités ne vont pas ensemble')
        value, approximate = rounded(number, 2 if calcul.euros else None)
        if calcul.euros:
            value = value + '.00' if '.' not in value else value + '0' * (2 - len(value.partition('.')[2]))
            return french(value, keep=not value.endswith('.00')), '€', approximate
        return french(value), SHOWN.get(unit, '%' if calcul.percent else ''), approximate

    def _temperature(self, calcul: Calcul, used: list[str]) -> tuple[str, str, bool]:
        """Une température se convertit, elle ne se multiplie pas (le zéro n'est pas au même endroit)."""
        from decimal import Decimal
        match = re.fullmatch(r"(-?)\s*\((\d+(?:\.\d+)?) (oC|oF|K)\)", calcul.expression)
        if match is None or calcul.target not in _TEMPERATURES:
            raise CalculError('une température se convertit seulement en °C, en °F ou en K')
        value = Decimal(match[1] + match[2])
        kelvin = {'oC': value + Decimal('273.15'), 'oF': (value + Decimal('459.67')) * 5 / 9, 'K': value}[match[3]]
        if kelvin < 0:
            raise CalculError('c\'est plus froid que le zéro absolu')
        result = {'oC': kelvin - Decimal('273.15'), 'oF': kelvin * 9 / 5 - Decimal('459.67'), 'K': kelvin}[calcul.target]
        text, approximate = rounded(format(result.quantize(Decimal('0.01')), 'f'))
        return french(text), SHOWN[calcul.target], approximate

    def answer(self, calcul: Calcul) -> str:
        """La phrase de réponse, écrite par le code : « 12 pouces = 30,48 cm »."""
        value, unit, approximate = self.compute(calcul)
        return f"{spoken(calcul)} {'≈' if approximate else '='} {value}{' ' + unit if unit else ''}"


def spoken(calcul: Calcul) -> str:
    """L'opération telle que NEXUS l'a comprise, pour qu'on puisse la relire."""
    text = re.sub(r"\b(cos|sin)\((\S+) deg\)", lambda m: f"{m[1]} {french(m[2])}°", calcul.expression)
    text = re.sub(r"\((\d+(?:\.\d+)?) ([A-Za-z_*/^\d]+)\)", lambda m: f"{french(m[1])} {SHOWN.get(m[2], m[2])}", text)
    text = re.sub(r"\((\d+(?:\.\d+)?)/100\) \*", lambda m: f"{french(m[1])} % de", text)
    text = re.sub(r"\(1 ([+-]) (\d+(?:\.\d+)?)/100\)", lambda m: f"{m[1]} {french(m[2])} %", text)
    text = re.sub(r"\* ([+-]) ", r"\1 ", text)
    text = re.sub(r"\bsqrt\(([^)]*)\)", lambda m: f"√{french(m[1])}", text)
    text = text.replace('( ', '(').replace(' )', ')')
    text = re.sub(r"(?<![\w,\u202f√])(\d+(?:\.\d+)?)(?![\w,.\u202f°])", lambda m: french(m[1]), text)
    text = re.sub(r"\s*\^\s*2(?!\d)", '²', text)
    text = re.sub(r"\s*\^\s*3(?!\d)", '³', text)
    return text.replace('*', '×').replace(' / ', ' ÷ ').strip()


def reply(calculator: Calculator | None, question: str) -> str | None:
    """La réponse complète à une question de calcul, ou None si ce n'en est pas une (ou sans qalc)."""
    if calculator is None or not calculator.available():
        return None
    calcul = parse(question)
    if calcul is None:
        return None
    try:
        return calculator.answer(calcul) + '.'
    except CalculError as exc:
        return f'Je ne peux pas calculer « {spoken(calcul)} » : {exc}.'
