"""Pièces 3D : la fiche remplie par le modèle, la pièce écrite, construite et mesurée par le code."""
import json
import math
from pathlib import Path
import tempfile
import unittest

from nexus import espace, pieces
from nexus.bac import Sandbox, _limits, verify
from nexus.pieces import PieceError, asked_size, compare, from_choice, measure, preview, read_stl, write_stl


def box(x, y, z, at=(0, 0, 0)):
    """Les douze triangles d'un pavé, normales vers l'extérieur."""
    p = [(at[0] + x * (i & 1), at[1] + y * (i >> 1 & 1), at[2] + z * (i >> 2)) for i in range(8)]
    quads = [(0, 2, 3, 1), (4, 5, 7, 6), (0, 1, 5, 4), (2, 6, 7, 3), (0, 4, 6, 2), (1, 3, 7, 5)]
    return [t for a, b, c, d in quads for t in ((p[a], p[b], p[c]), (p[a], p[c], p[d]))]


def real():
    return pieces.available() and not Sandbox().available()


class Measures(unittest.TestCase):
    def test_a_box(self):
        piece = measure(box(60, 40, 5))
        self.assertEqual(piece.size, (60, 40, 5))
        self.assertAlmostEqual(piece.volume, 12.0)
        self.assertEqual(piece.parts, 1)
        self.assertEqual(piece.sentence('x.scad'), 'x.scad donne une pièce de 60 × 40 × 5 mm, 12 cm³ de matière')

    def test_separate_parts_are_counted_but_not_a_closed_hollow(self):
        self.assertEqual(measure(box(10, 10, 10) + box(10, 10, 10, (50, 0, 0))).parts, 2)
        hollow = [(a, c, b) for a, b, c in box(4, 4, 4, (3, 3, 3))]                    # peau tournée vers l'intérieur
        piece = measure(box(10, 10, 10) + hollow)
        self.assertEqual(piece.parts, 1)
        self.assertAlmostEqual(piece.volume, 0.936)

    def test_the_file_to_print_is_read_back(self):
        triangles = box(12.5, 40, 5)
        self.assertEqual(measure(read_stl(write_stl(triangles))).size, (12.5, 40, 5))
        text = 'solid x\n' + ''.join('facet\n' + ''.join(f'vertex {a} {b} {c}\n' for a, b, c in t) + 'endfacet\n' for t in triangles) + 'endsolid\n'
        self.assertEqual(measure(read_stl(text.encode())).size, (12.5, 40, 5))

    def test_the_preview_is_a_small_drawing_with_the_dimensions(self):
        drawing = preview(measure(box(60, 40, 5)))
        self.assertTrue(drawing.startswith('<svg') and drawing.rstrip().endswith('</svg>'))
        self.assertIn('60 × 40 × 5 mm', drawing)
        self.assertEqual(drawing.count('<polygon'), 6)                     # trois faces visibles sur six

    def test_too_many_facets(self):
        with self.assertRaisesRegex(PieceError, 'baisse'):
            measure(box(1, 1, 1) * 3000)


class Dimensions(unittest.TestCase):
    def test_dimensions_in_the_sentence(self):
        self.assertEqual(asked_size('une plaque de 60 x 40 x 5 mm avec deux trous de 4 mm'), [60, 40, 5])
        self.assertEqual(asked_size('une boîte de 10 × 6 × 4 cm'), [100, 60, 40])
        self.assertEqual(asked_size('une cale de 100 mm sur 20 mm sur 8 mm'), [100, 20, 8])
        self.assertEqual(asked_size('un pied de 30 mm de diamètre'), [])

    def test_a_piece_of_another_size_is_a_defect(self):
        piece = measure(box(40, 60, 5))
        self.assertEqual(compare(piece, 'une plaque de 60 x 40 x 5 mm'), '')          # peu importe le sens où elle est posée
        self.assertIn('la pièce mesure 40 × 60 × 5', compare(piece, 'une plaque de 60 x 40 x 6 mm'))


class Catalogue(unittest.TestCase):
    PLATE = {'forme': 'plaque', 'longueur': 60, 'largeur': 40, 'epaisseur': 5, 'nombre_trous': 2, 'diametre_trou': 4}

    def test_the_code_writes_the_piece(self):
        text, chosen = from_choice(self.PLATE, 'une plaque de 60 x 40 x 5 mm avec deux trous de 4 mm')
        self.assertIn('longueur = 60;', text)
        self.assertIn('trous = [[6, 20], [54, 20]];', text)
        self.assertEqual(chosen, [])

    def test_a_number_the_sentence_does_not_say_is_not_believed(self):
        text, chosen = from_choice({**self.PLATE, 'epaisseur': 17, 'diametre_trou': 9}, 'une plaque de 60 x 40 mm avec deux trous')
        self.assertIn('epaisseur = 4;', text)
        self.assertEqual(chosen, ['épaisseur 4 mm', 'trous de 4 mm'])

    def test_the_order_and_the_unit_are_those_of_the_sentence(self):
        choice = {'forme': 'boite', 'longueur': 4, 'largeur': 10, 'hauteur': 6, 'paroi': 2, 'couvercle': 0}
        text, _chosen = from_choice(choice, 'une boîte de 10 x 6 x 4 cm avec un couvercle')
        for line in ('longueur = 100;', 'largeur = 60;', 'hauteur = 40;', '// Le couvercle'):
            self.assertIn(line, text)
        self.assertNotIn('couvercle, à côté', from_choice({**choice, 'couvercle': 1}, 'une boîte sans couvercle de 10 x 6 x 4 cm')[0])

    def test_impossible_pieces(self):
        for choice, question, reason in (
                ({'forme': 'tube', 'diametre_exterieur': 8, 'diametre_interieur': 20, 'hauteur': 2}, 'une rondelle de 8, trou de 20, haute de 2', 'plus petit'),
                ({**self.PLATE, 'diametre_trou': 40}, 'une plaque de 60 x 40 x 5 avec 2 trous de 40', 'trop grands'),
                ({'forme': 'boite', 'longueur': 10, 'largeur': 10, 'hauteur': 10, 'paroi': 6, 'couvercle': 0}, 'une boîte de 10 x 10 x 10, parois de 6', 'plus épaisses')):
            with self.assertRaisesRegex(PieceError, reason):
                from_choice(choice, question)

    def test_another_shape_is_left_to_free_writing(self):
        lid = {'forme': 'boite', 'longueur': 100, 'largeur': 60, 'hauteur': 40, 'paroi': 1, 'couvercle': 1}
        self.assertEqual(from_choice(lid, 'une boîte 3D de 10 x 6 x 4 cm avec un couvercle')[1], ['paroi 2 mm'])     # « un » n'est pas 1 mm
        self.assertEqual(from_choice({**lid, 'paroi': 3}, 'une boîte 3D de 10 x 6 x 4 cm')[1], ['paroi 2 mm'])       # ni « 3D » 3 mm
        self.assertEqual(from_choice({**lid, 'paroi': 3}, 'une boîte 3D de 10 x 6 x 4 cm, parois de 3 mm')[1], [])
        self.assertIsNone(from_choice(self.PLATE, 'un support mural pour ma manette de jeu'))      # vu avec un petit modèle
        for choice in ({'forme': 'autre'}, {'forme': 'dragon'}, [], None, {}):
            self.assertIsNone(from_choice(choice, 'un vase'))

    def test_the_form_lists_every_shape(self):
        names = [variant['properties']['forme']['enum'][0] for variant in pieces.CHOICE['anyOf']]
        self.assertEqual(names, [*pieces.SHAPES, 'autre'])


class Requests(unittest.TestCase):
    def test_a_3d_request_is_workspace_work(self):
        for text in ('Fais-moi une équerre en 3D de 50 x 30 mm', 'Dessine une boîte à imprimer en 3D', 'Modélise une cale pour mon imprimante 3D'):
            self.assertEqual((espace.parse(text) or {}).get('genre'), 'travail', text)

    def test_a_3d_game_is_not_a_part(self):
        for text in ('Fais un film en 3D', 'Explique la 3D'):
            self.assertIsNone(espace.parse(text), text)
        with tempfile.TemporaryDirectory() as folder:
            asked = 'Écris un jeu en 3D en Python'
            names = espace.brief(asked, espace.Workspace(Path(folder)))['noms']
        self.assertFalse([name for name in names if name.endswith('.scad')])


@unittest.skipUnless(real(), 'OpenSCAD ou bubblewrap absent')
class Real(unittest.TestCase):
    def verdict(self, text):
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / 'p.scad').write_text(text, encoding='utf-8')
            return verify(Sandbox(), Path(folder), 'p.scad', text)

    def test_every_shape_of_the_catalogue_is_built_to_its_dimensions(self):
        for shape, (_text, defaults) in pieces.SHAPES.items():
            with self.subTest(shape):
                question = {'boite': 'une boîte ', 'equerre': 'une équerre '}.get(shape, f'un {shape} ') + ' '.join(f'{v:g}' for v in defaults.values())
                text, _chosen = from_choice({'forme': shape, **defaults}, question)
                verdict = self.verdict(text)
                self.assertEqual(verdict.defect, '')
                self.assertEqual(verdict.piece.parts, 1)
                wanted = {'plaque': (60, 40, 4), 'boite': (80, 60, 40), 'equerre': (50, 30, 50), 'tube': (20, 20, 20)}[shape]
                for said, measured in zip(wanted, verdict.piece.size):
                    self.assertAlmostEqual(said, measured, delta=0.05)

    def test_holes_go_through(self):
        plain, drilled = (self.verdict(from_choice({'forme': 'plaque', 'longueur': 60, 'largeur': 40, 'epaisseur': 5, 'nombre_trous': n, 'diametre_trou': 6},
                                                   f'une plaque 60 40 5 {n} 6')[0]).piece.volume for n in (0, 4))
        self.assertAlmostEqual(plain - drilled, 4 * math.pi * 9 * 5 / 1000, delta=0.01)

    def test_defects_are_said_and_can_be_corrected(self):
        for text, reason in (('cube([10, 10, x]);', 'unknown variable'), ('module a() { cube(3); }', 'ne dessine rien'), ('square(4);', 'plat'),
                             ('cube(5)', 'syntax error')):
            verdict = self.verdict(text)
            self.assertIn(reason, verdict.defect, text)
            self.assertTrue(verdict.fixable)

    def test_a_drawing_cannot_read_the_computer(self):
        with tempfile.NamedTemporaryFile('w', suffix='.scad', dir=Path.home()) as secret:
            secret.write('cube(7);')
            secret.flush()
            verdict = self.verdict(f'include <{secret.name}>\ncube(1);')
        self.assertFalse(verdict.piece is not None and verdict.piece.size[0] > 1)


if __name__ == '__main__':
    unittest.main()
