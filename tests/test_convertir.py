"""Conversions : la phrase comprise, le refus dit simplement, l'original intact, le résultat contrôlé."""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import unittest.mock

from nexus import convertir
from nexus.atelier import Atelier, AtelierError
from nexus.convertir import Outils, parse, seconds

FFMPEG = shutil.which('ffmpeg')
MAGICK = shutil.which('magick') or shutil.which('convert')


class Sentences(unittest.TestCase):
    def check(self, text, **expected):
        found = parse(text)
        self.assertIsNotNone(found, text)
        for key, value in expected.items():
            self.assertEqual(getattr(found, key), value, f'{text} : {key}')

    def test_what_is_understood(self):
        self.check('Convertis film.avi en mp4', action='format', names=['film.avi'], to='mp4')
        self.check('Extrais le son de film.mp4', action='son', to='mp3')
        self.check('Coupe film.mp4 de 1:10 à 2:30', action='couper', start=70.0, end=150.0)
        self.check('Enlève les 10 premières secondes de film.mp4', action='couper', start=10.0)
        self.check('Allège film.mp4 pour l\'envoyer par mail', action='alleger', limit=convertir.MAIL_BYTES)
        self.check('Redimensionne les photos du dossier Vacances à 1200 pixels', action='redimensionner', folder='Vacances', pixels=1200)
        self.check('Enlève la position de photo.jpg', action='anonymiser', everything=False)
        self.check('Rends scan.pdf cherchable', action='cherchable')
        self.check('Fais un PDF avec les photos du dossier Recettes', action='assembler', folder='Recettes')

    def test_what_is_not(self):
        for text in ('Convertis-moi ça', 'Coupe le chauffage', 'Réduis le volume', 'Mets les photos au propre', 'Extrais les pages 2 à 4 de bail.pdf',
                     'Convertis 12 pouces en cm', 'Bonjour'):
            self.assertIsNone(parse(text), text)

    def test_durations(self):
        self.assertEqual([seconds(t) for t in ('1:10', '1:02:03', '90 s', '2 min 30')], [70, 3723, 90, 150])


class Files(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.docs = Path(tmp.name) / 'Documents'
        self.docs.mkdir()
        self.atelier = Atelier(self.docs, Path(tmp.name) / 'etat')

    def put(self, name, size=1000):
        (self.docs / name).parent.mkdir(exist_ok=True)
        (self.docs / name).write_bytes(b'x' * size)

    def plan(self, text):
        return convertir.plan(self.atelier, parse(text))

    def do(self, text):
        return convertir.do(self.atelier, self.plan(text)[0])


class Refusals(Files):
    def test_what_makes_no_sense_is_refused_before_starting(self):
        for name in ('bail.pdf', 'photo.jpg', 'film.mp4', 'lettre.docx'):
            self.put(name)
        for text, reason in (('Convertis bail.pdf en word', 'ne se retransforme pas'), ('Convertis photo.jpg en mp3', 'je ne sais pas transformer'),
                             ('Convertis film.mp4 en mp4', 'déjà en mp4'), ('Allège lettre.docx', 'pas « lettre.docx »'),
                             ('Convertis absent.avi en mp4', 'absent')):
            with self.assertRaisesRegex(AtelierError, reason, msg=text):
                self.plan(text)

    def test_a_missing_program_gives_the_command_to_type(self):
        self.put('film.avi')
        with unittest.mock.patch('nexus.convertir.shutil.which', return_value=None):
            with self.assertRaisesRegex(AtelierError, 'sudo apt install ffmpeg'):
                self.do('Convertis film.avi en mp4')


class Imitated(Files):
    """Avec un faux FFmpeg : ce que NEXUS fait d'un résultat raté ou inutile."""
    def program(self, size, *, code=0, length=100.0):
        self.calls = []

        def run(argv):
            self.calls.append(argv)
            if argv[0] == 'ffprobe':
                return 0, json.dumps({'streams': [{'codec_type': 'video', 'codec_name': 'mpeg4', 'width': 640, 'height': 480}, {'codec_type': 'audio', 'codec_name': 'mp3'}],
                                      'format': {'duration': str(100.0 if 'resultat' not in argv[-1] else length)}})
            Path(argv[-1]).write_bytes(b'y' * size)
            return code, '' if code == 0 else 'Error: invalid data found'
        self.atelier._outils = tools = Outils(run=run)
        self.atelier.outils = lambda: tools

    def test_a_conversion_keeps_the_original(self):
        self.put('film.avi', 9000)
        self.program(5000)
        detail, summary = self.do('Convertis film.avi en mp4')
        self.assertIn("L'original n'a pas été touché", summary)
        self.assertEqual({p.name for p in self.docs.iterdir()}, {'film.avi', 'film.mp4'})
        self.assertEqual(len(detail['crees']), 1)
        self.assertIn('file', self.calls[-2][self.calls[-2].index('-protocol_whitelist') + 1])      # une vidéo piégée ne va pas sur le réseau

    def test_an_existing_file_is_never_overwritten(self):
        self.put('film.avi', 9000)
        self.put('film.mp4', 10)
        self.program(5000)
        self.do('Convertis film.avi en mp4')
        self.assertEqual((self.docs / 'film.mp4').read_bytes(), b'x' * 10)
        self.assertEqual(len(list(self.docs.glob('film*.mp4'))), 2)

    def test_a_result_barely_lighter_is_not_kept(self):
        self.put('film.mp4', 9000)
        self.program(8900)
        with self.assertRaisesRegex(AtelierError, 'déjà léger'):
            self.do('Allège film.mp4')
        self.assertEqual([p.name for p in self.docs.iterdir()], ['film.mp4'])

    def test_a_truncated_result_is_refused(self):
        self.put('film.avi', 9000)
        self.program(5000, length=40.0)
        with self.assertRaisesRegex(AtelierError, 'dure 40 s au lieu de'):
            self.do('Convertis film.avi en mp4')
        self.assertEqual([p.name for p in self.docs.iterdir()], ['film.avi'])

    def test_a_failure_is_reported_with_its_reason(self):
        self.put('film.avi', 9000)
        self.program(10, code=1)
        with self.assertRaisesRegex(AtelierError, 'invalid data'):
            self.do('Convertis film.avi en mp4')


class Real(Files):
    @unittest.skipUnless(FFMPEG, 'FFmpeg absent')
    def test_a_real_video(self):
        subprocess.run([FFMPEG, '-v', 'error', '-f', 'lavfi', '-i', 'testsrc=size=320x240:rate=10:duration=4', '-f', 'lavfi', '-i', 'sine=duration=4', '-c:v', 'mpeg4',
                        str(self.docs / 'film.avi')], check=True, timeout=60)
        self.do('Convertis film.avi en mp4')
        self.do('Coupe film.mp4 de 0:01 à 0:03')
        self.do('Extrais le son de film.avi')
        tools = self.atelier.outils()
        self.assertEqual(tools.probe(self.docs / 'film.mp4')['video'], 'h264')
        self.assertAlmostEqual(tools.probe(self.docs / 'film (extrait).mp4')['duree'], 2.0, delta=0.3)
        self.assertEqual(tools.probe(self.docs / 'film.mp3')['video'], '')

    @unittest.skipUnless(MAGICK and shutil.which('exiftool'), 'ImageMagick ou ExifTool absent')
    def test_a_photo_loses_its_position_and_nothing_else(self):
        photo = self.docs / 'photo.jpg'
        subprocess.run([MAGICK, '-size', '400x300', 'gradient:blue-white', str(photo)], check=True, timeout=60)
        subprocess.run(['exiftool', '-q', '-overwrite_original', '-GPSLatitude=45', '-GPSLatitudeRef=N', '-GPSLongitude=3', '-GPSLongitudeRef=E', '-Make=Essai', str(photo)],
                       check=True, timeout=60)
        before = photo.read_bytes()
        self.do('Enlève la position de photo.jpg')
        tools = self.atelier.outils()
        tags = tools.tags(self.docs / 'photo (sans position).jpg')
        self.assertFalse([key for key in tags if 'GPS' in key])
        self.assertEqual(tags.get('EXIF:Make'), 'Essai')
        self.assertEqual(photo.read_bytes(), before)
        self.do('Redimensionne photo.jpg à 200 pixels')
        self.assertEqual(tools.tags(self.docs / 'photo (200 px).jpg')['File:ImageWidth'], 200)


if __name__ == '__main__':
    unittest.main()
