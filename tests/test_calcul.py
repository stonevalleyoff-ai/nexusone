"""La calculatrice : ce que NEXUS comprend d'une phrase, et ce que le code en fait sans modèle."""
import unittest

from nexus.calcul import CalculError, Calculator, check, french, parse, reply, words_to_number
from nexus.router import word_problem


class Sentences(unittest.TestCase):
    def test_an_operation_is_understood(self):
        for question in ('17 % de 2480', 'combien font 12 fois 34 ?', '72 °F en °C', '3 m³ en litres', 'racine carrée de 144'):
            self.assertIsNotNone(parse(question), question)

    def test_other_sentences_are_left_alone(self):
        for question in ('quelle heure est-il ?', 'ajoute 2 lignes à courses.txt', 'il y a 3 pommes', 'Rappelle-moi à 9 h de payer 30 €',
                         'raconte-moi une histoire', ''):
            self.assertIsNone(parse(question), question)
            self.assertIsNone(reply(Calculator(run=lambda argv: self.fail('rien à calculer')), question), question)

    def test_numbers_in_words_and_french_writing(self):
        self.assertEqual(words_to_number(['quatre', 'vingt', 'douze']), 92)
        self.assertEqual(words_to_number(['deux', 'mille', 'cinq', 'cents']), 2500)
        self.assertEqual(french('421.6'), '421,6')

    def test_only_a_calculation_reaches_the_program(self):
        self.assertTrue(check('(17/100) * 2480'))
        for nasty in ('load("x")', '1; 2', '$(id)', 'export(a, b)', "plot(x)"):
            with self.assertRaises(CalculError, msg=nasty):
                check(nasty)

    def test_a_word_problem_is_recognised(self):
        self.assertTrue(word_problem('Un radiateur de 1500 W tourne 4 heures par jour, combien consomme-t-il en 30 jours ?'))
        self.assertTrue(word_problem("J'ai 3 boîtes de 12 œufs, j'en casse 5, combien en reste-t-il ?"))
        for question in ('Combien de fichiers dans rapport 2024 et 2025 ?', 'Rappelle-moi à 9 h de payer 30 €', 'Bonjour'):
            self.assertFalse(word_problem(question), question)


class Answers(unittest.TestCase):
    def test_the_program_gets_one_argument_and_its_number_is_read(self):
        calls = []

        def run(argv):
            calls.append(argv)
            return 0, '421.6\n'
        self.assertEqual(reply(Calculator(run=run), '17 % de 2480'), '17 % de 2480 = 421,6.')
        self.assertEqual(calls[0][0], 'qalc')
        self.assertIn('-nocurrencies', calls[0])               # jamais d'aller chercher des taux de change

    def test_an_answer_that_is_not_a_number_is_refused(self):
        self.assertIn('Je ne peux pas calculer', reply(Calculator(run=lambda argv: (0, 'undefined')), '10 / 0'))

    def test_a_temperature_is_converted_by_the_code(self):
        calculator = Calculator(run=lambda argv: self.fail('inutile'))
        self.assertEqual(reply(calculator, '72 °F en °C'), '72 °F = 22,22 °C.')
        self.assertIn('zéro absolu', reply(calculator, '-400 °C en K'))

    @unittest.skipUnless(Calculator().available(), 'Qalculate! absent')
    def test_with_the_real_program(self):
        for question, expected in (('17 % de 2480', '17 % de 2480 = 421,6.'), ('3 m³ en litres', '3 m³ = 3000 L.'), ('12 pouces en cm', '12 pouces = 30,48 cm.'),
                                   ('2 volts fois 3 ampères', '2 V × 3 A = 6 W.'), ('1200 € moins 15 %', '1200 - 15 % = 1020 €.')):
            self.assertEqual(reply(Calculator(), question).replace('\u202f', ''), expected)
        self.assertIn('ne se mesure pas', reply(Calculator(), '5 kg en mètres'))


if __name__ == '__main__':
    unittest.main()
