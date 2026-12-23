"""Notices de travail : repères, planches, zones, refus quand la notice n'en dit rien."""
import json
from pathlib import Path
import shutil
import tempfile
import unittest
import zlib

from nexus.assistant import Assistant, ToolUse, Turn
from nexus.library import Library
from nexus.memory import Store
from nexus.ollama import OllamaClient
from nexus.technique import (NOT_FOUND, PageWords, Technique, Word, draw_frame, find_grid, is_label, judge,
                             load_questions, normalise, page_kind, png_bytes, prose_share, read_ppm, summarise,
                             tail, unverified_values, zone)
from nexus.tools import Env, Toolbox
from tests import notices
from tests.fake_ollama import FakeOllama

POPPLER = bool(shutil.which('pdftotext') and shutil.which('pdftoppm'))
TESSERACT = bool(shutil.which('tesseract'))


def words(*items):
    return [Word(text, x, y, x + 0.03, y + 0.02) for text, x, y in items]


class Labels(unittest.TestCase):
    def test_normalise_and_tail(self):
        self.assertEqual(normalise(' -km1, '), 'KM1')
        self.assertEqual(normalise('(X1:3)'), 'X1:3')
        self.assertEqual(tail('A1+S2-K12'), 'K12')
        self.assertEqual(tail('GM-2240-C'), 'C')            # un code à tirets : la forme entière prime ailleurs
        self.assertEqual(tail('K12'), 'K12')

    def test_what_counts_as_a_label(self):
        for text in ('-KM1', 'X1:3', '24VDC', 'PE', 'L1'):
            self.assertTrue(is_label(text, 'schema'), text)
        for text in ('Moteur', 'ARMOIRE-GENERALE-PRINCIPALE-NUMERO-1', ''):
            self.assertFalse(is_label(text, 'schema'), text)
        for text in ('E034', 'P05', 'GM-2240-C', '4000'):
            self.assertTrue(is_label(text, 'texte'), text)
        for text in ('pompe', '12', 'PE'):
            self.assertFalse(is_label(text, 'texte'), text)


class Pages(unittest.TestCase):
    def test_a_paragraph_is_text_and_scattered_words_are_a_drawing(self):
        line = [Word(f'mot{i}', 0.1 + 0.05 * i, 0.2, 0.14 + 0.05 * i, 0.215) for i in range(12)]
        prose = PageWords(1, 595, 842, line + [Word(w.text, w.x0, 0.24, w.x1, 0.255) for w in line])
        self.assertGreater(prose_share(prose), 0.9)
        self.assertEqual(page_kind(prose), 'texte')
        drawing = PageWords(1, 1191, 842, words(*[(f'K{i}', 0.07 * i, (i * 37 % 90) / 100) for i in range(1, 14)]))
        self.assertLess(prose_share(drawing), 0.4)
        self.assertEqual(page_kind(drawing), 'schema')
        self.assertEqual(page_kind(PageWords(1, 595, 842, words(('K1', 0.5, 0.5)))), 'texte')   # trop peu pour juger

    def test_grid_and_zone(self):
        marks = [(str(n), 0.05 + 0.11 * n, 0.02) for n in range(1, 9)] + [
            (letter, 0.01, 0.12 + 0.14 * i) for i, letter in enumerate('ABCDEF')]
        grid = find_grid(words(*marks, ('K12', 0.5, 0.5)))
        self.assertEqual([m[0] for m in grid['colonnes']], list('12345678'))
        self.assertEqual([m[0] for m in grid['lignes']], list('ABCDEF'))
        self.assertEqual(zone(grid, 0.065 + 0.11 * 4, 0.13 + 0.14 * 2), 'zone C4')
        self.assertEqual(zone(None, 0.1, 0.1), 'en haut à gauche')
        self.assertEqual(zone({}, 0.5, 0.5), 'au centre')
        self.assertEqual(find_grid(words(('1', 0.2, 0.02), ('7', 0.6, 0.02)))['colonnes'], [])   # pas une suite

    def test_png_and_frame(self):
        width, height = 40, 30
        ppm = b'P6\n40 30\n255\n' + bytes([255]) * (width * height * 3)
        w, h, pixels = read_ppm(ppm)
        self.assertEqual((w, h), (40, 30))
        draw_frame(w, h, pixels, (10, 8, 30, 20))
        self.assertNotEqual(bytes(pixels[(8 * 40 + 10) * 3:(8 * 40 + 10) * 3 + 3]), b'\xff\xff\xff')   # le cadre
        self.assertEqual(bytes(pixels[(14 * 40 + 20) * 3:(14 * 40 + 20) * 3 + 3]), b'\xff\xff\xff')    # l'intérieur
        png = png_bytes(w, h, pixels)
        self.assertTrue(png.startswith(b'\x89PNG\r\n\x1a\n'))
        start = png.index(b'IDAT') + 4
        length = int.from_bytes(png[start - 8:start - 4], 'big')
        self.assertEqual(len(zlib.decompress(png[start:start + length])), height * (1 + width * 3))


class Values(unittest.TestCase):
    def test_numbers_not_in_the_extracts_are_flagged(self):
        extracts = 'Écrou de roue M16 : 95 Nm. Débit 1 250,5 l/h.'
        self.assertEqual(unverified_values('Serrer à 95 Nm.', extracts), [])
        self.assertEqual(unverified_values('Le débit est de 1250,5 l/h [Pompe.pdf, page 2].', extracts), [])
        self.assertEqual(unverified_values('Serrer à 110 Nm.', extracts), ['110'])
        self.assertEqual(unverified_values('Pour 3 vis, serrer à 95 Nm.', extracts, 'Et pour 3 vis ?'), [])

    def test_question_file_and_scoring(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'q.json'
            path.write_text(json.dumps([{'question': 'Couple ?', 'attendu': '95 Nm', 'fichier': 'Pompe', 'page': 2},
                                        {'question': 'Culasse ?', 'absent': True}]), encoding='utf-8')
            first, second = load_questions(path)
            self.assertEqual(first['attendu'], ['95 Nm'])
            self.assertTrue(second['absent'])
            path.write_text('{"question": "x"}', encoding='utf-8')
            with self.assertRaises(ValueError):
                load_questions(path)
        from nexus.technique import Found
        found = Found('Couple ?', [{'path': 'Pompe X.pdf', 'page': 2, 'text': 'Écrou : 95 Nm', 'ocr': 0}])
        good = judge(first, found, 'Le couple est de 95 Nm.')
        self.assertTrue(good['retrouvé'] and good['juste'])
        self.assertFalse(judge(first, found, 'Le couple est de 59 Nm.')['juste'])
        self.assertEqual(judge(first, found, 'Environ 95 Nm, soit 9,7 mkg.')['à_vérifier'], ['9,7'])
        self.assertTrue(judge(second, Found('Culasse ?'), NOT_FOUND)['juste'])
        self.assertFalse(judge(second, found, 'Le couple est de 95 Nm.')['juste'])
        summary = summarise([good, judge(second, found, 'Le couple est de 95 Nm.')])
        self.assertEqual((summary['questions'], summary['retrouvé'], summary['juste']), (2, 1.0, 0.5))


@unittest.skipUnless(POPPLER, 'poppler (pdftotext, pdftoppm) absent')
class OnNotices(unittest.TestCase):
    """Recherche par mots seulement (sans modèle) : ce que le code garantit à lui seul."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name) / 'Notices'
        notices.build(cls.root)
        (cls.root / 'secret.txt').write_text('E777 : hors du dossier ?', encoding='utf-8')
        cls.tech = Technique(Path(cls.tmp.name) / 'notices.sqlite3', cls.root, None, embed_model=None)
        cls.stats = cls.tech.scan()

    @classmethod
    def tearDownClass(cls):
        cls.tech.close()
        cls.tmp.cleanup()

    def test_index_counts_and_nothing_is_filed(self):
        self.assertEqual(self.stats['erreurs'], 0)
        self.assertEqual(self.stats['planches'], 1)
        self.assertGreater(self.stats['repères'], 40)
        listed = {doc['path']: doc for doc in self.tech.notices()}
        self.assertEqual(listed['Armoire A1 - folio 12.pdf']['planches'], 1)
        self.assertEqual(listed['Pompe Hydrolis P-200.pdf']['planches'], 0)
        self.assertTrue((self.root / 'Pompe Hydrolis P-200.pdf').is_file())      # jamais déplacé ni renommé
        self.assertEqual(self.tech.scan()['inchangés'], 4)

    def test_labels_are_found_with_their_zone(self):
        for label, where in (('KM1', 'zone B2'), ('-km1', 'zone B2'), ('K12', 'zone C6'), ('Q1', 'zone B1'),
                             ('M1', 'zone D2'), ('X1:3', 'zone E5'), ('K7', 'zone D8'), ('=A1+S2-K7', 'zone D8')):
            hits = self.tech.find_label(label)
            self.assertEqual(len(hits), 1, label)
            self.assertEqual((hits[0].zone, hits[0].kind, hits[0].page), (where, 'schema', 1), label)
            self.assertIn('planche 1, ' + where, hits[0].describe())
        self.assertEqual([hit.text for hit in self.tech.find_label('X1')], ['X1:1', 'X1:2', 'X1:3', 'X1:4'])
        self.assertEqual(self.tech.find_label('K99'), [])
        self.assertEqual(self.tech.find_label('E034')[0].path, 'Variateur Varitec V3.pdf')
        self.assertTrue(self.tech.knows_label('km1'))
        self.assertFalse(self.tech.knows_label('KM9'))

    def test_what_concerns_the_notices(self):
        self.assertTrue(self.tech.concerns('Où est K12 ?'))
        self.assertTrue(self.tech.concerns('Que dit la notice de la pompe ?'))
        self.assertTrue(self.tech.concerns('Le variateur affiche E047'))
        self.assertFalse(self.tech.concerns('Quel temps fera-t-il demain ?'))
        self.assertFalse(self.tech.concerns('Où est ma facture de mars 2026 ?'))

    def test_lookup_finds_the_right_page(self):
        for item in notices.QUESTIONS:
            found = self.tech.lookup(item['question'])
            verdict = judge({**item, 'attendu': item.get('attendu', []), 'fichier': item.get('fichier', ''),
                             'page': item.get('page'), 'absent': bool(item.get('absent'))}, found, None)
            if item.get('absent'):
                self.assertTrue(verdict['juste'], item['question'])
            else:
                self.assertTrue(verdict['retrouvé'], item['question'])

    def test_refuses_what_no_notice_mentions(self):
        unknown_code = self.tech.lookup('Que signifie le défaut E099 du variateur ?')
        self.assertIn('E099', unknown_code.refused)
        self.assertEqual(unknown_code.passages, [])
        off_topic = self.tech.lookup('Quelle huile mettre dans le réducteur du convoyeur ?')
        self.assertTrue(off_topic.refused.startswith(NOT_FOUND))
        partly = self.tech.lookup('Quel est le couple de serrage de la culasse ?')
        self.assertFalse(partly.refused)
        self.assertEqual(partly.unknown, ['culasse'])
        self.assertIn('culasse', partly.caution())
        self.assertEqual(self.tech.lookup('Quel est le couple de serrage de l\'écrou de roue ?').caution(), '')

    def test_locating_a_label(self):
        found = self.tech.lookup('Où est le contacteur KM1 ?')
        self.assertTrue(found.locate)
        self.assertEqual(found.label, 'KM1')
        self.assertIn('zone B2', found.places())
        code = self.tech.lookup('Que faire en cas de défaut E047 ?')
        self.assertFalse(code.locate)
        self.assertEqual(code.hits, [])                 # un code dans un texte : l'extrait suffit
        self.assertTrue(any('E047' in r['text'] for r in code.passages))

    def test_render_frames_the_label(self):
        hit = self.tech.find_label('K12')[0]
        for zoom in (False, True):
            png = self.tech.render(hit.path, hit.page, hit.box, zoom=zoom)
            self.assertTrue(png.startswith(b'\x89PNG\r\n\x1a\n'))
            width, height = int.from_bytes(png[16:20], 'big'), int.from_bytes(png[20:24], 'big')
            self.assertGreater(width, 300)
            self.assertGreater(height, 200)
            start = png.index(b'IDAT') + 4
            raw = zlib.decompress(png[start:start + int.from_bytes(png[start - 8:start - 4], 'big')])
            red = sum(1 for y in range(height) for x in range(0, width, 2)
                      if raw[y * (1 + width * 3) + 1 + x * 3] > 180 and raw[y * (1 + width * 3) + 2 + x * 3] < 90)
            self.assertGreater(red, 20, 'cadre rouge absent')
        with self.assertRaises(ValueError):
            self.tech.render('../notices.sqlite3', 1)
        with self.assertRaises(ValueError):
            self.tech.render('Armoire A1 - folio 12.pdf', 9)

    def test_personal_library_skips_the_notices(self):
        home = Path(self.tmp.name) / 'Maison'
        shutil.copytree(self.root, home / 'Notices')
        (home / 'lettre.txt').write_text('Bonjour, voici la lettre.', encoding='utf-8')
        lib = Library(Path(self.tmp.name) / 'lib.sqlite3', home, None, embed_model=None, llm_model=None,
                      exclude=home / 'Notices')
        try:
            lib.scan()
            self.assertEqual([doc['path'] for doc in lib.documents()], ['lettre.txt'])
        finally:
            lib.close()


@unittest.skipUnless(POPPLER, 'poppler (pdftotext, pdftoppm) absent')
class InConversation(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name) / 'Notices'
        notices.build(root)
        self.fake = FakeOllama().__enter__()
        self.client = OllamaClient(self.fake.url)
        self.tech = Technique(Path(self.tmp.name) / 'notices.sqlite3', root, self.client, embed_model='fake-embed:1')
        self.tech.scan()
        self.store = Store(':memory:')
        self.toolbox = Toolbox(Env(technique=self.tech))
        self.assistant = Assistant(self.client, self.store, num_ctx=4096, toolbox=self.toolbox)
        self.conv = self.store.new_conversation()

    def tearDown(self):
        self.tech.close()
        self.store.close()
        self.fake.__exit__(None, None, None)
        self.tmp.cleanup()

    def ask(self, question, technique=True):
        turn = Turn()
        items = list(self.assistant.reply(self.conv, 'llama3.2:1b', question, 'ctx', turn=turn, technique=technique))
        return ''.join(i for i in items if not isinstance(i, ToolUse)), turn, [i for i in items if isinstance(i, ToolUse)]

    def chats(self):
        return [body for path, body in self.fake.requests if path == '/api/chat']

    def test_answer_comes_from_the_extracts_with_its_page(self):
        self.fake.chunks = ['95', ' Nm.']
        answer, turn, used = self.ask('Quel est le couple de serrage de l\'écrou de roue de la pompe ?')
        self.assertEqual(used[0].name, 'notices')
        self.assertTrue(answer.startswith('95 Nm.'))
        self.assertEqual(turn.sources, ['Pompe Hydrolis P-200.pdf, page 2'])
        self.assertEqual(turn.unverified, [])
        self.assertEqual((turn.planches[0]['fichier'], turn.planches[0]['page']), ('Pompe Hydrolis P-200.pdf', 2))
        sent = self.chats()[-1]['messages']
        self.assertIn('Écrou de roue M16 : 95 Nm', sent[-1]['content'])
        self.assertIn(NOT_FOUND, sent[0]['content'])
        self.assertNotIn('tools', self.chats()[-1])          # en mode notices, le modèle n'a aucun outil

    def test_an_invented_value_is_flagged(self):
        self.fake.chunks = ['Serrer à 120 Nm.']
        answer, turn, _ = self.ask('Quel est le couple de serrage de l\'écrou de roue de la pompe ?')
        self.assertEqual(turn.unverified, ['120'])
        self.assertIn('À vérifier dans la notice', answer)
        self.assertIn('« 120 »', answer)

    def test_the_source_line_is_quoted_and_a_mismatch_is_flagged(self):
        self.fake.chunks = ['GM-2240-C.']
        answer, turn, _ = self.ask('Quelle est la référence de la garniture mécanique ?')
        self.assertIn('Dans la notice : « Référence de la garniture : GM-2240-C.', answer)
        self.assertIn('[Pompe Hydrolis P-200.pdf, page 2]', answer)
        self.assertEqual(turn.citations[0]['doute'], [])
        self.assertNotIn('Cette ligne ne parle pas', answer)

    def test_a_value_given_for_something_else_is_doubted(self):
        # La valeur figure bien dans les extraits, mais sur une ligne qui parle d'autre chose.
        from nexus.technique import Found
        extract = {'path': 'Pompe Hydrolis P-200.pdf', 'page': 2, 'ocr': 0,
                   'text': 'Garniture mécanique\nRemplacer la garniture dès qu\'une fuite dépasse 5 gouttes par minute.\n'
                           'Référence de la garniture : GM-2240-C. Ne jamais faire tourner la pompe à sec.'}
        wrong = Found('Quelle est la référence du roulement côté moteur ?', [extract]).quotes('La référence est GM-2240-C.')
        self.assertEqual(wrong[0]['doute'], ['roulement', 'moteur'])
        self.assertTrue(wrong[0]['ligne'].startswith('Référence de la garniture'))
        right = Found('Quelle est la référence de la garniture ?', [extract]).quotes('GM-2240-C.')
        self.assertEqual(right[0]['doute'], [])
        leak = Found('À partir de quelle fuite changer la garniture de la pompe ?', [extract]).quotes('5 gouttes par minute.')
        self.assertEqual((leak[0]['page'], leak[0]['doute']), (2, []))
        self.assertEqual(Found('Poids ?', [extract]).quotes('Je ne sais pas.'), [])

    def test_no_model_call_when_the_notices_say_nothing(self):
        answer, turn, _ = self.ask('Que signifie le défaut E099 du variateur ?')
        self.assertIn('E099', answer)
        self.assertIn('aucune notice', answer)
        self.assertEqual(self.chats(), [])
        answer, _turn, _ = self.ask('Quelle huile mettre dans le réducteur du convoyeur ?')
        self.assertTrue(answer.startswith(NOT_FOUND))
        self.assertEqual(self.chats(), [])
        self.assertEqual(self.store.messages(self.conv)[-1]['role'], 'assistant')     # la conversation est gardée

    def test_a_label_is_located_by_code(self):
        answer, turn, _ = self.ask('Où est le relais K12 ?')
        self.assertIn('zone C6', answer)
        self.assertEqual(self.chats(), [])
        sheet = turn.planches[0]
        self.assertEqual((sheet['fichier'], sheet['page']), ('Armoire A1 - folio 12.pdf', 1))
        self.assertEqual(len(sheet['cadre']), 4)

    def test_a_known_label_switches_to_the_notices_by_itself(self):
        answer, turn, used = self.ask('Où est le contacteur KM1 ?', technique=False)
        self.assertEqual([u.name for u in used], ['notices'])
        self.assertIn('zone B2', answer)
        self.fake.chunks = ['Bonjour.']
        _answer, _turn, used = self.ask('Bonjour, ça va ?', technique=False)
        self.assertEqual(used, [])

    def test_the_tool_exists_only_with_notices(self):
        names = [schema['function']['name'] for schema in self.toolbox.schemas()]
        self.assertIn('notices', names)
        self.assertIn('zone C6', self.toolbox.call('notices', {'question': 'où est K12 ?'}))
        empty = Toolbox(Env())
        self.assertNotIn('notices', [schema['function']['name'] for schema in empty.schemas()])
        self.assertIn('aucune notice', empty.call('notices', {'question': 'où est K12 ?'}).lower())


@unittest.skipUnless(POPPLER and TESSERACT, 'poppler ou tesseract absent')
class OnScans(unittest.TestCase):
    def test_labels_are_read_on_a_scanned_sheet(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'Notices'
            notices.build(root, with_scans=True)
            for name in ('Armoire A1 - folio 12.pdf', 'Pompe Hydrolis P-200.pdf', 'Variateur Varitec V3.pdf'):
                (root / name).unlink()
            tech = Technique(Path(tmp) / 'n.sqlite3', root, None, embed_model=None)
            try:
                stats = tech.scan()
                self.assertEqual(stats['planches'], 1)
                hits = tech.find_label('K12')
                self.assertEqual(len(hits), 1)
                self.assertTrue(hits[0].scanned)
                self.assertEqual(hits[0].kind, 'schema')
                self.assertIn('lu sur un scan', hits[0].describe())
                self.assertLess(abs((hits[0].box[0] + hits[0].box[2]) / 2 - 775 / 1191), 0.03)   # là où il est dessiné
                png = tech.render(hits[0].path, 1, hits[0].box, zoom=True)
                self.assertTrue(png.startswith(b'\x89PNG'))
                self.assertTrue(any('E047' in r['text'] for r in tech.lookup('Que faire en cas de défaut E047 ?').passages))
            finally:
                tech.close()


if __name__ == '__main__':
    unittest.main()
