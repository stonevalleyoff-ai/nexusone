"""Pièces 3D à imprimer, écrites en OpenSCAD dans l'espace de travail de NEXUS.

OpenSCAD décrit une pièce par un texte (« un pavé moins deux cylindres ») : c'est à la portée d'un modèle de langage, et
le code peut vérifier le résultat sans le croire. Il construit la pièce dans le bac à sable, mesure ses cotes, les compare
à celles demandées, et range à côté du texte le fichier à imprimer (.stl) et un aperçu (.svg).
"""
from __future__ import annotations

from dataclasses import dataclass, field
import math
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile
from typing import Any

from .router import normalize

SECONDS = 90
MAX_TRIANGLES = 30_000              # au-delà, l'aperçu et le fichier dépassent ce que l'espace sait garder
PROGRAM = '/usr/bin/openscad'
HELP = ('\n\nRègles d\'OpenSCAD : cotes en millimètres ; chaque instruction finit par « ; ». Mets les cotes dans des variables en haut '
        'du fichier (longueur = 40;). Formes : cube([x, y, z]); cylinder(h = 5, d = 4, $fn = 48); sphere(d = 10); '
        'translate([x, y, z]) forme; rotate([a, b, c]) forme; union() { … } ajoute ; difference() { premier; suivants; } '
        'enlève les suivants du premier. Un trou traversant est un cylindre plus long que l\'épaisseur, qui commence à z = -1. '
        'Les parties doivent se toucher : une seule pièce, posée sur z = 0. Pas de texte autour du code.')


class PieceError(Exception):
    """Message lisible : le défaut constaté."""


@dataclass
class Piece:
    size: tuple[float, float, float]            # largeur, profondeur, hauteur (mm)
    volume: float                               # cm³
    parts: int                                  # morceaux séparés
    triangles: list = field(default_factory=list, repr=False)
    base: float = 0.0                           # z du point le plus bas
    warnings: list[str] = field(default_factory=list)

    def sentence(self, name: str) -> str:
        cotes = ' × '.join(_mm(v) for v in self.size)
        text = f'{name} donne une pièce de {cotes} mm, {_mm(self.volume)} cm³ de matière'
        if self.parts > 1:
            text += f', en {self.parts} morceaux séparés'
        return text


def _mm(value: float) -> str:
    return f'{round(value, 1):g}'.replace('.', ',')


def available() -> bool:
    return os.access(PROGRAM, os.X_OK)


def build(sandbox: Any, root: Path, name: str, limits: Any = None) -> Piece:
    """Construit la pièce dans le bac à sable (sans réseau, sur une copie de l'espace) ; PieceError dit le défaut."""
    if not available():
        raise FileNotFoundError('OpenSCAD n\'est pas installé (sudo apt install openscad)')
    with tempfile.TemporaryDirectory(prefix='nexus-piece-') as temporary:
        work = Path(temporary) / 'travail'
        sandbox._copy(root, work)
        command, _env = sandbox._command(work, [PROGRAM, '-o', '/travail/.piece.stl', name])
        try:
            done = subprocess.run(command, stdin=subprocess.DEVNULL, capture_output=True, timeout=SECONDS, env={},   # noqa: S603
                                  preexec_fn=limits, check=False)
        except subprocess.TimeoutExpired:
            raise PieceError(f'la pièce est trop longue à calculer (plus de {SECONDS} s) : simplifie-la, ou baisse $fn') from None
        said = [line.strip() for line in done.stderr.decode('utf-8', 'replace').splitlines() if line.strip()]
        errors = [line for line in said if re.match(r'(?:ERROR|WARNING|DEPRECATED)\b', line) and "Can't open" not in line]
        if errors:
            raise PieceError(' ; '.join(dict.fromkeys(line[:220] for line in errors[:3])))
        result = work / '.piece.stl'
        if any('top level object is empty' in line for line in said):
            raise PieceError('le fichier ne dessine rien : il faut appeler au moins une forme (un module défini doit être appelé)')
        if any('not a 3D object' in line for line in said):
            raise PieceError('le dessin est plat (2D) : utilise linear_extrude(height = …) ou une forme en volume')
        if done.returncode != 0 or not result.is_file() or not result.stat().st_size:
            raise PieceError((said or [f'code {done.returncode}'])[-1][:220])
        return measure(read_stl(result.read_bytes()))


def read_stl(data: bytes) -> list:
    """Les triangles d'un fichier STL, texte ou binaire : [((x, y, z), (…), (…)), …]."""
    if data[:5] == b'solid':
        numbers = [tuple(float(v) for v in line.split()[1:4]) for line in data.decode('ascii', 'replace').splitlines()
                   if line.strip().startswith('vertex')]
        return [tuple(numbers[i:i + 3]) for i in range(0, len(numbers) - 2, 3)]
    count = struct.unpack('<I', data[80:84])[0]
    return [tuple(struct.unpack('<3f', data[84 + 50 * n + 12 + 12 * k:84 + 50 * n + 24 + 12 * k]) for k in range(3)) for n in range(count)]


def write_stl(triangles: list) -> bytes:
    """Le fichier à imprimer, en binaire (cinq fois plus petit que le texte d'OpenSCAD)."""
    out = [b'NEXUS'.ljust(80, b'\0'), struct.pack('<I', len(triangles))]
    for a, b, c in triangles:
        out.append(struct.pack('<12fH', *_normal(a, b, c), *a, *b, *c, 0))
    return b''.join(out)


def _normal(a: tuple, b: tuple, c: tuple) -> tuple[float, float, float]:
    u, v = [b[i] - a[i] for i in range(3)], [c[i] - a[i] for i in range(3)]
    n = (u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
    length = math.sqrt(sum(x * x for x in n)) or 1.0
    return (n[0] / length, n[1] / length, n[2] / length)


def measure(triangles: list) -> Piece:
    if not triangles:
        raise PieceError('la pièce est vide')
    if len(triangles) > MAX_TRIANGLES:
        raise PieceError(f'la pièce a {len(triangles)} facettes, c\'est trop : baisse $fn (48 suffit)')
    low = [min(p[i] for t in triangles for p in t) for i in range(3)]
    high = [max(p[i] for t in triangles for p in t) for i in range(3)]
    volume = sum(a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])
                 for a, b, c in triangles) / 6
    # Morceaux : les triangles qui partagent un sommet tiennent ensemble.
    parent: dict[tuple, tuple] = {}

    def root(p: tuple) -> tuple:
        while parent[p] != p:
            parent[p] = parent[parent[p]]
            p = parent[p]
        return p
    for triangle in triangles:
        keys = [tuple(round(v, 4) for v in p) for p in triangle]
        for key in keys:
            parent.setdefault(key, key)
        for key in keys[1:]:
            parent[root(key)] = root(keys[0])
    # Un creux fermé a sa propre peau, tournée vers l'intérieur (volume négatif) : ce n'est pas un morceau.
    skins: dict[tuple, float] = {}
    for a, b, c in triangles:
        key = root(tuple(round(v, 4) for v in a))
        skins[key] = skins.get(key, 0.0) + (a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0]))
    parts = sum(1 for v in skins.values() if v > 0) or 1
    return Piece((high[0] - low[0], high[1] - low[1], high[2] - low[2]), abs(volume) / 1000, parts, triangles, low[2])


_BY = r'\s*(?:mm|cm)?\s*(?:x|×|\*|sur|par)\s*'
_ASKED = re.compile(rf'(?<![\d.,])(\d+(?:[.,]\d+)?){_BY}(\d+(?:[.,]\d+)?)(?:{_BY}(\d+(?:[.,]\d+)?))?\s*(mm|cm)?', re.I)


def asked_size(question: str) -> list[float]:
    """Les cotes hors tout écrites « 60 x 40 x 5 mm » dans la demande (en mm) ; [] s'il n'y en a pas, ou plusieurs."""
    found = _ASKED.findall(question)
    if len(found) != 1:
        return []
    *values, unit = found[0]
    return [float(v.replace(',', '.')) * (10 if unit.lower() == 'cm' else 1) for v in values if v]


def compare(piece: Piece, question: str) -> str:
    """Le défaut si les cotes demandées ne se retrouvent pas dans la pièce ; '' sinon."""
    wanted, left = asked_size(question), list(piece.size)
    for value in wanted:
        near = min(left, key=lambda v: abs(v - value), default=None)
        if near is None or abs(near - value) > max(0.02 * value, 0.3):
            return (f'la demande dit {" × ".join(_mm(v) for v in wanted)} mm, la pièce mesure '
                    f'{" × ".join(_mm(v) for v in piece.size)} mm : corrige les cotes')
        left.remove(near)
    return ''


def preview(piece: Piece, width: int = 720, height: int = 540) -> str:
    """Un aperçu en perspective, dessiné par le code (SVG, lisible partout)."""
    ca, sa, ce, se = math.cos(math.radians(35)), math.sin(math.radians(35)), math.cos(math.radians(28)), math.sin(math.radians(28))

    def view(p: tuple) -> tuple[float, float, float]:
        x, y = p[0] * ca - p[1] * sa, p[0] * sa + p[1] * ca
        return x, y * se + p[2] * ce, -y * ce + p[2] * se          # droite, haut, vers l'œil
    faces = []
    for triangle in piece.triangles:
        a, b, c = (view(p) for p in triangle)
        normal = _normal(a, b, c)
        if normal[2] <= 0:
            continue                                               # face cachée
        light = 0.35 + 0.65 * max(0.0, 0.35 * -normal[0] + 0.62 * normal[1] + 0.70 * normal[2])
        faces.append(((a[2] + b[2] + c[2]) / 3, (a, b, c), min(light, 1.0)))
    faces.sort(key=lambda f: f[0])
    xs, ys = [p[0] for _z, t, _l in faces for p in t] or [0, 1], [p[1] for _z, t, _l in faces for p in t] or [0, 1]
    scale = min((width - 60) / ((max(xs) - min(xs)) or 1), (height - 110) / ((max(ys) - min(ys)) or 1))
    ox, oy = (width - scale * (max(xs) + min(xs))) / 2, (height - 40 + scale * (max(ys) + min(ys))) / 2
    lines = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" width="{width}" height="{height}">',
             f'<rect width="{width}" height="{height}" fill="#f6f7f9"/>']
    for _z, triangle, light in faces:
        color = '#%02x%02x%02x' % tuple(int(channel * light) for channel in (96, 156, 222))
        points = ' '.join(f'{ox + scale * x:.1f},{oy - scale * y:.1f}' for x, y, _d in triangle)
        lines.append(f'<polygon points="{points}" fill="{color}" stroke="{color}" stroke-width="0.6"/>')
    cotes = ' × '.join(_mm(v) for v in piece.size)
    lines.append(f'<text x="{width // 2}" y="{height - 18}" text-anchor="middle" font-family="sans-serif" font-size="18" '
                 f'fill="#333">{cotes} mm</text></svg>')
    return '\n'.join(lines) + '\n'


# ------------------------------------------------------------------------------ le catalogue
# Mesuré : un petit modèle écrit rarement une pièce OpenSCAD juste, mais il sait lire des cotes dans une phrase. Il
# remplit donc une fiche ; le code écrit la pièce. Une forme hors catalogue (« autre ») est laissée à l'écriture libre.
_NUMBER = {'type': 'number'}
SHAPES: dict[str, tuple[str, dict[str, float]]] = {      # forme : (description, cotes et valeurs prises si la phrase n'en dit rien)
    'plaque': ('plaque, cale, patte ou support plat, avec ou sans trous', {'longueur': 60, 'largeur': 40, 'epaisseur': 4, 'nombre_trous': 0, 'diametre_trou': 4}),
    'boite': ('boîte, bac ou boîtier rectangulaire ouvert sur le dessus', {'longueur': 80, 'largeur': 60, 'hauteur': 40, 'paroi': 2, 'couvercle': 0}),
    'equerre': ('équerre ou support en L', {'longueur': 50, 'largeur': 30, 'hauteur': 50, 'epaisseur': 4, 'nombre_trous': 2, 'diametre_trou': 4}),
    'tube': ('tube, bague, rondelle, entretoise, pied ou cylindre (diametre_interieur 0 : plein)', {'diametre_exterieur': 20, 'diametre_interieur': 0, 'hauteur': 20}),
}
# Les mots qui nomment chaque forme : sans l'un d'eux, un petit modèle a rangé « un support pour ma manette » dans les plaques.
_CALLED = {'plaque': r'plaque|plaquette|cale|patte|platine|planche|support plat|plateau|carte|badge', 'boite': r'boite|boitier|bac|caisse|coffret|bo[iî]te|tiroir|casier',
           'equerre': r'equerre|en l\b|cornier', 'tube': r'tube|bague|rondelle|entretoise|pied|cylindre|anneau|douille|disque|tige|jeton|rond|bouchon|manchon'}
CHOICE = {'anyOf': [{'type': 'object', 'properties': {'forme': {'type': 'string', 'enum': [shape]}, **{key: _NUMBER for key in defaults}},
                     'required': ['forme', *defaults]} for shape, (_text, defaults) in SHAPES.items()]
          + [{'type': 'object', 'properties': {'forme': {'type': 'string', 'enum': ['autre']}}, 'required': ['forme']}]}
CHOICE_PROMPT = ('Tu remplis la fiche d\'une pièce à imprimer en 3D, d\'après la demande. Formes possibles :\n'
                 + '\n'.join(f'- {shape} : {text} ; champs : {", ".join(defaults)}' for shape, (text, defaults) in SHAPES.items())
                 + '\n- autre : la pièce n\'est aucune de celles-là, ou elle en combine plusieurs.\n'
                 'Cotes en millimètres (1 cm = 10). Recopie les nombres de la demande. Un champ dont elle ne parle pas vaut -1. '
                 '« nombre_trous » est le total ; « couvercle » vaut 1 s\'il en faut un, 0 sinon.')
_NAMES = {'longueur': 'longueur', 'largeur': 'largeur', 'hauteur': 'hauteur', 'epaisseur': 'épaisseur', 'paroi': 'paroi', 'nombre_trous': 'nombre de trous',
          'diametre_trou': 'trous de', 'diametre_exterieur': 'diamètre', 'diametre_interieur': 'diamètre intérieur', 'couvercle': 'couvercle'}


def from_choice(choice: Any, question: str) -> tuple[str, list[str]] | None:
    """(texte OpenSCAD, ce que le code a choisi faute de précision) ; None si la fiche n'est pas utilisable."""
    if not isinstance(choice, dict) or choice.get('forme') not in SHAPES:
        return None
    shape = choice['forme']
    if not re.search(rf'\b(?:{_CALLED[shape]})', normalize(question)):
        return None
    said = {float(n.replace(',', '.')) for n in re.findall(r'\d+(?:[.,]\d+)?(?![\d.,]*\s?[dD]\b)', question)}      # « 3D » n'est pas une cote
    said |= {n * 10 for n in said}
    counted = said | {n for word, n in _WORDS.items() if re.search(rf'\b{word}\b', question.lower())}      # « deux trous », jamais « un couvercle »
    values, chosen = {}, []
    for key, default in SHAPES[shape][1].items():
        value = choice.get(key)
        # Une cote qui n'est pas dans la phrase est inventée : le code prend la sienne, et le dit.
        if key == 'couvercle':
            values[key] = 1.0 if re.search(r'\b(?:avec (?:un |son )?couvercle|et (?:un |son )?couvercle)', question.lower()) else 0.0
        elif isinstance(value, (int, float)) and not isinstance(value, bool) and any(abs(value - n) < 1e-6 for n in (counted if key == 'nombre_trous' else said)):
            values[key] = float(value)
        else:
            values[key] = float(default)
            if key == 'nombre_trous' and default:
                chosen.append(f'{_mm(default)} trous')
            elif key not in ('diametre_interieur', 'nombre_trous') and (key != 'diametre_trou' or values.get('nombre_trous')):
                chosen.append(f'{_NAMES[key]} {_mm(default)} mm')
    values = _spread(shape, values, question)
    problem = _impossible(shape, values)
    if problem:
        raise PieceError(problem)
    chosen = [c for c in chosen if not any(c.startswith(_NAMES[k] + ' ') and values[k] != SHAPES[shape][1][k] for k in values)]
    return _WRITERS[shape](values), chosen


_WORDS = {'un': 1.0, 'deux': 2.0, 'trois': 3.0, 'quatre': 4.0, 'six': 6.0, 'huit': 8.0}


def _spread(shape: str, values: dict[str, float], question: str) -> dict[str, float]:
    """« 60 x 40 x 5 mm » : l'ordre des cotes est celui de la phrase, quoi qu'en ait fait le modèle."""
    order = {'plaque': ('longueur', 'largeur', 'epaisseur'), 'boite': ('longueur', 'largeur', 'hauteur'), 'equerre': ('longueur', 'largeur', 'hauteur')}.get(shape, ())
    asked = asked_size(question)
    return {**values, **dict(zip(order, asked))} if order else values


def _impossible(shape: str, v: dict[str, float]) -> str:
    if any(value < 0 or value > 1000 for value in v.values()) or any(v.get(k, 1) <= 0 for k in ('longueur', 'largeur', 'hauteur', 'epaisseur', 'paroi', 'diametre_exterieur')):
        return 'les cotes doivent être entre 0 et 1000 mm'
    if shape == 'boite' and (2 * v['paroi'] >= min(v['longueur'], v['largeur']) or v['paroi'] >= v['hauteur']):
        return 'les parois sont plus épaisses que la boîte'
    if shape == 'tube' and v['diametre_interieur'] >= v['diametre_exterieur']:
        return 'le diamètre intérieur doit être plus petit que l\'extérieur'
    if shape == 'equerre' and v['epaisseur'] >= min(v['longueur'], v['hauteur']):
        return 'l\'épaisseur dépasse la longueur des ailes'
    if v.get('nombre_trous') and (v['nombre_trous'] > 8 or v['nombre_trous'] != int(v['nombre_trous'])):
        return 'je sais placer de 1 à 8 trous'
    if v.get('nombre_trous') and v['diametre_trou'] * 1.8 > min(v['longueur'], v['largeur']):
        return 'les trous sont trop grands pour la pièce'
    return ''


def _header(**values: float) -> str:
    return '// Pièce écrite par NEXUS. Cotes en millimètres : change un nombre, puis « Teste » le fichier.\n' + '\n'.join(
        f'{key} = {value:g};' for key, value in values.items()) + '\n\n'


def _places(count: int, length: float, width: float, diameter: float) -> list[tuple[float, float]]:
    """La place des trous sur une plaque : centré, aux deux bouts, aux quatre coins, sinon en ligne ou sur deux rangs."""
    margin = max(1.5 * diameter, 5.0)
    margin_x, margin_y = min(margin, length / 3), min(margin, width / 3)

    def line(n: int, y: float) -> list[tuple[float, float]]:
        return [(length / 2, y)] if n == 1 else [(margin_x + (length - 2 * margin_x) * i / (n - 1), y) for i in range(n)]
    if count in (4, 6, 8):
        return line(count // 2, margin_y) + line(count // 2, width - margin_y)
    return line(count, width / 2)


def _plaque(v: dict[str, float]) -> str:
    text = _header(longueur=v['longueur'], largeur=v['largeur'], epaisseur=v['epaisseur'], **({'diametre_trou': v['diametre_trou']} if v['nombre_trous'] else {}))
    if not v['nombre_trous']:
        return text + 'cube([longueur, largeur, epaisseur]);\n'
    holes = ', '.join(f'[{x:g}, {y:g}]' for x, y in _places(int(v['nombre_trous']), v['longueur'], v['largeur'], v['diametre_trou']))
    return (text + f'trous = [{holes}];   // centre de chaque trou\n\ndifference() {{\n    cube([longueur, largeur, epaisseur]);\n    for (t = trous)\n'
            '        translate([t[0], t[1], -1]) cylinder(h = epaisseur + 2, d = diametre_trou, $fn = 48);\n}\n')


def _boite(v: dict[str, float]) -> str:
    text = _header(longueur=v['longueur'], largeur=v['largeur'], hauteur=v['hauteur'], paroi=v['paroi'])
    text += ('difference() {\n    cube([longueur, largeur, hauteur]);\n    translate([paroi, paroi, paroi])\n'
             '        cube([longueur - 2 * paroi, largeur - 2 * paroi, hauteur]);\n}\n')
    if v['couvercle']:
        text += ('\n// Le couvercle, à côté : son rebord entre dans la boîte avec 0,3 mm de jeu.\njeu = 0.3;\n'
                 'translate([0, largeur + 10, 0]) {\n    cube([longueur, largeur, paroi]);\n    translate([paroi + jeu, paroi + jeu, 0])\n'
                 '        cube([longueur - 2 * (paroi + jeu), largeur - 2 * (paroi + jeu), paroi + 3]);\n}\n')
    return text


def _equerre(v: dict[str, float]) -> str:
    text = _header(longueur=v['longueur'], largeur=v['largeur'], hauteur=v['hauteur'], epaisseur=v['epaisseur'],
                   **({'diametre_trou': v['diametre_trou']} if v['nombre_trous'] else {}))
    body = '    cube([longueur, largeur, epaisseur]);\n    cube([epaisseur, largeur, hauteur]);\n'
    count = int(v['nombre_trous'])
    if not count:
        return text + 'union() {\n' + body + '}\n'
    flat, up = count - count // 2, count // 2
    e = v['epaisseur']
    flats = ', '.join(f'[{e + x:g}, {y:g}]' for x, y in _places(flat, v['longueur'] - e, v['largeur'], v['diametre_trou']))
    ups = ', '.join(f'[{y:g}, {e + x:g}]' for x, y in _places(up, v['hauteur'] - e, v['largeur'], v['diametre_trou'])) if up else ''
    return (text + f'trous_a_plat = [{flats}];\ntrous_debout = [{ups}];\n\ndifference() {{\n    union() {{\n' + body.replace('    cube', '        cube')
            + '    }\n    for (t = trous_a_plat)\n        translate([t[0], t[1], -1]) cylinder(h = epaisseur + 2, d = diametre_trou, $fn = 48);\n'
            '    for (t = trous_debout)\n        translate([-1, t[0], t[1]]) rotate([0, 90, 0]) cylinder(h = epaisseur + 2, d = diametre_trou, $fn = 48);\n}\n')


def _tube(v: dict[str, float]) -> str:
    if not v['diametre_interieur']:
        return _header(diametre=v['diametre_exterieur'], hauteur=v['hauteur']) + 'cylinder(h = hauteur, d = diametre, $fn = 96);\n'
    return (_header(diametre_exterieur=v['diametre_exterieur'], diametre_interieur=v['diametre_interieur'], hauteur=v['hauteur'])
            + 'difference() {\n    cylinder(h = hauteur, d = diametre_exterieur, $fn = 96);\n    translate([0, 0, -1]) cylinder(h = hauteur + 2, d = diametre_interieur, $fn = 96);\n}\n')


_WRITERS = {'plaque': _plaque, 'boite': _boite, 'equerre': _equerre, 'tube': _tube}
