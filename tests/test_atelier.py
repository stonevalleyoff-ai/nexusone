"""L'atelier : PDF (PdfCraft), fichiers texte, nettoyage (BleachBit), par des gestes fermés.

Les deux logiciels sont remplacés ici par des doublures qui obéissent aux mêmes commandes ; deux classes à la
fin les essaient pour de vrai quand ils sont installés sur la machine."""
from __future__ import annotations

from datetime import datetime, timedelta
import json
import os
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest import mock

from nexus.assistant import Assistant, ToolUse, Turn
from nexus.atelier import (BLEACHBIT_DIRS, CLEANERS, Atelier, AtelierError, Command, command_from_choice, draft_name,
                           grounded, octets, pages_label, parse, parse_pages, request, sentence, wants_pdf)
from nexus.autonomy import Autonomy
from nexus.memory import Store
from nexus.ollama import OllamaClient
from nexus.tools import Env, Toolbox
from tests.fake_ollama import FakeOllama
from tests.pdfgen import write_pdf


# ------------------------------------------------------------------------------ doublures
def fake_pdf(path: Path, pages: int, locked: bool = False) -> None:
    """Un « PDF » de doublure : une ligne par page."""
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(('%LOCKED\n' if locked else '') + ''.join(f'{path.stem} p{n}\n' for n in range(1, pages + 1)),
                    encoding='utf-8')


def _lines(path: str) -> list[str]:
    return [line for line in Path(path).read_text(encoding='utf-8').splitlines() if not line.startswith('%')]


class FakeTools:
    """PdfCraft et BleachBit de doublure : mêmes arguments, mêmes effets, et la liste de ce qui a été lancé."""

    def __init__(self, junk: dict[str, list[Path]] | None = None):
        self.calls: list[list[str]] = []
        self.junk = junk or {}
        self.fail = ''

    def __call__(self, argv: list[str]) -> tuple[int, str]:
        self.calls.append(argv)
        if self.fail:
            return 1, self.fail
        if argv[0] == 'pdfcraft-cli':
            return self.pdf(argv[1], argv[2:])
        return self.bleachbit(argv[argv.index('-c') + 3], argv[argv.index('-c') + 4:])

    def pdf(self, verb: str, args: list[str]) -> tuple[int, str]:
        def option(name: str) -> str:
            return args[args.index(name) + 1]
        if verb == 'info':
            text = Path(args[0]).read_text(encoding='utf-8')
            return 0, json.dumps({'pages': len(_lines(args[0])), 'encrypted': text.startswith('%LOCKED')})
        if verb == 'combine':
            sources = args[:args.index('--out')]
            Path(option('--out')).write_text('\n'.join(line for s in sources for line in _lines(s)) + '\n', encoding='utf-8')
        elif verb == 'extract':
            wanted = [int(n) for n in option('--pages').split(',')]
            lines = _lines(args[0])
            Path(option('--out')).write_text('\n'.join(lines[n - 1] for n in wanted) + '\n', encoding='utf-8')
        elif verb == 'edit' and '--delete' in args:
            gone = {int(n) for n in option('--delete').split(',')}
            lines = _lines(args[0])
            Path(option('--out')).write_text('\n'.join(l for i, l in enumerate(lines, 1) if i not in gone) + '\n',
                                             encoding='utf-8')
        elif verb == 'edit' and '--rotate' in args:
            numbers, angle = option('--rotate').split(':')
            turned = {int(n) for n in numbers.split(',')}
            lines = _lines(args[0])
            Path(option('--out')).write_text('\n'.join(l + (f' @{angle}' if i in turned else '')
                                                       for i, l in enumerate(lines, 1)) + '\n', encoding='utf-8')
        elif verb == 'split':
            every, lines, stem = int(option('--every')), _lines(args[0]), Path(args[0]).stem
            for start in range(0, len(lines), every):
                end = min(start + every, len(lines))
                span = f'{start + 1}-{end}' if end > start + 1 else f'{start + 1}'
                (Path(option('--out-dir')) / f'{stem}-p{span}.pdf').write_text('\n'.join(lines[start:end]) + '\n',
                                                                               encoding='utf-8')
        else:
            return 2, f'pdfcraft-cli: unknown {verb}'
        return 0, ''

    def bleachbit(self, mode: str, cleaners: list[str]) -> tuple[int, str]:
        if mode == '--list-cleaners':
            return 0, '\n'.join([*self.junk, 'firefox.passwords', 'system.free_disk_space', 'bash.history']) + '\n'
        out = []
        for cleaner in cleaners:
            for path in self.junk.get(cleaner, []):
                if path.is_file():
                    out.append(f'Delete {octets(path.stat().st_size).replace(" ", "")} {path}')
                    if mode == '--clean':
                        path.unlink()
        return 0, '\n'.join(out) + '\n'


class Workshop(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.docs, self.data = base / 'Documents', base / 'donnees'
        self.docs.mkdir()
        self.tools = FakeTools()
        self.atelier = Atelier(self.docs, self.data, run=self.tools)
        self.autonomy = Autonomy(':memory:', base / 'niveaux.json')
        self.autonomy.atelier = self.atelier

    def tearDown(self):
        self.autonomy.close()
        self.tmp.cleanup()

    def ask(self, phrase: str, **kw) -> dict:
        command = parse(phrase)
        self.assertIsNotNone(command, phrase)
        return request(self.atelier, self.autonomy, command, phrase, **kw)

    def files(self) -> list[str]:
        return sorted(str(p.relative_to(self.docs)) for p in self.docs.rglob('*') if p.is_file())


# ------------------------------------------------------------------------------ comprendre la demande
class Understanding(unittest.TestCase):
    def test_requests_are_recognised_by_the_code(self):
        cases = {
            'Fusionne facture-edf.pdf et facture-eau.pdf': ('fusionner', ['facture-edf.pdf', 'facture-eau.pdf']),
            'Peux-tu réunir bail.pdf, quittance.pdf et assurance.pdf dans dossier.pdf': (
                'fusionner', ['bail.pdf', 'quittance.pdf', 'assurance.pdf']),
            'mets contrat.pdf et annexe.pdf ensemble': ('fusionner', ['contrat.pdf', 'annexe.pdf']),
            'Extrais les pages 3 à 7 de bail.pdf': ('extraire', ['bail.pdf']),
            'garde seulement les pages 3 à 7 du bail': ('extraire', ['bail']),
            'Enlève la dernière page de contrat.pdf': ('retirer', ['contrat.pdf']),
            'supprime les pages 2 et 5 du fichier notice.pdf': ('retirer', ['notice.pdf']),
            'Tourne scan.pdf d\'un quart de tour': ('pivoter', ['scan.pdf']),
            'Le scan relevé.pdf est à l\'envers': ('pivoter', ['scan relevé.pdf']),
            'Découpe gros-dossier.pdf en morceaux de 10 pages': ('decouper', ['gros-dossier.pdf']),
        }
        for phrase, (kind, files) in cases.items():
            command = parse(phrase)
            self.assertIsNotNone(command, phrase)
            self.assertEqual((command.kind, command.files), (kind, files), phrase)
        self.assertEqual(parse('Peux-tu réunir a.pdf et b.pdf dans dossier.pdf').out, 'dossier.pdf')
        self.assertEqual(parse('pivote la page 2 de scan.pdf à gauche').angle, 270)
        self.assertEqual(parse('Le scan relevé.pdf est à l\'envers').angle, 180)
        self.assertEqual(parse('coupe notice.pdf page par page').every, 1)

    def test_keeping_pages_is_never_taken_for_removing_them(self):
        # L'erreur mesurée sur le petit modèle : « garde seulement » compris comme « supprime ».
        self.assertEqual(parse('garde seulement les pages 3 à 7 du bail').kind, 'extraire')
        self.assertEqual(parse('enlève les pages 3 à 7 du bail').kind, 'retirer')

    def test_text_files_and_cleaning(self):
        command = parse('Crée un fichier texte courses.txt avec : lait, œufs, pain')
        self.assertEqual((command.kind, command.name, command.text), ('creer', 'courses.txt', 'lait, œufs, pain'))
        command = parse('Ajoute à courses.txt : beurre')
        self.assertEqual((command.kind, command.name, command.text), ('ajouter', 'courses.txt', 'beurre'))
        command = parse('écris acheter des piles dans courses.txt')
        self.assertEqual((command.kind, command.text), ('ajouter', 'acheter des piles'))
        command = parse('Écris-moi un poème sur l\'hiver dans un fichier texte nommé hiver')
        self.assertEqual((command.kind, command.subject, command.name), ('rediger', 'un poème sur l\'hiver', 'hiver'))
        self.assertEqual(parse('ouvre courses.txt').kind, 'ouvrir')
        self.assertEqual(parse('vide la corbeille').cleaners, ('system.trash',))
        self.assertEqual(parse('fais le ménage').cleaners, tuple(CLEANERS))
        self.assertNotIn('system.trash', parse('vide le cache').cleaners)

    def test_other_sentences_are_left_alone(self):
        for phrase in ('mets la table', 'garde ton calme', 'supprime ce rendez-vous', 'coupe le chauffage', 'tourne la page',
                       'note que j\'aime le café', 'ajoute du lait à ma liste', 'écris un poème', 'sors la poubelle',
                       'nettoie le texte suivant : abc', 'comment fusionner deux pdf ?', 'crée un rendez-vous demain',
                       'extrais le montant de la facture edf', 'fais le ménage dans mes mails',
                       'rappelle-moi de fusionner a.pdf et b.pdf', 'Quel est le code E047 ?'):
            self.assertIsNone(parse(phrase), phrase)

    def test_pages(self):
        self.assertEqual(parse_pages('3 à 7'), [3, 4, 5, 6, 7])
        self.assertEqual(parse_pages('2 et 5'), [2, 5])
        self.assertEqual(parse_pages('1,3,5-8'), [1, 3, 5, 6, 7, 8])
        self.assertEqual(parse_pages('dernière', 9), [9])
        self.assertEqual(pages_label([1, 3, 5, 6, 7, 8]), '1, 3, 5-8')
        for bad, count in (('0', 5), ('7 à 3', 9), ('12', 9), ('aucune', 9)):
            with self.assertRaises(AtelierError):
                parse_pages(bad, count)

    def test_what_the_model_asks_is_checked(self):
        choice = command_from_choice('{"operation": "garder_pages", "fichiers": ["bail.pdf"], "pages": "3-7"}')
        self.assertEqual((choice.kind, choice.files, choice.pages), ('extraire', ['bail.pdf'], '3-7'))
        self.assertEqual(command_from_choice({'operation': 'tourner', 'fichiers': ['a.pdf']}).angle, 180)
        self.assertEqual(command_from_choice({'operation': 'decouper', 'fichiers': ['a.pdf'], 'pages_par_morceau': 5}).every, 5)
        for choice in ({'operation': 'tourner', 'fichiers': ['a.pdf'], 'angle': 45}, {'operation': 'fusionner', 'fichiers': ['a.pdf']},
                       {'operation': 'garder_pages', 'fichiers': ['a.pdf']}, {'operation': 'rm -rf', 'fichiers': ['a.pdf']},
                       {'operation': 'decouper', 'fichiers': ['a.pdf'], 'pages_par_morceau': 0}, 'pas du json',
                       {'operation': 'aucune', 'fichiers': ['a.pdf']}, {'operation': 'enlever_pages', 'fichiers': 'a.pdf'},
                       {'operation': 'enlever_pages', 'fichiers': [], 'pages': '2'}, ['tourner']):
            self.assertIsNone(command_from_choice(choice), choice)

    def test_what_the_model_chose_must_be_written_in_the_request(self):
        ask = 'Dans devis.pdf, je ne veux plus de la page 2'
        self.assertIsNotNone(grounded(Command('retirer', files=['devis.pdf'], pages='2'), ask))
        self.assertIsNone(grounded(Command('retirer', files=['devis.pdf'], pages='2-4'), ask))       # pages inventées
        self.assertIsNone(grounded(Command('retirer', files=['contrat.pdf'], pages='2'), ask))       # fichier inventé
        self.assertIsNotNone(grounded(Command('retirer', files=['Devis.pdf'], pages='2'), ask))
        self.assertIsNotNone(grounded(Command('retirer', files=['bail.pdf'], pages='dernière'),
                                      'enlève la dernière page du bail'))
        # « la dernière » ne laisse pas passer un numéro que la demande ne contient pas.
        self.assertIsNone(grounded(Command('retirer', files=['bail.pdf'], pages='9'), 'enlève la dernière page du bail'))
        self.assertIsNone(grounded(Command('retirer', files=['devis.pdf'], pages='2'),
                                   'Enlève la dernière page, la 4, de devis.pdf'))
        turned = grounded(Command('pivoter', files=['releve.pdf'], pages='1', angle=180),
                          'remets toutes les pages de releve.pdf dans le bon sens')
        self.assertEqual(turned.pages, '')                                  # tout le document, pas « la page 1 »
        self.assertIsNone(grounded(Command('decouper', files=['a.pdf'], every=7), 'coupe a.pdf en petits morceaux'))

    def test_when_the_model_may_propose(self):
        self.assertTrue(wants_pdf('il faudrait mettre les pages du bail.pdf dans le bon sens'))
        self.assertTrue(wants_pdf('colle-moi les deux PDF de la banque en un'))
        for phrase in ('comment fusionner deux pdf ?', 'résume bail.pdf', 'sors-moi le montant de facture.pdf',
                       'tourne la page', 'Résume les pages 2 à 4 de bail.pdf', 'cherche la page du bail.pdf qui parle du loyer',
                       'traduis la page 3 de notice.pdf'):
            self.assertFalse(wants_pdf(phrase), phrase)
        self.assertEqual(draft_name('une lettre de résiliation pour ma salle de sport'), 'Lettre de résiliation')


# ------------------------------------------------------------------------------ PDF
class Pdf(Workshop):
    def setUp(self):
        super().setUp()
        fake_pdf(self.docs / 'bail.pdf', 9)
        fake_pdf(self.docs / 'Factures' / 'facture-edf.pdf', 2)
        fake_pdf(self.docs / 'Factures' / 'facture-eau.pdf', 1)
        fake_pdf(self.docs / 'scan impots.pdf', 3)
        self.before = {p: p.read_bytes() for p in self.docs.rglob('*.pdf')}

    def untouched(self) -> bool:
        return all(path.read_bytes() == content for path, content in self.before.items())

    def test_merging_writes_a_new_file_next_to_the_first(self):
        result = self.ask('Fusionne facture-edf.pdf et facture-eau.pdf')
        self.assertEqual(result['etat'], 'fait')
        self.assertIn('Factures/facture-edf + facture-eau.pdf', result['resume'])
        self.assertIn('n\'ont pas été touchés', result['resume'])
        merged = self.docs / 'Factures' / 'facture-edf + facture-eau.pdf'
        self.assertEqual(_lines(merged), ['facture-edf p1', 'facture-edf p2', 'facture-eau p1'])
        self.assertEqual(result['fichiers'], [str(merged)])
        self.assertTrue(self.untouched())
        self.assertFalse([p for p in self.docs.rglob('.nexus-*')])     # aucun fichier de travail laissé

    def test_keep_remove_and_turn_pass_the_right_pages(self):
        self.ask('garde seulement les pages 3 à 7 du bail')
        self.assertEqual(_lines(self.docs / 'bail - pages 3-7.pdf'), [f'bail p{n}' for n in range(3, 8)])
        self.ask('Enlève la dernière page de bail.pdf')
        self.assertEqual(len(_lines(self.docs / 'bail - sans page 9.pdf')), 8)
        self.ask('Le scan impots.pdf est à l\'envers')
        self.assertEqual(_lines(self.docs / 'scan impots - tourné.pdf'), ['scan impots p1 @180', 'scan impots p2 @180',
                                                                          'scan impots p3 @180'])
        self.ask('pivote la page 2 de scan impots.pdf à gauche')
        self.assertEqual(_lines(self.docs / 'scan impots - tourné (2).pdf')[1], 'scan impots p2 @270')
        self.assertTrue(self.untouched())

    def test_nothing_is_ever_overwritten(self):
        (self.docs / 'bail - pages 1-2.pdf').write_text('à moi\n', encoding='utf-8')
        result = self.ask('Extrais les pages 1 à 2 de bail.pdf')
        self.assertIn('bail - pages 1-2 (2).pdf', result['resume'])
        self.assertEqual((self.docs / 'bail - pages 1-2.pdf').read_text(encoding='utf-8'), 'à moi\n')
        # Même si un fichier du même nom apparaît entre l'annonce et le geste.
        _gesture, detail, _what = self.atelier.plan(parse('Extrais la page 5 de bail.pdf'))
        Path(detail['cible']).write_text('arrivé entre-temps\n', encoding='utf-8')
        done, _summary = self.atelier.do('pdf', detail)
        self.assertNotEqual(done['cible'], detail['cible'])
        self.assertEqual(Path(detail['cible']).read_text(encoding='utf-8'), 'arrivé entre-temps\n')

    def test_splitting_fills_a_new_folder(self):
        result = self.ask('Découpe bail.pdf en morceaux de 4 pages')
        self.assertIn('3 fichiers', result['resume'])
        self.assertEqual(sorted(p.name for p in (self.docs / 'bail - découpé').iterdir()),
                         ['bail - page 9.pdf', 'bail - pages 1-4.pdf', 'bail - pages 5-8.pdf'])
        self.assertIn('Retiré : 3 fichiers', self.autonomy.undo(result['id']))
        self.assertFalse((self.docs / 'bail - découpé').exists())

    def test_what_cannot_be_done_is_said_and_nothing_is_written(self):
        fake_pdf(self.docs / 'coffre.pdf', 2, locked=True)
        before = self.files()
        for phrase, expected in (('Extrais la page 12 de bail.pdf', 'n\'a que 9 pages'),
                                 ('Fusionne bail.pdf et inconnu.pdf', 'Je ne trouve pas « inconnu.pdf »'),
                                 ('Sors la page 1 de facture', 'Plusieurs fichiers correspondent'),
                                 ('Enlève les pages 1 à 9 de bail.pdf', 'aucune page'),
                                 ('Découpe bail.pdf en morceaux de 20 pages', 'rien à découper'),
                                 ('Fusionne bail.pdf et bail.pdf', 'deux fichiers différents'),
                                 ('Extrais la page 1 de coffre.pdf', 'mot de passe')):
            result = self.ask(phrase)
            self.assertEqual(result['etat'], 'refus', phrase)
            self.assertIn(expected, result['resume'], phrase)
        self.assertEqual(self.files(), before)
        self.assertEqual(self.autonomy.acts(), [])

    def test_a_failure_of_the_program_is_reported_and_leaves_nothing(self):
        before = self.files()
        _gesture, detail, what = self.atelier.plan(parse('Extrais la page 2 de bail.pdf'))
        self.tools.fail = 'pdfcraft-cli: cannot parse file'
        result = self.autonomy.handle_workshop('pdf', detail, what)
        self.assertEqual(result['etat'], 'echec')
        self.assertIn('cannot parse file', result['erreur'])
        self.assertEqual(self.files(), before)

    def test_undo_puts_the_copy_aside_unless_it_was_changed(self):
        first = self.ask('Extrais la page 1 de bail.pdf')
        second = self.ask('Extrais la page 2 de bail.pdf')
        self.assertIn('Retiré : « bail - page 1.pdf »', self.autonomy.undo(first['id']))
        self.assertFalse((self.docs / 'bail - page 1.pdf').exists())
        self.assertTrue((self.data / 'annules' / 'bail - page 1.pdf').is_file())      # rien n'est supprimé
        (self.docs / 'bail - page 2.pdf').write_text('annoté depuis\n', encoding='utf-8')
        self.assertIn('modifié ou déplacé depuis', self.autonomy.undo(second['id']))
        self.assertTrue((self.docs / 'bail - page 2.pdf').is_file())
        self.assertTrue(self.untouched())

    def test_the_level_of_the_gesture_decides(self):
        self.autonomy.set_level('pdf', 'demander')
        result = self.ask('Extrais la page 1 de bail.pdf')
        self.assertEqual(result['etat'], 'propose')
        self.assertIn('Rien n\'est fait sans ton « Oui »', sentence(result))
        self.assertFalse((self.docs / 'bail - page 1.pdf').exists())
        self.assertIn('Créé : « bail - page 1.pdf »', self.autonomy.confirm(result['id']))
        self.assertTrue((self.docs / 'bail - page 1.pdf').is_file())
        self.autonomy.set_level('pdf', 'jamais')
        self.assertIn('désactivé', self.ask('Extrais la page 2 de bail.pdf')['resume'])

    def test_a_gesture_chosen_by_the_model_is_only_ever_proposed(self):
        choice = command_from_choice({'operation': 'enlever_pages', 'fichiers': ['bail.pdf'], 'pages': '3-7'})
        result = request(self.atelier, self.autonomy, choice, 'demande', sure=False)
        self.assertEqual(result['etat'], 'propose')
        self.assertIn('sans ses pages 3-7 (4 pages sur 9)', result['resume'])     # on voit ce qui serait fait
        self.assertEqual(len(self.files()), 4)

    def test_without_the_program_nexus_says_how_to_get_it(self):
        atelier = Atelier(self.docs, self.data, pdfcraft=self.docs / 'absent')
        with mock.patch.dict(os.environ, {'PATH': '', 'NEXUS_PDFCRAFT': ''}), \
                mock.patch('nexus.atelier.PDFCRAFT_SYSTEM', self.docs / 'absent'):
            result = request(atelier, self.autonomy, parse('Extrais la page 1 de bail.pdf'), 'demande')
        self.assertEqual(result['etat'], 'refus')
        self.assertIn('nexus atelier installer', result['resume'])


# ------------------------------------------------------------------------------ fichiers texte
class TextFiles(Workshop):
    def test_create_then_append(self):
        result = self.ask('Crée un fichier texte courses.txt avec : lait, œufs, pain')
        self.assertEqual(result['etat'], 'fait')
        self.assertEqual((self.docs / 'courses.txt').read_text(encoding='utf-8'), 'lait, œufs, pain\n')
        self.ask('Ajoute à courses.txt : beurre')
        self.ask('écris acheter des piles dans courses.txt')
        self.assertEqual((self.docs / 'courses.txt').read_text(encoding='utf-8'),
                         'lait, œufs, pain\nbeurre\nacheter des piles\n')
        self.assertEqual(result['fichiers'], [str(self.docs / 'courses.txt')])

    def test_appending_keeps_what_was_there_even_without_a_final_newline(self):
        (self.docs / 'journal.md').write_text('# Journal\nligne sans fin', encoding='utf-8')
        self.ask('note dans journal.md : plombier rappelé')
        self.assertEqual((self.docs / 'journal.md').read_text(encoding='utf-8'), '# Journal\nligne sans fin\nplombier rappelé\n')

    def test_an_existing_file_is_never_replaced(self):
        (self.docs / 'courses.txt').write_text('à moi\n', encoding='utf-8')
        result = self.ask('Crée un fichier texte courses.txt avec : autre chose')
        self.assertEqual(result['etat'], 'refus')
        self.assertIn('existe déjà', result['resume'])
        self.assertEqual((self.docs / 'courses.txt').read_text(encoding='utf-8'), 'à moi\n')

    def test_appending_to_a_missing_file_creates_it(self):
        result = self.ask('note dans journal.txt: rendez-vous pris avec le plombier')
        self.assertIn('Créé : « journal.txt »', result['resume'])

    def test_a_name_never_leads_out_of_the_documents_folder(self):
        outside = Path(self.tmp.name) / 'ailleurs.txt'
        outside.write_text('secret\n', encoding='utf-8')
        for name in ('../../etc/passwd', '/etc/cron.d/x', '.bashrc', 'a/b.txt', 'sous\\dossier.md', '../ailleurs.txt'):
            result = request(self.atelier, self.autonomy, Command('creer', name=name, text='x'), 'essai')
            self.assertEqual(result['etat'], 'fait', name)
            created = Path(result['fichiers'][0])
            self.assertEqual(created.parent, self.docs.resolve(), name)
            self.assertIn(created.suffix, ('.txt', '.md'), name)
            self.assertFalse(created.name.startswith('.'), name)
        self.assertEqual(outside.read_text(encoding='utf-8'), 'secret\n')
        # Un lien posé dans le dossier et qui pointe dehors : NEXUS n'écrit pas à travers.
        (self.docs / 'lien.txt').symlink_to(outside)
        result = self.ask('Ajoute à lien.txt : une ligne')
        self.assertEqual(result['etat'], 'refus')
        self.assertIn('hors des dossiers', result['resume'])
        self.assertFalse((self.docs / 'lien (2).txt').exists())
        self.assertEqual(outside.read_text(encoding='utf-8'), 'secret\n')
        with self.assertRaises(AtelierError):
            self.atelier.do_text({'operation': 'creer', 'cible': str(outside.with_name('dehors.txt')), 'texte': 'x'})
        with self.assertRaises(AtelierError):
            self.atelier.do_text({'operation': 'creer', 'cible': str(self.docs / 'script.sh'), 'texte': 'x'})

    def test_only_readable_text_is_appended_to(self):
        (self.docs / 'photo.txt').write_bytes(b'\xff\xd8\xff\xe0binaire')
        self.assertIn('n\'est pas un fichier texte lisible', self.ask('Ajoute à photo.txt : légende')['resume'])
        self.assertIn('trop long', request(self.atelier, self.autonomy,
                                           Command('creer', name='gros', text='x' * 300_000), 'essai')['resume'])

    def test_undo_removes_the_lines_or_the_file_but_not_your_changes(self):
        created = self.ask('Crée un fichier texte courses.txt avec : lait')
        added = self.ask('Ajoute à courses.txt : beurre')
        self.assertIn('a été modifié', self.autonomy.undo(created['id']))          # il a changé depuis sa création
        self.assertIn('Lignes retirées', self.autonomy.undo(added['id']))
        self.assertEqual((self.docs / 'courses.txt').read_text(encoding='utf-8'), 'lait\n')
        self.assertIn('Retiré : « courses.txt »', self.autonomy.undo(created['id']))
        self.assertEqual(self.files(), [])
        again = self.ask('Crée un fichier texte notes.txt avec : un')
        more = self.ask('Ajoute à notes.txt : deux')
        (self.docs / 'notes.txt').write_text('un\ndeux\ntrois, écrit par moi\n', encoding='utf-8')
        self.assertIn('a changé depuis', self.autonomy.undo(more['id']))
        self.assertEqual((self.docs / 'notes.txt').read_text(encoding='utf-8'), 'un\ndeux\ntrois, écrit par moi\n')
        self.assertEqual(again['etat'], 'fait')

    def test_a_pending_text_is_written_only_after_yes(self):
        self.autonomy.set_level('ecrire', 'demander')
        result = self.ask('Crée un fichier texte idees.txt avec : un livre')
        self.assertEqual((result['etat'], self.files()), ('propose', []))
        self.assertTrue(self.autonomy.dismiss(result['id']))
        self.assertEqual(self.files(), [])

    def test_opening_needs_a_screen(self):
        self.ask('Crée un fichier texte courses.txt avec : lait')
        with mock.patch.dict(os.environ, {'DISPLAY': '', 'WAYLAND_DISPLAY': ''}):
            result = self.ask('ouvre courses.txt')
        self.assertIn('pas d\'écran ici', result['resume'].lower())
        with mock.patch.dict(os.environ, {'DISPLAY': ':9'}), mock.patch('nexus.atelier.subprocess.Popen') as popen, \
                mock.patch.object(Atelier, 'editor', staticmethod(lambda: '/usr/bin/mousepad')):
            result = self.ask('ouvre courses.txt')
        self.assertEqual(result, {'etat': 'ouvert', 'resume': 'Ouvert : courses.txt.'})
        self.assertEqual(popen.call_args.args[0], ['/usr/bin/mousepad', str(self.docs / 'courses.txt')])


# ------------------------------------------------------------------------------ nettoyage
class Cleaning(Workshop):
    def setUp(self):
        super().setUp()
        home = Path(self.tmp.name) / 'maison'
        self.junk = {'thumbnails.cache': [home / 'miniatures' / f't{n}.png' for n in range(3)],
                     'firefox.cache': [home / 'firefox' / 'E1'], 'system.trash': [home / 'corbeille' / 'vieux.pdf']}
        self.kept = [home / 'firefox' / 'logins.json', home / '.bash_history', self.docs / 'contrat.txt']
        for index, path in enumerate([p for paths in self.junk.values() for p in paths] + self.kept):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b'x' * 1024 * (index + 1))
        self.tools.junk = self.junk

    def left(self) -> int:
        return sum(p.is_file() for paths in self.junk.values() for p in paths)

    def test_cleaning_is_always_announced_first_whatever_the_level(self):
        self.autonomy.set_level('nettoyer', 'silence')
        result = self.ask('fais le ménage')
        self.assertEqual(result['etat'], 'propose')
        self.assertIn('15 Ko à libérer', result['resume'])
        self.assertIn('miniatures d\'images (6 Ko, 3 fichiers), cache de Firefox (4 Ko, 1 fichier), corbeille (5 Ko, 1 fichier)',
                      result['resume'])
        self.assertIn('ne se défait pas', result['resume'])
        self.assertEqual(self.left(), 5)
        self.assertFalse([c for c in self.tools.calls if '--clean' in c])

    def test_yes_cleans_only_what_was_listed(self):
        result = self.ask('fais le ménage')
        self.assertEqual(self.autonomy.confirm(result['id']),
                         'Nettoyé : 15 Ko libérés (miniatures d\'images, cache de Firefox, corbeille)')
        self.assertEqual(self.left(), 0)
        self.assertTrue(all(path.is_file() for path in self.kept))
        self.assertIn('ne se défait pas', self.autonomy.undo(result['id']))
        self.assertIn('Rien à nettoyer', self.ask('nettoie l\'ordinateur')['resume'])

    def test_emptying_the_bin_leaves_the_rest(self):
        result = self.ask('vide la corbeille')
        self.assertIn('5 Ko à libérer — corbeille', result['resume'])
        self.autonomy.confirm(result['id'])
        self.assertEqual(self.left(), 4)

    def test_no_and_too_late_delete_nothing(self):
        first = self.ask('fais le ménage')
        self.assertTrue(self.autonomy.dismiss(first['id']))
        late = self.autonomy.handle_workshop('nettoyer', *self.atelier.plan(parse('fais le ménage'))[1:],
                                             now=datetime.now() - timedelta(minutes=45))
        self.assertIn('périmée', self.autonomy.confirm(late['id']))
        self.assertEqual(self.left(), 5)

    def test_the_caged_service_says_it_cannot_see_the_home_folder(self):
        with mock.patch.dict(os.environ, {'NEXUS_SERVICE': '1'}):
            result = self.ask('fais le ménage')
        self.assertEqual(result['etat'], 'refus')
        self.assertIn('dans la fenêtre NEXUS, sur le PC', result['resume'])
        self.assertEqual(self.tools.calls, [])

    def test_only_the_short_list_of_cleaners_can_run(self):
        for cleaner in ('firefox.passwords', 'system.free_disk_space', 'bash.history', 'firefox.cookies', '--all-but-warning'):
            self.assertNotIn(cleaner, CLEANERS)
            with self.assertRaises(AtelierError):
                self.atelier._bleachbit('--clean', [cleaner])
        # Un détail trafiqué dans le journal ne fait pas lancer autre chose.
        with self.assertRaises(AtelierError):
            self.atelier.do_clean({'nettoyeurs': ['system.free_disk_space', 'bash.history']})
        self.assertEqual(self.left(), 5)
        self.assertFalse([c for c in self.tools.calls if '--clean' in c])
        self.assertEqual(self.atelier.available_cleaners(), ['thumbnails.cache', 'firefox.cache', 'system.trash'])


# ------------------------------------------------------------------------------ dans la conversation
class InConversation(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.docs = base / 'Documents'
        fake_pdf(self.docs / 'bail.pdf', 9)
        fake_pdf(self.docs / 'quittance.pdf', 1)
        self.autonomy = Autonomy(':memory:', None)
        self.autonomy.atelier = Atelier(self.docs, base / 'donnees', run=FakeTools())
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

    def test_a_recognised_request_is_done_without_any_model(self):
        answer, turn = self.ask('Fusionne bail.pdf et quittance.pdf')
        self.assertIn('Créé : « bail + quittance.pdf » (10 pages)', answer)
        self.assertEqual(self.chats(), [])
        self.assertEqual(turn.files, [str(self.docs / 'bail + quittance.pdf')])
        self.assertIsNone(turn.act)
        answer, turn = self.ask('Ajoute à courses.txt : lait')
        self.assertIn('Créé : « courses.txt »', answer)
        self.assertEqual(self.chats(), [])

    def test_a_request_the_code_did_not_recognise_is_proposed_by_the_model_never_done(self):
        self.fake.json_reply = {'operation': 'tourner', 'fichiers': ['bail.pdf'], 'pages': '', 'angle': 180}
        answer, turn = self.ask('il faudrait remettre toutes les pages du bail.pdf dans le bon sens')
        self.assertIn('Je te le propose : Créer « bail - tourné.pdf »', answer)
        self.assertIsNotNone(turn.act)
        self.assertFalse((self.docs / 'bail - tourné.pdf').exists())
        self.assertEqual(self.chats()[0]['options']['temperature'], 0.0)
        self.assertEqual(self.chats()[0]['format']['properties']['operation']['enum'][-1], 'aucune')
        self.assertNotIn('tools', self.chats()[0])
        self.assertIn('Créé : « bail - tourné.pdf »', self.autonomy.confirm(turn.act))

    def test_if_the_model_chooses_nothing_the_usual_answer_follows(self):
        self.fake.json_reply = {'operation': 'aucune', 'fichiers': []}
        self.fake.chunks = ['Une page est', ' une face de feuille.']
        answer, turn = self.ask('explique-moi ce qu\'est une page dans un PDF, en une phrase')
        self.assertEqual(answer, 'Une page est une face de feuille.')
        self.assertIsNone(turn.act)
        self.assertEqual(self.autonomy.acts(), [])

    def test_a_drafted_text_is_written_by_the_model_and_saved_by_the_code(self):
        self.fake.chunks = ['Madame, Monsieur,\n', 'Je résilie mon abonnement.']
        answer, turn = self.ask('Rédige une lettre de résiliation pour ma salle de sport dans un fichier')
        saved = self.docs / 'Lettre de résiliation.txt'
        self.assertEqual(saved.read_text(encoding='utf-8'), 'Madame, Monsieur,\nJe résilie mon abonnement.\n')
        self.assertTrue(answer.startswith('Madame, Monsieur,'))
        self.assertIn('Créé : « Lettre de résiliation.txt » (2 lignes)', answer)
        self.assertEqual(turn.files, [str(saved)])
        self.assertNotIn('tools', self.chats()[0])

    def test_a_drafted_text_is_reread_and_rewritten_once_when_a_sentence_repeats(self):
        loop = 'Madame, Monsieur,\n' + 'Je reste à votre disposition pour tout renseignement utile. ' * 3
        self.fake.rounds = [loop, 'Madame, Monsieur,\nJe résilie mon abonnement. Je reste à votre disposition pour tout renseignement utile.']
        answer, _turn = self.ask('Rédige une lettre de résiliation pour ma salle de sport dans un fichier')
        saved = self.docs / 'Lettre de résiliation.txt'
        self.assertEqual(saved.read_text(encoding='utf-8'), 'Madame, Monsieur,\nJe résilie mon abonnement. Je reste à votre disposition pour tout renseignement utile.\n')
        self.assertIn('— Relecture par le code : 1 phrase répétée mot pour mot. Je réécris. —', answer)
        self.assertIn('1 défaut constaté, corrigé en 1 réécriture. Le fichier contient la dernière version, pas la première.', answer)
        self.assertIn('- 1 phrase est répétée mot pour mot', self.chats()[1]['messages'][-1]['content'])
        self.fake.rounds = [loop, loop, loop]                                   # le modèle n'y arrive pas : le code ôte lui-même
        self.ask('Rédige une note pour le voisin dans un fichier')
        note = next(path for path in self.docs.glob('*.txt') if path != saved and path.name != 'courses.txt')
        self.assertEqual(note.read_text(encoding='utf-8').count('Je reste à votre disposition'), 1)

    def test_cleaning_asked_in_conversation_waits_for_yes(self):
        junk = Path(self.tmp.name) / 'corbeille' / 'vieux.pdf'
        junk.parent.mkdir()
        junk.write_bytes(b'x' * 2048)
        self.autonomy.atelier._run.junk = {'system.trash': [junk]}
        answer, turn = self.ask('Vide la corbeille')
        self.assertIn('Je te le propose : Nettoyer l\'ordinateur : 2 Ko à libérer', answer)
        self.assertTrue(junk.is_file())
        self.assertEqual(self.chats(), [])
        self.autonomy.confirm(turn.act)
        self.assertFalse(junk.exists())


# ------------------------------------------------------------------------------ les vrais logiciels, s'ils sont là
def real_pdfcraft() -> Path | None:
    with tempfile.TemporaryDirectory() as tmp:
        return Atelier(Path(tmp), Path.home() / '.local' / 'share' / 'nexus').pdfcraft()


@unittest.skipUnless(real_pdfcraft() and shutil.which('pdfinfo'), 'PdfCraft (nexus atelier installer) ou pdfinfo absent')
class RealPdfCraft(unittest.TestCase):
    def test_the_real_program_obeys_the_same_commands(self):
        import subprocess

        def info(path: Path) -> dict[str, str]:
            out = subprocess.run(['pdfinfo', str(path)], capture_output=True, text=True, check=True).stdout
            return dict(line.split(':', 1) for line in out.splitlines() if ':' in line)
        with tempfile.TemporaryDirectory() as tmp:
            docs = Path(tmp) / 'Documents'
            docs.mkdir()
            write_pdf(docs / 'bail.pdf', [[f'Bail page {n}'] for n in range(1, 10)])
            write_pdf(docs / 'quittance.pdf', [['Quittance']])
            original = (docs / 'bail.pdf').read_bytes()
            atelier = Atelier(docs, Path(tmp) / 'donnees', pdfcraft=real_pdfcraft())
            autonomy = Autonomy(':memory:', None)
            autonomy.atelier = atelier
            expected = {'Fusionne bail.pdf et quittance.pdf': ('bail + quittance.pdf', 10, 0),
                        'garde seulement les pages 3 à 7 du bail': ('bail - pages 3-7.pdf', 5, 0),
                        'Enlève la dernière page de bail.pdf': ('bail - sans page 9.pdf', 8, 0),
                        'Le scan bail.pdf est à l\'envers': ('bail - tourné.pdf', 9, 180)}
            for phrase, (name, pages, rotation) in expected.items():
                result = request(atelier, autonomy, parse(phrase), phrase)
                self.assertEqual(result['etat'], 'fait', result)
                found = info(docs / name)
                self.assertEqual((int(found['Pages']), int(found['Page rot'])), (pages, rotation), phrase)
            result = request(atelier, autonomy, parse('Découpe bail.pdf en morceaux de 4 pages'), 'essai')
            self.assertEqual(sorted(p.name for p in (docs / 'bail - découpé').iterdir()),
                             ['bail - page 9.pdf', 'bail - pages 1-4.pdf', 'bail - pages 5-8.pdf'])
            self.assertEqual((docs / 'bail.pdf').read_bytes(), original)
            autonomy.close()


@unittest.skipUnless(any((folder / 'bleachbit' / 'CLI.py').is_file() for folder in BLEACHBIT_DIRS), 'BleachBit absent')
class RealBleachBit(unittest.TestCase):
    def test_the_real_program_cleans_a_throwaway_home_and_nothing_else(self):
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp) / 'maison'
            junk = [home / '.cache' / 'thumbnails' / 'normal' / 'a.png', home / '.local' / 'share' / 'Trash' / 'files' / 'vieux.pdf']
            kept = [home / 'Documents' / 'contrat.txt', home / '.bash_history', home / '.mozilla' / 'firefox' / 'logins.json']
            for path in junk + kept:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b'x' * 4096)
            (home / '.local' / 'share' / 'Trash' / 'info').mkdir()
            env = {'HOME': str(home), 'XDG_CACHE_HOME': str(home / '.cache'), 'XDG_DATA_HOME': str(home / '.local' / 'share'),
                   'XDG_CONFIG_HOME': str(home / '.config')}
            with mock.patch.dict(os.environ, env):
                os.environ.pop('DISPLAY', None)                     # comme un service : aucune session ouverte
                atelier = Atelier(home / 'Documents', Path(tmp) / 'donnees')
                autonomy = Autonomy(':memory:', None)
                autonomy.atelier = atelier
                result = request(atelier, autonomy, parse('fais le ménage'), 'essai')
                self.assertEqual(result['etat'], 'propose', result)
                self.assertIn('8 Ko à libérer', result['resume'])
                self.assertTrue(all(path.is_file() for path in junk))
                self.assertIn('Nettoyé : 8 Ko libérés', autonomy.confirm(result['id']))
                autonomy.close()
            self.assertFalse(any(path.exists() for path in junk))
            self.assertTrue(all(path.is_file() for path in kept))


if __name__ == '__main__':
    unittest.main()
