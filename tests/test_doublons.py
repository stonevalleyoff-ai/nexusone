"""Les doublons : retrouvés au contenu, mis à la corbeille après accord, et remis à leur place par « Annuler »."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock

from nexus import doublons
from nexus.atelier import Atelier, AtelierError
from nexus.autonomy import DEFAULT_LEVELS


class Sentences(unittest.TestCase):
    def test_what_is_understood(self):
        self.assertEqual(doublons.parse('trouve les doublons du dossier Vacances'), {'action': 'chercher', 'dossier': 'Vacances', 'genre': ''})
        self.assertEqual(doublons.parse('supprime les photos en double')['action'], 'enlever')
        self.assertEqual(doublons.parse('montre les photos qui se ressemblent')['action'], 'ressemblances')

    def test_what_is_not(self):
        for text in ('enlève la photo', 'montre-moi la rafale de vent', 'fais une copie de bail.pdf', 'les doublons du poker, explique'):
            self.assertIsNone(doublons.parse(text), text)

    def test_removing_always_asks_first(self):
        self.assertEqual(DEFAULT_LEVELS['doublons'], 'demander')


class Files(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.docs = self.base / 'Documents'
        (self.docs / 'Vacances').mkdir(parents=True)
        patch = mock.patch.dict(os.environ, {'XDG_DATA_HOME': str(self.base / 'data')})
        patch.start()
        self.addCleanup(patch.stop)
        self.photo = os.urandom(5000)
        self.write('Vacances/plage.jpg', self.photo)
        self.write('Vacances/plage (1).jpg', self.photo)
        self.write('plage - Copie.jpg', self.photo)
        self.write('note.txt', b'x' * 3000)
        self.write('autre.jpg', os.urandom(5000))                    # même taille, autre contenu
        self.atelier = Atelier(self.docs, self.base / 'etat')

    def write(self, name, data):
        (self.docs / name).write_bytes(data)

    def test_copies_are_found_by_content_and_the_original_name_is_kept(self):
        groups = doublons.exact([self.docs])
        self.assertEqual(len(groups), 1)
        self.assertEqual(groups[0][0].name, 'plage.jpg')
        self.assertEqual({p.name for p in groups[0][1:]}, {'plage (1).jpg', 'plage - Copie.jpg'})
        text = doublons.look(self.atelier, doublons.parse('trouve les doublons'))
        self.assertIn('2 copie(s) en trop', text)
        self.assertTrue((self.docs / 'plage - Copie.jpg').exists())     # regarder ne touche à rien

    def test_a_link_to_the_same_file_is_not_a_copy(self):
        os.link(self.docs / 'note.txt', self.docs / 'note-lien.txt')
        os.symlink(self.docs / 'note.txt', self.docs / 'note-raccourci.txt')
        self.assertEqual(len(doublons.exact([self.docs])), 1)

    def test_copies_go_to_the_trash_and_come_back(self):
        detail, sentence = doublons.plan(self.atelier, doublons.parse('supprime les doublons'))
        self.assertIn('mettre à la corbeille 2 copie(s)', sentence)
        self.assertTrue((self.docs / 'plage - Copie.jpg').exists())     # rien n'est fait avant l'accord
        done, summary = doublons.do(self.atelier, detail)
        self.assertIn('2 copie(s) à la corbeille', summary)
        self.assertTrue((self.docs / 'Vacances/plage.jpg').exists())
        self.assertFalse((self.docs / 'plage - Copie.jpg').exists())
        trash = self.base / 'data/Trash'
        self.assertEqual(len(list((trash / 'files').iterdir())), 2)
        self.assertIn('Path=', (trash / 'info/plage - Copie.jpg.trashinfo').read_text(encoding='utf-8'))
        self.assertIn('2 fichier(s) remis', doublons.undo(self.atelier, done))
        self.assertEqual((self.docs / 'plage - Copie.jpg').read_bytes(), self.photo)
        self.assertEqual(list((trash / 'info').iterdir()), [])

    def test_a_copy_changed_since_the_preview_is_left_alone(self):
        detail, _ = doublons.plan(self.atelier, doublons.parse('supprime les doublons'))
        self.write('plage - Copie.jpg', os.urandom(5000))
        _done, summary = doublons.do(self.atelier, detail)
        self.assertIn('1 laissée(s), modifiée(s) entre-temps', summary)
        self.assertTrue((self.docs / 'plage - Copie.jpg').exists())

    def test_the_last_copy_is_never_removed(self):
        detail, _ = doublons.plan(self.atelier, doublons.parse('supprime les doublons'))
        for _copy, kept in detail['paires']:
            Path(kept).unlink(missing_ok=True)
        with self.assertRaises(AtelierError):
            doublons.do(self.atelier, detail)
        self.assertTrue((self.docs / 'plage - Copie.jpg').exists())

    def test_nothing_outside_the_folders_is_touched(self):
        outside = self.base / 'dehors.jpg'
        outside.write_bytes(self.photo)
        with self.assertRaises(AtelierError):
            doublons.do(self.atelier, {'paires': [[str(outside), str(self.docs / 'Vacances/plage.jpg')]]})
        self.assertTrue(outside.exists())

    def test_without_the_photo_program_it_says_so(self):
        with mock.patch('nexus.doublons.shutil.which', return_value=None):
            self.assertIn('sudo apt install czkawka-cli', doublons.look(self.atelier, doublons.parse('montre les photos qui se ressemblent')))


if __name__ == '__main__':
    unittest.main()
