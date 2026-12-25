"""Le jeu d'essai du choix d'outil : cohérent avec les outils de NEXUS, et notation correcte."""
import unittest

from nexus import evaluation
from nexus.tools import TOOLS


class JeuOutilsTest(unittest.TestCase):
    def test_jeu_coherent(self):
        jeu = evaluation.load_set()
        noms = {t.name for t in TOOLS}
        self.assertGreaterEqual(len(jeu), 300)
        self.assertEqual(len({q['question'] for q in jeu}), len(jeu), 'question en double')
        for q in jeu:
            self.assertTrue(set(q['outils']) <= noms, q)
            self.assertTrue(q['question'].strip() and q['theme'])
        # Assez de questions sans outil, pièges compris, pour mesurer l'excès de zèle.
        self.assertGreaterEqual(sum(1 for q in jeu if not q['outils']), 60)

    def test_notation(self):
        self.assertTrue(evaluation.correct([], []))
        self.assertFalse(evaluation.correct([], ['stockage']))
        self.assertTrue(evaluation.correct(['etat_reseau', 'materiel'], ['materiel', 'stockage']))
        self.assertFalse(evaluation.correct(['agenda'], []))

    def test_aiguillage_puis_modele(self):
        class Faux:
            def show(self, model):
                return type('I', (), {'chat': True, 'tools': True})()

            def load(self, model, **_options):
                pass

            def chat_stream(self, info, messages, **kw):
                yield evaluation.ToolCalls([{'function': {'name': 'agenda'}}])

        jeu = [{'question': 'Il reste combien de place sur le disque ?', 'outils': ['stockage'], 'theme': 'stockage'},
               {'question': "J'ai pensé à quoi pour ce week-end ?", 'outils': ['agenda'], 'theme': 'agenda'},
               {'question': 'Bonjour, ça va ?', 'outils': [], 'theme': 'aucun'},
               {'question': 'Raconte-moi une blague', 'outils': [], 'theme': 'aucun'}]
        run = evaluation.run_set(jeu, Faux(), 'faux', [])
        s = evaluation.summary(run)
        # Disque : l'aiguillage choisit stockage ; week-end : pas de mot-clé, le modèle choisit agenda ;
        # bonjour : l'aiguillage ne fait rien, le (faux) modèle consulte à tort l'agenda ;
        # blague : « aucun outil » est une décision ferme, le modèle n'en a même pas le choix.
        self.assertEqual([r['nexus'] for r in run['lignes']], [['stockage'], ['agenda'], ['agenda'], []])
        self.assertAlmostEqual(s['nexus']['bons'], 3 / 4, places=3)
        self.assertEqual(s['nexus']['sans_outil'], 0.5)
        self.assertIn('Erreurs (1)', evaluation.report(run))


if __name__ == '__main__':
    unittest.main()
