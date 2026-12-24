"""L'espace de travail de NEXUS (nexus/espace.py) : libre dedans, enfermé, et rien n'est perdu."""
from __future__ import annotations

from datetime import datetime, timedelta
import json
import os
from pathlib import Path
import tempfile
import unittest

from nexus.assistant import Assistant, ToolUse, Turn
from nexus.autonomy import Autonomy
from nexus.bac import Sandbox, Trial
from nexus.config import Settings
from nexus.espace import (ACTIONS, HISTORY, Workspace, WorkspaceError, act, brief, direct, honest, loop_in_stream, mend_python, parse, schema, summary,
                          trim_loop)
from nexus.memory import Store
from nexus.models import AUTO, Chooser, Measures
from nexus.ollama import OllamaClient
from nexus.tools import Env, Toolbox
from tests.fake_ollama import FakeOllama


class Space(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.base = Path(self.tmp.name)
        self.space = Workspace(self.base / 'Espace')

    def tearDown(self):
        self.tmp.cleanup()

    def names(self):
        return [item['nom'] for item in self.space.files()]


class Freedom(Space):
    def test_nothing_is_created_before_the_first_work(self):
        self.assertEqual(self.space.files(), [])
        self.assertEqual(self.space.listing(), 'L\'espace est vide.')
        self.assertFalse((self.base / 'Espace').exists())
        self.space.write('notes.md', 'un')
        self.assertEqual((self.base / 'Espace').stat().st_mode & 0o777, 0o700)

    def test_create_read_replace_edit_append_rename_delete(self):
        self.assertEqual(self.space.write('jeu/pong.py', 'print("a")\nprint("b")'), 'Créé : « jeu/pong.py » (2 lignes).')
        self.assertEqual(self.space.read('jeu/pong.py'), 'print("a")\nprint("b")\n')
        self.assertEqual(self.space.write('jeu/pong.py', 'print("c")\n'), 'Remplacé : « jeu/pong.py » (1 lignes).')
        self.assertIn('rien à changer', self.space.write('jeu/pong.py', 'print("c")'))
        self.assertEqual(self.space.edit('jeu/pong.py', '"c"', '"d"'), 'Modifié : « jeu/pong.py » (un passage remplacé).')
        self.space.append('jeu/pong.py', 'print("e")')
        self.assertEqual(self.space.read('jeu/pong.py'), 'print("d")\nprint("e")\n')
        self.assertEqual(self.space.move('jeu/pong.py', 'pong2.py'), 'Renommé : « jeu/pong.py » → « pong2.py ».')
        self.assertEqual(self.names(), ['pong2.py'])
        self.assertFalse((self.space.root / 'jeu').exists())          # le dossier resté vide est retiré
        self.assertIn('Supprimé : « pong2.py »', self.space.delete('pong2.py'))
        self.assertEqual(self.names(), [])

    def test_an_edit_must_point_at_one_passage(self):
        self.space.write('a.py', 'x = 1\ny = 1\n')
        with self.assertRaisesRegex(WorkspaceError, 'se trouve 2 fois'):
            self.space.edit('a.py', '= 1', '= 2')
        with self.assertRaisesRegex(WorkspaceError, 'n\'est pas dans le fichier'):
            self.space.edit('a.py', 'z = 1', 'z = 2')
        with self.assertRaisesRegex(WorkspaceError, 'n\'existe pas'):
            self.space.edit('absent.py', 'a', 'b')
        self.assertEqual(self.space.read('a.py'), 'x = 1\ny = 1\n')

    def test_an_edit_forgives_indentation_and_can_fix_a_name_everywhere(self):
        self.space.write('a.py', 'def f():\n    x = r.center_y\n    return x\n\ndef g():\n        y = r.center_y\n')
        with self.assertRaisesRegex(WorkspaceError, 'se trouve 2 fois'):
            self.space.edit('a.py', 'r.center_y', 'r.centery')
        self.assertIn('2 passages remplacés', self.space.edit('a.py', 'r.center_y', 'r.centery', every=True))
        self.assertIn('un passage remplacé', self.space.edit('a.py', 'x = r.centery\nreturn x', 'x = r.centery\nreturn x + 1'))
        self.assertEqual(self.space.read('a.py'), 'def f():\n    x = r.centery\n    return x + 1\n\ndef g():\n        y = r.centery\n')
        with self.assertRaisesRegex(WorkspaceError, 'identiques'):
            self.space.edit('a.py', 'return', 'return')

    def test_strings_cut_by_a_real_line_break_are_glued_back_by_the_code(self):
        broken = "joueur = 'X'\nprint(f'Au tour de {joueur}.\n')\nprint('fin\n\n')\n"            # le « \\n » du modèle, devenu saut de ligne
        self.assertEqual(mend_python(broken), ("joueur = 'X'\nprint(f'Au tour de {joueur}.\\n')\nprint('fin\\n\\n')\n", 3))
        self.assertEqual(mend_python('a = 1\n'), ('a = 1\n', 0))
        self.assertEqual(mend_python("print('a\n"), ("print('a\n", 0))                             # irréparable : laissé tel quel
        self.assertEqual(mend_python("def f(:\n  pass\n"), ("def f(:\n  pass\n", 0))               # une autre faute : pas touchée
        # Une autre faute plus bas : les chaînes recollées sont gardées, le modèle corrigera le reste.
        self.assertEqual(mend_python("print('a\n')\ndef __main__:\n    pass\n"), ("print('a\\n')\ndef __main__:\n    pass\n", 1))
        # Un guillemet oublié n'est pas un retour à la ligne en trop : rien n'est recollé.
        self.assertEqual(mend_python("print('a)\nb = 'c'\nd = 1\n")[1], 0)
        result = act(self.space, {'action': 'ecrire', 'nom': 'jeu.py', 'contenu': broken}, 'd1')
        self.assertIn('Le code a recollé 3 chaînes coupées', result)
        compile(self.space.read('jeu.py'), 'jeu.py', 'exec')
        self.assertNotIn('recollé', act(self.space, {'action': 'ecrire', 'nom': 'notes.md', 'contenu': "print('a\nb')"}, 'd1'))
        self.space.rollback('d1')
        self.assertEqual(self.space.files(), [])

    def test_a_folder_is_deleted_with_what_it_holds(self):
        self.space.write('site/index.html', '<p>a</p>')
        self.space.write('site/css/style.css', 'p {}')
        self.assertIn('le dossier « site » (2 fichiers', self.space.delete('site'))
        self.assertEqual(self.names(), [])
        self.assertIn('Espace vidé' if self.names() else 'déjà vide', self.space.clear())


class Confinement(Space):
    def test_names_that_leave_the_space_are_refused(self):
        outside = self.base / 'dehors.txt'
        outside.write_text('secret', encoding='utf-8')
        for name in ('../dehors.txt', '/etc/passwd', '~/x.txt', 'a/../../dehors.txt', 'C:\\x.txt', '.cache/x.txt', '.historique/journal.jsonl',
                     'a/b/c/d/e.txt', '', '   ', 'x' * 90 + '.txt', 'a\x00b.txt', 'quoi?.txt', None, 42, 'nom.', '..'):
            for action in (lambda n: self.space.write(n, 'x'), self.space.read, self.space.delete,
                           lambda n: self.space.move('ok.txt', n), lambda n: self.space.restore(n)):
                with self.assertRaises(WorkspaceError, msg=repr(name)):
                    action(name)
        self.assertEqual(outside.read_text(encoding='utf-8'), 'secret')
        self.assertEqual(self.names(), [])

    def test_a_symbolic_link_is_never_followed(self):
        outside = self.base / 'dehors'
        outside.mkdir()
        (outside / 'secret.txt').write_text('secret', encoding='utf-8')
        self.space.write('ok.txt', 'a')
        os.symlink(outside, self.space.root / 'lien')
        os.symlink(outside / 'secret.txt', self.space.root / 'fichier.txt')
        for action in (lambda: self.space.read('lien/secret.txt'), lambda: self.space.write('lien/nouveau.txt', 'x'),
                       lambda: self.space.read('fichier.txt'), lambda: self.space.write('fichier.txt', 'écrasé'),
                       lambda: self.space.delete('fichier.txt'), lambda: self.space.move('ok.txt', 'lien/ok.txt')):
            with self.assertRaises(WorkspaceError):
                action()
        self.assertEqual((outside / 'secret.txt').read_text(encoding='utf-8'), 'secret')
        self.assertEqual(sorted(p.name for p in outside.iterdir()), ['secret.txt'])
        self.assertEqual(self.names(), ['ok.txt'])              # les liens ne sont même pas listés

    def test_only_bounded_text(self):
        with self.assertRaisesRegex(WorkspaceError, 'fichiers texte'):
            self.space.write('programme.exe', 'x')
        with self.assertRaisesRegex(WorkspaceError, 'fichiers texte'):
            self.space.write('sans-extension', 'x')
        with self.assertRaisesRegex(WorkspaceError, 'doit être du texte'):
            self.space.write('a.txt', {'pas': 'du texte'})
        small = Workspace(self.base / 'Petit', max_file=100, max_total=250, max_files=3)
        with self.assertRaisesRegex(WorkspaceError, 'trop long'):
            small.write('a.txt', 'x' * 101)
        small.write('a.txt', 'x' * 99)
        small.write('b.txt', 'x' * 99)
        with self.assertRaisesRegex(WorkspaceError, 'plein'):
            small.write('c.txt', 'x' * 99)
        small.write('a.txt', 'y' * 99)                           # remplacer ne compte pas deux fois
        small.write('c.txt', 'x')
        with self.assertRaisesRegex(WorkspaceError, 'déjà 3 fichiers'):
            small.write('d.txt', 'x')
        (self.space.root).mkdir(parents=True, exist_ok=True)
        (self.space.root / 'image.txt').write_bytes(b'\xff\xfe\x00binaire')
        with self.assertRaisesRegex(WorkspaceError, 'pas un fichier texte'):
            self.space.read('image.txt')

    def test_a_file_too_big_to_be_kept_is_left_alone(self):
        self.space.write('ok.txt', 'a')
        big = self.space.root / 'gros.txt'
        big.write_bytes(b'x' * 5_000_001)
        for action in (lambda: self.space.write('gros.txt', 'petit'), lambda: self.space.delete('gros.txt'),
                       lambda: self.space.move('gros.txt', 'autre.txt')):
            with self.assertRaisesRegex(WorkspaceError, 'trop gros'):
                action()
        self.assertEqual(big.stat().st_size, 5_000_001)
        self.assertIn('Laissés en place, trop gros pour être gardés : gros.txt', self.space.clear())
        self.assertEqual(self.names(), ['gros.txt'])


class NothingIsLost(Space):
    def test_everything_a_request_changed_is_undone_at_once(self):
        self.space.write('garde.md', 'avant')
        self.space.write('ancien.txt', 'ancien')
        self.space.write('garde.md', 'pendant', 'lot1')
        self.space.write('nouveau.py', 'print(1)', 'lot1')
        self.space.edit('nouveau.py', '1', '2', 'lot1')
        self.space.delete('ancien.txt', 'lot1')
        self.space.move('nouveau.py', 'jeu/pong.py', 'lot1')
        self.assertEqual(self.space.changes('lot1'), [{'nom': 'garde.md', 'etat': 'modifié'},
                                                      {'nom': 'jeu/pong.py', 'etat': 'créé', 'ancien': 'nouveau.py'},
                                                      {'nom': 'ancien.txt', 'etat': 'supprimé'}])
        self.assertEqual(summary(self.space.changes('lot1')), 'modifié garde.md ; créé jeu/pong.py ; supprimé ancien.txt')
        self.assertIn('Défait dans l\'espace', self.space.rollback('lot1'))
        self.assertEqual(self.names(), ['ancien.txt', 'garde.md'])
        self.assertEqual(self.space.read('garde.md'), 'avant\n')
        self.assertEqual(self.space.read('ancien.txt'), 'ancien\n')
        with self.assertRaisesRegex(WorkspaceError, 'déjà été défait'):
            self.space.rollback('lot1')
        with self.assertRaisesRegex(WorkspaceError, 'rien à défaire'):
            self.space.rollback('inconnu')

    def test_a_file_created_then_deleted_in_the_same_request_changed_nothing(self):
        self.space.write('essai.py', 'x', 'lot')
        self.space.delete('essai.py', 'lot')
        self.assertEqual(self.space.changes('lot'), [])

    def test_the_undo_never_runs_over_the_persons_own_changes(self):
        self.space.write('a.py', 'un', 'lot')
        self.space.write('b.py', 'deux', 'lot')
        (self.space.root / 'b.py').write_text('retouché à la main\n', encoding='utf-8')
        with self.assertRaisesRegex(WorkspaceError, '« b.py » a changé depuis : NEXUS n\'y touche pas, rien n\'a été défait'):
            self.space.rollback('lot')
        self.assertEqual(self.names(), ['a.py', 'b.py'])

    def test_a_file_goes_back_to_a_past_version(self):
        self.space.write('pong.py', 'version 1')
        self.space.write('pong.py', 'version 2')
        self.space.write('pong.py', 'version 3')
        versions = self.space.versions('pong.py')
        self.assertEqual(len(versions), 2)
        self.assertIn('Restauré : « pong.py »', self.space.restore('pong.py'))
        self.assertEqual(self.space.read('pong.py'), 'version 2\n')
        self.space.restore('pong.py', versions[-1]['n'])
        self.assertEqual(self.space.read('pong.py'), 'version 1\n')
        self.space.delete('pong.py')
        self.space.restore('pong.py')
        self.assertEqual(self.space.read('pong.py'), 'version 1\n')
        with self.assertRaisesRegex(WorkspaceError, 'aucune version passée'):
            self.space.restore('jamais-vu.py')

    def test_old_history_is_forgotten_and_the_rest_still_restores(self):
        self.space.write('a.txt', 'un')
        self.space.write('a.txt', 'deux')
        lines = self.space._journal.read_text(encoding='utf-8').splitlines()
        old = json.loads(lines[0])
        old['quand'] = (datetime.now() - timedelta(days=45)).isoformat(timespec='seconds')
        self.space._journal.write_text(json.dumps(old) + '\n' + lines[1] + '\n', encoding='utf-8')
        self.space.write('b.txt', 'trois')
        store = self.space.root / HISTORY / 'versions'
        before = len(list(store.iterdir()))
        self.assertEqual(self.space.prune(), 0)                  # « un » sert encore : c'est l'avant du second geste
        self.assertEqual(len(self.space.journal()), 2)
        self.assertEqual(len(list(store.iterdir())), before)
        self.space.restore('a.txt')
        self.assertEqual(self.space.read('a.txt'), 'un\n')
        self.assertEqual(self.space.prune(datetime.now() + timedelta(days=40)), len(list(store.iterdir())) or 3)
        self.assertEqual(self.space.journal(), [])
        self.assertEqual(sorted(self.names()), ['a.txt', 'b.txt'])     # les fichiers, eux, restent

    def test_a_damaged_journal_does_not_break_the_space(self):
        self.space.write('a.txt', 'un')
        with open(self.space._journal, 'a', encoding='utf-8') as out:
            out.write('pas du json\n{"sans": "numéro"}\n')
        self.space.write('a.txt', 'deux')
        self.assertEqual([entry['op'] for entry in self.space.journal()], ['ecrire', 'remplacer'])
        with self.assertRaisesRegex(WorkspaceError, 'version inconnue'):
            self.space._blob('../../../etc/passwd')


class ModelActions(Space):
    def test_a_refusal_comes_back_as_text_the_model_can_read(self):
        self.assertEqual(act(self.space, {'action': 'ecrire', 'nom': 'pong.py', 'contenu': 'x = 1'}, 'lot'), 'Créé : « pong.py » (1 lignes).')
        self.assertTrue(act(self.space, {'action': 'ecrire', 'nom': '../x.py', 'contenu': 'x'}, 'lot').startswith('ERREUR : « .. »'))
        missing = act(self.space, {'action': 'lire', 'nom': 'absent.py'}, 'lot')
        self.assertTrue(missing.startswith('ERREUR : « absent.py » n\'existe pas'))
        self.assertIn('pong.py', missing)                                   # et ce qui existe
        self.assertTrue(act(self.space, {'action': 'executer', 'commande': 'rm -rf /'}, 'lot').startswith('ERREUR : action inconnue'))
        self.assertTrue(act(self.space, 'pas un dictionnaire', 'lot').startswith('ERREUR'))
        self.assertIn('Ajouté à la fin', act(self.space, {'action': 'ajouter', 'nom': 'pong.py', 'contenu': 'y = 2'}, 'lot'))
        self.assertEqual(act(self.space, {'action': 'renommer', 'nom': 'pong.py', 'nouveau_nom': 'jeu.py'}, 'lot'),
                         'Renommé : « pong.py » → « jeu.py ».')
        self.assertEqual(self.space.read('jeu.py'), 'x = 1\ny = 2\n')
        self.assertIn('Supprimé', act(self.space, {'action': 'supprimer', 'nom': 'jeu.py'}, 'lot'))

    def test_no_action_runs_anything(self):
        self.assertEqual(list(ACTIONS), ['ecrire', 'lire', 'modifier', 'ajouter', 'supprimer', 'renommer', 'fini'])

    def test_files_the_person_did_not_name_are_left_alone(self):
        self.space.write('pong.py', 'jeu')
        self.space.write('site/index.html', 'page')
        protected = {'pong.py', 'site/index.html'}
        for action in ({'action': 'ecrire', 'nom': 'pong.py', 'contenu': 'écrasé'}, {'action': 'supprimer', 'nom': 'pong.py'},
                       {'action': 'modifier', 'nom': 'pong.py', 'ancien': 'jeu', 'nouveau': 'x'}, {'action': 'supprimer', 'nom': 'site'},
                       {'action': 'ajouter', 'nom': 'pong.py', 'contenu': 'x'}, {'action': 'renommer', 'nom': 'pong.py', 'nouveau_nom': 'a.py'}):
            self.assertIn('la personne n\'en parle pas', act(self.space, action, 'lot', protected), action)
        self.assertEqual(act(self.space, {'action': 'lire', 'nom': 'pong.py'}, 'lot', protected), 'jeu\n')      # lire reste permis
        self.assertIn('Créé', act(self.space, {'action': 'ecrire', 'nom': 'premiers.py', 'contenu': 'x'}, 'lot', protected))
        self.assertIn('la personne n\'en parle pas', act(self.space, {'action': 'renommer', 'nom': 'premiers.py', 'nouveau_nom': 'pong.py'},
                                                         'lot', protected))
        self.assertEqual(self.space.read('pong.py'), 'jeu\n')

    def test_line_breaks_spelt_out_by_a_small_model_become_real_ones(self):
        act(self.space, {'action': 'ecrire', 'nom': 'a.py', 'contenu': 'x = 1\\ny = 2\\nprint(x + y)'}, 'lot')
        self.assertEqual(self.space.read('a.py'), 'x = 1\ny = 2\nprint(x + y)\n')
        act(self.space, {'action': 'ecrire', 'nom': 'b.py', 'contenu': 'print("un\\ndeux")\nprint("a\\nb\\nc")'}, 'lot')
        self.assertEqual(self.space.read('b.py'), 'print("un\\ndeux")\nprint("a\\nb\\nc")\n')       # du vrai code : inchangé

    def test_a_message_never_says_the_work_was_tried(self):
        self.assertEqual(honest('La page est créée et fonctionne correctement. Les touches sont Z et S.'), 'Les touches sont Z et S.')
        self.assertEqual(honest('Le script a été testé avec succès.'), '')
        self.assertEqual(honest('Le jeu se joue à deux.'), 'Le jeu se joue à deux.')

    def test_the_form_imposed_on_the_answer(self):
        self.assertEqual(schema(['ecrire'], ['a.md']), {'type': 'object', 'required': ['action', 'nom', 'contenu'], 'properties': {
            'action': {'type': 'string', 'enum': ['ecrire']}, 'nom': {'type': 'string', 'enum': ['a.md']}, 'contenu': {'type': 'string'}}})
        self.assertEqual([shape['properties']['action']['enum'][0] for shape in schema(list(ACTIONS))['anyOf']], list(ACTIONS))

    def test_what_the_code_does_alone_and_what_it_reads_first(self):
        existing = ['pong.py', 'idees.md', 'jeu/index.html']
        self.assertEqual(direct('Supprime idees.md de ton espace', existing), {'action': 'supprimer', 'nom': 'idees.md'})
        self.assertEqual(direct('Peux-tu supprimer index.html ?', existing), {'action': 'supprimer', 'nom': 'jeu/index.html'})
        self.assertEqual(direct('Dans ton espace, renomme idees.md en chats.md', existing),
                         {'action': 'renommer', 'nom': 'idees.md', 'nouveau_nom': 'chats.md'})
        self.assertEqual(direct('Renomme pong.py en raquettes', existing)['nouveau_nom'], 'raquettes.py')
        for question in ('Supprime absent.md', 'Supprime les lignes vides de pong.py', 'Dans ton espace, écris pong.py',
                         'Renomme la variable x en y dans pong.py'):
            self.assertIsNone(direct(question, existing), question)
        self.space.write('pong.py', 'vitesse = 1')
        self.space.write('idees.md', 'Réglisse')
        plan = brief('Corrige pong.py : la balle est trop lente', self.space)
        self.assertEqual((plan['cibles'], plan['noms'], plan['proteges']), (['pong.py'], ['pong.py'], {'idees.md'}))
        self.assertIn('Contenu actuel de « pong.py » :\nvitesse = 1', plan['contexte'])
        self.assertNotIn('lire', plan['premieres'])
        plan = brief('Dans ton espace, note trois idées dans chiens.md', self.space)
        self.assertEqual((plan['premieres'], plan['noms'], plan['proteges']), (['ecrire'], ['chiens.md'], {'pong.py', 'idees.md'}))
        plan = brief('Écris-moi un script Python qui trie des photos', self.space)
        self.assertEqual((plan['premieres'], plan['noms'], plan['proteges']), (['ecrire'], [], {'pong.py', 'idees.md'}))
        plan = brief('Dans ton espace, range tes fichiers par dossier', self.space)
        self.assertEqual((plan['premieres'], plan['proteges']), (list(ACTIONS), set()))          # là, il est libre de tout


class Understanding(unittest.TestCase):
    NAMES = ['pong.py', 'jeu/index.html', 'notes.md']

    def test_what_goes_to_the_space(self):
        cases = {
            'Dans ton espace, écris-moi un jeu de Pong en Python': 'travail',
            'Écris-moi un petit programme Python : le jeu Pong': 'travail',
            'Fais-moi une page web avec un chronomètre': 'travail',
            'Peux-tu me coder un script qui renomme des photos ?': 'travail',
            'Corrige pong.py : la balle traverse la raquette': 'travail',
            'Ajoute un score à pong.py': 'travail',
            'Supprime index.html': 'travail',
            'Note dans ton espace ce que tu sais sur le tri des déchets': 'travail',
            'Montre ton espace': 'lister', 'Qu\'y a-t-il dans ton espace ?': 'lister',
            'Qu\'est-ce qu\'il y a dans ton espace de travail ?': 'lister',
            'Ouvre ton espace': 'dossier', 'Ouvre pong.py': 'ouvrir', 'Ouvre notes.md dans ton espace': 'ouvrir',
            'Restaure pong.py': 'restaurer', 'Remets pong.py comme avant': 'restaurer', 'Vide ton espace': 'vider',
            'Lance pong.py': 'lancer', 'Peux-tu lancer le jeu pong.py ?': 'lancer', 'Affiche la page index.html': 'lancer',
            'Teste pong.py': 'tester', 'Essaie pong.py dans ton espace': 'tester', 'Vérifie et corrige pong.py': 'tester',
            'Lance fusee.py': 'absent',
        }
        for question, kind in cases.items():
            wanted = parse(question, self.NAMES)
            self.assertIsNotNone(wanted, question)
            self.assertEqual(wanted['genre'], kind, question)
        self.assertEqual(parse('Corrige pong.py : la balle traverse', self.NAMES)['nom'], 'pong.py')
        self.assertEqual(parse('Supprime index.html', self.NAMES)['nom'], 'jeu/index.html')

    def test_what_stays_elsewhere(self):
        for question in ('Comment écrire une boucle en Python ?', 'Ajoute à notes.md : lait', 'Ouvre notes.md',
                         'C\'est quoi ton espace ?', 'Écris un mail à Paul', 'Fais une liste de courses',
                         'Explique-moi le jeu de Pong', 'Quel programme télé ce soir ?', 'Fais-moi un programme de musculation',
                         'Fais un jeu de piste pour l\'anniversaire', 'Lance le programme', 'Corrige absent.md',
                         'Crée un fichier texte courses.txt avec : lait', 'Restaure la sauvegarde', 'Vide la corbeille'):
            self.assertIsNone(parse(question, self.NAMES), question)

    def test_a_program_that_is_not_there_is_said_by_the_code(self):
        self.assertEqual(parse('Corrige pong_v2.py : la balle est lente', self.NAMES)['genre'], 'absent')
        self.assertIsNone(parse('Corrige pong_v2.py : la balle est lente', []))             # espace vide : rien à dire

    def test_asking_first_means_only_when_the_space_is_named(self):
        self.assertIsNone(parse('Écris-moi un script Python qui trie des photos', [], implicit=False))
        self.assertIsNotNone(parse('Dans ton espace, écris-moi un script Python qui trie des photos', [], implicit=False))


class InConversation(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.levels = base / 'niveaux.json'
        self.autonomy = Autonomy(':memory:', self.levels)
        self.space = self.autonomy.espace = Workspace(base / 'Espace')
        self.fake = FakeOllama().__enter__()
        self.store = Store(':memory:')
        self.assistant = Assistant(OllamaClient(self.fake.url), self.store, num_ctx=32768,
                                   toolbox=Toolbox(Env(autonomy=self.autonomy)))
        self.conv = self.store.new_conversation()

    def tearDown(self):
        self.store.close()
        self.autonomy.close()
        self.fake.__exit__(None, None, None)
        self.tmp.cleanup()

    def ask(self, question, model='llama3.2:1b'):
        turn = Turn()
        items = list(self.assistant.reply(self.conv, model, question, 'ctx', turn=turn))
        self.events = [item for item in items if isinstance(item, ToolUse)]
        return ''.join(item for item in items if not isinstance(item, ToolUse)), turn

    def chats(self):
        return [body for path, body in self.fake.requests if path == '/api/chat']

    def script(self, *rounds):
        """Les réponses successives du faux modèle : une action (dictionnaire), ou un texte brut."""
        self.fake.rounds = [step if isinstance(step, str) else json.dumps(step, ensure_ascii=False) for step in rounds]

    @staticmethod
    def write(name, content):
        return {'action': 'ecrire', 'nom': name, 'contenu': content}

    FINI = {'action': 'fini', 'message': 'Le jeu se joue avec les flèches.'}

    def test_the_model_works_one_action_at_a_time_and_retries_after_a_refusal(self):
        self.script(self.write('../pong.py', 'print("pong")'), self.write('pong.py', 'print("pong")'),
                    self.write('brouillon.txt', 'à jeter'), {'action': 'supprimer', 'nom': 'brouillon.txt'}, self.FINI)
        answer, turn = self.ask('Dans ton espace, écris-moi un jeu de Pong en Python')
        self.assertEqual(self.space.read('pong.py'), 'print("pong")\n')
        self.assertEqual([item['nom'] for item in self.space.files()], ['pong.py'])
        self.assertTrue(answer.startswith('Dans mon espace : créé pong.py.\n\nLe jeu se joue avec les flèches.'), answer)
        self.assertIn('Vérifié sans rien lancer : pong.py : syntaxe vérifiée, non lancé.', answer)     # pas de bac à sable ici
        self.assertEqual(turn.files, [str(self.space.root / 'pong.py')])
        self.assertEqual([event.name for event in self.events], ['ecrire_fichier', 'ecrire_fichier', 'ecrire_fichier', 'supprimer_fichier',
                                                                 'essayer_fichier'])
        chats = self.chats()
        self.assertEqual(len(chats), 5)
        self.assertNotIn('tools', chats[0])
        self.assertEqual(chats[0]['format']['properties']['action']['enum'], ['ecrire'])     # une création commence par écrire
        self.assertEqual(len(chats[1]['format']['anyOf']), 7)                                 # ensuite, tout est permis
        self.assertIn('Résultat : ERREUR : « .. »', chats[1]['messages'][-1]['content'])
        act_ = self.autonomy.get(turn.undo)
        self.assertEqual((act_['geste'], act_['etat'], act_['resume']), ('espace', 'fait', 'Espace de travail : créé pong.py'))
        self.assertIn('Défait dans l\'espace : pong.py', self.autonomy.undo(turn.undo))
        self.assertEqual(self.space.files(), [])
        self.assertEqual(self.autonomy.get(turn.undo)['etat'], 'annule')

    def sandbox(self, *trials):
        """Un faux bac à sable : chaque essai rend le résultat suivant du scénario."""
        outer = self

        class Fake(Sandbox):
            def available(self):
                return ''

            def trial(self, root, name, *, seconds=None):
                outer.ran.append((name, (Path(root) / name).read_text(encoding='utf-8')))
                state, text = trials[min(len(outer.ran), len(trials)) - 1]
                return Trial(name, state, text, text.splitlines()[-1] if text else '', 1.0)

        self.ran = []
        self.autonomy.bac = Fake(bwrap='/nulle/part')

    CRASH = ('erreur', 'Traceback (most recent call last):\n  File "/travail/pong.py", line 1, in <module>\n'
                       "AttributeError: 'Rect' object has no attribute 'center_y'. Did you mean: 'centery'?")

    def test_a_program_is_run_and_its_error_goes_back_to_the_model_until_it_starts(self):
        self.sandbox(self.CRASH, self.CRASH, ('tourne', ''))
        self.script(self.write('pong.py', 'a = r.center_y\nb = r.center_y\n'), self.FINI,
                    {'action': 'modifier', 'nom': 'pong.py', 'ancien': 'r.center_y', 'nouveau': 'r.center_x'},      # mauvaise correction
                    {'action': 'modifier', 'nom': 'autre.py', 'ancien': '  r.center_x', 'nouveau': 'r.centery'})    # la bonne, nom faux
        answer, turn = self.ask('Dans ton espace, écris pong.py : un jeu de Pong')
        self.assertEqual(self.space.read('pong.py'), 'a = r.centery\nb = r.centery\n')       # corrigé partout, dans le bon fichier
        self.assertEqual(len(self.ran), 3)
        self.assertIn('Essayé dans le bac à sable (sans réseau, sur une copie) : pong.py a démarré et tourné 1 s sans erreur '
                      '(après 2 corrections).', answer)
        self.assertIn('pas qu\'il fait tout ce que tu voulais', answer)
        fix = self.chats()[2]
        self.assertIn("Lancé, il s'arrête sur cette erreur :\nTraceback", fix['messages'][1]['content'])
        self.assertIn('Contenu actuel de « pong.py » :\na = r.center_y', fix['messages'][1]['content'])
        self.assertEqual([shape['properties']['nom']['enum'] for shape in fix['format']['anyOf']], [['pong.py'], ['pong.py']])
        self.assertIn('Déjà tenté, sans succès :\n- remplacer « r.center_y » par « r.center_x »', self.chats()[3]['messages'][1]['content'])
        self.assertEqual(self.chats()[3]['options']['temperature'], 0.7)
        self.assertEqual([event.label for event in self.events].count('Espace : correction'), 2)
        self.autonomy.undo(turn.undo)                                       # tout part d'un coup, corrections comprises
        self.assertEqual(self.space.files(), [])

    def test_each_new_error_is_progress_up_to_a_limit(self):
        crashes = [('erreur', f'Traceback\nNameError: nom{n}') for n in range(20)]
        self.sandbox(*crashes[:5], ('ok', 'fin'))
        self.script(self.write('a.py', 'a = 0\n'), self.FINI, *[self.write('a.py', f'a = {n}\n') for n in range(1, 12)])
        answer, _turn = self.ask('Dans ton espace, écris a.py')
        self.assertIn('a.py s\'est terminé sans erreur ; il affiche : fin (après 5 corrections).', answer)
        self.space.clear()
        self.sandbox(*crashes)
        self.script(self.write('a.py', 'a = 0\n'), self.FINI, *[self.write('a.py', f'a = {n}\n') for n in range(1, 12)])
        answer, _turn = self.ask('Dans ton espace, écris a.py')
        self.assertEqual(len(self.ran), 9)                                  # huit corrections au plus, même si l'erreur change
        self.assertIn('a.py plante : NameError: nom8 (encore, après 8 corrections)', answer)
        self.assertNotIn('Un essai réussi', answer)

    def test_a_long_file_is_fixed_by_a_passage_not_rewritten(self):
        self.sandbox(self.CRASH, ('ok', ''))
        long_file = 'a = r.center_y\n' + ''.join(f'x{n} = {n}\n' for n in range(100))
        self.script(self.write('pong.py', long_file), self.FINI, {'action': 'modifier', 'nom': 'pong.py', 'ancien': 'center_y', 'nouveau': 'centery'})
        self.ask('Dans ton espace, écris pong.py')
        fix = self.chats()[2]
        self.assertEqual(fix['format']['properties']['action']['enum'], ['modifier'])      # une seule forme permise
        self.assertNotIn('"ecrire"', fix['messages'][0]['content'])
        self.assertTrue(self.space.read('pong.py').startswith('a = r.centery\n'))

    def test_after_three_failed_corrections_it_says_the_program_still_crashes(self):
        self.sandbox(self.CRASH)
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in (2, 3, 4, 5)])
        answer, _turn = self.ask('Dans ton espace, écris pong.py')
        self.assertEqual(len(self.ran), 4)                                  # un essai, puis un après chaque correction
        self.assertEqual(self.space.read('pong.py'), 'a = 4\n')
        self.assertIn("pong.py plante : AttributeError: 'Rect' object has no attribute 'center_y'. Did you mean: 'centery'? "
                      '(encore, après 3 corrections). Dis « Teste pong.py »', answer)

    def duo(self):
        """Deux modèles mesurés : le petit dialogue, le gros est trop lent pour ça mais plus fort."""
        measures = Measures(Path(self.tmp.name) / 'modeles.json', 'ici')
        measures.save('llama3.2:1b', {'outils': 0.9, 'essais': 8, 'secondes': 9.0, 'jetons_s': 12.0})
        measures.save('qwen3:4b', {'outils': 0.95, 'essais': 8, 'secondes': 120.0, 'jetons_s': 3.0})
        self.assistant.chooser = Chooser(self.assistant.client, measures, ram_mib=32 * 1024)

    def test_when_the_small_model_is_stuck_a_stronger_one_takes_over(self):
        self.duo()
        self.sandbox(self.CRASH, self.CRASH, self.CRASH, self.CRASH, ('tourne', ''))
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in (2, 3, 4)],
                    self.write('pong.py', 'a = r.centery\n'))
        answer, turn = self.ask('Dans ton espace, écris pong.py', AUTO)
        models = [body['model'] for body in self.chats()]
        self.assertEqual(models, ['llama3.2:1b'] * 5 + ['qwen3:4b'])        # écriture, « fini », trois corrections, puis le relais
        self.assertEqual(self.space.read('pong.py'), 'a = r.centery\n')
        self.assertIn('pong.py a démarré et tourné 1 s sans erreur (après 4 corrections).', answer)
        self.assertIn('llama3.2:1b butait sur la même erreur : j\'ai passé la main à qwen3:4b, plus fort mais plus lent, qui a corrigé.',
                      answer)
        self.assertIn('Espace : relais vers qwen3:4b', [event.label for event in self.events])
        self.assertEqual((turn.model, turn.model_reason), ('qwen3:4b', 'relais : llama3.2:1b butait sur la même erreur'))
        self.assertNotIn('Déjà tenté', self.chats()[5]['messages'][1]['content'])   # le relais repart de l'erreur, sans les essais du petit
        self.autonomy.undo(turn.undo)
        self.assertEqual(self.space.files(), [])

    def test_the_relay_is_tried_once_and_its_failure_is_said(self):
        self.duo()
        self.sandbox(self.CRASH)
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in range(2, 12)])
        answer, _turn = self.ask('Dans ton espace, écris pong.py', AUTO)
        self.assertEqual([body['model'] for body in self.chats()], ['llama3.2:1b'] * 5 + ['qwen3:4b'] * 3)
        self.assertEqual(len(self.ran), 7)                                  # un essai, trois corrections du petit, trois du gros
        self.assertIn('(encore, après 6 corrections)', answer)
        self.assertIn('j\'ai passé la main à qwen3:4b, plus fort mais plus lent : il reste une erreur.', answer)

    def test_a_chosen_small_model_is_relayed_too_but_never_a_forced_one_nor_the_strongest(self):
        self.duo()
        self.sandbox(self.CRASH, self.CRASH, self.CRASH, self.CRASH, ('ok', 'fin'))
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in range(2, 12)])
        answer, _turn = self.ask('Dans ton espace, écris pong.py')            # le petit, choisi dans la liste, a eu ses trois tours
        self.assertEqual([body['model'] for body in self.chats()], ['llama3.2:1b'] * 5 + ['qwen3:4b'])
        self.assertIn('j\'ai passé la main à qwen3:4b, plus fort mais plus lent, qui a corrigé.', answer)
        self.fake.requests.clear()
        self.space.clear()
        self.assistant.chooser.forced = 'llama3.2:1b'                         # imposé (NEXUS_MODEL) : jamais relayé
        self.sandbox(self.CRASH)
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in range(2, 12)])
        answer, _turn = self.ask('Dans ton espace, écris pong.py', AUTO)
        self.assertEqual({body['model'] for body in self.chats()}, {'llama3.2:1b'})
        self.assertNotIn('passé la main', answer)
        self.assistant.chooser.forced = None
        self.fake.requests.clear()
        self.space.clear()
        self.sandbox(self.CRASH)
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in range(2, 12)])
        answer, _turn = self.ask('Dans ton espace, prends tout ton temps et écris pong.py', AUTO)   # le plus fort travaille déjà
        self.assertEqual({body['model'] for body in self.chats()}, {'qwen3:4b'})
        self.assertNotIn('passé la main', answer)
        self.assertEqual(len(self.ran), 4)

    def test_a_relay_model_that_does_not_answer_keeps_what_was_done(self):
        self.duo()
        self.sandbox(self.CRASH)
        self.script(self.write('pong.py', 'a = 1\n'), self.FINI, *[self.write('pong.py', f'a = {n}\n') for n in (2, 3, 4)])
        self.fake.fail_model = 'qwen3:4b'
        answer, turn = self.ask('Dans ton espace, écris pong.py', AUTO)
        self.assertEqual(self.space.read('pong.py'), 'a = 4\n')
        self.assertIn('pong.py plante', answer)
        self.assertIn('j\'ai passé la main à qwen3:4b, plus fort mais plus lent, qui s\'est arrêté (qwen3:4b : ', answer)
        self.assertIsNotNone(turn.undo)

    def test_a_syntax_error_is_fixed_without_any_sandbox(self):
        self.script(self.write('calc.py', 'def f(:\n    return 1\n'), self.FINI, self.write('calc.py', 'def f():\n    return 1\n'))
        answer, _turn = self.ask('Dans ton espace, écris calc.py')
        self.assertIn('erreur de syntaxe ligne 1', self.chats()[2]['messages'][1]['content'])
        self.assertIn('Vérifié sans rien lancer : calc.py : syntaxe vérifiée, non lancé (après 1 correction).', answer)
        self.script(self.write('data.json', '{"a": 1,}'), self.FINI, self.write('data.json', '{"a": 1}'))
        answer, _turn = self.ask('Dans ton espace, écris data.json')
        self.assertIn('data.json : JSON valide (après 1 correction).', answer)
        self.assertIn('Un fichier .json ne contient que du JSON', self.chats()[-1]['messages'][1]['content'])
        self.script(self.write('v.json', 'Paris, Lyon'), self.FINI, self.write('v.json', 'Paris, Lyon'), self.write('v.json', '["Paris", "Lyon"]'))
        answer, _turn = self.ask('Dans ton espace, écris v.json')
        self.assertIn('Déjà tenté, sans succès :\n- le même contenu qu\'avant', self.chats()[-1]['messages'][1]['content'])
        self.assertIn('v.json : JSON valide (après 1 correction).', answer)
        self.script(self.write('notes.md', '# Idées'), self.FINI)
        answer, _turn = self.ask('Dans ton espace, écris notes.md')
        self.assertIn('Je n\'ai rien essayé : ce genre de fichier ne se vérifie pas.', answer)

    def test_fixing_a_named_program_starts_by_running_it(self):
        self.space.write('pong.py', 'a = r.center_y\n')
        self.sandbox(self.CRASH, ('ok', 'gagné'))
        self.script({'action': 'modifier', 'nom': 'pong.py', 'ancien': 'center_y', 'nouveau': 'centery'}, self.FINI)
        answer, _turn = self.ask('Corrige pong.py')
        self.assertIn("Lancé, ce fichier s'arrête sur cette erreur :\nTraceback", self.chats()[0]['messages'][1]['content'])
        self.assertIn('pong.py s\'est terminé sans erreur ; il affiche : gagné.', answer)

    def test_test_and_run_requests(self):
        self.space.write('pong.py', 'a = r.center_y\n')
        self.space.write('page.html', '<p>bonjour</p>')
        self.sandbox(('ok', '42'))
        answer, turn = self.ask('Teste pong.py')
        self.assertEqual(answer, 'Essayé dans le bac à sable (sans réseau, sur une copie) : pong.py s\'est terminé sans erreur ; il affiche : 42.')
        self.assertEqual(self.chats(), [])                                  # rien à corriger : pas de modèle
        self.assertIsNone(turn.undo)
        self.sandbox(self.CRASH, ('ok', '42'))
        self.script({'action': 'modifier', 'nom': 'pong.py', 'ancien': 'center_y', 'nouveau': 'centery'})
        answer, turn = self.ask('Teste pong.py')
        self.assertIn('Dans mon espace : modifié pong.py.', answer)
        self.assertIn('(après 1 correction)', answer)
        self.assertIsNotNone(turn.undo)
        self.space.write('notes.md', '# Idées')
        self.assertIn('notes.md : ce genre de fichier ne se vérifie pas', self.ask('Teste notes.md')[0])
        answer, _turn = self.ask('Teste absent.py')
        self.assertIn('« absent.py » n\'est pas dans mon espace', answer)
        self.autonomy.set_level('lancer', 'jamais')
        self.assertIn('désactivé', self.ask('Teste pong.py')[0])
        self.assertIn('désactivé', self.ask('Lance pong.py')[0])

    def test_testing_a_program_with_cut_strings_needs_no_model(self):
        self.space.write('jeu.py', "print('bonjour\n')\n")                       # déjà là, abîmé
        self.sandbox(('ok', 'bonjour'))
        answer, turn = self.ask('Teste jeu.py')
        self.assertEqual(self.chats(), [])
        self.assertEqual(self.space.read('jeu.py'), "print('bonjour\\n')\n")
        self.assertIn('Dans mon espace : modifié jeu.py.', answer)
        self.assertIn('Dans jeu.py, j\'ai recollé moi-même 1 chaîne coupée par un retour à la ligne.', answer)
        self.assertIsNotNone(turn.undo)

    def test_asking_first_means_no_trial_unless_requested(self):
        self.sandbox(('ok', ''))
        self.autonomy.set_level('lancer', 'demander')
        self.script(self.write('a.py', 'print(1)'), self.FINI)
        answer, _turn = self.ask('Dans ton espace, écris a.py')
        self.assertEqual(self.ran, [])
        self.assertIn('a.py : syntaxe vérifiée, non lancé.', answer)
        self.ask('Teste a.py')
        self.assertEqual(len(self.ran), 1)

    def test_a_follow_up_names_the_file_and_the_code_hands_its_content(self):
        self.space.write('pong.py', 'vitesse = 1\n')
        self.space.write('autre.py', 'x = 1\n')
        self.script({'action': 'modifier', 'nom': 'pong.py', 'ancien': '= 1', 'nouveau': '= 3'},
                    self.write('autre.py', 'écrasé'), {'action': 'fini', 'message': 'La balle va trois fois plus vite.'})
        answer, turn = self.ask('Corrige pong.py : la balle est trop lente')
        self.assertEqual(self.space.read('pong.py'), 'vitesse = 3\n')
        self.assertEqual(self.space.read('autre.py'), 'x = 1\n')              # le fichier dont on ne parle pas est resté
        self.assertIn('modifié pong.py', answer)
        first = self.chats()[0]
        self.assertIn('Contenu actuel de « pong.py » :\nvitesse = 1', first['messages'][-1]['content'])
        self.assertEqual({shape['properties']['nom']['enum'][0] for shape in first['format']['anyOf']}, {'pong.py'})
        self.autonomy.undo(turn.undo)
        self.assertEqual(self.space.read('pong.py'), 'vitesse = 1\n')

    def test_a_claim_with_nothing_done_is_not_relayed(self):
        self.script({'action': 'lire', 'nom': 'idees.md'}, {'action': 'fini', 'message': 'Un fichier « idees.md » a été créé avec trois idées.'})
        answer, turn = self.ask('Dans ton espace, range tes fichiers')
        self.assertNotIn('a été créé', answer)
        self.assertIn('Je n\'ai rien changé dans mon espace', answer)
        self.assertEqual(self.space.files(), [])
        self.assertIsNone(turn.undo)
        self.assertEqual(self.autonomy.acts(), [])
        self.assertEqual(self.store.messages(self.conv)[-1]['content'], answer)

    def test_the_name_said_in_the_request_wins_over_a_misspelt_one(self):
        self.script(self.write('idees.md', '1. Réglisse'), self.FINI)
        self.ask('Dans ton espace, note une idée de nom pour un chat dans idees.md')
        self.assertEqual(self.chats()[0]['format']['properties']['nom']['enum'], ['idees.md'])      # imposé par le code
        self.script({'action': 'lire', 'nom': 'ides.md'}, {'action': 'modifier', 'nom': 'idee.md', 'ancien': 'Réglisse', 'nouveau': 'Caramel'},
                    self.FINI)
        answer, _turn = self.ask('Dans ton espace, remplace Réglisse par Caramel')
        self.assertEqual(self.space.read('idees.md'), '1. Caramel\n')
        self.assertIn('modifié idees.md', answer)

    def test_the_model_never_sees_its_past_replies(self):
        self.script(self.write('a.md', 'un'), self.FINI)
        self.ask('Dans ton espace, écris a.md')
        self.script(self.write('b.md', 'deux'), self.FINI)
        self.ask('Dans ton espace, écris b.md')
        first = [body for body in self.chats() if len(body['messages']) == 2]
        self.assertEqual([[m['role'] for m in body['messages']] for body in first], [['system', 'user'], ['system', 'user']])
        self.assertIn('a.md', first[1]['messages'][0]['content'])          # mais il voit l'état de son espace

    def test_an_unreadable_model_is_asked_twice_then_the_code_says_nothing_changed(self):
        self.script('je ne sais pas', '')
        answer, turn = self.ask('Dans ton espace, écris un poème dans poeme.md')
        self.assertEqual(len(self.chats()), 2)
        self.assertIn('Je n\'ai rien changé dans mon espace', answer)
        self.assertIsNone(turn.undo)

    def test_an_answer_cut_off_by_the_length_limit_is_kept_and_flagged(self):
        self.script('{"action": "ecrire", "nom": "long.py", "contenu": "print(1)\\nprint(2)\\nprint(')
        answer, _turn = self.ask('Dans ton espace, écris long.py')
        self.assertEqual(self.space.read('long.py'), 'print(1)\nprint(2)\nprint(\n')
        self.assertIn('sans doute incomplet', answer)
        self.assertEqual(len(self.chats()), 1)

    def test_a_model_stuck_on_the_same_lines_is_stopped_retried_then_trimmed(self):
        loop = 'import pygame\n' + 'pygame.draw.rect(ecran, BLANC, (0, 0, 10, 600))\npygame.draw.rect(ecran, BLANC, (700, 0, 10, 600))\n' * 40
        stuck = json.dumps(self.write('pong.py', loop))[:-9]             # coupé au milieu d'une ligne
        self.assertTrue(loop_in_stream(stuck))
        self.assertFalse(loop_in_stream(json.dumps(self.write('a.py', 'a = 1\nb = 2\nc = 3\n' + '\n' * 30))))
        self.assertEqual(trim_loop('x = 1\n' + 'print("encore une ligne")\n' * 9 + 'prin'), ('x = 1\nprint("encore une ligne")\n', True))
        self.fake.chunked = True
        self.script(stuck, self.write('pong.py', 'print("pong")'), self.FINI)
        answer, _turn = self.ask('Dans ton espace, écris pong.py')
        self.assertEqual(self.space.read('pong.py'), 'print("pong")\n')      # le second essai a été le bon
        self.assertEqual(self.chats()[1]['options']['temperature'], 0.7)
        self.assertNotIn('répéter', answer)
        self.fake.requests.clear()
        stuck = json.dumps(self.write('boucle.py', loop))[:-9]
        self.script(stuck, stuck)
        answer, _turn = self.ask('Dans ton espace, écris boucle.py')
        self.assertIn('Le modèle s\'est mis à répéter les mêmes lignes', answer)
        self.assertLessEqual(len(self.space.read('boucle.py').splitlines()), 4)       # « import », puis la paire une seule fois

    def test_it_stops_when_it_repeats_itself_or_after_a_fixed_number_of_actions(self):
        self.script(self.write('boucle.txt', 'tour'), self.write('boucle.txt', 'tour'), self.write('boucle.txt', 'jamais'))
        self.ask('Dans ton espace, écris boucle.txt')
        self.assertEqual(len(self.chats()), 2)
        self.assertEqual(self.space.read('boucle.txt'), 'tour\n')
        self.fake.requests.clear()
        self.script(*[self.write('boucle.txt', f'tour {n}') for n in range(40)])
        answer, _turn = self.ask('Dans ton espace, écris boucle.txt')
        self.assertEqual(len(self.chats()), 12)
        self.assertIn('Je me suis arrêté après 12 actions', answer)
        self.assertEqual(self.space.read('boucle.txt'), 'tour 11\n')

    def test_list_restore_delete_rename_and_clear_need_no_model(self):
        self.space.write('pong.py', 'un')
        self.space.write('pong.py', 'deux')
        answer, turn = self.ask('Montre ton espace')
        self.assertIn('- pong.py (5 octets', answer)
        answer, turn = self.ask('Restaure pong.py')
        self.assertIn('Restauré : « pong.py »', answer)
        self.assertEqual(self.space.read('pong.py'), 'un\n')
        answer, turn = self.ask('Dans ton espace, renomme pong.py en raquettes')
        self.assertIn('Renommé : « pong.py » → « raquettes.py ». Pour défaire', answer)
        answer, turn = self.ask('Supprime raquettes.py')
        self.assertIn('Supprimé : « raquettes.py »', answer)
        self.assertEqual(self.space.files(), [])
        self.autonomy.undo(turn.undo)
        self.assertEqual(self.space.read('raquettes.py'), 'un\n')
        answer, turn = self.ask('Vide ton espace')
        self.assertIn('Espace vidé : 1 fichier', answer)
        self.assertEqual(self.space.files(), [])
        self.autonomy.undo(turn.undo)
        self.assertEqual(self.space.read('raquettes.py'), 'un\n')
        self.assertEqual(self.chats(), [])

    def test_a_file_named_wrongly_gets_an_honest_answer_not_an_invented_one(self):
        self.space.write('pong_game.py', 'x = 1')
        self.space.write('index.html', '<p></p>')
        answer, turn = self.ask('Corrige pong.py : ajoute un commentaire en haut')
        self.assertEqual(answer, '« pong.py » n\'est pas dans mon espace, donc je n\'ai rien changé. Tu veux dire « pong_game.py » ? '
                                 'Redemande avec ce nom.')
        self.assertEqual(self.chats(), [])
        self.assertIsNone(turn.undo)

    def test_levels_never_and_ask_first(self):
        self.autonomy.set_level('espace', 'demander')
        self.fake.chunks = ['Voici comment faire.']
        answer, _turn = self.ask('Écris-moi un script Python qui trie des photos')
        self.assertEqual(answer, 'Voici comment faire.')              # la réponse habituelle : l'espace n'a pas été nommé
        self.assertEqual(self.space.files(), [])
        self.script(self.write('tri.py', 'print("tri")'), self.FINI)
        answer, _turn = self.ask('Dans ton espace, écris-moi un script Python qui trie des photos')
        self.assertEqual([item['nom'] for item in self.space.files()], ['tri.py'])
        self.autonomy.set_level('espace', 'jamais')
        before = len(self.chats())
        answer, _turn = self.ask('Dans ton espace, écris autre.py')
        self.assertIn('désactivé', answer)
        self.assertEqual(len(self.chats()), before)
        self.assertEqual([item['nom'] for item in self.space.files()], ['tri.py'])


class Settings_(unittest.TestCase):
    def test_the_space_is_never_inside_the_documents(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            (base / 'Documents').mkdir()
            common = dict(ollama_url='http://127.0.0.1:1', model=None, db_path=base / 'nexus.sqlite3', rules_path=base / 'r.json',
                          num_ctx=8192, library_root=base / 'Documents')
            self.assertIsNone(Settings(**common).open_workspace())
            self.assertIsNone(Settings(**common, workspace_root=base / 'Documents' / 'Espace').open_workspace())
            self.assertIsNone(Settings(**common, workspace_root=base).open_workspace())
            space = Settings(**common, workspace_root=base / 'Espace').open_workspace()
            self.assertEqual(space.root, (base / 'Espace').resolve())
            self.assertFalse((base / 'Espace').exists())


if __name__ == '__main__':
    unittest.main()
