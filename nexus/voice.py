"""L'oreille : parler à NEXUS depuis le téléphone ou au micro du PC, sans qu'un mot quitte la maison.

Le téléphone enregistre la question et l'envoie au PC, ou le PC l'enregistre lui-même (nexus/parole.py).
Le PC la transcrit avec whisper.cpp, un moteur de reconnaissance vocale local, puis NEXUS répond comme
à une question écrite. La réponse est lue par la voix de NEXUS (Piper, nexus/parole.py) ou, à défaut,
par la synthèse vocale du téléphone.

Le moteur est un programme séparé, tenu par NEXUS comme colibrì : `nexus voix installer` le
télécharge à une version précise, le compile et récupère son modèle (empreinte vérifiée).
L'enregistrement n'est pas gardé : il est transcrit puis effacé.
"""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import threading
from typing import Callable
from urllib import parse, request
import wave

from .ollama import OllamaError

SOURCE = 'https://github.com/ggml-org/whisper.cpp'
PINNED_COMMIT = '96ec4d9823e9d0211944172da35f9f29134af990'      # version 1.9.6
MODEL_URL = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/main/'
MODELS = {      # nom : (fichier, empreinte SHA-256, taille)
    'small': ('ggml-small.bin', '1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b', 487_601_967),
    'base': ('ggml-base.bin', '60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe', 147_951_465),
}
TOOLS_PATH = '/usr/bin:/bin:/usr/local/bin'
MAX_AUDIO = 8 * 2**20           # octets : largement une minute de voix compressée
MAX_SECONDS = 90
# Ce que le moteur « entend » parfois dans un silence : des phrases de sous-titres apprises par cœur.
GHOSTS = re.compile(r"sous[- ]titr|amara\.org|merci d'avoir regard|abonnez[- ]vous|\bsoustitreur", re.I)
NOISE = re.compile(r'[\[(][^\])]{0,40}[\])]|>>+')      # [Musique], (silence), [BLANK_AUDIO]…

SYSTEM = Path('/opt/nexus/outils/voix')          # posé là par l'image Live
# D'où NEXUS accepte de télécharger ses voix : les hôtes de Hugging Face et de PyPI, et rien d'autre.
HOSTS = re.compile(r'(?:huggingface\.co|[a-z0-9.-]+\.hf\.co|[a-z0-9.-]+\.huggingface\.co|files\.pythonhosted\.org)')

# Des mots que NEXUS entend souvent, donnés en exemple à whisper.cpp : un tiers d'erreurs en moins sur les ordres
# courts, sans effet sur les autres phrases ni sur le bruit (mesuré).
VOCABULARY = ("Nexus, vide la corbeille. Éteins la lumière du salon. Quelle est la température du processeur ? "
              "Ajoute du pain à la liste de courses. Rappelle-moi demain.")
# Des confusions constatées aux essais. Aucune n'est du français correct, sauf en tête de phrase où l'ordre est évident.
MISHEARD = ((re.compile(r'^(?:vide|vite|vid|vides|avec|vie de) la corbei(?:lle)?\b', re.I), 'Vide la corbeille'),
            (re.compile(r'^rapp?el+e[ -]moi\b', re.I), 'Rappelle-moi'),
            (re.compile(r'\bdu lettre\b', re.I), 'du lait'), (re.compile(r'\bpar[ -]?feu\b', re.I), 'pare-feu'))

Run = Callable[[list[str], int], tuple[int, bytes]]


def _exec(argv: list[str], timeout: int) -> tuple[int, bytes]:
    try:
        done = subprocess.run(argv, capture_output=True, stdin=subprocess.DEVNULL, timeout=timeout, check=False)
        return done.returncode, done.stdout
    except (OSError, subprocess.SubprocessError):
        return 1, b''


def download(url: str, target: Path, digest: str, what: str = 'du modèle de voix') -> None:
    """Télécharge un fichier et le refuse s'il n'a pas l'empreinte attendue."""
    partial = target.with_suffix('.partiel')
    sha = hashlib.sha256()
    try:
        with request.urlopen(request.Request(url, headers={'User-Agent': 'telechargement-modele'}), timeout=60) as response:
            if not HOSTS.fullmatch(parse.urlsplit(response.geturl()).hostname or ''):
                raise OllamaError(f'Téléchargement {what} : adresse inattendue, refusé')
            with partial.open('wb') as out:
                while True:
                    block = response.read(1 << 20)
                    if not block:
                        break
                    sha.update(block)
                    out.write(block)
    except OSError as exc:
        partial.unlink(missing_ok=True)
        raise OllamaError(f'Téléchargement {what} impossible ({type(exc).__name__})') from exc
    if sha.hexdigest() != digest:
        partial.unlink(missing_ok=True)
        raise OllamaError(f'Téléchargement {what} : le fichier n\'a pas l\'empreinte attendue, il a été refusé')
    os.replace(partial, target)


def clean_transcript(text: str) -> str:
    """Le texte reconnu, sans les bruits entre crochets ni les phrases fantômes des silences."""
    text = ' '.join(NOISE.sub(' ', text).split()).strip(' -–—')
    text = '' if not text or GHOSTS.search(text) else text[:1000]
    return text if re.search(r'\w', text) else ''              # « … » : rien d'intelligible


class Voice:
    def __init__(self, base: Path, run: Run | None = None, system: Path = SYSTEM):
        self.base, self._run, self.system = Path(base), run, Path(system)
        self._lock = threading.Lock()         # une transcription à la fois : elle prend tous les cœurs

    # -- installation ---------------------------------------------------------------------
    @property
    def binary(self) -> Path:
        """Le moteur installé par toi, sinon celui de l'image Live."""
        own, shipped = (root / 'whisper.cpp' / 'build' / 'bin' / 'whisper-cli' for root in (self.base, self.system))
        return shipped if shipped.is_file() and not own.is_file() else own

    def model(self) -> Path | None:
        for root in (self.base, self.system):
            for _name, (filename, _sha, _size) in MODELS.items():
                if (root / filename).is_file():
                    return root / filename
        return None

    def missing(self, recorded_here: bool = False) -> list[str]:
        """Ce qu'il manque pour que la voix marche (liste vide : tout est là). Le son du micro du PC est déjà au bon
        format : `recorded_here` ne demande pas ffmpeg."""
        if self._run is not None:
            return []
        missing = []
        if not self.binary.is_file():
            missing.append('le moteur de transcription (nexus voix installer)')
        if self.model() is None:
            missing.append('son modèle (nexus voix installer)')
        if not recorded_here and shutil.which('ffmpeg', path=TOOLS_PATH) is None:
            missing.append('ffmpeg (sudo apt install ffmpeg)')
        return missing

    def installed(self) -> bool:
        return not self.missing()

    def install(self, model: str = 'small', *, source: str = SOURCE, say: Callable[[str], None] = print,
                portable: bool = False) -> None:
        """Télécharge whisper.cpp à la version épinglée, le compile, récupère le modèle et vérifie son empreinte.

        `portable` : pour l'image Live, un moteur qui choisit au démarrage le code adapté au processeur, au lieu
        d'être compilé pour celui de la machine qui le construit."""
        if model not in MODELS:
            raise OllamaError(f'Modèle de voix inconnu. Choix : {", ".join(MODELS)}')
        needed = [('git', 'git'), ('cmake', 'cmake'), ('c++', 'build-essential')]
        if not portable:                     # l'image Live a le sien : la machine qui la construit n'en a pas besoin
            needed.append(('ffmpeg', 'ffmpeg'))
        for tool, package in needed:
            if shutil.which(tool) is None:
                raise OllamaError(f'Il manque « {tool} » pour installer la voix : sudo apt install {package}')
        self.base.mkdir(parents=True, exist_ok=True)
        code = self.base / 'whisper.cpp'

        def git(*args: str) -> str:
            done = subprocess.run(['git', '-C', str(code), *args], capture_output=True, text=True,
                                  stdin=subprocess.DEVNULL, timeout=1800)
            if done.returncode != 0:
                raise OllamaError('Téléchargement du moteur de voix impossible (réseau ?) : '
                                  + (done.stderr.strip().splitlines() or ['erreur git'])[-1][:200])
            return done.stdout.strip()

        if not (code / '.git').is_dir():
            code.mkdir(parents=True, exist_ok=True)
            git('init', '-q')
        if not (code / 'CMakeLists.txt').is_file() or git('rev-parse', 'HEAD') != PINNED_COMMIT:
            say(f'Téléchargement de whisper.cpp (version {PINNED_COMMIT[:7]})…')
            git('fetch', '-q', '--depth', '1', source, PINNED_COMMIT)
            git('checkout', '-q', '--detach', 'FETCH_HEAD')
            if git('rev-parse', 'HEAD') != PINNED_COMMIT:
                raise OllamaError('La version téléchargée du moteur de voix n\'est pas celle attendue')
        built = code / 'build' / 'bin' / 'whisper-cli'
        if not built.is_file():
            flags = (['-DGGML_NATIVE=OFF', '-DGGML_BACKEND_DL=ON', '-DGGML_CPU_ALL_VARIANTS=ON',
                      '-DCMAKE_BUILD_RPATH_USE_ORIGIN=ON'] if portable else [])
            say('Compilation du moteur de voix (quelques minutes)…')
            for argv in (['cmake', '-S', str(code), '-B', str(code / 'build'), '-DCMAKE_BUILD_TYPE=Release',
                          '-DWHISPER_BUILD_TESTS=OFF', '-DWHISPER_BUILD_SERVER=OFF', *flags],
                         ['cmake', '--build', str(code / 'build'), '--config', 'Release',
                          *([] if portable else ['--target', 'whisper-cli']), '-j', str(os.cpu_count() or 2)]):
                done = subprocess.run(argv, capture_output=True, stdin=subprocess.DEVNULL, timeout=3600)
                if done.returncode != 0:
                    raise OllamaError('Compilation du moteur de voix impossible : '
                                      + (done.stderr.decode('utf-8', 'replace').strip().splitlines() or ['erreur'])[-1][:200])
        filename, digest, size = MODELS[model]
        target = self.base / filename
        if not target.is_file():
            say(f'Téléchargement du modèle de voix « {model} » ({size // 2**20} Mo)…')
            download(MODEL_URL + filename, target, digest)
        for other, (name, _sha, _size) in MODELS.items():      # un seul modèle : le dernier demandé
            if other != model:
                (self.base / name).unlink(missing_ok=True)

    # -- transcription --------------------------------------------------------------------
    def transcribe(self, audio: bytes) -> str:
        """Le texte dit dans l'enregistrement ('' si rien d'intelligible). L'enregistrement n'est pas gardé."""
        if not audio or len(audio) > MAX_AUDIO:
            raise OllamaError('Enregistrement vide ou trop long (une minute et demie au plus)')
        self._ready()
        run = self._run or _exec
        with self._lock, tempfile.TemporaryDirectory(prefix='nexus-voix-') as tmp:
            source, wav = Path(tmp) / 'question', Path(tmp) / 'question.wav'
            source.write_bytes(audio)
            # Conversion en son simple (16 kHz, une voie) : arguments figés, jamais de shell.
            code, _out = run(['ffmpeg', '-nostdin', '-hide_banner', '-loglevel', 'error', '-y', '-i', str(source),
                              '-t', str(MAX_SECONDS), '-vn', '-ac', '1', '-ar', '16000', '-f', 'wav', str(wav)], 60)
            if code != 0 or not wav.is_file() or wav.stat().st_size < 8000:        # moins d'un quart de seconde
                raise OllamaError('Enregistrement illisible ou trop court : réessaie en parlant un peu plus longtemps')
            return self._recognise(run, wav, [])

    def transcribe_pcm(self, pcm: bytes) -> str:
        """Une question prise au micro du PC (16 kHz, 16 bits, une voie), en réglage rapide : quelqu'un attend.

        whisper.cpp étudie toujours une fenêtre de 30 secondes. Pour une phrase courte, une fenêtre raccourcie et
        une seule piste à la fois divisent l'attente par deux (3,1 s → 1,4 s), pour très peu de mots perdus."""
        seconds = len(pcm) / 32000
        if seconds < 0.25:
            return ''
        self._ready(recorded_here=True)
        window = max(768, int(seconds * 50) + 256)
        options = ['-bs', '1', '-bo', '1', '--prompt', VOCABULARY] + (['-ac', str(window)] if window < 1500 else [])
        with self._lock, tempfile.TemporaryDirectory(prefix='nexus-voix-') as tmp:
            path = Path(tmp) / 'question.wav'
            with wave.open(str(path), 'wb') as sound:
                sound.setnchannels(1)
                sound.setsampwidth(2)
                sound.setframerate(16000)
                sound.writeframes(pcm[:MAX_SECONDS * 32000])
            text = self._recognise(self._run or _exec, path, options)
        for wrong, right in MISHEARD:
            text = wrong.sub(right, text)
        return text

    def _ready(self, recorded_here: bool = False) -> None:
        missing = self.missing(recorded_here)
        if missing:
            raise OllamaError('La voix n\'est pas installée sur le PC : ' + ' ; '.join(missing))

    def _recognise(self, run: Run, wav: Path, options: list[str]) -> str:
        model = self.model() or Path('modele')
        code, out = run([str(self.binary), '-m', str(model), '-f', str(wav), '-l', 'fr', '-nt', '-np',
                         '-t', str(min(8, os.cpu_count() or 2)), *options], 180)
        if code != 0:
            raise OllamaError('La transcription a échoué (moteur de voix)')
        return clean_transcript(out.decode('utf-8', errors='replace'))

    def describe(self) -> list[str]:
        missing = self.missing(recorded_here=True)
        if missing:
            return ['Écoute : pas prête. Il manque ' + ' ; '.join(missing) + '.']
        name = next((n for n, (filename, _s, _z) in MODELS.items() if self.model() and self.model().name == filename), '?')
        lines = [f'Écoute : prête (whisper.cpp, modèle « {name} »).']
        extra = self.missing()          # ce qu'il faut de plus pour les enregistrements du téléphone
        return lines + (['Écoute du téléphone : il manque ' + ' ; '.join(extra) + '.'] if extra else [])
