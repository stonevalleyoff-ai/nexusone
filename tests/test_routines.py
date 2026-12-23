"""Tâches sur mesure : une phrase devient une tâche planifiée d'un type connu, qui lit et prévient."""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import tempfile
import unittest

from nexus import routines
from nexus.agenda import Agenda, parse_command
from nexus.assistant import Assistant, ToolUse, Turn
from nexus.autonomy import Autonomy
from nexus.library import Library
from nexus.mail import Mailbox
from nexus.memory import Store
from nexus.ollama import OllamaClient
from nexus.planner import Planner, Runner
from nexus.routines import find_schedule, parse, plan, routine_from_choice
from nexus.tools import Env, Toolbox
from tests.fake_imap import FakeImap
from tests.fake_ollama import FakeOllama
from tests.test_mail import BAVARD, FACTURE, PROMO, RDV

FRIDAY = datetime(2026, 12, 25, 9, 0)


def created(phrase: str):
    request = parse(phrase)
    assert request is not None and request.kind == 'creer', (phrase, request)
    return request.routine


class Understanding(unittest.TestCase):
    def test_the_rhythm_is_read_by_the_code(self):
        cases = {
            'Tous les vendredis à 18h30, relève le courrier': {'type': 'hebdomadaire', 'jour': 'vendredi', 'heure': '18:30'},
            'Chaque lundi, relève le courrier': {'type': 'hebdomadaire', 'jour': 'lundi', 'heure': '09:00'},
            'Relève le courrier le mardi de chaque semaine à 7h': {'type': 'hebdomadaire', 'jour': 'mardi', 'heure': '07:00'},
            'Une fois par semaine, relève le courrier': {'type': 'hebdomadaire', 'jour': 'lundi', 'heure': '09:00'},
            'Tous les jours à midi, relève le courrier': {'type': 'quotidien', 'heure': '12:00'},
            'Chaque matin, relève le courrier': {'type': 'quotidien', 'heure': '08:00'},
            'Tous les soirs, relève le courrier': {'type': 'quotidien', 'heure': '19:00'},
            'Chaque jeudi soir, relève le courrier': {'type': 'hebdomadaire', 'jour': 'jeudi', 'heure': '19:00'},
            'Le 5 de chaque mois, relève le courrier': {'type': 'mensuel', 'jour_du_mois': 5, 'heure': '09:00'},
            'Tous les 1er du mois à 8h, relève le courrier': {'type': 'mensuel', 'jour_du_mois': 1, 'heure': '08:00'},
            'Tous les mois le 12, relève le courrier': {'type': 'mensuel', 'jour_du_mois': 12, 'heure': '09:00'},
            'Chaque mois, relève le courrier': {'type': 'mensuel', 'jour_du_mois': 1, 'heure': '09:00'},
            'En fin de mois, relève le courrier': {'type': 'mensuel', 'jour_du_mois': 28, 'heure': '09:00'},
        }
        for phrase, schedule in cases.items():
            with self.subTest(phrase=phrase):
                self.assertEqual(created(phrase).schedule, schedule)
                self.assertEqual(created(phrase).kind, 'courrier')

    def test_what_the_code_assumed_is_said(self):
        self.assertEqual(created('Tous les vendredis à 18h, relève le courrier').assumed, '')
        self.assertIn('à 9h', created('Tous les vendredis, relève le courrier').assumed)
        self.assertIn('le lundi', created('Chaque semaine, relève le courrier').assumed)
        self.assertIn('le 28', created('Chaque fin de mois, relève le courrier').assumed)

    def test_a_rhythm_the_planner_cannot_keep_is_refused_not_rounded(self):
        for phrase in ('Toutes les heures, relève le courrier', 'Toutes les 10 minutes, vérifie que la facture est arrivée',
                       'Tous les 15 jours, relève le courrier', 'Le 31 de chaque mois, relève le courrier',
                       'Du lundi au vendredi, relève le courrier'):
            with self.subTest(phrase=phrase):
                request = parse(phrase)
                self.assertEqual(request.kind, 'refus')
                self.assertRegex(request.text, 'chaque jour, chaque semaine ou chaque mois|du 1 au 28')

    def test_each_kind_of_task(self):
        watch = created('Tous les vendredis, vérifie que la facture d\'eau est arrivée et dis-le-moi')
        self.assertEqual((watch.kind, watch.words, watch.label, watch.window, watch.quiet),
                         ('guet-document', ('facture', 'eau'), 'facture d\'eau', 'passage', False))
        mail = created('Le 5 de chaque mois, regarde si j\'ai reçu un mail de la banque')
        self.assertEqual((mail.kind, mail.words, mail.label), ('guet-courriel', ('banque',), 'banque'))
        self.assertEqual(created('Tous les jours, vérifie si j\'ai reçu des mails').kind, 'courrier')
        month = created('Je voudrais que tu vérifies tous les 1er du mois que la facture d\'électricité du mois est arrivée')
        self.assertEqual((month.words, month.window), (('facture', 'electricite'), 'mois'))
        self.assertEqual(created('Notifie-moi quand la quittance de loyer arrive, regarde chaque lundi').words,
                         ('quittance', 'loyer'))
        quiet = created('Préviens-moi dès que le bulletin de salaire arrive, regarde tous les soirs')
        self.assertEqual((quiet.words, quiet.quiet, quiet.schedule['heure']), (('bulletin', 'salaire'), True, '19:00'))
        self.assertEqual(created('Une fois par semaine, regarde si de nouveaux documents de la mutuelle sont arrivés').words,
                         ('mutuelle',))
        self.assertEqual(created('Peux-tu vérifier chaque matin si l\'attestation de la CAF est arrivée ?').words,
                         ('attestation', 'caf'))
        self.assertEqual(created('Chaque lundi à 8h, dis-moi ce que j\'ai à faire cette semaine').days, 7)
        self.assertEqual(created('Tous les jours à 7h30, donne-moi mon programme de la journée').days, 1)
        self.assertEqual(created('Chaque fin de mois, envoie-moi mon agenda du mois').days, 31)
        self.assertEqual(created('Chaque dimanche, fais une sauvegarde').kind, 'sauvegarde')
        self.assertEqual(created('Planifie une sauvegarde tous les dimanches à 3h').schedule['heure'], '03:00')
        self.assertEqual(created('Tous les lundis, vérifie les échéances').kind, 'echeances')

    def test_a_task_reads_and_warns_it_never_acts(self):
        for phrase, word in (('Tous les soirs à 22h, éteins la lumière du salon', 'appareil'),
                             ('Chaque matin, mets le chauffage à 20 degrés', 'appareil'),
                             ('Tous les mois, vide la corbeille', 'supprime'),
                             ('Chaque dimanche, fais le ménage', 'supprime'),
                             ('Tous les lundis, range mes documents', 'supprime')):
            with self.subTest(phrase=phrase):
                request = parse(phrase)
                self.assertEqual(request.kind, 'refus')
                self.assertIn(word, request.text)

    def test_what_is_not_a_request_for_a_task_is_left_alone(self):
        for phrase in ('Tous les mardis j\'ai piscine à 19h', 'Qu\'est-ce que je fais tous les lundis ?',
                       'Ajoute piscine tous les mardis à 19h dans mon agenda', 'Vérifie que la facture d\'eau est arrivée',
                       'Pourquoi le courrier est relevé tous les jours ?', 'Chaque matin je bois un café',
                       'Rappelle-moi tous les vendredis à 18h de sortir les poubelles', 'Le vendredi, relève le courrier'):
            with self.subTest(phrase=phrase):
                self.assertIsNone(parse(phrase))

    def test_an_instruction_the_code_does_not_know_is_handed_to_the_model(self):
        request = parse('Chaque matin, dis-moi la météo')
        self.assertEqual((request.kind, request.schedule, request.rest),
                         ('inconnu', {'type': 'quotidien', 'heure': '08:00'}, 'dis-moi la météo'))
        self.assertEqual(parse('Chaque lundi, jette un œil pour voir si l\'attestation de la CAF est là').kind, 'inconnu')

    def test_a_regular_reminder_is_reworded_for_the_agenda(self):
        now = datetime(2026, 12, 23, 16, 0)
        request = parse('Tous les vendredis à 18h, rappelle-moi de sortir les poubelles')
        self.assertEqual((request.kind, request.text), ('rappel', 'Rappelle-moi de sortir les poubelles tous les vendredis à 18h00'))
        command = parse_command(request.text, now)
        self.assertEqual((command.title, command.when.repeat, command.when.start),
                         ('Sortir les poubelles', 'hebdomadaire', datetime(2026, 12, 25, 18, 0)))
        monthly = parse('Le 5 de chaque mois, fais-moi penser à payer le loyer')
        command = parse_command(monthly.text, now)
        self.assertEqual((command.title, command.when.repeat, command.when.start.day), ('Payer le loyer', 'mensuel', 5))

    def test_listing_and_deleting(self):
        self.assertEqual(parse('Quelles sont mes tâches planifiées ?').kind, 'lister')
        self.assertEqual(parse('Montre-moi mes tâches sur mesure').kind, 'lister')
        self.assertIsNone(parse('Quelles sont mes tâches ?'))                  # la liste de choses à faire
        request = parse('Supprime la tâche facture d\'eau.')
        self.assertEqual((request.kind, request.text), ('supprimer', 'facture d\'eau'))

    def test_the_model_choice_is_reread_by_the_code(self):
        phrase = 'Chaque lundi, jette un œil pour voir si l\'attestation de la CAF est là'
        request = parse(phrase)
        routine = routine_from_choice(json.dumps({'type': 'document', 'quoi': 'attestation de la CAF'}), request, phrase)
        self.assertEqual((routine.kind, routine.words, routine.label, routine.schedule['jour']),
                         ('guet-document', ('attestation', 'caf'), 'attestation de la CAF', 'lundi'))
        for raw in ('{"type": "document", "quoi": "facture EDF"}',       # mots absents de la demande : inventés
                    '{"type": "document", "quoi": ""}', '{"type": "aucune", "quoi": ""}',
                    '{"type": "supprimer", "quoi": "attestation"}', 'pas du json', '[]', '{"type": "document", "quoi": 3}'):
            with self.subTest(raw=raw):
                self.assertIsNone(routine_from_choice(raw, request, phrase))
        self.assertEqual(routine_from_choice('{"type": "agenda", "quoi": ""}', request, phrase).kind, 'apercu')

    def test_a_know_how_with_a_computed_report_can_be_planned(self):
        from types import SimpleNamespace
        from nexus.reports import REPORTS
        known = SimpleNamespace(id='check-up-pc', nom='Check-up du PC', rapport=next(iter(REPORTS)))
        written = SimpleNamespace(id='lettre', nom='Lettre type', rapport='')
        skills = SimpleNamespace(match=lambda text: known if 'check' in text else written if 'lettre' in text else None)
        routine = parse('Tous les dimanches, fais le check-up du PC', skills).routine
        self.assertEqual((routine.kind, routine.target, routine.schedule['jour']), ('savoir-faire', 'check-up-pc', 'dimanche'))
        detail, what = plan(routine)
        self.assertEqual((detail['id'], detail['nom'], detail['cible']), ('perso-savoir-check-up-pc', 'Check-up du PC', 'check-up-pc'))
        self.assertIn('je lance le savoir-faire « Check-up du PC »', what)
        refused = parse('Tous les dimanches, fais la lettre type', skills)
        self.assertEqual(refused.kind, 'refus')
        self.assertIn('rapport calculé', refused.text)

    def test_schedule_without_a_rhythm(self):
        self.assertIsNone(find_schedule('Vérifie que la facture est arrivée vendredi à 18h'))


class Tasks(unittest.TestCase):
    def setUp(self):
        self.planner = Planner(':memory:')

    def tearDown(self):
        self.planner.close()

    def test_create_update_undo(self):
        detail, what = plan(created('Tous les vendredis, vérifie que la facture d\'eau est arrivée'))
        self.assertEqual(detail['id'], 'perso-document-facture-eau')
        self.assertIn('chaque vendredi à 09h00, je regarde si un document « facture d\'eau » est arrivé', what)
        undo, said = routines.create(self.planner, dict(detail))
        self.assertIn('Tâche créée : « Document attendu : facture d\'eau », chaque vendredi à 09h00.', said)
        self.assertIn('j\'ai mis à 9h', said)
        task = self.planner.get('perso-document-facture-eau')
        self.assertTrue(task['active'])
        self.assertEqual(json.loads(task['cible'])['mots'], ['facture', 'eau'])
        again, _ = plan(created('Tous les lundis à 8h, vérifie que la facture d\'eau est arrivée'))
        undo_update, said = routines.create(self.planner, dict(again))
        self.assertIn('Tâche mise à jour', said)
        self.assertEqual(len(routines.routines(self.planner)), 1)
        self.assertIn('remise comme avant', routines.undo(self.planner, undo_update))
        self.assertEqual(self.planner.get(detail['id'])['horaire'].describe(), 'chaque vendredi à 09h00')
        self.assertIn('Tâche retirée', routines.undo(self.planner, undo))
        self.assertIsNone(self.planner.get(detail['id']))

    def test_only_custom_tasks_can_be_deleted_and_their_number_is_bounded(self):
        self.assertFalse(self.planner.delete('echeances'))
        self.assertIsNotNone(self.planner.get('echeances'))
        with self.assertRaises(routines.RoutineError):
            routines.create(self.planner, {'id': 'echeances', 'nom': 'x', 'type': 'echeances', 'cible': None,
                                           'horaire': {'type': 'quotidien', 'heure': '09:00'}})
        with self.assertRaises(routines.RoutineError):
            routines.create(self.planner, {'id': 'perso-x', 'nom': 'x', 'type': 'tournee', 'cible': None,
                                           'horaire': {'type': 'quotidien', 'heure': '09:00'}})
        for number in range(routines.MAX_ROUTINES):
            routines.create(self.planner, {'id': f'perso-document-n{number}', 'nom': f'n{number}', 'type': 'guet-document',
                                           'cible': '{}', 'horaire': {'type': 'quotidien', 'heure': '09:00'}})
        with self.assertRaisesRegex(routines.RoutineError, 'supprime-en une'):
            routines.create(self.planner, {'id': 'perso-document-de-trop', 'nom': 'x', 'type': 'guet-document',
                                           'cible': '{}', 'horaire': {'type': 'quotidien', 'heure': '09:00'}})

    def test_find_by_name_and_listing(self):
        for phrase in ('Tous les vendredis, vérifie que la facture d\'eau est arrivée',
                       'Tous les vendredis, vérifie que la facture d\'électricité est arrivée'):
            routines.create(self.planner, plan(created(phrase))[0])
        self.assertEqual([t['id'] for t in routines.find(self.planner, 'facture d\'eau')], ['perso-document-facture-eau'])
        self.assertEqual(len(routines.find(self.planner, 'facture')), 2)
        self.assertEqual(len(routines.find(self.planner, 'perso-document-facture-eau')), 1)
        self.assertEqual(routines.find(self.planner, 'échéances'), [])
        text = routines.listing(self.planner)
        self.assertIn('- Document attendu : facture d\'eau : chaque vendredi à 09h00.', text)
        self.assertIn('tâches d\'origine actives', text)


class Watching(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.docs = root / 'Documents'
        self.docs.mkdir()
        self.library = Library(root / 'bib.sqlite3', self.docs, None, embed_model=None, ocr=False)
        self.planner = Planner(':memory:')
        self.runner = Runner(self.planner, toolbox=Toolbox(Env(library=self.library)))

    def tearDown(self):
        self.planner.close()
        self.library.close()
        self.tmp.cleanup()

    def task(self, phrase: str) -> str:
        detail, _ = plan(created(phrase))
        routines.create(self.planner, detail)
        return detail['id']

    def arrive(self, name: str, when: datetime, *, text: str = 'Document de vingt caractères au moins.', **fields) -> None:
        (self.docs / name).write_text(text, encoding='utf-8')
        self.library.scan(classify=False)
        stamp = when.astimezone(timezone.utc).isoformat(timespec='seconds')
        sets = ', '.join(f'{column}=?' for column in ('indexed_at', *fields))
        with self.library.db:
            self.library.db.execute(f'UPDATE documents SET {sets} WHERE path=?', (stamp, *fields.values(), name))

    def notes(self) -> list[tuple[str, str]]:
        return [(note['titre'], note['texte']) for note in reversed(self.planner.notifications())]

    def test_an_expected_document_is_announced_once_then_nothing_new(self):
        task = self.task('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        self.arrive('Facture eau décembre.txt', FRIDAY - timedelta(days=2))
        self.arrive('Relevé banque.txt', FRIDAY - timedelta(days=1), text='Prélèvement eau du robinet, facture 48,20.')
        self.assertEqual(self.runner.run_now(task, FRIDAY), '1 document(s) arrivé(s) depuis le 18/12, signalé(s)')
        self.assertEqual(self.notes(), [('Arrivé : facture d\'eau', '- Facture eau décembre.txt')])
        result = self.runner.run_now(task, FRIDAY + timedelta(days=7))
        self.assertEqual(result, 'aucun document « facture d\'eau » depuis le 25/12')
        title, text = self.notes()[-1]
        self.assertEqual(title, 'Rien de nouveau : facture d\'eau')
        self.assertIn('n\'est arrivé depuis le 25/12', text)

    def test_title_issuer_and_category_count_and_plurals_and_accents_do_not_matter(self):
        task = self.task('Tous les vendredis, vérifie que les factures d\'électricité sont arrivées')
        self.arrive('scan0042.txt', FRIDAY - timedelta(days=1), title='Facture d\'électricité', issuer='Voltéa',
                    doc_date='2026-12-20', category='energie')
        self.assertIn('1 document(s) arrivé(s)', self.runner.run_now(task, FRIDAY))
        self.assertEqual(self.notes()[0][1], '- Facture d\'électricité (Voltéa, 2026-12-20)\n  scan0042.txt')

    def test_an_old_paper_only_just_filed_is_not_an_arrival(self):
        task = self.task('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        self.arrive('Facture eau 2019.txt', FRIDAY - timedelta(days=1), doc_date='2019-03-02')
        self.assertIn('aucun document', self.runner.run_now(task, FRIDAY))

    def test_a_document_that_was_already_there_is_not_new(self):
        task = self.task('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        self.arrive('Facture eau octobre.txt', FRIDAY - timedelta(days=40))
        self.assertIn('aucun document', self.runner.run_now(task, FRIDAY))

    def test_this_month_window_says_not_yet_then_arrived_then_stays_quiet(self):
        task = self.task('Tous les lundis, vérifie que la facture d\'eau du mois est arrivée')
        self.assertEqual(self.runner.run_now(task, datetime(2026, 12, 7, 9, 0)), 'aucun document « facture d\'eau » ce mois-ci')
        self.assertEqual(self.notes()[-1][0], 'Pas encore arrivé : facture d\'eau')
        self.arrive('Facture eau.txt', datetime(2026, 12, 9, 14, 0))
        self.assertIn('arrivé(s) ce mois-ci, signalé(s)', self.runner.run_now(task, datetime(2026, 12, 14, 9, 0)))
        before = len(self.notes())
        self.assertEqual(self.runner.run_now(task, datetime(2026, 12, 21, 9, 0)), 'déjà signalé ce mois-ci, rien de nouveau')
        self.assertEqual(len(self.notes()), before)
        self.assertIn('aucun document', self.runner.run_now(task, datetime(2027, 1, 4, 9, 0)))

    def test_a_quiet_task_only_speaks_when_it_arrives(self):
        task = self.task('Préviens-moi dès que le bulletin de salaire arrive, regarde tous les soirs')
        self.assertIn('aucun document', self.runner.run_now(task, FRIDAY.replace(hour=19)))
        self.assertEqual(self.notes(), [])
        self.arrive('Bulletin de salaire décembre.txt', FRIDAY + timedelta(hours=30))
        self.runner.run_now(task, FRIDAY.replace(hour=19) + timedelta(days=1))
        self.assertEqual([title for title, _ in self.notes()], ['Arrivé : bulletin de salaire'])

    def test_a_file_dropped_by_hand_is_seen_without_any_other_scan(self):
        task = self.task('Tous les jours, vérifie que l\'attestation de la CAF est arrivée')
        (self.docs / 'Attestation CAF.txt').write_text('Attestation de paiement, document inventé.', encoding='utf-8')
        self.assertIn('1 document(s) arrivé(s)', self.runner.run_now(task, datetime.now()))

    def test_a_due_task_runs_once_and_deleting_it_forgets_its_marks(self):
        for existing in self.planner.tasks():
            self.planner.set_active(existing['id'], False)
        task = self.task('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        with self.planner.db:           # créée la veille : le passage du vendredi est dû
            self.planner.db.execute('UPDATE taches SET derniere=? WHERE id=?', ('2026-12-24T10:00', task))
        self.assertEqual(self.runner.tick(FRIDAY + timedelta(minutes=1)), [task])
        self.assertEqual(self.runner.tick(FRIDAY + timedelta(minutes=6)), [])
        self.assertIsNotNone(self.planner.stamp(f'passage:{task}'))
        self.assertTrue(self.planner.delete(task))
        self.assertIsNone(self.planner.stamp(f'passage:{task}'))

    def test_without_a_library_the_task_says_so(self):
        runner = Runner(self.planner, toolbox=Toolbox(Env()))
        task = self.task('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        self.assertEqual(runner.run_now(task, FRIDAY), 'bibliothèque de documents non configurée')


class WatchingMail(unittest.TestCase):
    NOW = datetime(2026, 11, 25, 9, 0)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.imap = FakeImap().__enter__()
        self.imap.messages = [RDV, PROMO, FACTURE, BAVARD]
        self.mailbox = Mailbox(root / 'courrier.sqlite3', root / 'courrier.json', connector=self.imap.connector)
        self.mailbox.add_account('Gmail', 'imap.exemple.test', 993, self.imap.user, self.imap.password)
        self.imap.commands.clear()
        self.planner = Planner(':memory:')
        self.runner = Runner(self.planner, toolbox=Toolbox(Env()), mailbox=self.mailbox)

    def tearDown(self):
        self.planner.close()
        self.mailbox.close()
        self.imap.__exit__()
        self.tmp.cleanup()

    def task(self, phrase: str) -> str:
        detail, _ = plan(created(phrase))
        routines.create(self.planner, detail)
        return detail['id']

    def test_an_expected_mail_is_found_by_sender_or_subject_reading_only(self):
        task = self.task('Tous les jours, regarde si j\'ai reçu un mail de Voltéa')
        self.assertIn('1 courriel(s) arrivé(s)', self.runner.run_now(task, self.NOW))
        note = next(n for n in self.planner.notifications() if n['titre'] == 'Arrivé : Voltéa')
        self.assertIn('Votre facture de novembre', note['texte'])
        self.assertTrue(all(command.split(' ')[0] in ('CAPABILITY', 'LOGIN', 'EXAMINE', 'UID', 'LOGOUT')
                            for command in self.imap.commands), self.imap.commands)
        self.assertFalse(any('STORE' in command or 'DELETE' in command for command in self.imap.commands))
        self.assertEqual(self.runner.run_now(task, self.NOW + timedelta(days=1)),
                         'aucun courriel « Voltéa » depuis le 25/11')

    def test_no_mail_from_that_sender(self):
        task = self.task('Tous les jours, regarde si j\'ai reçu un courriel du notaire')
        self.assertEqual(self.runner.run_now(task, self.NOW), 'aucun courriel « notaire » depuis le 24/11')
        self.assertIn('Rien de nouveau : notaire', [n['titre'] for n in self.planner.notifications()])

    def test_without_a_mailbox_the_task_says_so(self):
        runner = Runner(self.planner, toolbox=Toolbox(Env()))
        task = self.task('Tous les jours, regarde si j\'ai reçu un mail de Voltéa')
        self.assertEqual(runner.run_now(task, self.NOW), 'aucune boîte mail renseignée')


class Overview(unittest.TestCase):
    def test_the_week_ahead_arrives_in_the_notifications(self):
        with Planner(':memory:') as planner, Agenda(':memory:') as agenda:
            agenda.add_event('Contrôle technique', datetime(2026, 12, 29, 14, 0), place='Garage du Lac')
            agenda.add_todo('Renvoyer le formulaire')
            runner = Runner(planner, toolbox=Toolbox(Env(agenda=agenda)))
            detail, what = plan(created('Chaque lundi à 8h, dis-moi ce que j\'ai à faire cette semaine'))
            self.assertIn('des 7 jours qui viennent', what)
            routines.create(planner, detail)
            self.assertEqual(runner.run_now(detail['id'], datetime(2026, 12, 28, 8, 0)), 'aperçu déposé dans les notifications')
            note = planner.notifications()[0]
            self.assertEqual(note['titre'], 'Ta semaine')
            self.assertIn('Contrôle technique', note['texte'])
            self.assertIn('Renvoyer le formulaire', note['texte'])
            self.assertNotIn('Nous sommes', note['texte'])


class Trap:
    """Une maison qui ne doit jamais être touchée : une demande régulière n'est pas exécutée une fois."""
    def __getattr__(self, name):
        raise AssertionError(f'la maison a été sollicitée ({name})')


class InConversation(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.planner = Planner(':memory:')
        self.agenda = Agenda(':memory:')
        self.autonomy = Autonomy(':memory:', Path(self.tmp.name) / 'niveaux.json', agenda=self.agenda, planner=self.planner)
        self.fake = FakeOllama().__enter__()
        self.fake.capabilities['llama3.2:1b'] = ['completion', 'tools']
        self.store = Store(':memory:')
        self.assistant = Assistant(OllamaClient(self.fake.url), self.store, num_ctx=32768, agenda=self.agenda,
                                   toolbox=Toolbox(Env(autonomy=self.autonomy, agenda=self.agenda, maison=Trap())))
        self.conv = self.store.new_conversation()

    def tearDown(self):
        self.store.close()
        self.autonomy.close()
        self.agenda.close()
        self.planner.close()
        self.fake.__exit__(None, None, None)
        self.tmp.cleanup()

    def ask(self, question):
        turn = Turn()
        items = list(self.assistant.reply(self.conv, 'llama3.2:1b', question, 'ctx', turn=turn))
        return ''.join(i for i in items if not isinstance(i, ToolUse)), turn

    def chats(self):
        return [body for path, body in self.fake.requests if path == '/api/chat']

    def test_a_recognised_sentence_creates_the_task_without_any_model_and_it_can_be_undone(self):
        answer, turn = self.ask('Tous les vendredis, vérifie que la facture d\'eau est arrivée et dis-le-moi')
        self.assertIn('Tâche créée : « Document attendu : facture d\'eau », chaque vendredi à 09h00.', answer)
        self.assertIn('j\'ai mis à 9h', answer)
        self.assertEqual(self.chats(), [])
        self.assertIsNone(turn.act)
        self.assertIsNotNone(self.planner.get('perso-document-facture-eau'))
        self.assertEqual(self.autonomy.get(turn.undo)['geste'], 'planifier')
        self.assertIn('Tâche retirée', self.autonomy.undo(turn.undo))
        self.assertIsNone(self.planner.get('perso-document-facture-eau'))

    def test_an_unrecognised_sentence_is_classified_by_the_model_and_only_proposed(self):
        self.fake.json_reply = {'type': 'document', 'quoi': 'attestation de la CAF'}
        answer, turn = self.ask('Chaque lundi, jette un œil pour voir si l\'attestation de la CAF est là')
        self.assertIn('Je te le propose : Créer la tâche « Document attendu : attestation de la CAF » : chaque lundi à 09h00', answer)
        self.assertIsNotNone(turn.act)
        self.assertEqual(routines.routines(self.planner), [])
        chat = self.chats()[0]
        self.assertEqual((chat['options']['temperature'], chat['format']['properties']['type']['enum'][-1]), (0.0, 'aucune'))
        self.assertNotIn('tools', chat)
        self.assertEqual(chat['messages'][-1]['content'], 'jette un œil pour voir si l\'attestation de la CAF est là')
        self.assertIn('Tâche créée', self.autonomy.confirm(turn.act))
        self.assertEqual([t['id'] for t in routines.routines(self.planner)], ['perso-document-attestation-caf'])

    def test_words_the_model_invented_create_nothing(self):
        self.fake.json_reply = {'type': 'document', 'quoi': 'facture EDF'}
        answer, turn = self.ask('Chaque lundi, jette un œil pour voir si l\'attestation de la CAF est là')
        self.assertIn('Je ne sais pas planifier ça.', answer)
        self.assertIsNone(turn.act)
        self.assertEqual((routines.routines(self.planner), self.autonomy.acts()), ([], []))

    def test_what_cannot_be_planned_is_said_and_never_done_once_instead(self):
        self.fake.json_reply = {'type': 'aucune', 'quoi': ''}
        answer, _ = self.ask('Chaque matin, dis-moi la météo')
        self.assertIn('Je ne sais pas planifier ça. Je sais planifier', answer)
        answer, _ = self.ask('Tous les soirs à 22h, éteins la lumière du salon')        # la maison (Trap) n'est pas appelée
        self.assertIn('Je ne planifie pas de commande d\'appareil', answer)
        answer, _ = self.ask('Tous les mois, vide la corbeille')
        self.assertIn('Je ne planifie rien qui supprime', answer)
        answer, _ = self.ask('Toutes les heures, relève le courrier')
        self.assertIn('n\'est pas un rythme que je sais tenir', answer)
        self.assertEqual((routines.routines(self.planner), self.autonomy.acts()), ([], []))

    def test_a_regular_reminder_goes_to_the_agenda(self):
        answer, _ = self.ask('Tous les vendredis à 18h, rappelle-moi de sortir les poubelles')
        self.assertEqual(self.chats(), [])
        events = self.agenda.events(datetime(2026, 1, 1), datetime(2030, 1, 1))
        self.assertEqual({(event['titre'], event['repetition']) for event in events}, {('Sortir les poubelles', 'hebdomadaire')})
        self.assertEqual(routines.routines(self.planner), [])
        self.assertIn('Sortir les poubelles', answer)

    def test_list_then_delete_by_name(self):
        self.ask('Tous les vendredis, vérifie que la facture d\'eau est arrivée')
        answer, _ = self.ask('Quelles sont mes tâches planifiées ?')
        self.assertIn('- Document attendu : facture d\'eau : chaque vendredi à 09h00.', answer)
        answer, _ = self.ask('Supprime la tâche facture d\'eau')
        self.assertEqual(answer, 'Tâche supprimée : « Document attendu : facture d\'eau » (chaque vendredi à 09h00).')
        self.assertEqual(routines.routines(self.planner), [])
        self.assertEqual(self.chats(), [])

    def test_a_sentence_that_is_not_for_the_planner_gets_the_usual_answer(self):
        self.fake.chunks = ['Bonne', ' séance.']
        for question in ('Tous les mardis j\'ai piscine à 19h', 'Supprime la tâche acheter du pain'):
            answer, turn = self.ask(question)
            self.assertEqual(answer, 'Bonne séance.')
            self.assertIsNone(turn.act)
        self.assertEqual(routines.routines(self.planner), [])

    def test_the_gesture_has_a_level_like_the_others(self):
        self.assertEqual(self.autonomy.levels()['planifier'], 'prevenir')
        self.autonomy.set_level('planifier', 'demander')
        answer, turn = self.ask('Tous les jours à midi, relève le courrier')
        self.assertIn('Je te le propose : Créer la tâche « Relève du courrier (en plus) » : chaque jour à 12h00', answer)
        self.assertEqual(routines.routines(self.planner), [])
        self.assertTrue(self.autonomy.dismiss(turn.act))
        self.autonomy.set_level('planifier', 'jamais')
        answer, _ = self.ask('Tous les jours à midi, relève le courrier')
        self.assertIn('réglé sur « jamais »', answer)
        self.assertEqual(routines.routines(self.planner), [])


if __name__ == '__main__':
    unittest.main()
