"""Le bac à sable (nexus/bac.py) : ce que NEXUS écrit dans son espace est essayé sans pouvoir rien atteindre."""
from __future__ import annotations

from pathlib import Path
import shutil
import tempfile
import unittest

from nexus.bac import Sandbox, SandboxError, Trial, syntax, verify

REAL = Sandbox()
NEEDS_BWRAP = unittest.skipUnless(REAL.available() == '', 'bubblewrap ne fonctionne pas ici')


class Syntax(unittest.TestCase):
    """Ce qui se vérifie sans rien exécuter."""

    def test_python_is_read_but_never_run(self):
        marker = Path(tempfile.gettempdir()) / 'nexus-bac-ne-doit-pas-exister'
        marker.unlink(missing_ok=True)
        self.assertEqual(syntax('a.py', f'open({str(marker)!r}, "w").write("x")\n'), ('syntaxe', ''))
        self.assertFalse(marker.exists())
        checked, defect = syntax('a.py', 'def f(:\n    pass\n')
        self.assertEqual(checked, 'syntaxe')
        self.assertIn('erreur de syntaxe ligne 1', defect)

    def test_json_pages_and_scripts(self):
        self.assertEqual(syntax('a.json', '{"a": [1, 2]}'), ('JSON', ''))
        self.assertIn('ce n\'est pas du JSON valide (ligne 1, colonne 9', syntax('a.json', '{"a": 1,}')[1])
        self.assertEqual(syntax('a.html', '<html><body><p>Bonjour<br><img src="x"></body></html>')[1], '')
        self.assertIn('<script> n\'est pas refermée', syntax('a.html', '<html><body><script>let a = 1;</body></html>')[1])
        self.assertIn('ferme une balise qui n\'est pas ouverte', syntax('a.html', '<p>x</p></div>')[1])
        self.assertEqual(syntax('a.sh', 'if true; then\n  echo oui\nfi\n'), ('syntaxe', ''))
        self.assertNotEqual(syntax('a.sh', 'if true; then\n  echo oui\n')[1], '')
        self.assertEqual(syntax('notes.md', '# Idées'), ('', ''))
        self.assertEqual(syntax('tableau.csv', 'a;b'), ('', ''))

    @unittest.skipUnless(shutil.which('node') or shutil.which('nodejs'), 'Node.js absent')
    def test_javascript_inside_a_page_is_checked_when_node_is_there(self):
        checked, defect = syntax('a.html', '<html><body><script>let x = ;</script></body></html>')
        self.assertEqual(checked, 'balises et JavaScript')
        self.assertIn('JavaScript, ligne 1', defect)
        self.assertEqual(syntax('a.js', 'const a = 1;\n'), ('JavaScript', ''))


class NoSandbox(unittest.TestCase):
    def test_without_bubblewrap_nothing_is_ever_run(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / 'a.py').write_text('open("trace.txt", "w").write("x")\n', encoding='utf-8')
            box = Sandbox(bwrap='/nulle/part/bwrap')
            self.assertIn('bubblewrap n\'est pas installé', box.available())
            with self.assertRaises(SandboxError):
                box.trial(root, 'a.py')
            with self.assertRaises(SandboxError):
                box.launch(root, 'a.py')
            verdict = verify(box, root, 'a.py', (root / 'a.py').read_text(encoding='utf-8'))
            self.assertEqual((verdict.checked, verdict.defect), ('syntaxe', ''))
            self.assertIn('syntaxe vérifiée, non lancé (bubblewrap n\'est pas installé', verdict.sentence)
            self.assertFalse((root / 'trace.txt').exists())

    def test_sentences(self):
        self.assertEqual(Trial('a.py', 'tourne', seconds=6.2).sentence(), 'a.py a démarré et tourné 6 s sans erreur')
        self.assertIn('sudo apt install python3-pygame', Trial('a.py', 'manque', module='pygame').sentence())
        self.assertIn('je n\'ai pas pu l\'essayer', Trial('a.py', 'manque', module='truc').sentence())
        self.assertTrue(Trial('a.py', 'saisie').good)
        self.assertFalse(Trial('a.py', 'erreur', error='x').good)


@NEEDS_BWRAP
class Enclosed(unittest.TestCase):
    """Avec le vrai bubblewrap : ce que le programme essayé peut et ne peut pas faire."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / 'Espace'
        (self.root / '.historique').mkdir(parents=True)
        (self.root / '.historique' / 'journal.jsonl').write_text('secret', encoding='utf-8')
        self.box = Sandbox(seconds=3)

    def tearDown(self):
        self.tmp.cleanup()

    def run_code(self, code, name='essai.py'):
        (self.root / name).write_text(code, encoding='utf-8')
        return self.box.trial(self.root, name)

    def test_a_program_runs_and_its_output_comes_back(self):
        trial = self.run_code('print(sum(range(5)))\n')
        self.assertEqual((trial.state, trial.output.strip()), ('ok', '10'))
        self.assertIn('s\'est terminé sans erreur ; il affiche : 10', trial.sentence())

    def test_no_network_no_home_no_history(self):
        home = str(Path.home())
        trial = self.run_code(
            'import os, socket\n'
            'try:\n    socket.create_connection(("1.1.1.1", 443), timeout=2); print("RESEAU")\n'
            'except OSError: print("pas de réseau")\n'
            f'print("maison", os.path.exists({home!r}), os.path.exists("/home"), os.path.exists("/root"))\n'
            f'print("dehors", os.path.exists({str(self.root)!r}))\n'
            'print("ici", sorted(os.listdir(".")), os.getcwd())\n'
            'print("env", sorted(k for k in os.environ if k not in ("PATH","HOME","LANG","TMPDIR","PYTHONIOENCODING",'
            '"PYGAME_HIDE_SUPPORT_PROMPT","SDL_VIDEODRIVER","SDL_AUDIODRIVER","MPLBACKEND","PWD","LC_CTYPE")))\n')
        self.assertEqual(trial.state, 'ok', trial.output)
        self.assertIn('pas de réseau', trial.output)
        self.assertIn('maison False False False', trial.output)
        self.assertIn('dehors False', trial.output)
        self.assertIn("ici ['essai.py'] /travail", trial.output)          # ni l'historique, ni rien d'autre
        self.assertIn('env []', trial.output)                              # rien de l'environnement de NEXUS

    def test_it_works_on_a_copy_and_cannot_touch_the_system(self):
        (self.root / 'notes.md').write_text('à garder', encoding='utf-8')
        trial = self.run_code('import os\nos.remove("notes.md")\nopen("essai.py", "w").write("abîmé")\nopen("neuf.txt", "w").write("x")\n'
                              'try:\n    open("/usr/essai-nexus", "w")\nexcept OSError as e: print("système :", type(e).__name__)\n')
        self.assertEqual(trial.state, 'ok', trial.output)
        self.assertIn('système : OSError', trial.output)
        self.assertEqual((self.root / 'notes.md').read_text(encoding='utf-8'), 'à garder')
        self.assertTrue((self.root / 'essai.py').read_text(encoding='utf-8').startswith('import os'))
        self.assertFalse((self.root / 'neuf.txt').exists())

    def test_a_crash_gives_the_error_to_fix(self):
        trial = self.run_code('class R: pass\nr = R()\nprint(r.center_y)\n')
        self.assertEqual(trial.state, 'erreur')
        self.assertEqual(trial.error, "AttributeError: 'R' object has no attribute 'center_y'")
        self.assertIn('File "/travail/essai.py", line 3', trial.output)
        verdict = verify(self.box, self.root, 'essai.py', (self.root / 'essai.py').read_text(encoding='utf-8'))
        self.assertTrue(verdict.fixable)
        self.assertEqual(verdict.checked, 'lancé')
        self.assertIn('essai.py plante : AttributeError', verdict.sentence)

    def test_a_program_that_keeps_running_is_stopped_and_counted_as_started(self):
        trial = self.run_code('import time\nprint("départ", flush=True)\nwhile True:\n    time.sleep(0.1)\n')
        self.assertEqual(trial.state, 'tourne')
        self.assertIn('départ', trial.output)
        self.assertLess(trial.seconds, 8)
        self.assertTrue(trial.good)

    def test_waiting_for_the_keyboard_or_missing_a_library_is_not_a_bug_to_fix(self):
        self.assertEqual(self.run_code('nom = input("Ton nom ? ")\nprint(nom)\n').state, 'saisie')
        trial = self.run_code('import bibliotheque_qui_n_existe_pas\n')
        self.assertEqual((trial.state, trial.module), ('manque', 'bibliotheque_qui_n_existe_pas'))
        verdict = verify(self.box, self.root, 'essai.py', 'import bibliotheque_qui_n_existe_pas\n')
        self.assertFalse(verdict.fixable)                                   # le modèle n'y peut rien : on le dit, sans boucler

    def test_memory_and_written_size_are_bounded(self):
        trial = self.run_code('x = bytearray(3_000_000_000)\nprint("trop")\n')
        self.assertEqual(trial.state, 'erreur')
        self.assertIn('MemoryError', trial.output)
        trial = self.run_code('with open("gros.bin", "wb") as f:\n    f.write(b"x" * 20_000_000)\nprint("écrit")\n')
        self.assertEqual(trial.state, 'erreur')
        self.assertNotIn('écrit', trial.output)

    def test_only_known_kinds_and_files_of_the_space(self):
        (self.root / 'page.html').write_text('<p>x</p>', encoding='utf-8')
        with self.assertRaisesRegex(SandboxError, 'je ne sais pas lancer un fichier .html'):
            self.box.trial(self.root, 'page.html')
        with self.assertRaisesRegex(SandboxError, 'n\'est pas dans l\'espace'):
            self.box.trial(self.root, 'absent.py')
        with self.assertRaisesRegex(SandboxError, 'pas d\'écran|n\'est pas dans'):
            self.box.launch(self.root, 'absent.py')


if __name__ == '__main__':
    unittest.main()
