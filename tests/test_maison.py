"""La maison : NEXUS branché sur Home Assistant (un faux, calqué sur la version 2026.12.0 essayée en vrai)."""
from __future__ import annotations

from datetime import datetime, timedelta
import json
from pathlib import Path
import tempfile
import unittest

from nexus.agenda import Agenda
from nexus.autonomy import Autonomy
from nexus.health import Health
from nexus.journal import gather, render
from nexus.library import Library
from nexus.maison import (IMAGE, Installer, Maison, MaisonError, apply_command, parse_command, quadlet)
from nexus.planner import Planner
from nexus.router import plan
from nexus.tools import Env, Toolbox
from tests.fake_ha import FakeHomeAssistant


class MaisonCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.ha = FakeHomeAssistant().__enter__()
        self.maison = Maison(self.root / 'conf' / 'maison.json', self.root / 'conf' / 'maison.cle')

    def tearDown(self):
        self.ha.__exit__()
        self.tmp.cleanup()

    def plug(self) -> Maison:
        self.maison.connect(self.ha.url, self.ha.new_key())
        return self.maison


class ConnectTest(MaisonCase):
    def test_a_new_home_assistant_is_finished_by_nexus_which_keeps_a_private_key(self):
        key = self.maison.onboard(self.ha.url, 'Romain', 'romain', 'un-mot-de-passe-solide')
        self.assertTrue(key.startswith('llat-'))
        config = self.maison.connect(self.ha.url + '/', key)
        self.assertEqual(config['location_name'], 'Maison des tests')
        self.assertTrue(self.maison.configured())
        self.assertEqual(self.maison.key_path.stat().st_mode & 0o777, 0o600)    # la clé n'est lisible que par son propriétaire
        self.assertNotIn(key, self.maison.settings_path.read_text())
        with self.assertRaisesRegex(MaisonError, 'déjà un propriétaire'):
            self.maison.onboard(self.ha.url, 'Intrus', 'intrus', 'autre-mot-de-passe')

    def test_a_wrong_key_or_address_is_refused_before_anything_is_kept(self):
        with self.assertRaisesRegex(MaisonError, 'refuse la clé'):
            self.maison.connect(self.ha.url, 'llat-' + 'x' * 40)
        with self.assertRaisesRegex(MaisonError, 'illisible'):
            self.maison.connect(self.ha.url, 'trop court')
        with self.assertRaisesRegex(MaisonError, 'invalide'):
            self.maison.connect('ftp://maison/', self.ha.new_key())
        self.assertFalse(self.maison.configured())

    def test_the_installer_writes_a_pinned_rootless_container_and_connects_once(self):
        installer = Installer(self.maison, self.root / 'ha', self.root / 'units', run=lambda argv: (0, ''))
        unit = installer.write(['/dev/serial/by-id/usb-Sonoff_Zigbee-if00'])
        text = unit.read_text()
        self.assertIn(f'Image={IMAGE}', text)
        self.assertIn('@sha256:', IMAGE)                              # une version figée, jamais « latest »
        self.assertIn('Network=host', text)
        self.assertIn(f'Volume={self.root / "ha"}:/config:Z', text)
        self.assertIn('AddDevice=/dev/serial/by-id/usb-Sonoff_Zigbee-if00', text)
        self.assertNotIn('Privileged', text)
        message, password = installer.connect(self.ha.url, 'Romain', 'romain')
        self.assertIn('branché', message)
        self.assertGreaterEqual(len(password), 12)
        self.assertTrue(self.maison.configured())
        message, password = installer.connect(self.ha.url, 'Romain', 'romain')
        self.assertIn('déjà un propriétaire', message)
        self.assertIsNone(password)
        self.assertIn('Podman manque', Installer(self.maison, self.root, self.root, run=lambda a: (127, '')).missing())

    def test_quadlet_has_no_device_by_default(self):
        self.assertNotIn('AddDevice', quadlet(Path('/srv/ha')))


class ReadTest(MaisonCase):
    def test_the_house_is_summed_up_for_the_dialogue_and_the_morning(self):
        maison = self.plug()
        text = maison.overview()
        self.assertIn('Température chambre : 18.2 °C', text)
        self.assertIn('Chauffage du séjour : chauffe, 19.5 °C, consigne 20 °C', text)
        self.assertIn('Allumés : Lumière du salon ; Prise cafetière', text)
        self.assertIn('Ouverts : Fenêtre de la cuisine ; Volet de la chambre', text)
        self.assertIn('Piles faibles : Pile détecteur de fumée : 9 %', text)
        self.assertIn('Injoignables : Lumière de la terrasse', text)
        self.assertIn("Jamais commandés d'ici : Alarme, Porte du garage, Porte d'entrée", text)
        lines = maison.morning_lines()
        self.assertIn('Piles à changer : Pile détecteur de fumée : 9 %', lines)
        cards = {c['entite']: c for c in maison.cards()}
        self.assertEqual(cards['lock.entree']['actions'], [])
        self.assertTrue(cards['lock.entree']['interdit'])
        self.assertEqual(cards['light.salon']['actions'], ['allumer', 'eteindre'])
        self.assertEqual(cards['light.terrasse']['actions'], [])           # injoignable : rien à commander
        self.assertEqual(cards['climate.sejour']['consigne'], 20)

    def test_the_tool_reads_the_house_and_the_router_calls_it(self):
        toolbox = Toolbox(Env(maison=self.plug()))
        self.assertIn('Lumière du salon', toolbox.call('maison', {}))
        self.assertIn('non branchée', Toolbox(Env()).call('maison', {}))
        for question in ('Il fait combien dans la chambre ?', 'Qu\'est-ce qui est allumé à la maison ?',
                         'Le chauffage est réglé sur combien ?', 'Quelles piles faut-il changer ?'):
            self.assertIn(('maison', {}), plan(question), question)
        self.assertNotIn(('maison', {}), plan('Mon PC chauffe, pourquoi ?'))

    def test_health_says_when_home_assistant_is_silent(self):
        maison = self.plug()
        health = Health(maison=maison)
        self.assertEqual([f.key for f in health.check()], [])
        self.ha.down = True
        found = health.check()
        self.assertEqual([(f.key, f.level) for f in found], [('maison', 'warning')])
        self.assertIn('Home Assistant ne répond pas', found[0].title)
        self.assertEqual(Health(maison=Maison(self.root / 'x.json', self.root / 'x.cle')).check(), [])   # pas branché : rien

    def test_the_morning_journal_has_a_house_section(self):
        edition = gather(datetime(2026, 12, 8, 6, 30), maison=self.plug())
        self.assertIn('Encore allumé : Lumière du salon, Prise cafetière', edition.maison)
        self.assertIn('La maison', render(edition))


class CommandTest(MaisonCase):
    def test_only_allowed_devices_and_never_locks_alarms_or_gates(self):
        maison = self.plug()
        for entity in ('lock.entree', 'alarm_control_panel.maison', 'cover.garage'):
            with self.assertRaisesRegex(MaisonError, 'jamais'):
                maison.allow(entity)
            with self.assertRaisesRegex(MaisonError, 'jamais'):
                maison.act(entity, 'ouvrir')
        with self.assertRaisesRegex(MaisonError, 'capteur'):
            maison.allow('sensor.temperature_chambre')
        self.assertEqual(maison.allow('light.salon').name, 'Lumière du salon')
        self.assertEqual(maison.allowed(), ['light.salon'])
        maison.allow('light.salon', False)
        self.assertEqual(maison.allowed(), [])
        self.assertFalse(any(call[0].startswith('lock.') for call in self.ha.calls))

    def test_commands_are_checked_done_and_undone(self):
        maison = self.plug()
        what, undo = maison.act('light.salon', 'eteindre')
        self.assertEqual(what, 'Éteindre « Lumière du salon »')
        self.assertEqual(self.ha.states['light.salon']['state'], 'off')
        self.assertEqual(maison.undo({**undo, 'action': 'eteindre'}), 'Allumer « Lumière du salon »')
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')
        what, undo = maison.act('climate.sejour', 'regler', 18.3)
        self.assertEqual(what, 'Régler « Chauffage du séjour » à 18.5 °C')            # au demi-degré
        maison.undo({**undo, 'action': 'regler'})
        self.assertEqual(self.ha.states['climate.sejour']['attributes']['temperature'], 20)
        for args, why in (((('climate.sejour', 'regler', 28)), 'entre 7 et 25'), ((('light.salon', 'ouvrir')), 'ne sait pas'),
                          ((('light.terrasse', 'allumer')), 'injoignable'), ((('light.SALON;rm', 'allumer')), 'invalide')):
            with self.assertRaisesRegex(MaisonError, why):
                maison.act(*args)

    def test_french_phrases_are_read_by_the_code(self):
        self.assertEqual(parse_command('Éteins la lumière du salon'), ('eteindre', 'la lumiere du salon', None))
        self.assertEqual(parse_command('Peux-tu allumer la cuisine stp ?'), ('allumer', 'la cuisine', None))
        self.assertEqual(parse_command('Mets le chauffage à 19,5°'), ('regler', 'le chauffage', 19.5))
        self.assertEqual(parse_command('ferme le volet de la chambre'), ('fermer', 'le volet de la chambre', None))
        for not_a_command in ('Quelle température fait-il ?', 'allume', 'Comment fermer un PDF ?'):
            self.assertIsNone(parse_command(not_a_command), not_a_command)


class GestureTest(MaisonCase):
    """Une commande dite dans le dialogue devient le geste « appareil » : demandé avant, par défaut."""

    def setUp(self):
        super().setUp()
        self.plug()
        self.library = Library(self.root / 'bib.sqlite3', self.root / 'docs', None, embed_model=None, ocr=False)
        self.planner = Planner(':memory:')
        self.autonomy = Autonomy(self.root / 'activite.sqlite3', self.root / 'autonomie.json', library=self.library,
                                 agenda=Agenda(':memory:'), planner=self.planner)
        self.autonomy.maison = self.maison
        self.maison.allow('light.salon')
        self.maison.allow('climate.sejour')

    def tearDown(self):
        self.autonomy.close()
        self.library.close()
        self.planner.close()
        super().tearDown()

    def test_asking_in_the_dialogue_proposes_and_nothing_moves_before_yes(self):
        reply = apply_command(self.maison, self.autonomy, 'Éteins la lumière du salon')
        self.assertIn('Je te le propose : Éteindre « Lumière du salon »', reply)
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')            # rien n'a bougé
        act = self.autonomy.acts()[0]
        self.assertEqual((act['geste'], act['etat']), ('appareil', 'propose'))
        self.assertIn('Éteindre « Lumière du salon »', self.planner.notifications()[0]['texte'])
        self.assertEqual(self.autonomy.confirm(act['id']), 'Fait : Éteindre « Lumière du salon »')
        self.assertEqual(self.ha.states['light.salon']['state'], 'off')
        self.assertEqual(self.autonomy.undo(act['id']), 'Défait : Allumer « Lumière du salon »')
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')

    def test_a_level_can_let_it_act_at_once_or_never(self):
        self.autonomy.set_level('appareil', 'prevenir')
        self.assertEqual(apply_command(self.maison, self.autonomy, 'mets le chauffage à 18'),
                         'Fait : Régler « Chauffage du séjour » à 18 °C.')
        self.assertEqual(self.ha.states['climate.sejour']['attributes']['temperature'], 18)
        self.autonomy.set_level('appareil', 'jamais')
        self.assertIn('désactivées', apply_command(self.maison, self.autonomy, 'éteins la lumière du salon'))
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')

    def test_what_is_not_allowed_is_explained_not_done(self):
        self.assertIn('ne se commande jamais', apply_command(self.maison, self.autonomy, 'ouvre la porte d\'entrée'))
        self.assertIn('nexus maison autoriser light.cuisine',
                      apply_command(self.maison, self.autonomy, 'allume la lumière de la cuisine'))
        self.assertIsNone(apply_command(self.maison, self.autonomy, 'ferme la parenthèse'))       # pas un appareil : au modèle
        self.assertIn('ne sait pas', apply_command(self.maison, self.autonomy, 'ouvre la lumière du salon'))
        self.assertEqual(self.ha.calls, [])
        self.assertEqual(self.autonomy.acts(), [])

    def test_an_unanswered_command_expires_after_half_an_hour(self):
        apply_command(self.maison, self.autonomy, 'éteins la lumière du salon')
        act = self.autonomy.acts()[0]
        self.autonomy.prune(datetime.now() + timedelta(minutes=20))
        self.assertEqual(self.autonomy.get(act['id'])['etat'], 'propose')
        self.autonomy.prune(datetime.now() + timedelta(minutes=31))
        self.assertEqual(self.autonomy.get(act['id'])['etat'], 'perime')
        self.assertEqual(self.autonomy.confirm(act['id']), 'Cette proposition n\'est plus en attente.')
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')

    def test_a_device_that_fails_is_said_and_not_retried(self):
        self.ha.states['light.salon']['state'] = 'unavailable'
        self.assertIn('injoignable', apply_command(self.maison, self.autonomy, 'éteins la lumière du salon'))
        self.assertEqual(self.autonomy.acts(), [])                                 # dit tout de suite, rien d'inscrit
        self.ha.states['light.salon']['state'] = 'on'
        self.assertIn('Je te le propose', apply_command(self.maison, self.autonomy, 'éteins la lumière du salon'))
        self.ha.states['light.salon']['state'] = 'unavailable'                      # tombé entre la demande et le « Oui »
        act = self.autonomy.acts()[0]
        self.assertIn('Impossible', self.autonomy.confirm(act['id']))
        self.assertIn('injoignable', self.autonomy.confirm(act['id']) + self.autonomy.get(act['id'])['detail']['erreur'])
        self.assertEqual(self.autonomy.get(act['id'])['etat'], 'echec')
        self.assertEqual(self.ha.calls, [])

    def test_the_assistant_answers_commands_before_the_model(self):
        from nexus.assistant import Assistant
        from nexus.memory import Store

        class NoModel:
            def __getattr__(self, name):
                raise AssertionError('le modèle ne doit pas être consulté pour une commande')

        with Store(':memory:') as store:
            toolbox = Toolbox(Env(maison=self.maison, autonomy=self.autonomy))
            assistant = Assistant(NoModel(), store, toolbox=toolbox)
            conversation = store.new_conversation()
            text = ''.join(i for i in assistant.reply(conversation, 'qwen3:4b', 'Éteins la lumière du salon', '')
                           if isinstance(i, str))
        self.assertIn('Je te le propose', text)


from tests.test_server import ServerCase       # noqa: E402  (après les tests de la maison seule)


class ServerMaisonTest(ServerCase):
    """L'API que l'appli « Tableau de bord » utilise pour la maison."""
    autonomous = True

    def setUp(self):
        super().setUp()
        self.ha = FakeHomeAssistant().__enter__()
        self.addCleanup(self.ha.__exit__)
        root = Path(self.tmp.name)
        self.maison = Maison(root / 'config' / 'maison.json', root / 'config' / 'maison.cle')
        self.home.maison = self.maison
        self.home.autonomy.maison = self.maison
        self.home.assistant.toolbox.env.maison = self.maison      # sur le PC, tous trois viennent des mêmes réglages

    def test_not_plugged_then_plugged(self):
        self.pair()
        self.assertEqual(self.call('GET', '/api/maison')[1]['branche'], False)
        self.assertFalse(self.call('GET', '/api/etat')[1]['maison'])
        self.maison.connect(self.ha.url, self.ha.new_key())
        data = self.call('GET', '/api/maison')[1]
        self.assertTrue(data['branche'])
        self.assertEqual(data['nom'], 'Maison des tests')
        cards = {c['entite']: c for c in data['appareils']}
        self.assertEqual(cards['light.salon']['actions'], ['allumer', 'eteindre'])
        self.assertTrue(cards['lock.entree']['interdit'])
        self.assertIn('Pile détecteur de fumée : 9 %', data['resume']['batteries'])
        self.assertTrue(self.call('GET', '/api/etat')[1]['maison'])

    def test_a_tap_on_the_phone_acts_at_once_but_never_on_a_lock(self):
        self.maison.connect(self.ha.url, self.ha.new_key())
        self.assertEqual(self.call('POST', '/api/maison/commande', {'entite': 'light.salon', 'action': 'eteindre'},
                                   cookie=None)[0], 401)                       # appareil non appairé : rien
        self.pair()
        status, data, _h = self.call('POST', '/api/maison/commande', {'entite': 'light.salon', 'action': 'eteindre'})
        self.assertEqual((status, data['message']), (200, 'Éteindre « Lumière du salon » : fait.'))
        self.assertEqual(self.ha.states['light.salon']['state'], 'off')
        status, data, _h = self.call('POST', '/api/maison/commande', {'entite': 'lock.entree', 'action': 'ouvrir'})
        self.assertEqual(status, 409)
        self.assertIn('jamais', data['erreur'])
        self.assertEqual(self.call('POST', '/api/maison/commande', {'entite': 'climate.sejour', 'action': 'regler',
                                                                     'valeur': True})[0], 400)
        self.assertEqual(self.call('POST', '/api/maison/commande', {'entite': 'light.salon', 'action': 'eteindre'},
                                   headers={'X-Nexus': None})[0], 403)          # pas le script de l'appli : refusé
        self.assertEqual(self.call('POST', '/api/maison/commande', {'entite': 'climate.sejour', 'action': 'regler',
                                                                     'valeur': 19})[0], 200)
        self.assertEqual(self.ha.states['climate.sejour']['attributes']['temperature'], 19)

    def test_the_phone_chooses_what_nexus_may_command_and_answers_its_proposals(self):
        self.maison.connect(self.ha.url, self.ha.new_key())
        self.pair()
        status, data, _h = self.call('POST', '/api/maison/autoriser', {'entite': 'light.salon', 'autorise': True})
        self.assertEqual((status, data['autorises']), (200, ['light.salon']))
        self.assertEqual(self.call('POST', '/api/maison/autoriser', {'entite': 'lock.entree', 'autorise': True})[0], 409)
        events = self.ask('Éteins la lumière du salon')
        self.assertIn('Je te le propose', json.dumps(events, ensure_ascii=False))
        waiting = self.call('GET', '/api/maison')[1]['propositions']
        self.assertEqual([w['resume'] for w in waiting], ['Éteindre « Lumière du salon »'])
        self.assertEqual(self.ha.states['light.salon']['state'], 'on')
        status, data, _h = self.call('POST', f"/api/activite/{waiting[0]['id']}/valider", {})
        self.assertEqual(data['message'], 'Fait : Éteindre « Lumière du salon »')
        self.assertEqual(self.ha.states['light.salon']['state'], 'off')
        self.assertEqual(self.call('GET', '/api/maison')[1]['propositions'], [])


if __name__ == '__main__':
    unittest.main()
