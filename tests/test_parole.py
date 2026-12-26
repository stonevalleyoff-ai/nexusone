"""La parole : le texte devient audible, la voix suit la réponse, et le micro sait quand la question est finie.

Piper, le micro et le haut-parleur sont remplacés par de petits programmes : ces tests portent sur la mécanique
de NEXUS. Les vrais moteurs ont été essayés à part (voir le README).
"""
from __future__ import annotations

from array import array
import io
import math
from pathlib import Path
import sys
import tempfile
import threading
import time
import unittest
from unittest import mock
import wave
import zipfile

from nexus import parole
from nexus.assistant import SPOKEN_GUIDANCE, Assistant, Turn
from nexus.memory import Store
from nexus.ollama import OllamaClient, OllamaError
from nexus.parole import (COMPILED, FRAME, PIPER, RATE, TIMBRES, Detector, Dialogue, Microphone, Phrases, Speaker, Speech,
                          is_consent, is_goodbye, spoken)
from tests.fake_ollama import FakeOllama

FAKE_PIPER = '''"""Un faux Piper : un fichier son par ligne lue, annoncé sur la sortie d'erreur comme le vrai."""
import itertools, sys, wave
folder = sys.argv[sys.argv.index('-d') + 1]
for number in itertools.count():
    line = sys.stdin.readline()
    if not line:
        break
    if 'panne' in line:
        print('Traceback: boum', file=sys.stderr, flush=True)
        sys.exit(1)
    path = f'{folder}/{number}.wav'
    with wave.open(path, 'wb') as out:
        out.setnchannels(1); out.setsampwidth(2); out.setframerate(22050)
        out.writeframes(b'\\1\\0' * len(line.strip()) * 100)
    print('INFO:__main__:Wrote ' + path, file=sys.stderr, flush=True)
'''


def fake_speech(base: Path) -> Speech:
    speech = Speech(base, system=base / 'rien')
    package = base / 'piper' / 'piper_tts'
    package.mkdir(parents=True)
    (package / '__init__.py').write_text('')
    (package / '__main__.py').write_text(FAKE_PIPER)
    (base / 'piper' / 'VERSION').write_text(Speech.signature())
    voices = base / 'voix'
    voices.mkdir()
    for timbre in TIMBRES.values():
        (voices / timbre.model).write_bytes(b'modele')
        (voices / (timbre.model + '.json')).write_text('{}')
    return speech


def tone(seconds: float, volume: float = 6000) -> bytes:
    return array('h', (int(volume * math.sin(2 * math.pi * 200 * n / RATE)) for n in range(int(seconds * RATE)))).tobytes()


def room(seconds: float) -> bytes:
    return array('h', ((n * 7919) % 41 - 20 for n in range(int(seconds * RATE)))).tobytes()


def follow(sound: bytes, **options) -> tuple[Detector, str, float]:
    detector, state, position = Detector(**options), '', 0
    for position in range(0, len(sound) - FRAME * 2 + 1, FRAME * 2):
        state = detector.feed(sound[position:position + FRAME * 2])
        if state in ('fin', 'rien'):
            break
    return detector, state, position / 2 / RATE


class SpokenTextTest(unittest.TestCase):
    def test_nexus_says_its_own_name_in_full(self):
        self.assertEqual(spoken('Je suis NEXUS. Nexus est prêt.'), 'Je suis Nexusse. Nexusse est prêt.')      # Piper disait « nexu »

    def test_formatting_units_and_addresses_become_words(self):
        for written, said in (
                ('Il reste **12 500 Mo** (3.5 Go) sur `/home`.', 'Il reste 12500 mégaoctets (3,5 gigaoctets) sur /home.'),
                ('- Le CPU est à 45 °C, à 3,2 GHz.', 'Le CPU est à 45 degrés, à 3,2 gigahertz.'),
                ('252,0 Go utilisés', '252 gigaoctets utilisés'),
                ('Rendez-vous à 14h05 le 2026-12-25', 'Rendez-vous à 14 heures 5 le 25 décembre 2026'),
                ('Le 01/02/2027 à 9h', 'Le premier février 2027 à 9 heures'),
                ('Voir [la notice](https://exemple.fr/a?b=c) ou https://exemple.fr', 'Voir la notice ou le lien affiché'),
                ('« pong.py » est prêt 🎮 → ouvre-le', 'pong point py est prêt, ouvre-le'),
                ('⚠️', ''), ('***', '')):
            self.assertEqual(spoken(written), said, written)

    def test_an_impossible_date_is_left_alone(self):
        self.assertEqual(spoken('2026-13-45'), '2026-13-45')

    def test_sentences_come_out_as_soon_as_they_are_complete(self):
        cutter = Phrases()
        self.assertEqual(cutter.feed('Il fait beau. Il fer'), ['Il fait beau.'])
        self.assertEqual(cutter.feed('a froid demain.'), [])                    # peut-être « demain.txt »
        self.assertEqual(cutter.flush(), ['Il fera froid demain.'])

    def test_abbreviations_and_numbers_do_not_cut_a_sentence(self):
        text = 'M. Durand arrive à 9.5 km. Il est en retard.\n1. Premier point.\n'
        cutter, out = Phrases(), []
        for char in text:
            out += cutter.feed(char)
        self.assertEqual(out, ['M. Durand arrive à 9,5 kilomètres.', 'Il est en retard.', 'Premier point.'])

    def test_code_and_tables_stay_on_the_screen(self):
        cutter = Phrases()
        text = 'Voici.\n```python\nprint("a. b")\n# fin. vraiment\n```\n| a | b |\n|---|---|\nVoilà.\n```\nx\n```\n'
        out = cutter.feed(text) + cutter.flush()
        self.assertEqual(out, ['Voici.', parole.CODE_NOTE, 'Voilà.'])

    def test_a_long_answer_is_cut_short_and_says_so(self):
        cutter = Phrases(limit=60)
        out = cutter.feed('Une phrase de trente caractères. ' * 6) + cutter.flush()
        self.assertEqual(len(out), 2)
        self.assertEqual(out[-1], parole.REST_NOTE)

    def test_a_long_first_sentence_starts_at_its_first_comma(self):
        cutter = Phrases()
        self.assertEqual(cutter.feed('Le ciel est bleu parce que la lumière du soleil est diffusée, et le bleu'),
                         ['Le ciel est bleu parce que la lumière du soleil est diffusée,'])

    def test_a_proposal_is_said_briefly(self):
        said = spoken('Rien n\'est fait sans ton « Oui » : bouton sous ce message, activité de NEXUS, ou nexus activite valider 1.')
        self.assertEqual(said, 'J\'attends ton clic sur Oui, à l\'écran.')

    def test_goodbye_and_consent_are_whole_sentences(self):
        for text in ('Merci, c\'est tout.', 'Stop !', 'Merci Nexus', 'Au revoir', 'C’est bon, merci'):
            self.assertTrue(is_goodbye(text), text)
        for text in ('Merci de regarder mon agenda', 'Arrête la lumière', 'Non merci', 'Bon', 'Tout', ''):
            self.assertFalse(is_goodbye(text), text)
        for text in ('Oui.', 'Oui, vas-y.', 'Non', 'D’accord', 'Oui, vas-y, Jacques.'):
            self.assertTrue(is_consent(text), text)
        for text in ('Oui mais quelle heure est-il à Paris ?', 'Ouistiti', 'Quelle heure est-il ?'):
            self.assertFalse(is_consent(text), text)


class SpeechTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.speech = fake_speech(Path(self.tmp.name) / 'voix')

    def tearDown(self):
        self.tmp.cleanup()

    def test_each_sentence_gives_its_sound_and_leaves_no_file(self):
        synth = self.speech.open()
        try:
            self.assertEqual(len(synth.say('Bonjour')), 7 * 200)
            self.assertEqual(len(synth.say('deux\nlignes')), 11 * 200)              # une seule phrase pour Piper
            self.assertEqual(synth.say('  '), b'')
            folder = Path(synth._folder.name)
            self.assertEqual(list(folder.iterdir()), [])
        finally:
            synth.close()
        self.assertFalse(folder.exists())

    def test_a_crash_is_reported_not_awaited(self):
        synth = self.speech.open()
        try:
            with self.assertRaisesRegex(OllamaError, 'boum'):
                synth.say('panne')
        finally:
            synth.close()

    def test_the_voice_follows_the_answer_in_order(self):
        sounds = []
        speaker = Speaker(self.speech, sink=lambda pcm, rate: sounds.append((len(pcm), rate)))
        speaker.busy()
        speaker.busy()                                                              # une seule fois
        speaker.feed('Une. Deux')
        speaker.feed(' mots.')
        speaker.finish()
        self.assertTrue(speaker.wait(20))
        self.assertEqual(speaker.error, '')
        self.assertEqual(speaker.lines, [parole.BUSY_NOTE, 'Une.', 'Deux mots.'])
        self.assertEqual(sounds, [(len(line) * 200, 22050) for line in speaker.lines])

    def test_cutting_the_voice_is_immediate_and_silent(self):
        reached, release = threading.Event(), threading.Event()

        def slow(_pcm, _rate):
            reached.set()
            release.wait(10)
        speaker = Speaker(self.speech, sink=slow)
        speaker.feed('Une phrase. Une autre. Encore une.\n')
        self.assertTrue(reached.wait(20))
        speaker.stop()
        release.set()
        self.assertTrue(speaker.wait(10))
        self.assertEqual(speaker.error, '')

    def test_a_broken_voice_never_loses_the_answer(self):
        speaker = Speaker(self.speech, sink=lambda pcm, rate: None)
        speaker.feed('Une panne.\n')
        speaker.finish()
        self.assertTrue(speaker.wait(20))
        self.assertIn('boum', speaker.error)

    def test_voice_and_speed_are_remembered(self):
        self.assertEqual((self.speech.timbre, self.speech.speed), ('siwis', 1.0))
        self.speech.choose('pierre')
        self.speech.set_speed(1.2)
        again = Speech(self.speech.base, system=self.speech.system)
        self.assertEqual((again.timbre, again.speed), ('pierre', 1.2))
        with self.assertRaises(OllamaError):
            again.set_speed(5)
        with self.assertRaises(OllamaError):
            again.choose('inconnue')
        (again.base / 'reglages.json').write_text('abîmé')
        self.assertEqual((again.timbre, again.speed), ('siwis', 1.0))

    def test_an_engine_made_for_another_python_is_not_used(self):
        (self.speech.base / 'piper' / 'VERSION').write_text(Speech.signature('3.99'))
        self.assertIsNone(self.speech.engine())
        self.assertIn('refait pour cette version de Python', self.speech.missing()[0])
        with self.assertRaisesRegex(OllamaError, 'pas encore de voix'):
            self.speech.open()

    def test_the_whole_text_as_one_sound_file(self):
        with wave.open(io.BytesIO(self.speech.wav('Une. Deux.'))) as sound:
            self.assertEqual((sound.getframerate(), sound.getnchannels()), (22050, 1))
            self.assertGreater(sound.getnframes(), 1000)


class InstallTest(unittest.TestCase):
    def test_every_pinned_file_has_a_full_checksum(self):
        files = [*parole.COMMON, *PIPER.values(), *(f for pair in COMPILED.values() for f in pair)]
        self.assertEqual(len(files), len({name for name, _path, _sha in files}))
        for name, path, digest in files:
            self.assertRegex(digest, r'^[0-9a-f]{64}$', name)
            self.assertRegex(path, r'^[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f]{60}$', name)
            self.assertTrue(name.endswith('.whl'))
        for (machine, python), pair in COMPILED.items():
            self.assertTrue(all(machine in name and f"cp{python.replace('.', '')}" in name for name, _p, _s in pair))
        for timbre in TIMBRES.values():
            self.assertRegex(timbre.model_sha + timbre.config_sha, r'^[0-9a-f]{128}$')
            self.assertNotIn('AGPL', timbre.licence)

    def test_installing_downloads_checks_and_unpacks_without_pip(self):
        fetched = []

        def fake_download(url, target, digest, what=''):
            fetched.append((url, digest))
            if target.suffix == '.whl':
                with zipfile.ZipFile(target, 'w') as archive:
                    archive.writestr(target.name.split('-')[0] + '/__init__.py', '')
            else:
                target.write_bytes(b'voix')
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(parole, 'download', fake_download), \
                mock.patch.object(parole.platform, 'machine', return_value='x86_64'):
            speech = Speech(Path(tmp) / 'voix', system=Path(tmp) / 'rien')
            speech.install(python='3.13', say=lambda text: None)
            folder = speech.base / 'piper'
            self.assertTrue((folder / 'piper_tts' / '__init__.py').is_file())
            self.assertEqual((folder / 'VERSION').read_text().strip(), Speech.signature('3.13'))
            self.assertEqual(len(fetched), 2 + 3 + len(parole.COMMON))
            self.assertTrue(any('cp313' in url for url, _d in fetched))
            self.assertTrue(all(url.startswith((parole.FILES_URL, parole.VOICES_URL)) for url, _d in fetched))
            self.assertEqual(sorted(p.name for p in speech.base.iterdir()), ['piper', 'voix'])     # rien ne traîne
            with self.assertRaisesRegex(OllamaError, 'Python 3.9'):
                speech.install(python='3.9', say=lambda text: None)


class DetectorTest(unittest.TestCase):
    def test_a_question_ends_with_a_silence(self):
        detector, state, at = follow(room(1) + tone(2) + room(3))
        self.assertEqual(state, 'fin')
        self.assertAlmostEqual(at, 1 + 2 + parole.SILENCE, delta=0.15)
        kept = len(detector.sound()) / 2 / RATE
        self.assertGreater(kept, 2.1)                                               # rien de coupé au début
        self.assertLess(kept, 2.8)                                                  # le silence final est retiré

    def test_a_pause_does_not_end_it_and_a_first_word_gets_more_patience(self):
        self.assertAlmostEqual(follow(room(1) + tone(1.5) + room(0.7) + tone(1.5) + room(3))[2], 4.7 + parole.SILENCE, delta=0.2)
        self.assertAlmostEqual(follow(room(1) + tone(0.4) + room(1.4) + tone(1.5) + room(3))[2], 4.3 + parole.SILENCE, delta=0.2)

    def test_nobody_speaks(self):
        self.assertEqual(follow(room(12))[1:], ('rien', follow(room(12))[2]))
        self.assertEqual(follow(b'\0' * RATE * 24)[1], 'rien')                      # micro coupé
        self.assertEqual(follow(room(2) + tone(0.06) + room(8))[1], 'rien')         # un claquement

    def test_a_steady_noise_is_not_speech_and_an_offset_is_ignored(self):
        shifted = array('h', (value + 3000 for value in array('h', room(10)))).tobytes()
        self.assertEqual(follow(shifted)[1], 'rien')

    def test_an_endless_noise_is_cut(self):
        _detector, state, at = follow(room(1) + tone(8), longest=3.0)
        self.assertEqual(state, 'fin')
        self.assertLess(at, 5)


def fake_microphone(sound: bytes, folder: Path) -> Microphone:
    path = folder / 'micro.raw'
    path.write_bytes(sound)
    return Microphone([sys.executable, '-I', '-c', 'import sys, shutil; shutil.copyfileobj(open(sys.argv[1], "rb"), sys.stdout.buffer)',
                       str(path)])


class FakeEar:
    def __init__(self, text: str):
        self.text, self.received = text, b''

    def missing(self, recorded_here: bool = False) -> list[str]:
        return []

    def transcribe_pcm(self, pcm: bytes) -> str:
        self.received = pcm
        return self.text


class DialogueTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.speech = fake_speech(Path(self.tmp.name) / 'voix')

    def tearDown(self):
        self.tmp.cleanup()

    def listen(self, sound: bytes, text: str = 'Bonjour', **options):
        ear, states = FakeEar(text), []
        dialogue = Dialogue(ear, self.speech, fake_microphone(sound, Path(self.tmp.name)))
        heard = dialogue.listen(signal=False, heard=states.append, **options)
        if heard.speaker is not None:
            heard.speaker.stop()
            self.assertTrue(heard.speaker.wait(10))
        return heard, ear, states

    def test_a_question_is_heard_then_understood(self):
        heard, ear, states = self.listen(room(1) + tone(2) + room(3))
        self.assertEqual(heard.text, 'Bonjour')
        self.assertIsNotNone(heard.speaker)                                         # la voix se charge déjà
        self.assertEqual(states, ['attente', 'parole', 'comprend'])
        self.assertGreater(len(ear.received), 2 * RATE * 2)

    def test_silence_or_a_cancelled_question_gives_nothing(self):
        heard, ear, states = self.listen(room(12))
        self.assertEqual((heard.text, heard.speaker, ear.received, states), ('', None, b'', ['attente']))
        cancelled = threading.Event()
        cancelled.set()
        heard, ear, _states = self.listen(room(1) + tone(2) + room(3), cancelled=cancelled)
        self.assertEqual((heard.text, ear.received), ('', b''))

    def test_words_that_were_not_understood_leave_no_voice_running(self):
        heard, _ear, _states = self.listen(room(1) + tone(2) + room(3), text='')
        self.assertEqual((heard.text, heard.speaker), ('', None))

    def test_a_missing_microphone_says_why(self):
        broken = Microphone([sys.executable, '-I', '-c', 'import sys; print("Connection refused", file=sys.stderr)'])
        with self.assertRaisesRegex(OllamaError, 'Connection refused'):
            broken.listen()

    def test_the_signal_is_not_taken_for_a_question(self):
        rung = []
        sound = tone(0.3) + room(10)                                                # la note, entendue par le micro
        slow = Microphone([sys.executable, '-I', '-u', '-c',
                           'import sys, time\nd = open(sys.argv[1], "rb").read()\n'
                           'for i in range(0, 32000, 960):\n    sys.stdout.buffer.write(d[i:i+960]); time.sleep(0.03)', ''])
        path = Path(self.tmp.name) / 'note.raw'
        path.write_bytes(sound)
        slow.command[-1] = str(path)
        self.assertEqual(slow.listen(signal=lambda: rung.append(1), patience=0.5), b'')
        self.assertEqual(rung, [1])


class SpokenAnswerTest(unittest.TestCase):
    def ask(self, spoken_answer: bool) -> str:
        with FakeOllama() as fake, Store(':memory:') as store:
            assistant = Assistant(OllamaClient(fake.url), store, num_ctx=4096)
            list(assistant.reply(store.new_conversation(), 'qwen3:4b', 'Bonjour ?', 'relevé', turn=Turn(), spoken=spoken_answer))
            return fake.last('/api/chat')['messages'][0]['content']

    def test_a_spoken_question_asks_for_a_short_plain_answer(self):
        self.assertIn(SPOKEN_GUIDANCE, self.ask(True))
        self.assertNotIn(SPOKEN_GUIDANCE, self.ask(False))

    def test_the_model_is_loaded_with_the_size_the_questions_use(self):
        """Sinon Ollama recharge tout le modèle à la première question."""
        with FakeOllama() as fake, Store(':memory:') as store:
            assistant = Assistant(OllamaClient(fake.url), store, num_ctx=4096)
            assistant.get_ready('qwen3:4b')
            loaded = fake.last('/api/generate')['options']['num_ctx']
            list(assistant.reply(store.new_conversation(), 'qwen3:4b', 'Bonjour ?', ''))
            self.assertEqual(loaded, fake.last('/api/chat')['options']['num_ctx'])


if __name__ == '__main__':
    unittest.main()
