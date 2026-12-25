"""Gabarits : des PDF mis en page (nexus/gabarits.py). Toutes les données sont inventées."""
from __future__ import annotations

from datetime import date
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest import mock

from nexus.assistant import Assistant, ToolUse, Turn
from nexus.atelier import Atelier, AtelierError
from nexus.autonomy import Autonomy
from nexus.gabarits import (CHOICES, DEFAULT_CLOSING, DEFAULT_GREETING, FOLDER, RECIPIENT_HOLE, SENDER_HOLE, STYLES, TEMPLATES,
                            Layout, address_in, catalogue, clean, command, loads_cut, data_from_choice, data_from_text, from_file, guess_template, holes,
                            no_invented_figures, parse, read_text)
from nexus.memory import Store
from nexus.ollama import OllamaClient
from nexus.tools import Env, Toolbox
from tests.fake_ollama import FakeOllama

TODAY = date(2026, 12, 23)


def real_typst() -> Path | None:
    for candidate in (os.environ.get('NEXUS_TYPST'), Path.home() / '.local/share/nexus/outils/typst/typst',
                      '/opt/nexus/outils/typst/typst', shutil.which('typst')):
        if candidate and Path(candidate).is_file() and os.access(candidate, os.X_OK):
            return Path(candidate)
    return None


def pdf_text(path: Path | str) -> str:
    return subprocess.run(['pdftotext', '-layout', str(path), '-'], capture_output=True, text=True, check=True).stdout


class Understanding(unittest.TestCase):
    def test_a_text_file_to_lay_out_needs_no_model(self):
        cases = {
            'Mets en page courses.txt en liste orange': ('liste', 'orange', 'courses.txt'),
            'Mets-moi au propre notes.md': ('', '', 'notes.md'),
            'Transforme lettre.txt en PDF': ('', '', 'lettre.txt'),
            'Fais un PDF de planning repas.txt en vert': ('', 'vert', 'planning repas.txt'),
            'Fais une affiche à partir de fête.txt': ('affiche', '', 'fête.txt'),
            'Peux-tu convertir menu.txt en pdf, en tableau violet ?': ('planning', 'violet', 'menu.txt'),
        }
        for question, (template, style, source) in cases.items():
            layout = parse(question)
            self.assertIsNotNone(layout, question)
            self.assertEqual((layout.template, layout.style, layout.source), (template, style, source), question)
            self.assertEqual(layout.subject, '')

    def test_a_content_to_write_names_its_template_and_its_colour(self):
        cases = {
            'Fais-moi une lettre de résiliation pour ma salle de sport en PDF':
                ('lettre', '', 'une lettre de résiliation pour ma salle de sport'),
            'Prépare une affiche pour le vide-grenier du 14 juin': ('affiche', '', 'une affiche pour le vide-grenier du 14 juin'),
            'Fais un planning des repas de la semaine en PDF, en vert': ('planning', 'vert', 'un planning des repas de la semaine'),
            'Crée un PDF avec la liste du matériel pour le camping': ('liste', '', 'la liste du matériel pour le camping'),
            'Rédige un compte rendu de la réunion, bien mis en page, en bleu': ('document', 'bleu', 'un compte rendu de la réunion'),
            'Peux-tu me faire une liste de courses à imprimer ?': ('liste', '', 'une liste de courses'),
            'Fais-moi un PDF sur les gestes de premiers secours': ('document', '', 'les gestes de premiers secours'),
        }
        for question, expected in cases.items():
            layout = parse(question)
            self.assertIsNotNone(layout, question)
            self.assertEqual((layout.template, layout.style, layout.subject), expected, question)
            self.assertEqual(layout.source, '')

    def test_other_requests_are_left_alone(self):
        for question in ('Fais une liste de courses', 'Fusionne a.pdf et b.pdf', 'Crée un PDF avec les pages 2 à 4 de bail.pdf',
                         'Comment faire un PDF ?', 'Rédige une lettre de résiliation dans un fichier',
                         'Ajoute du lait à la liste de courses', 'Écris un mail à Paul', 'Résume bail.pdf',
                         'Prépare le planning de la semaine', 'Mets en page', 'Quel gabarit pour une lettre ?',
                         'Fais un PDF', 'Extrais les pages 3 à 7 de bail.pdf'):
            self.assertIsNone(parse(question), question)

    def test_the_catalogue_lists_every_template_and_style(self):
        text = catalogue()
        for name in (*TEMPLATES, *STYLES):
            self.assertIn(name, text)
        for name in TEMPLATES:
            self.assertTrue((FOLDER / f'{name}.typ').is_file(), name)
            self.assertIn(name, CHOICES)


class FromText(unittest.TestCase):
    def test_titles_points_tables_and_paragraphs(self):
        content = read_text('# Courses\n\n## Frais\n- Lait\n* Beurre\n[ ] Œufs\n\nUn mot\nsur deux lignes.\n\n'
                            'Jour | Midi\n--- | ---\nLundi | Riz\n', 'fichier')
        self.assertEqual(content['titre'], 'Courses')
        self.assertEqual(content['blocs'], [
            {'genre': 'titre', 'texte': 'Frais'}, {'genre': 'points', 'points': ['Lait', 'Beurre', 'Œufs']},
            {'genre': 'texte', 'texte': 'Un mot sur deux lignes.'},
            {'genre': 'tableau', 'lignes': [['Jour', 'Midi'], ['Lundi', 'Riz']]}])

    def test_the_file_name_is_the_title_when_none_is_written(self):
        self.assertEqual(read_text('- Lait\n', 'courses')['titre'], 'courses')
        self.assertEqual(read_text('a | b seulement\n')['blocs'], [{'genre': 'texte', 'texte': 'a | b seulement'}])

    def test_the_template_follows_the_content(self):
        self.assertEqual(guess_template(read_text('- a\n- b\n')), 'liste')
        self.assertEqual(guess_template(read_text('Jour | Midi\nLundi | Riz\n')), 'planning')
        self.assertEqual(guess_template(read_text('Un texte.\n\n- a\n')), 'document')
        self.assertEqual(guess_template(read_text('Objet : résiliation\n\nMadame,\n')), 'lettre')

    def test_a_letter_takes_its_headers_and_the_saved_sender(self):
        text = ('À : Salle Tonic Forme ; 3 avenue du Lac ; 74000 Annecy\nObjet : Résiliation\n\nMadame, Monsieur,\n\n'
                'Je résilie mon abonnement.\n')
        template, data = data_from_text(text, Layout(), name='lettre.txt', today=TODAY,
                                        sender=['Camille Martin', '12 rue des Lilas', '74000 Annecy'])
        self.assertEqual(template, 'lettre')
        self.assertEqual(data['style'], 'sobre')
        self.assertEqual(data['meta']['destinataire'], ['Salle Tonic Forme', '3 avenue du Lac', '74000 Annecy'])
        self.assertEqual(data['meta']['expediteur'][0], 'Camille Martin')
        self.assertEqual(data['meta']['lieu_date'], 'Annecy, le 23 décembre 2026')
        self.assertEqual(data['meta']['signature'], 'Camille Martin')
        self.assertEqual([b['texte'] for b in data['blocs']], ['Madame, Monsieur,', 'Je résilie mon abonnement.'])
        self.assertEqual(holes(data), [])

    def test_without_sender_the_letter_says_what_is_left_to_fill(self):
        _template, data = data_from_text('Objet : x\n\nBonjour [Nom],\n', Layout(), name='l.txt', sender=[], today=TODAY)
        self.assertEqual(data['meta']['expediteur'], [SENDER_HOLE])
        self.assertEqual(data['meta']['destinataire'], [RECIPIENT_HOLE])
        self.assertEqual(holes(data), ['tes coordonnées', 'le destinataire', 'les passages entre crochets'])
        self.assertEqual(data['meta']['lieu_date'], 'le 23 décembre 2026')

    def test_an_empty_or_huge_file_is_refused(self):
        with self.assertRaisesRegex(AtelierError, 'vide'):
            data_from_text('\n\n', Layout(), name='vide.txt', sender=[], today=TODAY)
        with self.assertRaisesRegex(AtelierError, 'trop long'):
            data_from_text('mot ' * 80_000, Layout(), name='gros.txt', sender=[], today=TODAY)

    def test_control_characters_and_markdown_leftovers_are_removed(self):
        self.assertEqual(clean('**Gras** et `code`\x00\x1b[31m\u202e', 80), 'Gras et code [31m')
        self.assertEqual(clean('## Titre', 80), 'Titre')
        self.assertEqual(clean({'a': 1}, 80), '')
        self.assertEqual(len(clean('x' * 500, 120)), 120)


class FromModel(unittest.TestCase):
    QUESTION = 'Fais une lettre de résiliation pour Tonic Forme, 3 avenue du Lac, 74000 Annecy, en PDF'

    def data(self, template, raw, question=None, **layout):
        return data_from_choice(template, raw, Layout(template=template, **layout), question or self.QUESTION,
                                sender=[], today=TODAY)

    def test_an_address_is_kept_only_if_it_is_written_in_the_request(self):
        raw = {'objet': 'Résiliation', 'destinataire': ['Tonic Forme', '18 rue Inventée', '75001 Paris'],
               'paragraphes': ['Madame, Monsieur,', 'Je résilie. Cordialement,']}
        # L'adresse écrite dans la demande est lue par le code, quoi qu'ait répondu le modèle.
        self.assertEqual(self.data('lettre', raw)['meta']['destinataire'], ['Tonic Forme', '3 avenue du Lac', '74000 Annecy'])
        self.assertEqual(address_in('une lettre pour la mairie, 1 place de la République, 69001 Lyon en PDF'),
                         ['1 place de la République', '69001 Lyon'])
        self.assertEqual(address_in('une lettre à mon propriétaire pour une fuite au 3e étage'), [])
        other = 'Fais une lettre pour la salle Tonic Forme en PDF'
        self.assertEqual(self.data('lettre', raw, other)['meta']['destinataire'], ['Tonic Forme'])
        raw['destinataire'] = ['Service Client', '1 place Imaginaire']
        self.assertEqual(self.data('lettre', raw, other)['meta']['destinataire'], [RECIPIENT_HOLE])

    def test_a_letter_always_opens_with_a_greeting_and_ends_politely(self):
        raw = {'objet': 'Fuite', 'destinataire': [], 'paragraphes': ['Je signale une fuite.']}
        self.assertEqual([b['texte'] for b in self.data('lettre', raw)['blocs']],
                         [DEFAULT_GREETING, 'Je signale une fuite.', DEFAULT_CLOSING])
        raw['paragraphes'] = ['Cher voisin,', 'Je signale une fuite.', 'Bien cordialement,']
        self.assertEqual(len(self.data('lettre', raw)['blocs']), 3)

    def test_a_date_or_a_number_the_request_does_not_contain_becomes_brackets(self):
        raw = {'objet': 'Résiliation au 1er avril 2025', 'destinataire': [],
               'paragraphes': ['Effet au 1er avril 2025, contrat 998877, au 3 avenue du Lac, 74000 Annecy.']}
        data = self.data('lettre', raw)
        self.assertEqual(data['meta']['objet'], 'Résiliation au [date]')
        self.assertEqual(data['blocs'][1]['texte'], 'Effet au [date], contrat [à préciser], au 3 avenue du Lac, 74000 Annecy.')
        self.assertIn('les passages entre crochets', holes(data))
        self.assertEqual(no_invented_figures('le 14 juin à 9h', 'vide-grenier du 14 juin'), 'le 14 juin à 9h')

    def test_a_list_never_holds_the_same_item_twice(self):
        raw = {'titre': 'Camping', 'groupes': [{'titre': 'Nuit', 'points': ['Tente', 'Duvet']},
                                              {'titre': 'Encore', 'points': ['tente', 'Duvet']},
                                              {'titre': 'Cuisine', 'points': ['Réchaud', '- Tente', '']}]}
        self.assertEqual(self.data('liste', raw)['blocs'], [
            {'genre': 'titre', 'texte': 'Nuit'}, {'genre': 'points', 'points': ['Tente', 'Duvet']},
            {'genre': 'titre', 'texte': 'Cuisine'}, {'genre': 'points', 'points': ['Réchaud']}])

    def test_a_planning_is_a_rectangle(self):
        raw = {'titre': 'Repas', 'colonnes': ['Jour', 'Midi', 'Soir'], 'lignes': [['Lundi', 'Riz'], ['Mardi', 'a', 'b', 'c']]}
        data = self.data('planning', raw, style='vert')
        self.assertEqual(data['blocs'], [{'genre': 'tableau', 'lignes': [['Jour', 'Midi', 'Soir'], ['Lundi', 'Riz', ''],
                                                                        ['Mardi', 'a', 'b']]}])
        self.assertEqual(data['style'], 'vert')
        self.assertIsNone(self.data('planning', {'titre': 'Repas', 'colonnes': ['Jour'], 'lignes': []}))

    def test_a_poster_title_copied_from_the_instructions_is_replaced(self):
        question = 'Prépare une affiche pour le vide-grenier de la rue des Lilas, dimanche 14 juin'
        raw = {'titre': '1 à 4 mots', 'accroche': 'Dimanche 14 juin', 'points': ['Dimanche 14 juin', 'Buvette'], 'pied': '[contact]'}
        data = data_from_choice('affiche', raw, Layout(template='affiche', subject='une affiche pour le vide-grenier de la '
                                                       'rue des Lilas, dimanche 14 juin'), question, sender=[], today=TODAY)
        self.assertEqual(data['titre'], 'Vide-grenier de la rue')
        self.assertEqual(data['blocs'], [{'genre': 'titre', 'texte': 'Dimanche 14 juin'}, {'genre': 'points', 'points': ['Buvette']}])
        self.assertEqual(data['pied'], '')
        raw['titre'] = 'Vide-grenier'
        self.assertEqual(data_from_choice('affiche', raw, Layout(template='affiche'), question, sender=[], today=TODAY)['titre'],
                         'Vide-grenier')

    def test_an_answer_cut_off_by_the_length_limit_keeps_what_was_complete(self):
        cut = ('{"titre": "Camping", "groupes": [{"titre": "Nuit", "points": ["Tente", "Duvet \\"chaud\\"", "Lampe"]}, '
               '{"titre": "Cuisine", "points": ["Réchaud", "Gamelle", "Briq')
        self.assertEqual(loads_cut(cut), {'titre': 'Camping', 'groupes': [{'titre': 'Nuit', 'points': ['Tente', 'Duvet "chaud"', 'Lampe']},
                                                                           {'titre': 'Cuisine', 'points': ['Réchaud', 'Gamelle']}]})
        self.assertEqual(len(self.data('liste', cut)['blocs']), 4)
        self.assertIsNone(loads_cut('pas du json'))
        self.assertIsNone(self.data('liste', '{"titre": "Camping", "groupes": [{"titre": "Nu'))

    def test_what_does_not_hold_is_refused(self):
        for raw in ('pas du json', '[]', {}, {'titre': 'x', 'sections': []}, {'titre': '', 'sections': [{'titre': 'a'}]},
                    {'titre': 'x', 'sections': 'oui'}, {'titre': 'x', 'sections': [{'paragraphes': [3, None]}]}):
            self.assertIsNone(self.data('document', raw), raw)
        self.assertIsNone(self.data('inconnu', {'titre': 'x'}))
        good = self.data('document', json.dumps({'titre': 'Gestes', 'sections': [{'titre': '1. Avant', 'paragraphes': ['**Coupe** le gaz.'],
                                                                               'points': ['# un', 'deux']}]}))
        self.assertEqual(good['blocs'], [{'genre': 'titre', 'texte': 'Avant'}, {'genre': 'texte', 'texte': 'Coupe le gaz.'},
                                         {'genre': 'points', 'points': ['un', 'deux']}])


class FakeTypst:
    """Tient lieu de Typst : note l'appel et écrit un PDF de deux pages."""
    def __init__(self):
        self.calls = []
        self.code = 0

    def __call__(self, argv):
        self.calls.append(argv)
        if self.code:
            return self.code, 'error: unexpected thing\n  ┌─ lettre.typ:3:1'
        work = Path(argv[-1]).parent
        self.data = json.loads((work / 'donnees.json').read_text(encoding='utf-8'))
        self.files = sorted(p.name for p in work.iterdir())
        Path(argv[-1]).write_bytes(b'%PDF-1.7\n1 0 obj << /Type /Pages /Count 2 /Kids [] >> endobj\n%%EOF\n')
        return 0, ''


class Gesture(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.docs = base / 'Documents'
        self.docs.mkdir()
        (self.docs / 'courses.txt').write_text('# Courses\n- Lait\n- Pain\n', encoding='utf-8')
        self.typst = FakeTypst()
        self.atelier = Atelier(self.docs, base / 'donnees', run=self.typst)

    def tearDown(self):
        self.tmp.cleanup()

    def test_the_pdf_is_a_new_file_and_the_text_is_untouched(self):
        gesture, detail, what = self.atelier.plan(from_file(self.atelier, parse('Mets en page courses.txt en orange'), TODAY))
        self.assertEqual(gesture, 'pdf')
        self.assertEqual(what, 'Créer « Courses.pdf », mis en page en liste (style orange), à partir de « courses.txt »')
        self.assertFalse((self.docs / 'Courses.pdf').exists())
        done, summary = self.atelier.do(gesture, detail)
        self.assertEqual(summary, 'Créé : « Courses.pdf » (2 pages, gabarit liste, style orange)')
        self.assertEqual((self.docs / 'courses.txt').read_text(encoding='utf-8'), '# Courses\n- Lait\n- Pain\n')
        self.assertNotIn('donnees', done)                       # le journal garde le geste, pas le texte
        self.assertEqual(self.typst.files, ['commun.typ', 'donnees.json', 'liste.typ'])
        argv = self.typst.calls[0]
        self.assertEqual(argv[1:3], ['compile', '--root'])
        self.assertEqual(Path(argv[3]), Path(argv[-1]).parent)   # le gabarit ne lit que son dossier provisoire
        self.assertEqual([p.name for p in self.docs.iterdir() if p.name.startswith('.')], [])
        again, _ = self.atelier.do(gesture, detail)
        self.assertEqual(Path(again['cible']).name, 'Courses (2).pdf')
        self.assertIn('Retiré : « Courses (2).pdf »', self.atelier.undo('pdf', again))
        self.assertTrue((self.docs / 'Courses.pdf').exists())

    def test_a_failure_leaves_nothing_behind(self):
        gesture, detail, _ = self.atelier.plan(from_file(self.atelier, parse('Mets en page courses.txt'), TODAY))
        self.typst.code = 1
        with self.assertRaisesRegex(AtelierError, 'la mise en page a échoué : error: unexpected thing'):
            self.atelier.do(gesture, detail)
        self.assertEqual(sorted(p.name for p in self.docs.iterdir()), ['courses.txt'])

    def test_unknown_template_style_or_file_is_refused(self):
        with self.assertRaises(AtelierError):
            command('carte', {'style': 'bleu'})
        with self.assertRaises(AtelierError):
            command('lettre', {'style': 'rose'})
        with self.assertRaises(AtelierError):
            from_file(self.atelier, Layout(source='absent.txt'), TODAY)
        with self.assertRaisesRegex(AtelierError, 'gabarit ou style inconnu'):
            self.atelier.do('pdf', {'operation': 'composer', 'gabarit': '../etc', 'donnees': {'style': 'bleu'},
                                    'cible': str(self.docs / 'x.pdf')})
        with self.assertRaisesRegex(AtelierError, 'hors des dossiers'):
            self.atelier.do('pdf', {'operation': 'composer', 'gabarit': 'liste', 'donnees': {'style': 'bleu'},
                                    'cible': str(self.docs.parent / 'ailleurs.pdf')})

    def test_without_typst_the_request_says_how_to_install_it(self):
        atelier = Atelier(self.docs, self.docs.parent / 'vide')
        with mock.patch.dict(os.environ, {'PATH': '', 'NEXUS_TYPST': ''}), \
                mock.patch('nexus.gabarits.TYPST_SYSTEM', self.docs / 'absent'):
            self.assertIsNone(atelier.typst())
            with self.assertRaisesRegex(AtelierError, 'nexus atelier installer'):
                atelier.plan(from_file(atelier, parse('Mets en page courses.txt'), TODAY))
            self.assertFalse(next(t for t in atelier.tools() if t['nom'] == 'Typst')['present'])

    def test_the_sender_is_a_private_file_of_a_few_lines(self):
        self.assertEqual(self.atelier.sender(), [])
        self.assertEqual(self.atelier.set_sender(['Camille   Martin', '', '12 rue des Lilas', '74000 Annecy']),
                         ['Camille Martin', '12 rue des Lilas', '74000 Annecy'])
        self.assertEqual(self.atelier.sender_file().stat().st_mode & 0o777, 0o600)
        self.atelier.sender_file().write_text('# commentaire\nCamille Martin\n', encoding='utf-8')
        self.assertEqual(self.atelier.sender(), ['Camille Martin'])


class InConversation(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.docs = base / 'Documents'
        self.docs.mkdir()
        (self.docs / 'courses.txt').write_text('- Lait\n- Pain\n', encoding='utf-8')
        self.typst = FakeTypst()
        self.autonomy = Autonomy(':memory:', None)
        self.autonomy.atelier = Atelier(self.docs, base / 'donnees', run=self.typst)
        self.fake = FakeOllama().__enter__()
        self.fake.capabilities['llama3.2:1b'] = ['completion', 'tools']
        self.store = Store(':memory:')
        self.assistant = Assistant(OllamaClient(self.fake.url), self.store, num_ctx=32768,
                                   toolbox=Toolbox(Env(autonomy=self.autonomy)))
        self.conv = self.store.new_conversation()
        self.assistant.speller = None           # le dictionnaire de la machine ne décide pas des essais

    def tearDown(self):
        self.store.close()
        self.autonomy.close()
        self.fake.__exit__(None, None, None)
        self.tmp.cleanup()

    def ask(self, question):
        turn = Turn()
        items = list(self.assistant.reply(self.conv, 'llama3.2:1b', question, 'ctx', turn=turn))
        return ''.join(i for i in items if not isinstance(i, ToolUse)), turn

    def chats(self):
        return [body for path, body in self.fake.requests if path == '/api/chat']

    def test_a_text_file_is_laid_out_without_any_model(self):
        answer, turn = self.ask('Mets en page courses.txt en liste orange')
        self.assertIn('Créé : « courses.pdf » (2 pages, gabarit liste, style orange)', answer)
        self.assertEqual(self.chats(), [])
        self.assertEqual(turn.files, [str(self.docs / 'courses.pdf')])
        self.assertIsNotNone(turn.undo)
        self.assertIn('Retiré', self.autonomy.undo(turn.undo))
        self.assertFalse((self.docs / 'courses.pdf').exists())

    def test_the_model_writes_the_content_and_the_code_does_the_rest(self):
        self.fake.json_reply = {'objet': 'Résiliation de mon abonnement', 'destinataire': ['Tonic Forme', '9 rue Inventée'],
                                'paragraphes': ['Madame, Monsieur,', 'Je résilie mon abonnement au 1er avril 2025.']}
        answer, turn = self.ask('Fais-moi une lettre de résiliation pour la salle Tonic Forme en PDF, en bleu')
        self.assertIn('Créé : « Résiliation de mon abonnement.pdf » (2 pages, gabarit lettre, style bleu)', answer)
        self.assertIn('À compléter à la main : tes coordonnées, les passages entre crochets', answer)
        chat = self.chats()[0]
        self.assertEqual(chat['format']['required'], ['objet', 'destinataire', 'paragraphes'])
        self.assertNotIn('tools', chat)
        self.assertEqual(chat['messages'][-1]['content'], 'une lettre de résiliation pour la salle Tonic Forme')
        self.assertEqual(self.typst.data['meta']['destinataire'], ['Tonic Forme'])
        self.assertEqual([b['texte'] for b in self.typst.data['blocs']],
                         ['Madame, Monsieur,', 'Je résilie mon abonnement au [date].', DEFAULT_CLOSING])
        self.assertEqual(self.typst.data['style'], 'bleu')
        self.assertEqual(turn.files, [str(self.docs / 'Résiliation de mon abonnement.pdf')])

    def test_the_code_rereads_and_the_model_rewrites_what_can_be_measured(self):
        days = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi']
        same = {'titre': 'Repas', 'colonnes': ['Jour', 'Midi', 'Soir'], 'lignes': [[d, 'Pâtes', 'Soupe'] for d in days]}
        varied = dict(same, lignes=[[d, meal, 'Soupe'] for d, meal in zip(days, ['Pâtes', 'Riz', 'Salade', 'Poisson'])])
        self.fake.rounds = [json.dumps(same), json.dumps(varied)]
        answer, _turn = self.ask('Fais-moi un planning des repas de la semaine en PDF')
        self.assertIn('Relu par le code (répétitions ; pas de dictionnaire sur cette machine pour l\'orthographe) : 1 défaut '
                      'constaté, corrigé en 1 réécriture.', answer)
        self.assertEqual([row[1] for row in self.typst.data['blocs'][0]['lignes'][1:]], ['Pâtes', 'Riz', 'Salade', 'Poisson'])
        retry = self.chats()[1]['messages']
        self.assertEqual(retry[2]['role'], 'assistant')                       # sa première réponse, puis ce que le code y constate
        self.assertIn('- 4 lignes du tableau ont exactement le même contenu', retry[3]['content'])
        self.assertEqual(self.chats()[1]['options']['temperature'], 0.5)

    def test_when_rewriting_does_not_help_the_best_version_is_kept_and_the_rest_is_said(self):
        class Words:
            def available(self):
                return True

            def unknown(self, text, known=()):
                return [word for word in ('Signalation', 'tonalitée') if word in text]

        self.assistant.speller = Words()
        letter = {'objet': 'Signalation de fuite', 'destinataire': [], 'paragraphes': [
            'Madame, Monsieur,', 'Je vous écris au sujet de la fuite constatée dans la cave de mon immeuble, que je vous ai déjà '
            'signalée et qui continue de couler depuis lors sans que personne ne soit venu la réparer. La tonalitée est grave.']}
        better = dict(letter, objet='Signalement de fuite')
        self.fake.rounds = [json.dumps(letter), json.dumps(better), json.dumps(letter)]
        answer, _turn = self.ask('Fais-moi une lettre au syndic pour une fuite dans la cave, en PDF')
        self.assertEqual(len(self.chats()), 3)                                # deux réécritures au plus
        self.assertEqual(self.typst.data['titre'], 'Signalement de fuite')    # la version qui a le moins de défauts
        self.assertIn('après 2 réécritures, il reste des mots que le dictionnaire ne connaît pas (tonalitée). À vérifier', answer)

    def test_a_content_that_does_not_hold_creates_nothing(self):
        self.fake.json_reply = {'titre': '', 'groupes': []}
        answer, turn = self.ask('Crée un PDF avec la liste du matériel pour le camping')
        self.assertIn('rien n\'a été créé', answer)
        self.assertEqual(self.autonomy.acts(), [])
        self.assertEqual(turn.files, [])

    def test_when_the_gesture_must_be_asked_nothing_is_written_before_the_yes(self):
        levels = Path(self.tmp.name) / 'niveaux.json'
        autonomy = Autonomy(':memory:', levels)
        autonomy.atelier = self.autonomy.atelier
        autonomy.set_level('pdf', 'demander')
        self.assistant.toolbox = Toolbox(Env(autonomy=autonomy))
        answer, turn = self.ask('Transforme courses.txt en PDF')
        self.assertIn('Je te le propose : Créer « courses.pdf »', answer)
        self.assertFalse((self.docs / 'courses.pdf').exists())
        self.assertIn('Créé : « courses.pdf »', autonomy.confirm(turn.act))
        autonomy.close()


@unittest.skipUnless(real_typst() and shutil.which('pdftotext'), 'Typst (nexus atelier installer) ou pdftotext absent')
class RealTypst(unittest.TestCase):
    """Le vrai logiciel : chaque gabarit produit un PDF lisible, et le contenu n'est jamais exécuté."""
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.docs = base / 'Documents'
        self.docs.mkdir()
        self.atelier = Atelier(self.docs, base / 'donnees', typst=real_typst())

    def tearDown(self):
        self.tmp.cleanup()

    def make(self, template, data):
        gesture, detail, _ = self.atelier.plan(command(template, data))
        done, summary = self.atelier.do(gesture, detail)
        return Path(done['cible']), summary

    def test_every_template_in_every_style_makes_a_readable_pdf(self):
        blocks = [{'genre': 'titre', 'texte': 'Section Écrite'}, {'genre': 'texte', 'texte': 'Un paragraphe accentué : été, œuf.'},
                  {'genre': 'points', 'points': ['Premier point', 'Second point']},
                  {'genre': 'tableau', 'lignes': [['Jour', 'Midi'], ['Lundi', 'Riz complet']]}]
        meta = {'expediteur': ['Camille Martin'], 'destinataire': ['Salle Tonic'], 'objet': 'Résiliation',
                'signature': 'Camille Martin', 'lieu_date': 'Annecy, le 23 décembre 2026'}
        for index, template in enumerate(TEMPLATES):
            for style in (STYLES[index % len(STYLES)], 'sobre'):
                path, summary = self.make(template, {'style': style, 'titre': f'Essai {template}', 'sous_titre': 'Sous-titre',
                                                     'pied': 'Pied de page', 'meta': meta, 'blocs': blocks})
                text = pdf_text(path)
                self.assertIn('1 page', summary, template)
                for expected in ('Un paragraphe accentué : été, œuf.', 'Premier point', 'Riz complet'):
                    self.assertIn(expected, text, f'{template} {style}')
                self.assertTrue(path.read_bytes().startswith(b'%PDF-'))

    def test_the_content_is_data_never_typst_code(self):
        secret = Path(self.tmp.name) / 'secret.txt'
        secret.write_text('CONTENU-SECRET', encoding='utf-8')
        attack = f'#read("{secret}") #import "x.typ" $x^2$ *gras* #sys.inputs \\ <label> @ref'
        (self.docs / 'piege.txt').write_text(f'# {attack}\n\n{attack}\n\n- {attack}\n\na | {attack}\nb | c\n', encoding='utf-8')
        gesture, detail, _ = self.atelier.plan(from_file(self.atelier, Layout(source='piege.txt', template='document'), TODAY))
        done, _summary = self.atelier.do(gesture, detail)
        text = ' '.join(pdf_text(done['cible']).split())
        self.assertIn('#import "x.typ" $x^2$ *gras* #sys.inputs', text)
        self.assertNotIn('CONTENU-SECRET', text)

    def test_a_long_text_runs_over_several_pages(self):
        blocks = [{'genre': 'texte', 'texte': 'Une phrase qui remplit la page. ' * 40} for _ in range(12)]
        path, summary = self.make('document', {'style': 'bleu', 'titre': 'Long', 'sous_titre': '', 'pied': '', 'meta': {},
                                               'blocs': blocks})
        self.assertRegex(summary, r'\((?:[2-9]|\d\d) pages, gabarit document')
        self.assertIn('page 2 /', pdf_text(path))


if __name__ == '__main__':
    unittest.main()
