"""La santé des disques, lue sur des réponses d'UDisks de la même forme que les vraies (modèles inventés)."""
import json
import unittest

from nexus.disques import Disks, concerns, report
from nexus.health import Health

U = 'org.freedesktop.UDisks2'
D = '/org/freedesktop/UDisks2/drives/'


def value(kind, data):
    return {'type': kind, 'data': data}


def drive(model, size=500_000_000_000, **more):
    base = {'Model': value('s', model), 'Vendor': value('s', ''), 'Size': value('t', size), 'RotationRate': value('i', 7200), 'Optical': value('b', False),
            'Removable': value('b', False), 'MediaRemovable': value('b', False), 'ConnectionBus': value('s', ''), 'MediaCompatibility': value('as', [])}
    return {**base, **more}


def ata(**more):
    base = {'SmartSupported': value('b', True), 'SmartEnabled': value('b', True), 'SmartUpdated': value('t', 1_760_000_000), 'SmartFailing': value('b', False),
            'SmartPowerOnSeconds': value('t', 3600 * 24 * 400), 'SmartTemperature': value('d', 308.15), 'SmartNumBadSectors': value('x', 0),
            'SmartNumAttributesFailing': value('i', 0)}
    return {**base, **more}


def nvme(warnings=(), **more):
    return {'SmartUpdated': value('t', 1_760_000_000), 'SmartPowerOnHours': value('t', 2400), 'SmartTemperature': value('q', 315),
            'SmartCriticalWarning': value('as', list(warnings)), **more}


def bus(objects, details=None):
    def run(argv):
        if 'GetManagedObjects' in argv:
            return 0, json.dumps({'type': 'a{oa{sa{sv}}}', 'data': [objects]})
        return 0, json.dumps({'type': 'a{sv}', 'data': [details or {}]})
    return Disks(run)


class Reading(unittest.TestCase):
    def test_a_healthy_disk(self):
        text = report(bus({D + 'a': {f'{U}.Drive': drive('ESSAI 500'), f'{U}.Drive.Ata': ata()}}))
        self.assertIn('ESSAI 500', text)
        self.assertIn('aucun signe de panne', text)
        self.assertIn('35 °C', text)
        self.assertIn('400 jours de marche', text)
        self.assertIn('la sauvegarde reste indispensable', text)

    def test_a_disk_that_announces_its_end_comes_first(self):
        disks = bus({D + 'a': {f'{U}.Drive': drive('BON'), f'{U}.Drive.Ata': ata()},
                     D + 'b': {f'{U}.Drive': drive('MALADE'), f'{U}.Drive.Ata': ata(SmartFailing=value('b', True), SmartNumBadSectors=value('x', 12))}})
        text = report(disks)
        self.assertLess(text.index('MALADE'), text.index('BON'))
        self.assertIn('EN DANGER', text)
        self.assertIn('12 secteur(s) défectueux', text)
        self.assertIn('copie tes fichiers ailleurs', text)

    def test_an_ssd_whose_size_is_announced_as_zero_is_still_shown(self):
        # Vu en vrai : UDisks annonce Size = 0 pour un SSD NVMe ; la taille est celle du volume.
        disks = bus({D + 'n': {f'{U}.Drive': drive('SSD ESSAI', 0, RotationRate=value('i', 0)), f'{U}.NVMe.Controller': nvme(['degraded'])},
                     '/org/freedesktop/UDisks2/block_devices/nvme0n1': {f'{U}.Block': {'Drive': value('o', D + 'n'), 'Size': value('t', 64_000_000)}}},
                    {'percent_used': value('y', 3)})
        text = report(disks)
        self.assertIn('SSD ESSAI (64 Mo', text)
        self.assertIn('EN DANGER, sa fiabilité est dégradée', text)
        self.assertIn('usé à 3 %', text)

    def test_wear_and_heat_are_to_be_watched(self):
        disk = bus({D + 'n': {f'{U}.Drive': drive('SSD'), f'{U}.NVMe.Controller': nvme(SmartTemperature=value('q', 353))}}, {'percent_used': value('y', 95)}).read()[0]
        self.assertEqual(disk.state, 'surveiller')
        self.assertIn('95 % de la durée de vie', ' '.join(disk.reasons))
        self.assertIn('trop chaud', ' '.join(disk.reasons))

    def test_a_silent_disk_is_never_said_to_be_fine(self):
        text = report(bus({D + 'a': {f'{U}.Drive': drive('MUET', ConnectionBus=value('s', 'usb'))}}))
        self.assertIn('ne donne pas son état de santé', text)
        self.assertIn('je ne peux pas dire', text)

    def test_no_answer_from_the_system(self):
        self.assertIn('Je ne peux pas lire', report(Disks(lambda argv: (1, ''))))
        self.assertIn('Je ne peux pas lire', report(Disks(lambda argv: (0, 'pas du JSON'))))

    def test_optical_drives_and_empty_readers_are_left_out(self):
        disks = bus({D + 'cd': {f'{U}.Drive': drive('GRAVEUR', MediaCompatibility=value('as', ['optical_cd']))}, D + 'x': {f'{U}.Drive': drive('LECTEUR', 0)}})
        self.assertEqual(report(disks), 'Aucun disque visible par le système.')


class Watching(unittest.TestCase):
    def test_the_watch_warns_about_a_dying_disk_only(self):
        bad = bus({D + 'b': {f'{U}.Drive': drive('MALADE'), f'{U}.Drive.Ata': ata(SmartFailing=value('b', True))}})
        found = [f for f in Health(disques=bad).check() if f.key.startswith('smart:')]
        self.assertEqual([(f.key, f.level) for f in found], [('smart:MALADE', 'critical')])
        for quiet in (bus({D + 'a': {f'{U}.Drive': drive('BON'), f'{U}.Drive.Ata': ata()}}), Disks(lambda argv: (1, ''))):
            self.assertEqual([f for f in Health(disques=quiet).check() if f.key.startswith('smart:')], [])

    def test_the_sentences(self):
        for question in ('Mes disques vont bien ?', 'dans quel état est le SSD ?'):
            self.assertTrue(concerns(question), question)
        for question in ('reste-t-il de la place sur le disque ?', 'quel disque dur acheter ?', 'comment vas-tu ?'):
            self.assertFalse(concerns(question), question)


if __name__ == '__main__':
    unittest.main()
