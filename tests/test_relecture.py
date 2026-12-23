"""La relecture (nexus/relecture.py) : le code ne juge que ce qui se mesure, et le dit."""
from __future__ import annotations

import unittest

from nexus.relecture import Review, Speller, repeated, report, request, review_layout, review_text, strip_repeats, without_repeats

FRENCH = set('''objet de fuite madame monsieur vous écris sujet constatée chez votre réponse surpris reste disposition pour tout
renseignement signalement fait jour résiliation demandée auprès bonjour tous plombier passe aujourd hui peut être pourriez
appeler sont prévenues repas pâtes soupe lundi mardi mercredi jeudi vendredi midi soir salade riz poisson résilie abonnement'''.split())


class FakeSpeller(Speller):
    """Un dictionnaire de quelques mots, sans hunspell."""

    def __init__(self):
        super().__init__(program='faux', dictionary='faux')
        self.asked: list[str] = []

    def available(self):
        return True

    def _run(self, words):
        self.asked = list(words)
        return [word for word in words if word.lower() not in FRENCH]


LETTER = ('Objet : Signalation de fuite\nMadame, Monsieur,\nJe vous écris au sujet de la fuite constatée chez Monsieur Dupont à '
          'Villeurbanne. La tonalitée de votre réponse surpris. Peut-être pourriez-vous appeler ? L\'URSSAF et la CAF sont '
          'prévenues. Signalement fait ce jour, [Prénom Nomme]. Résiliation demandée auprès de Freebox.')


class Spelling(unittest.TestCase):
    def test_unknown_words_without_names_acronyms_holes_or_the_users_own_words(self):
        speller = FakeSpeller()
        self.assertEqual(speller.unknown(LETTER), ['Signalation', 'tonalitée'])
        self.assertNotIn('dupont', speller.asked)             # une majuscule en milieu de phrase : un nom propre
        self.assertNotIn('urssaf', [word.lower() for word in speller.asked])
        self.assertNotIn('nomme', speller.asked)              # entre crochets : un trou à remplir
        self.assertIn('signalation', speller.asked)           # en début de phrase : vérifié en minuscules
        self.assertEqual(speller.unknown(LETTER, known=['Écris une signalation']), ['tonalitée'])
        self.assertEqual(speller.unknown('Rendez-vous aujourd\'hui, qu\'importe.', known=['rendez importe']), [])

    def test_no_dictionary_means_no_word_is_reported(self):
        speller = Speller(program='/nulle/part/hunspell', dictionary='fr_FR')
        self.assertFalse(speller.available())
        self.assertEqual(speller.unknown('Signalation tonalitée'), [])
        review = review_text('Signalation tonalitée.', None)
        self.assertTrue(review.clean)
        self.assertIn('pas de dictionnaire sur cette machine', report(review, review, 0))

    def test_the_real_dictionary_when_it_is_installed(self):
        speller = Speller()
        if not speller.available():
            self.skipTest('hunspell ou son dictionnaire français absent')
        self.assertEqual(speller.unknown(LETTER), ['Signalation', 'tonalitée'])


class Measured(unittest.TestCase):
    def test_repeated_sentences(self):
        text = ('Je reste à votre disposition pour tout renseignement. Autre phrase. '
                'Je reste à votre disposition pour tout renseignement.\n\nOui. Oui.')
        self.assertEqual(repeated(text), ['Je reste à votre disposition pour tout renseignement.'])
        self.assertEqual(without_repeats(text), 'Je reste à votre disposition pour tout renseignement. Autre phrase.\n\nOui. Oui.')
        self.assertEqual(repeated('Une phrase. Une autre phrase assez longue pour compter ici.'), [])

    def test_a_review_names_each_defect_and_weighs_it(self):
        text = LETTER + ' Je reste à votre disposition pour tout renseignement.' * 2
        review = review_text(text, FakeSpeller(), cut=True)
        self.assertEqual(len(review.defects), 3)
        self.assertIn('coupée', review.defects[0])
        self.assertIn('1 phrase est répétée mot pour mot', review.defects[1])
        self.assertIn('mots inconnus du dictionnaire français : « Signalation », « tonalitée »', review.defects[2])
        self.assertEqual(review.weight, 3 + 2 + 2)
        self.assertIn('- la réponse a été coupée', request(review))
        self.assertIn('Réécris toute ta réponse', request(review))
        self.assertTrue(review_text('Bonjour à tous.', FakeSpeller()).clean)

    def test_a_planning_with_the_same_meals_every_day(self):
        days = 'lundi mardi mercredi jeudi vendredi'.split()
        same = {'titre': 'Repas', 'blocs': [{'genre': 'tableau', 'lignes': [['Jour', 'Midi', 'Soir']] + [[d, 'Pâtes', 'Soupe'] for d in days]}]}
        self.assertIn('5 lignes du tableau ont exactement le même contenu', review_layout('planning', same, None).defects[0])
        wordy = {'titre': 'Ménage', 'blocs': [{'genre': 'tableau', 'lignes': [['Jour', 'Matin']] + [
            [d, 'Nettoyage des chambres et de la salle de bains'] for d in days]}]}
        self.assertEqual(review_layout('planning', wordy, None).labels, ['5 lignes du tableau identiques'])     # pas « phrase répétée » en plus
        varied = {'titre': 'Repas', 'blocs': [{'genre': 'tableau', 'lignes': [['Jour', 'Midi', 'Soir']] + [
            [d, meal, 'Soupe'] for d, meal in zip(days, ['Pâtes', 'Riz', 'Salade', 'Poisson', 'Pâtes'])]}]}
        self.assertTrue(review_layout('planning', varied, FakeSpeller()).clean)
        holes = {'titre': 'Repas', 'blocs': [{'genre': 'tableau', 'lignes': [['Jour', 'Midi', 'Soir']] + [[d, '', d] for d in days]}]}
        self.assertIn('5 cases du tableau sur 10 sont vides', review_layout('planning', holes, None).defects[0])

    def test_a_letter_of_two_words_is_not_a_letter(self):
        short = {'titre': 'x', 'blocs': [{'genre': 'texte', 'texte': 'Madame, Monsieur,'}, {'genre': 'texte', 'texte': 'Je résilie.'}]}
        self.assertIn('la lettre ne fait que 2 mots', review_layout('lettre', short, None).defects[0])

    def test_what_the_person_is_told(self):
        clean, bad = Review(spelling=True), review_text(LETTER, FakeSpeller())
        self.assertEqual(report(clean, clean, 0), 'Relu par le code (répétitions, orthographe) : aucun défaut mesurable. Le fond n\'est '
                                                  'pas jugé.')
        short = review_text('Un mot pour les voisins : [Fête]', None, min_words=12)
        self.assertEqual(short.labels, ['un texte de 6 mots seulement'])
        self.assertEqual(report(bad, clean, 1), 'Relu par le code (répétitions, orthographe) : 1 défaut constaté, corrigé en 1 réécriture.')
        self.assertEqual(report(bad, bad, 2), 'Relu par le code (répétitions, orthographe) : après 2 réécritures, il reste des mots que le '
                                              'dictionnaire ne connaît pas (Signalation, tonalitée). À vérifier avant de t\'en servir.')
        looping = review_text('Je reste à votre disposition pour tout renseignement. ' * 2, None, cut=True)
        self.assertEqual(report(looping, looping, 0), 'Relu par le code (répétitions ; pas de dictionnaire sur cette machine pour '
                         'l\'orthographe) : il reste une réponse coupée avant la fin ; 1 phrase répétée mot pour mot. À vérifier avant de t\'en servir.')

    def test_the_code_removes_sentences_already_written_above(self):
        same = 'En cas de coupure, il faut savoir comment agir vite.'
        data = {'titre': 'Coupure', 'blocs': [{'genre': 'titre', 'texte': 'Avant'}, {'genre': 'texte', 'texte': f'{same} Prépare une lampe.'},
                                              {'genre': 'texte', 'texte': same}, {'genre': 'texte', 'texte': f'{same} Coupe le disjoncteur.'}]}
        self.assertEqual(strip_repeats(data), 2)
        self.assertEqual([block['texte'] for block in data['blocs']], ['Avant', f'{same} Prépare une lampe.', 'Coupe le disjoncteur.'])
        self.assertEqual(strip_repeats(data), 0)


if __name__ == '__main__':
    unittest.main()
