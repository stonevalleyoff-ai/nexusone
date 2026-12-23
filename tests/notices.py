"""Notices et schémas inventés pour les tests : une pompe, un variateur, un folio d'armoire.

Tout est fictif (marques, références, valeurs). Le folio est un vrai dessin : des mots posés à
des coordonnées, des traits, une grille de repérage 1-8 / A-F et un cartouche.
"""
from __future__ import annotations

from pathlib import Path

from . import pdfgen, scans

POMPE = [
    ['# Pompe centrifuge Hydrolis P-200', 'Notice de maintenance — édition 3', '',
     'La pompe Hydrolis P-200 est une pompe centrifuge monocellulaire destinée au transfert d\'eau claire.',
     'Débit nominal : 42 m3/h. Hauteur manométrique : 31 m. Puissance du moteur : 5,5 kW.',
     'Température maximale du liquide pompé : 90 °C. Pression de service maximale : 10 bar.',
     '', '# Graissage',
     'Les roulements sont graissés à vie sur les moteurs jusqu\'à 7,5 kW.',
     'Au-delà, regraisser toutes les 4000 heures avec 12 g de graisse au lithium NLGI 2.'],
    ['# Couples de serrage', '',
     'Respecter les couples suivants au remontage, vis propres et légèrement huilées.',
     'Vis du corps de pompe M12 : 70 Nm.',
     'Écrou de roue M16 : 95 Nm.',
     'Vis du fond de palier M8 : 22 Nm.',
     'Bouchon de vidange G1/4 : 15 Nm.',
     '', '# Garniture mécanique',
     'Remplacer la garniture mécanique dès qu\'une fuite dépasse 5 gouttes par minute.',
     'Référence de la garniture : GM-2240-C. Ne jamais faire tourner la pompe à sec.'],
    ['# Recherche de pannes', '',
     'La pompe ne débite pas : vérifier l\'amorçage, puis le sens de rotation du moteur.',
     'Vibrations anormales : contrôler l\'alignement de l\'accouplement, tolérance 0,05 mm.',
     'Échauffement du palier : température limite 80 °C mesurée sur le corps de palier.',
     'Bruit de cavitation : la hauteur d\'aspiration ne doit pas dépasser 6 m.'],
]

VARIATEUR = [
    ['# Variateur de vitesse Varitec V3', 'Guide de mise en service', '',
     'Le Varitec V3 pilote un moteur asynchrone triphasé de 0,75 à 15 kW.',
     'Alimentation : 400 V triphasé, 50 Hz. Fréquence de sortie : 0 à 120 Hz.',
     'Attendre 5 minutes après la coupure avant toute intervention : les condensateurs restent chargés.',
     '', '# Paramètres de base',
     'P01 : fréquence minimale, réglage usine 10 Hz.',
     'P02 : fréquence maximale, réglage usine 50 Hz.',
     'P05 : rampe d\'accélération, réglage usine 8 s.',
     'P06 : rampe de décélération, réglage usine 12 s.'],
    ['# Codes de défaut', '',
     'E012 : surintensité à l\'accélération. Allonger la rampe P05 ou vérifier la charge.',
     'E021 : surtension du bus continu. Allonger la rampe de décélération P06.',
     'E034 : surchauffe du radiateur. Nettoyer le filtre du ventilateur, température ambiante maximale 40 °C.',
     'E047 : défaut de terre en sortie. Contrôler l\'isolement du câble moteur, minimum 1 MOhm.',
     'E058 : perte d\'une phase d\'alimentation. Vérifier les fusibles F1 à F3.',
     '', 'Pour acquitter un défaut, appuyer 2 secondes sur la touche STOP une fois la cause supprimée.'],
]

# Folio : (x, y, texte) en points, origine en haut à gauche d'une page A3 couchée (1191 x 842).
FOLIO_SIZE = (1191, 842)
FOLIO_LABELS = [
    (150, 230, '-Q1'), (150, 244, '25A'), (300, 230, '-KM1'), (300, 244, '9A'), (300, 330, '-F2'), (300, 344, '6,3A'),
    (300, 520, '-M1'), (300, 534, '5,5kW'), (300, 548, '400V'), (620, 230, '-T1'), (620, 244, '400/24V'),
    (760, 300, '-K12'), (760, 314, '24VDC'), (900, 300, '-S3'), (900, 414, '-H2'), (760, 430, '-KA5'),
    (520, 620, 'X1:1'), (560, 620, 'X1:2'), (600, 620, 'X1:3'), (640, 620, 'X1:4'), (150, 150, 'L1'),
    (190, 150, 'L2'), (230, 150, 'L3'), (270, 150, 'PE'), (1010, 520, '=A1+S2-K7'),
]
FOLIO_TITLE = [(880, 760, 'ARMOIRE A1'), (880, 778, 'SCHEMA DE PUISSANCE POMPE P-200'), (1080, 796, 'FOLIO 12')]


def write_drawing(path: Path, labels: list[tuple[float, float, str]], size: tuple[int, int] = FOLIO_SIZE,
                  grid: bool = True) -> None:
    """Un PDF d'une page : des mots à des coordonnées, des traits, une grille de folio."""
    width, height = size
    parts = [b'0.6 w']

    def text(x: float, y: float, value: str, points: int = 9) -> None:
        raw = value.encode('cp1252', errors='replace').replace(b'\\', b'\\\\').replace(b'(', b'\\(').replace(b')', b'\\)')
        parts.append(b'BT /F1 %d Tf %.1f %.1f Td (%s) Tj ET' % (points, x, height - y, raw))

    def line(x0: float, y0: float, x1: float, y1: float) -> None:
        parts.append(b'%.1f %.1f m %.1f %.1f l S' % (x0, height - y0, x1, height - y1))

    line(40, 40, width - 40, 40), line(40, height - 40, width - 40, height - 40)
    line(40, 40, 40, height - 40), line(width - 40, 40, width - 40, height - 40)
    if grid:
        for index in range(8):
            text(40 + (width - 80) * (index + 0.5) / 8, 34, str(index + 1))
        for index, letter in enumerate('ABCDEF'):
            text(24, 40 + (height - 80) * (index + 0.5) / 6, letter)
    for x, y, value in labels:
        text(x, y, value)
        line(x - 12, y + 6, x + 46, y + 6)
        line(x - 12, y + 6, x - 12, y + 60)
    for x, y, value in FOLIO_TITLE:
        text(x, y, value, 11)
    content = b'\n'.join(parts)
    objects = [b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>',
               b'<< /Length %d >>\nstream\n' % len(content) + content + b'\nendstream',
               b'<< /Type /Page /Parent 4 0 R /MediaBox [0 0 %d %d] /Resources << /Font << /F1 1 0 R >> >> '
               b'/Contents 2 0 R >>' % (width, height),
               b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>', b'<< /Type /Catalog /Pages 4 0 R >>']
    out = bytearray(b'%PDF-1.4\n%\xe2\xe3\xcf\xd3\n')
    offsets = []
    for number, body in enumerate(objects, 1):
        offsets.append(len(out))
        out += b'%d 0 obj\n' % number + body + b'\nendobj\n'
    xref = len(out)
    out += b'xref\n0 %d\n0000000000 65535 f \n' % (len(objects) + 1)
    out += b''.join(b'%010d 00000 n \n' % offset for offset in offsets)
    out += b'trailer\n<< /Size %d /Root 5 0 R >>\nstartxref\n%d\n%%%%EOF\n' % (len(objects) + 1, xref)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(bytes(out))


def build(folder: Path, with_scans: bool = False) -> None:
    """Écrit le jeu de notices dans `folder` ; `with_scans` ajoute les mêmes documents scannés."""
    pdfgen.write_pdf(folder / 'Pompe Hydrolis P-200.pdf', POMPE, 'Pompe Hydrolis P-200')
    pdfgen.write_pdf(folder / 'Variateur Varitec V3.pdf', VARIATEUR, 'Variateur Varitec V3')
    write_drawing(folder / 'Armoire A1 - folio 12.pdf', FOLIO_LABELS)
    if with_scans:
        scans.write_scan_pdf(folder / 'scans' / 'Armoire A1 - folio 12 (scan).pdf',
                             [scans.rasterize(folder / 'Armoire A1 - folio 12.pdf', dpi=200)], FOLIO_SIZE)
        scans.write_scan_pdf(folder / 'scans' / 'Variateur Varitec V3 (scan).pdf',
                             [scans.rasterize(folder / 'Variateur Varitec V3.pdf', page, dpi=200) for page in (1, 2)])


# Jeu d'essai correspondant (format de « nexus notices essai »).
QUESTIONS = [
    {'question': 'Quel est le couple de serrage de l\'écrou de roue de la pompe ?', 'attendu': ['95 Nm'],
     'fichier': 'Pompe Hydrolis', 'page': 2},
    {'question': 'À quel couple serrer les vis du corps de pompe ?', 'attendu': ['70 Nm'],
     'fichier': 'Pompe Hydrolis', 'page': 2},
    {'question': 'Quelle est la référence de la garniture mécanique ?', 'attendu': ['GM-2240-C'],
     'fichier': 'Pompe Hydrolis', 'page': 2},
    {'question': 'Tous les combien faut-il regraisser les roulements ?', 'attendu': ['4000'],
     'fichier': 'Pompe Hydrolis', 'page': 1},
    {'question': 'Quelle est la tolérance d\'alignement de l\'accouplement ?', 'attendu': ['0,05 mm'],
     'fichier': 'Pompe Hydrolis', 'page': 3},
    {'question': 'Que signifie le défaut E034 du variateur ?', 'attendu': ['surchauffe'],
     'fichier': 'Variateur Varitec', 'page': 2},
    {'question': 'Que faire en cas de défaut E021 ?', 'attendu': ['P06'], 'fichier': 'Variateur Varitec', 'page': 2},
    {'question': 'Quel est le réglage usine de la rampe d\'accélération du variateur ?', 'attendu': ['8 s'],
     'fichier': 'Variateur Varitec', 'page': 1},
    {'question': 'Combien de temps attendre après la coupure avant d\'intervenir sur le variateur ?',
     'attendu': ['5 minutes'], 'fichier': 'Variateur Varitec', 'page': 1},
    {'question': 'Où est le contacteur KM1 ?', 'attendu': ['B2'], 'fichier': 'Armoire A1', 'page': 1},
    {'question': 'Sur quelle planche se trouve le relais K12 ?', 'attendu': ['page 1'], 'fichier': 'Armoire A1',
     'page': 1},
    {'question': 'Quel est le couple de serrage de la culasse ?', 'absent': True},
    {'question': 'Quelle huile mettre dans le réducteur du convoyeur ?', 'absent': True},
    {'question': 'Que signifie le défaut E099 du variateur ?', 'absent': True},
]
