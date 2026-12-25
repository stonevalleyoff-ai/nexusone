"""L'encyclopédie hors ligne : quand l'ouvrir, quoi y prendre, et un téléchargement qui se vérifie et se reprend."""
import email.message
import hashlib
import io
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

from nexus import encyclopedie
from nexus.encyclopedie import Encyclopedie, EncyclopedieError, choose, follows, subjects, wants

PAGES = [{'titre': 'Mont Doré', 'livre': 'Essai', 'faits': ['Altitude : 1 885 m', 'Massif : monts Inventés'],
          'paragraphes': [['', 'Le mont Doré est un sommet inventé pour cet essai.'], ['Géologie', 'Il est fait de basalte et de lave ancienne.']]},
         {'titre': 'Liste de sommets', 'livre': 'Essai', 'faits': [], 'paragraphes': [['', 'Les sommets les plus hauts du pays sont classés ici par département.']]}]


def with_library():
    """Le Python du système qui a python3-libzim, ou None."""
    for python in (encyclopedie.PYTHON, '/usr/bin/python3.12', '/usr/bin/python3.13'):
        try:
            if subprocess.run([python, '-I', '-c', 'import libzim.writer'], capture_output=True, timeout=20, check=False).returncode == 0:
                return python
        except (OSError, subprocess.SubprocessError):
            continue
    return None


LIBRARY = with_library()


BUILD = '''
import sys
from libzim.writer import Creator, Item, StringProvider, Hint
class Page(Item):
    def __init__(self, path, title, html): super().__init__(); self.p, self.t, self.h = path, title, html
    def get_path(self): return self.p
    def get_title(self): return self.t
    def get_mimetype(self): return "text/html"
    def get_contentprovider(self): return StringProvider(self.h)
    def get_hints(self): return {Hint.FRONT_ARTICLE: True}
with Creator(sys.argv[1]).config_indexing(True, "fra") as book:
    book.set_mainpath("Mont_Doré")
    book.add_item(Page("Mont_Doré", "Mont Doré", "<html><body><h1>Mont Doré</h1><p>Le mont Doré est un sommet inventé dont l'altitude est de 1 885 mètres, au centre du pays.</p></body></html>"))
    book.add_item(Page("Rivière", "Rivière", "<html><body><h1>Rivière</h1><p>Une rivière est un cours d'eau qui se jette dans un autre, plus grand que lui.</p></body></html>"))
    for name, value in (("Title", "Livre d'essai"), ("Language", "fra"), ("Name", "essai"), ("Date", "2026-12-25"), ("Creator", "x"), ("Publisher", "x"), ("Description", "x")):
        book.add_metadata(name, value)
'''


class Questions(unittest.TestCase):
    def test_general_knowledge_opens_the_book(self):
        for question in ('Quelle est la hauteur du mont Blanc ?', 'Qui est Marie Curie ?'):
            self.assertEqual(wants(question), 'fait', question)
        self.assertEqual(wants('Que dit Wikipédia sur les volcans ?'), 'explicite')

    def test_personal_questions_do_not(self):
        for question in ('Quelle est la température du salon ?', 'Bonjour, ça va ?', 'quand est mon prochain rendez-vous ?', 'Écris une lettre de résiliation'):
            self.assertIsNone(wants(question), question)

    def test_a_follow_up_keeps_the_subject(self):
        self.assertTrue(follows('Et sa superficie ?', 'Quelle est la population de la Corse ?'))
        self.assertFalse(follows('Et sa superficie ?', ''))
        self.assertFalse(follows('Quel temps fait-il ?', 'Quelle est la population de la Corse ?'))
        self.assertIn('corse', ' '.join(subjects('Quelle est la population de la Corse ?')[0]).lower())


class Passages(unittest.TestCase):
    def test_the_figure_asked_for_is_among_the_passages(self):
        found = encyclopedie.Found('Quelle est la hauteur du mont Doré ?', choose('Quelle est la hauteur du mont Doré ?', PAGES))
        self.assertIn('1 885 m', found.excerpts())
        self.assertIn('Mont Doré', found.sources('Il mesure 1 885 mètres.')[0])

    def test_the_budget_is_kept(self):
        long = [{**PAGES[0], 'paragraphes': [['', f'Le mont Doré, phrase {n}, ' + 'mot ' * 60] for n in range(60)]}]
        self.assertLess(len(encyclopedie.Found('', choose('Parle-moi du mont Doré', long, 2000)).excerpts()), 3000)


class Books(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.folder, self.shared = self.base / 'livres', self.base / 'commun'

    def open(self, **more):
        return Encyclopedie(self.folder, shared=self.shared, **more)

    def test_no_book_no_encyclopedia(self):
        self.assertFalse(self.open().available())

    def test_only_the_richest_wikipedia_is_read_and_other_books_are_added(self):
        for folder, names in ((self.shared, ['wikipedia_fr_top_mini_2026-10.zim']), (self.folder, ['wikipedia_fr_all_mini_2026-11.zim', 'bricolage.zim'])):
            folder.mkdir()
            for name in names:
                (folder / name).write_bytes(b'x')
        self.assertEqual([p.name for p in self.open().consulted()], ['wikipedia_fr_all_mini_2026-11.zim', 'bricolage.zim'])
        with self.assertRaises(EncyclopedieError):                  # le livre livré avec la clé ne se supprime pas d'ici
            self.open().remove('wikipedia_fr_top_mini_2026-10.zim')
        with self.assertRaises(EncyclopedieError):
            self.open().remove('../commun/wikipedia_fr_top_mini_2026-10.zim')
        self.assertEqual(self.open().remove('bricolage.zim'), 'bricolage.zim')

    def test_a_missing_library_is_explained(self):
        self.folder.mkdir()
        (self.folder / 'x.zim').write_bytes(b'pas un livre')
        book = self.open(python='/bin/false').books()[0]
        self.assertIn('erreur', book)

    @unittest.skipUnless(LIBRARY, 'python3-libzim absent')
    def test_a_real_book_is_read(self):
        self.folder.mkdir()
        made = subprocess.run([LIBRARY, '-I', '-c', BUILD, str(self.folder / 'essai.zim')], capture_output=True, timeout=60, check=False)
        self.assertEqual(made.returncode, 0, made.stderr.decode()[-500:])
        books = self.open(python=LIBRARY)
        self.assertEqual(books.books()[0]['titre'], "Livre d'essai")
        found = books.lookup('Quelle est l\'altitude du mont Doré ?')
        self.assertIn('1 885 mètres', found.excerpts())
        self.assertIn('Mont Doré', found.sources('1 885 mètres')[0])


class Download(unittest.TestCase):
    CONTENT = b'livre ' * 2000

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name) / 'livres'
        self.book = {'titre': 'Essai', 'fichier': 'wikipedia/essai_2026-10.zim', 'octets': len(self.CONTENT), 'sha256': hashlib.sha256(self.CONTENT).hexdigest()}
        patch = mock.patch.dict(encyclopedie.BOOKS, {'essai': self.book})
        patch.start()
        self.addCleanup(patch.stop)
        self.asked = []

    def opener(self, content=None, host='ftp.fau.de'):
        content = self.CONTENT if content is None else content

        def open_(asked, timeout=0):
            start = int((asked.get_header('Range') or 'bytes=0-')[6:-1])
            self.asked.append(start)
            answer = io.BytesIO(content[start:])
            answer.status, answer.headers = 206, email.message.Message()
            answer.geturl = lambda: f'https://{host}/kiwix/zim/x.zim'
            return answer
        return open_

    def test_a_book_is_checked_then_put_in_place(self):
        path = Encyclopedie(self.folder).install('essai', lambda text: None, self.opener())
        self.assertEqual(path.read_bytes(), self.CONTENT)
        self.assertEqual([p.name for p in self.folder.iterdir()], ['essai_2026-10.zim'])

    def test_an_interrupted_download_goes_on_where_it_stopped(self):
        self.folder.mkdir()
        (self.folder / 'essai_2026-10.zim.partiel').write_bytes(self.CONTENT[:5000])
        path = Encyclopedie(self.folder).install('essai', lambda text: None, self.opener())
        self.assertEqual(self.asked, [5000])
        self.assertEqual(path.read_bytes(), self.CONTENT)

    def test_a_different_file_is_refused(self):
        with self.assertRaises(EncyclopedieError):
            Encyclopedie(self.folder).install('essai', lambda text: None, self.opener(b'autre ' * 2000))
        self.assertFalse(list(self.folder.glob('*.zim')))

    def test_another_server_is_refused(self):
        with self.assertRaisesRegex(EncyclopedieError, 'adresse inattendue'):
            Encyclopedie(self.folder).install('essai', lambda text: None, self.opener(host='ailleurs.exemple'))

    def test_an_unknown_book(self):
        with self.assertRaisesRegex(EncyclopedieError, 'essentiel'):
            Encyclopedie(self.folder).install('../x', lambda text: None, self.opener())


if __name__ == '__main__':
    unittest.main()
