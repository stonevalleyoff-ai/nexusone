"""La parole : tu parles au micro du PC, NEXUS te répond à voix haute. Rien ne quitte la machine.

La chaîne : micro → whisper.cpp (nexus/voice.py) écrit ce que tu as dit → le modèle répond →
Piper lit la réponse, phrase par phrase, pendant que la suite s'écrit encore.

- **L'écoute ne dure que le temps d'une question** : tu appuies, tu parles, NEXUS s'arrête de lui-même
  quand tu te tais. Pas de mot d'éveil, pas d'écoute permanente. En « mains libres », il réécoute après
  chaque réponse et s'arrête si tu ne dis rien, ou sur « merci, c'est tout ».
- **Rien n'est gardé** : ni ton enregistrement, ni la voix fabriquée.
- **Un « oui » dit à voix haute ne valide rien** : un geste proposé attend le bouton. Un mot mal compris
  ne peut donc rien supprimer.

Piper (https://github.com/OHF-Voice/piper1-gpl, GPL-3.0) est un programme séparé, lancé tel quel par sa
ligne de commande. NEXUS en télécharge des fichiers précis, chacun vérifié par son empreinte : pas de
« pip », rien d'installé dans le système.
"""
from __future__ import annotations

from array import array
from collections import deque
from dataclasses import dataclass
from datetime import date
import io
import json
import math
import os
from pathlib import Path
import platform
from queue import Queue
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from typing import Any, Callable
import wave
import zipfile

from .ollama import OllamaError
from .voice import TOOLS_PATH, download

SYSTEM = Path('/opt/nexus/outils/voix')          # posé là par l'image Live
PIPER_VERSION = '1.9.2'
FILES_URL = 'https://files.pythonhosted.org/packages/'
# Piper et ce dont il a besoin : (fichier, chemin, empreinte SHA-256). Versions essayées ensemble avec NEXUS.
COMMON = (
    ('protobuf-7.37.1-py3-none-any.whl', 'f3/bc/b6e53029e29a62f5c1d0390027f4e05232454fa94a4dc888e99aaa7d78ae',
     '4bd055200f6efc2ce1a7bdfc73c9849092b2c12b3a3f6be4d39cc1d1c4a7331d'),
    ('flatbuffers-26.12.11-py3-none-any.whl', 'e6/7f/bcc7654037a71c703a330be75a85a76b0b548c8d0edbfe092a662d268724',
     'd66fbef33012bcb895eed8254f91ced8c3d5ef4ed6019ae3fe96195edd53e6b3'),
    ('packaging-26.4-py3-none-any.whl', 'ba/7b/5504f91c9c2733f693d7759e50ede5d27119d4da7e5836c46d3b5ff81d56',
     '81383611a09c1bc0b08b76e0fd5829d7c6824c65b27a6aee339da133f4233ea2'),
    ('pathvalidate-3.3.1-py3-none-any.whl', '9a/70/875f4a23bfc4731703a5835487d0d2fb999031bd415e7d17c0ae615c18b7',
     '5263baab691f8e1af96092fa5137ee17df5bdfbd6cff1fcac4d6ef4bc2e1735f'),
)
PIPER = {
    'x86_64': ('piper_tts-1.9.2-cp39-abi3-manylinux_2_17_x86_64.manylinux2014_x86_64.manylinux_2_28_x86_64.whl',
               '3d/45/fc821cfc3d380a754f7056aebbaf89d3b836130466842d29870e347c8dd3',
               'd6a62533362dc536efba5a71723a53c12676466904bea0ffe0d9e731b2e212a5'),
    'aarch64': ('piper_tts-1.9.2-cp39-abi3-manylinux_2_17_aarch64.manylinux2014_aarch64.manylinux_2_28_aarch64.whl',
                '27/b7/0a071d42471e7bcda79338d5277fe7a7bbb1bd3d47f5df5e4b2a471274e3',
                '1105913940446b371c4561a2ddbb06b13aacacaa60cffb1301a2ac982780545e'),
}
# Les deux paquets compilés pour une version précise de Python : (machine, Python) → (fichier, chemin, empreinte).
COMPILED = {
    ('x86_64', '3.12'): (
        ('onnxruntime-1.32.0-cp312-cp312-manylinux_2_28_x86_64.whl',
         'a3/81/55845186c20cba59f614991f4065dea148e48eeb9749893768c85ce64327',
         '99e1074c4b2197accd5073052a465361be17b89c093b8ffb6e6bd8f986c52df8'),
        ('numpy-2.5.5-cp312-cp312-manylinux_2_27_x86_64.manylinux_2_28_x86_64.whl',
         '99/61/522b973ba38987b22a4a71beaed2ea6ac9fd4f687baaa2bc9a45100625e0',
         '704d819265e5d1064d932968e9ee85fff2103ccc78c05b878c06943ba27b8507')),
    ('x86_64', '3.13'): (
        ('onnxruntime-1.32.0-cp313-cp313-manylinux_2_28_x86_64.whl',
         '92/74/1f7c51522822e93aa91f633ebcd75688e2deebeca5901b2e6da8a8c5ad7c',
         '02ea12a28c069ea8510093d95a7f6ff8126bfd9fc5c0d3381c03b80fb2b424ba'),
        ('numpy-2.5.5-cp313-cp313-manylinux_2_27_x86_64.manylinux_2_28_x86_64.whl',
         '40/d6/68dd5a83914bbcaf32b3165993f7955979916708cb0156d1e28231e18803',
         '824025655df929268bfe6b47ed91a00d14209a6f760847cf150be446829e1ce4')),
    ('x86_64', '3.14'): (
        ('onnxruntime-1.32.0-cp314-cp314-manylinux_2_28_x86_64.whl',
         '94/b5/cd55e7f1dfcf2e5fbf3a6915a8c6b4cf81df091e81de2db40e58357ffba4',
         '48b878f9551d465aa79ee94ecaf49a1f6b5d27f2975efa775ded374db14d0af1'),
        ('numpy-2.5.5-cp314-cp314-manylinux_2_27_x86_64.manylinux_2_28_x86_64.whl',
         'a4/1f/fcdce1061fba2bfb2e9bfda01fbd8132d5f7522a4f7c8e2b2f629d54ee38',
         'c48960d420e90cf305cb1fde0d4e6082cc90512cda87a9acf0b6e04e91cf4abe')),
    ('aarch64', '3.12'): (
        ('onnxruntime-1.32.0-cp312-cp312-manylinux_2_28_aarch64.whl',
         '4a/8f/1e43fb994513c7c7a9c6965272ef89d963c1bd4080993a6267bf913701d1',
         'e36c187006e7a7c8b8d6d57f1a209dd63f52430dca6c282b177718ad6b841054'),
        ('numpy-2.5.5-cp312-cp312-manylinux_2_27_aarch64.manylinux_2_28_aarch64.whl',
         'c2/22/82184e9a5b50a4a298e9f8fe0bd8cfc483672dbfea8a3b57c78e2376b139',
         'a0750f2156d53446caca85663d0b65d67214e1664b9050454a731ea1418d176a')),
    ('aarch64', '3.13'): (
        ('onnxruntime-1.32.0-cp313-cp313-manylinux_2_28_aarch64.whl',
         '96/c7/26be6be3ebe42597a521645a7bb18701ce0716af87af0cd2c9281d2e84a5',
         '54d02baff2df38777b4c3cc7af326406fe8b8a48f54720f4c446d2d327920a79'),
        ('numpy-2.5.5-cp313-cp313-manylinux_2_27_aarch64.manylinux_2_28_aarch64.whl',
         '57/06/de83b859944409bb9058bc6110581a3d7fc1f54d6df1222744911d7f6b19',
         'ae2b8285d0b4eed24739c3ca9ec0fa424a0247489c01e1d5fe2815a599e11d33')),
    ('aarch64', '3.14'): (
        ('onnxruntime-1.32.0-cp314-cp314-manylinux_2_28_aarch64.whl',
         '04/69/325c7e39e7000eadbbbfe39c07b42a3d2958a095cd46eeeb44cc235b2ed9',
         '4135431395c1f37de0811f452c20a8b774f51812fda6c49611ed9899bbdbeeb4'),
        ('numpy-2.5.5-cp314-cp314-manylinux_2_27_aarch64.manylinux_2_28_aarch64.whl',
         '26/5b/5cd4b88a64bb57ca6d3bd6a9e057db445544a2179a2ebf985660e0454648',
         'cc6eb7502facce90349b4097a26821af224aaa0ab36e78304711cdb544352882')),
}
VOICES_URL = ('https://huggingface.co/rhasspy/piper-voices/resolve/6f75de497640247e030d7607ac2a5fe335b6f8e9/'
              'fr/fr_FR/')


@dataclass(frozen=True)
class Timbre:
    """Une voix française de Piper, choisie parce que sa licence permet de l'utiliser et de la redistribuer."""
    label: str
    folder: str
    model_sha: str
    config_sha: str
    speaker: int | None
    licence: str

    @property
    def model(self) -> str:
        return f'fr_FR-{self.folder}-medium.onnx'


UPMC = ('5fb1f33170653efe62f5d209d7c89743c5402e24e6010cb0b66cd39ec836e315',
        'ee6df9a4ee72b042c0f8dc666bf3045c8a0c126c71b7bc5e45d2c61bcbdf8954')
TIMBRES = {
    'siwis': Timbre('femme', 'siwis', 'b1d946fd68d0347155fa59bce0a018924abbef3c1561181db45ca463d83963ef',
                    '3b3efdbcdcae930c40d8255527170ec5c87bf05e510b67f53d75fd028df40f43', None,
                    'CC-BY 4.0, enregistrements SIWIS (université d\'Édimbourg)'),
    'jessica': Timbre('femme', 'upmc', *UPMC, 0, 'CC-BY-SA 4.0, enregistrements UPMC (MaryTTS)'),
    'pierre': Timbre('homme', 'upmc', *UPMC, 1, 'CC-BY-SA 4.0, enregistrements UPMC (MaryTTS)'),
    'gilles': Timbre('homme', 'gilles', 'a1708d16f17f16739921c50bec68178483f5e345d2b98109e3e7043843825cd5',
                     'e52bc9064a48cea72e32c638b43e761b51160a915dd34be3e63057836e576e8b', None,
                     'CC0, lectures LibriVox de Gilles G. Le Blanc'),
}
DEFAULT_TIMBRE = 'siwis'
SPEEDS = (0.6, 1.6)
# Piper est lancé par sa ligne de commande, depuis son dossier à lui, sans rien prendre du Python du système.
BOOT = ('import runpy, sys; sys.path.insert(0, sys.argv.pop(1)); '
        'runpy.run_module("piper_tts", run_name="__main__", alter_sys=True)')

RATE = 16000                       # le son du micro : ce que whisper.cpp attend
FRAME = 480                        # échantillons par tranche (30 ms)
SILENCE = 1.1                      # secondes de silence qui terminent une question
HESITATION = 1.8                   # … quand tu n'as encore dit qu'un mot ou deux (« Euh… »)
SHORT = 1.0                        # secondes de voix en dessous desquelles on parle d'un mot ou deux
PATIENCE = 8.0                     # secondes d'attente avant de conclure que personne ne parle
LONGEST = 45.0                     # une question ne dure pas plus
MAX_SPOKEN = 900                   # caractères lus à voix haute : au-delà, la suite est à l'écran
CHIME_DEAF = 0.45                  # secondes de micro jetées pendant la note « à toi »
SAY_TIMEOUT = 40                   # secondes pour fabriquer une phrase
CODE_NOTE, REST_NOTE, BUSY_NOTE = 'Le code est à l\'écran.', 'La suite est à l\'écran.', 'Je regarde.'
# « Merci, c'est tout », « stop » : fin des mains libres. Toute la phrase doit dire cela, pas un bout.
GOODBYE = re.compile(r"(?:(?:ok|bon|non|merci|nexus|beaucoup|c'est|tout|bon|ça ira|stop|arrête|arrêtez|d'écouter|au revoir|"
                     r"à plus tard|bonne nuit|bonne journée)[\s,.!]*)+", re.I)
GOODBYE_CORE = re.compile(r"c'est (?:tout|bon)|\bstop\b|\barrêtez?\b|au revoir|à plus tard|bonne (?:nuit|journée)|ça ira|^merci\b", re.I)


# « Oui », « vas-y », « non » : une réponse à un geste proposé. Quelques mots au plus, car la transcription en ajoute parfois un.
CONSENT = re.compile(r"(?:oui|non|ok|okay|d'accord|vas-y|vas y|fais-le|fais le|bien sûr|confirme|je confirme|valide|je valide|annule)\b", re.I)
CONSENT_NOTE = 'Pour ce geste, clique sur « Oui » ou « Non » à l\'écran : je n\'agis pas sur un mot entendu.'


def is_consent(text: str) -> bool:
    text = text.replace('’', "'").strip()
    return bool(CONSENT.match(text)) and len(text.split()) <= 5


def is_goodbye(text: str) -> bool:
    text = text.replace('’', "'").strip()
    return bool(GOODBYE.fullmatch(text)) and bool(GOODBYE_CORE.search(text))


# ------------------------------------------------------------------ du texte écrit au texte dit
MONTHS = ('janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre')
UNITS = (('Go/s', 'gigaoctets par seconde'), ('Mo/s', 'mégaoctets par seconde'), ('km/h', 'kilomètres heure'),
         ('kWh', 'kilowattheures'), ('Gio', 'gigaoctets'), ('Mio', 'mégaoctets'), ('GHz', 'gigahertz'), ('MHz', 'mégahertz'),
         ('Go', 'gigaoctets'), ('Mo', 'mégaoctets'), ('Ko', 'kilooctets'), ('ko', 'kilooctets'), ('To', 'téraoctets'),
         ('°C', 'degrés'), ('min', 'minutes'), ('ms', 'millisecondes'), ('km', 'kilomètres'), ('cm', 'centimètres'),
         ('mm', 'millimètres'), ('kg', 'kilos'), ('kW', 'kilowatts'), ('W', 'watts'), ('V', 'volts'), ('s', 'secondes'))
UNIT_RE = re.compile(r'(\d)\s?(' + '|'.join(re.escape(short) for short, _long in UNITS) + r')(?![\w/])')
UNIT_NAMES = dict(UNITS)
COMMAND_RE = re.compile(r"(?:,?\s*(?:ou|avec|lance)\s*:?\s*|\s*[:(]\s*)«?\s*nexus(?: [a-zà-ÿ][\wà-ÿ-]*| \d+){1,4}\s*»?\)?")
SYMBOLS = re.compile('[\U0001F000-\U0001FAFF\u2600-\u27BF\u2B00-\u2BFF\uFE0F\u200D•●▲▼⚠✓✔✗]')


def _date(found: re.Match) -> str:
    year, month, day = (int(part) for part in found.groups())
    try:
        date(year, month, day)
    except ValueError:
        return found.group(0)
    return f"{'premier' if day == 1 else day} {MONTHS[month - 1]} {year}"


def spoken(text: str) -> str:
    """Un passage de réponse tel qu'il se dit : sans mise en forme, adresses ni commandes, unités en toutes lettres."""
    text = text.replace('\u202f', ' ').replace('\u00a0', ' ').replace('’', "'")
    text = re.sub(r'!?\[([^\]\n]*)\]\([^)\n]*\)', r'\1', text)                   # [texte](adresse)
    text = re.sub(r'https?://\S+', 'le lien affiché', text)
    text = re.sub(r"Rien n'est (?:fait|créé) sans ton « Oui ».*", "J'attends ton clic sur Oui, à l'écran.", text)
    text = COMMAND_RE.sub('', text)
    text = re.sub(r'^\s*(?:#{1,6}\s+|>\s*|[-*•–]\s+|\d{1,2}[.)]\s+)', '', text)
    text = re.sub(r'\*\*|__|`|~~|(?<!\w)[*_](?=\w)|(?<=\w)[*_](?!\w)', '', text)
    text = SYMBOLS.sub(' ', text)
    text = re.sub(r'\s*(?:→|=>|->)\s*', ', ', text)
    text = re.sub(r'\b(\d{4})-(\d{2})-(\d{2})\b', _date, text)
    text = re.sub(r'\b(\d{1,2})/(\d{1,2})/(\d{4})\b',
                  lambda m: _date(re.fullmatch(r'(\d+)-(\d+)-(\d+)', f'{m[3]}-{m[2]}-{m[1]}')), text)   # type: ignore[arg-type]
    text = re.sub(r'(?<=\d) (?=\d{3}\b)', '', text)                              # 12 500 → 12500
    text = re.sub(r'(?<=\d)\.(?=\d)', ',', text)                                 # 3.5 → 3,5
    text = re.sub(r'(?<=\d),0+(?=\s|$)', '', text)                             # 252,0 Go → 252 Go
    text = re.sub(r'\b(\d{1,2})\s?[hH]\s?(\d{2})\b',
                  lambda m: f"{int(m[1])} heure{'s' if int(m[1]) > 1 else ''}" + (f' {int(m[2])}' if int(m[2]) else ''), text)
    text = re.sub(r'\b(\d{1,2})\s?h\b', lambda m: f"{int(m[1])} heure{'s' if int(m[1]) > 1 else ''}", text)
    text = UNIT_RE.sub(lambda m: f'{m[1]} {UNIT_NAMES[m[2]]}', text)
    text = re.sub(r'\bn°\s?', 'numéro ', text, flags=re.I)
    text = re.sub(r'(?<=[\w-])\.(?=(?:py|txt|pdf|json|html?|md|csv|sh|js|odt|ods|docx?|xlsx?|png|jpe?g)\b)', ' point ', text)
    text = re.sub(r'\bnexus\b', 'Nexusse', text, flags=re.I)                     # Piper lit « Nexus » comme « nexu »
    text = re.sub(r'[«»"“”|\\{}<>\[\]]', ' ', text).replace(' / ', ', ')
    text = ' '.join(text.split())
    text = re.sub(r'\s+([,.;:!?…])', r'\1', text)
    return text if re.search(r'\w', text) else ''


ABBREVIATION = re.compile(r'(?:\b(?:M|MM|Mme|Dr|St|art|av|bd|cf|env|etc|ex|p|réf|tél|vol)|\b[A-ZÀ-Ý])\.$')
END_RE = re.compile(r'[.!?…]+[»")\]*_]*(?=\s)|\n')


class Phrases:
    """Découpe une réponse qui arrive par morceaux en phrases à dire, dès qu'elles sont complètes."""

    def __init__(self, limit: int = MAX_SPOKEN):
        self.limit, self.buffer = limit, ''
        self.said, self.in_code, self.full, self.code_told = 0, False, False, False

    def _keep(self, raw: str, out: list[str]) -> None:
        line = raw.strip()
        if line.startswith('```'):
            self.in_code = not self.in_code
            if self.in_code and not self.code_told:
                self.code_told = True
                out.append(CODE_NOTE)
            return
        if self.in_code or line.startswith('|') or re.fullmatch(r'[-=*_ ]{3,}', line):     # code, tableau, trait
            return
        text = spoken(line)
        if not text or self.full:
            return
        if self.said + len(text) > self.limit and self.said:
            self.full = True
            out.append(REST_NOTE)
            return
        self.said += len(text)
        out.append(text[:self.limit])

    def feed(self, chunk: str) -> list[str]:
        self.buffer += chunk
        out: list[str] = []
        start = 0
        while True:
            found = END_RE.search(self.buffer, start)
            if found is None:
                break
            head = self.buffer[:found.end()]
            if not self.in_code and found.group(0) != '\n' and not head.lstrip().startswith('```'):
                if (found.group(0) == '.' and (ABBREVIATION.search(head) or re.fullmatch(r'\s*\d{1,2}\.', head))):
                    start = found.end()                  # « M. », « 1. » : la phrase continue
                    continue
            elif found.group(0) != '\n':                 # dans du code, seule la fin de ligne compte
                start = found.end()
                continue
            self._keep(head, out)
            self.buffer, start = self.buffer[found.end():], 0
        if not self.said and not self.in_code and '```' not in self.buffer:
            # La toute première phrase est longue : on dit déjà son début, pour ne pas laisser un silence.
            early = re.match(r'[^\n]{45,}?[,;:](?=\s)', self.buffer)
            if early:
                self._keep(early.group(0), out)
                self.buffer = self.buffer[early.end():]
        return out

    def flush(self) -> list[str]:
        out: list[str] = []
        rest, self.buffer = self.buffer, ''
        if rest.strip():
            self._keep(rest, out)
        return out


# ------------------------------------------------------------------ Piper
def _environment() -> dict[str, str]:
    return {'PATH': TOOLS_PATH, 'LANG': 'C.UTF-8', 'HOME': '/nonexistent'}


class Synth:
    """Un Piper en marche : une phrase entre, son enregistrement sort. Arrêté avec la réponse."""

    def __init__(self, argv: list[str], folder: tempfile.TemporaryDirectory):
        self._folder = folder
        self.rate = 22050
        self.process = subprocess.Popen(argv + ['-d', folder.name], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,   # noqa: S603
                                        stderr=subprocess.PIPE, env=_environment(), cwd=folder.name, start_new_session=True)

    def say(self, line: str) -> bytes:
        """Le son d'une phrase (16 bits, une voie). Piper écrit un fichier par ligne et le dit sur sa sortie d'erreur."""
        line = ' '.join(line.split())
        if not line:
            return b''
        guard = threading.Timer(SAY_TIMEOUT, self.stop)
        guard.start()
        try:
            self.process.stdin.write(line.encode() + b'\n')                      # type: ignore[union-attr]
            self.process.stdin.flush()                                           # type: ignore[union-attr]
            last = ''
            for raw in self.process.stderr:                                      # type: ignore[union-attr]
                text = raw.decode('utf-8', 'replace').rstrip('\n')
                last = text or last
                if ':Wrote ' in text:
                    path = Path(text.split(':Wrote ', 1)[1])
                    if path.parent != Path(self._folder.name):
                        raise OllamaError('Le moteur de parole a répondu de façon inattendue')
                    with wave.open(str(path), 'rb') as sound:
                        self.rate = sound.getframerate()
                        data = sound.readframes(sound.getnframes())
                    path.unlink(missing_ok=True)
                    return data
        except (OSError, ValueError, wave.Error, EOFError) as exc:
            raise OllamaError(f'Le moteur de parole s\'est arrêté ({type(exc).__name__})') from exc
        finally:
            guard.cancel()
        raise OllamaError(f'Le moteur de parole s\'est arrêté : {last[:160] or "sans explication"}')

    def stop(self) -> None:
        if self.process.poll() is None:
            self.process.kill()

    def close(self) -> None:
        self.stop()
        for pipe in (self.process.stdin, self.process.stderr):
            try:
                pipe.close()                                                     # type: ignore[union-attr]
            except OSError:
                pass
        self.process.wait(timeout=10)
        self._folder.cleanup()


class Speech:
    """La bouche de NEXUS : Piper, ses voix, et le réglage de celle qu'il prend."""

    def __init__(self, base: Path, system: Path = SYSTEM):
        self.base, self.system = Path(base), Path(system)

    # -- ce qui est installé
    @staticmethod
    def signature(python: str | None = None) -> str:
        return f"piper {PIPER_VERSION} python {python or '%d.%d' % sys.version_info[:2]} {platform.machine()}"

    def engine(self, python: str | None = None) -> Path | None:
        """Le dossier de Piper prêt pour ce Python (un paquet compilé ne sert qu'à sa version)."""
        for folder in (self.base / 'piper', self.system / 'piper'):
            try:
                if (folder / 'VERSION').read_text(encoding='utf-8').strip() == self.signature(python):
                    return folder
            except OSError:
                continue
        return None

    def timbre_file(self, name: str) -> Path | None:
        for folder in (self.base / 'voix', self.system / 'voix'):
            path = folder / TIMBRES[name].model
            if path.is_file() and path.with_name(path.name + '.json').is_file():
                return path
        return None

    def _settings(self) -> dict[str, Any]:
        try:
            data = json.loads((self.base / 'reglages.json').read_text(encoding='utf-8'))
            return data if isinstance(data, dict) else {}
        except (OSError, ValueError):
            return {}

    def _save(self, **changes: Any) -> None:
        self.base.mkdir(parents=True, exist_ok=True)
        path = self.base / 'reglages.json'
        temporary = path.with_suffix('.tmp')
        temporary.write_text(json.dumps({**self._settings(), **changes}, ensure_ascii=False, indent=1), encoding='utf-8')
        os.replace(temporary, path)

    @property
    def timbre(self) -> str:
        """La voix choisie si elle est là, sinon la première installée."""
        wanted = self._settings().get('voix')
        names = ([wanted] if wanted in TIMBRES else []) + [DEFAULT_TIMBRE, *TIMBRES]
        return next((name for name in names if self.timbre_file(name) is not None), names[0])

    @property
    def speed(self) -> float:
        value = self._settings().get('vitesse')
        return float(value) if isinstance(value, (int, float)) and SPEEDS[0] <= value <= SPEEDS[1] else 1.0

    def set_speed(self, value: float) -> None:
        if not SPEEDS[0] <= value <= SPEEDS[1]:
            raise OllamaError(f'Vitesse entre {SPEEDS[0]:g} et {SPEEDS[1]:g} (1 : normale)')
        self._save(vitesse=round(value, 2))

    def missing(self) -> list[str]:
        missing = []
        if self.engine() is None:
            stale = (self.base / 'piper' / 'VERSION').is_file()
            missing.append('le moteur de parole ' + ('refait pour cette version de Python ' if stale else '') + '(nexus voix installer)')
        if self.timbre_file(self.timbre) is None:
            missing.append('une voix (nexus voix installer)')
        return missing

    def installed(self) -> bool:
        return not self.missing()

    # -- installation
    def install(self, timbre: str = DEFAULT_TIMBRE, *, say: Callable[[str], None] = print, python: str | None = None) -> None:
        """Télécharge Piper et une voix à des versions précises, empreintes vérifiées. `python` : pour l'image Live."""
        self.fetch_timbre(timbre, say=say)
        if self.engine(python) is not None:
            return
        machine, version = platform.machine(), python or '%d.%d' % sys.version_info[:2]
        compiled = COMPILED.get((machine, version))
        if compiled is None:
            raise OllamaError(f'La voix de NEXUS n\'est pas prévue pour Python {version} sur {machine} '
                              '(prévu : Python 3.12 à 3.14, sur x86_64 ou aarch64)')
        self.base.mkdir(parents=True, exist_ok=True)
        say(f'Téléchargement de Piper {PIPER_VERSION} (80 Mo)…')
        target, fresh = self.base / 'piper', self.base / 'piper.nouveau'
        shutil.rmtree(fresh, ignore_errors=True)
        with tempfile.TemporaryDirectory(prefix='nexus-piper-', dir=self.base) as temporary:
            for filename, path, digest in (PIPER[machine], *compiled, *COMMON):
                wheel = Path(temporary) / filename
                download(f'{FILES_URL}{path}/{filename}', wheel, digest, 'du moteur de parole')
                with zipfile.ZipFile(wheel) as archive:
                    archive.extractall(fresh)
        (fresh / 'VERSION').write_text(self.signature(python) + '\n', encoding='utf-8')
        shutil.rmtree(target, ignore_errors=True)
        os.replace(fresh, target)

    def fetch_timbre(self, name: str, *, say: Callable[[str], None] = print) -> None:
        if name not in TIMBRES:
            raise OllamaError(f'Voix inconnue. Choix : {", ".join(TIMBRES)}')
        if self.timbre_file(name) is not None:
            return
        chosen = TIMBRES[name]
        folder = self.base / 'voix'
        folder.mkdir(parents=True, exist_ok=True)
        say(f'Téléchargement de la voix « {name} » ({chosen.label}, 60 à 75 Mo ; {chosen.licence})…')
        url = f'{VOICES_URL}{chosen.folder}/medium/{chosen.model}'
        download(url + '.json', folder / (chosen.model + '.json'), chosen.config_sha, 'de la voix')
        download(url, folder / chosen.model, chosen.model_sha, 'de la voix')

    def choose(self, name: str, *, say: Callable[[str], None] = print) -> None:
        self.fetch_timbre(name, say=say)
        self._save(voix=name)

    def describe(self) -> list[str]:
        if self.missing():
            return ['Parole : pas prête. Il manque ' + ' ; '.join(self.missing())]
        lines = [f'Parole : prête (Piper {PIPER_VERSION}, voix « {self.timbre} »'
                 + (f', vitesse {self.speed:g}' if self.speed != 1 else '') + ').']
        return lines + ['Micro et haut-parleur du PC : il manque ' + text for text in sound_missing()]

    # -- parler
    def open(self) -> Synth:
        if self.missing():
            raise OllamaError('NEXUS n\'a pas encore de voix : il manque ' + ' ; '.join(self.missing()))
        chosen, model = TIMBRES[self.timbre], self.timbre_file(self.timbre)
        python = sys.executable if Path(sys.executable).name.startswith('python') else '/usr/bin/python3'
        argv = [python, '-I', '-c', BOOT, str(self.engine()), '-m', str(model),
                '--length-scale', f'{1 / self.speed:.3f}', '--sentence-silence', '0.2']
        if chosen.speaker is not None:
            argv += ['-s', str(chosen.speaker)]
        return Synth(argv, tempfile.TemporaryDirectory(prefix='nexus-parole-'))

    def wav(self, text: str) -> bytes:
        """Tout un texte en un fichier son (pour `nexus voix parler … --fichier`)."""
        cutter = Phrases()
        lines = cutter.feed(text) + cutter.flush()
        synth = self.open()
        try:
            return to_wav(b''.join(synth.say(line) + silence(0.25, synth.rate) for line in lines), synth.rate)
        finally:
            synth.close()


def silence(seconds: float, rate: int) -> bytes:
    return b'\0\0' * int(seconds * rate)


def to_wav(pcm: bytes, rate: int) -> bytes:
    out = io.BytesIO()
    with wave.open(out, 'wb') as sound:
        sound.setnchannels(1)
        sound.setsampwidth(2)
        sound.setframerate(rate)
        sound.writeframes(pcm)
    return out.getvalue()


# ------------------------------------------------------------------ le son du PC
def _tool(names: tuple[str, ...]) -> str | None:
    return next((found for name in names if (found := shutil.which(name, path=TOOLS_PATH))), None)


def player_command(rate: int) -> list[str] | None:
    """Ce qui joue un son brut arrivant au fur et à mesure : PulseAudio/PipeWire, sinon ALSA."""
    tool = _tool(('pacat', 'aplay'))
    if tool is None:
        return None
    if tool.endswith('pacat'):
        return [tool, '--playback', '--raw', '--format=s16le', f'--rate={rate}', '--channels=1', '--latency-msec=80', '--client-name=NEXUS']
    return [tool, '-q', '-t', 'raw', '-f', 'S16_LE', '-r', str(rate), '-c', '1']


def recorder_command() -> list[str] | None:
    tool = _tool(('parec', 'arecord'))
    if tool is None:
        return None
    if tool.endswith('parec'):
        return [tool, '--raw', '--format=s16le', f'--rate={RATE}', '--channels=1', '--latency-msec=30', '--client-name=NEXUS']
    return [tool, '-q', '-t', 'raw', '-f', 'S16_LE', '-r', str(RATE), '-c', '1']


def sound_missing() -> list[str]:
    """Ce qu'il manque au PC pour écouter et parler."""
    return [] if player_command(22050) and recorder_command() else ['de quoi enregistrer et jouer du son '
                                                                    '(sudo apt install pulseaudio-utils)']


def _sound_environment() -> dict[str, str]:
    keep = ('XDG_RUNTIME_DIR', 'PULSE_SERVER', 'PULSE_COOKIE', 'PULSE_SINK', 'PULSE_SOURCE', 'HOME', 'DBUS_SESSION_BUS_ADDRESS')
    return {'PATH': TOOLS_PATH, 'LANG': 'C.UTF-8', **{key: os.environ[key] for key in keep if key in os.environ}}


class Player:
    """Joue du son au fur et à mesure. `stop` coupe net ; `finish` laisse la dernière phrase se terminer."""

    def __init__(self) -> None:
        self.process: subprocess.Popen | None = None

    def write(self, pcm: bytes, rate: int) -> None:
        if self.process is None:
            command = player_command(rate)
            if command is None:
                raise OllamaError('Il manque ' + sound_missing()[0])
            self.process = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,   # noqa: S603
                                            stderr=subprocess.PIPE, env=_sound_environment(), start_new_session=True)
        try:
            self.process.stdin.write(pcm)                                        # type: ignore[union-attr]
            self.process.stdin.flush()                                           # type: ignore[union-attr]
        except OSError as exc:
            reason = (self.process.stderr.read() or b'').decode('utf-8', 'replace').strip()   # type: ignore[union-attr]
            raise OllamaError('Le son ne sort pas' + (f' : {reason.splitlines()[-1][:160]}' if reason else '')) from exc

    def finish(self, timeout: float = 60) -> None:
        if self.process is None:
            return
        try:
            self.process.stdin.close()                                           # type: ignore[union-attr]
        except OSError:
            pass
        try:
            self.process.wait(timeout)
        except subprocess.TimeoutExpired:
            self.stop()

    def stop(self) -> None:
        if self.process is not None and self.process.poll() is None:
            self.process.kill()


class Speaker:
    """La voix d'une réponse : reçoit le texte par morceaux, le dit phrase par phrase dans son propre fil.

    `sink(son, fréquence)` remplace le haut-parleur (le téléphone joue lui-même ce que le PC fabrique)."""

    def __init__(self, speech: Speech, sink: Callable[[bytes, int], None] | None = None):
        self.speech, self.sink = speech, sink
        self.phrases = Phrases()
        self.queue: Queue[str | None] = Queue()
        self.player = Player()
        self.stopped = threading.Event()
        self.error = ''
        self.first_sound: float | None = None            # instant du premier son, pour mesurer l'attente
        self.lines: list[str] = []
        self._synth: Synth | None = None
        self._busy_told = False
        self.thread = threading.Thread(name='nexus-parole', target=self._work, daemon=True)
        self.thread.start()                              # Piper se charge pendant que tu parles encore

    def feed(self, chunk: str) -> None:
        for line in self.phrases.feed(chunk):
            self._say(line)

    def busy(self) -> None:
        """NEXUS consulte quelque chose avant de répondre : le dire une fois, plutôt qu'un long silence."""
        if not self._busy_told and not self.lines:
            self._busy_told = True
            self._say(BUSY_NOTE)

    def _say(self, line: str) -> None:
        self.lines.append(line)
        self.queue.put(line)

    def finish(self) -> None:
        """La réponse est complète : la dernière phrase part, puis plus rien."""
        for line in self.phrases.flush():
            self._say(line)
        self.queue.put(None)

    def stop(self) -> None:
        self.stopped.set()
        self.queue.put(None)
        self.player.stop()
        if self._synth is not None:
            self._synth.stop()

    def wait(self, timeout: float | None = None) -> bool:
        self.thread.join(timeout)
        return not self.thread.is_alive()

    def _work(self) -> None:
        try:
            self._synth = synth = self.speech.open()
            try:
                while not self.stopped.is_set():
                    line = self.queue.get()
                    if line is None or self.stopped.is_set():
                        break
                    sound = synth.say(line)
                    if not sound or self.stopped.is_set():
                        continue
                    if self.first_sound is None:
                        self.first_sound = time.monotonic()
                    if self.sink is not None:
                        self.sink(sound, synth.rate)
                    else:
                        self.player.write(sound + silence(0.2, synth.rate), synth.rate)
            finally:
                synth.close()
            if not self.stopped.is_set():
                self.player.finish()
        except Exception as exc:                         # la réponse reste à l'écran : une panne de son ne la perd pas
            if not self.stopped.is_set():
                self.error = str(exc) if isinstance(exc, OllamaError) else f'{type(exc).__name__} : {exc}'
        finally:
            self.player.stop()


def chime(rate: int = 22050) -> bytes:
    """Le petit son qui dit « à toi » : une note douce, fabriquée ici."""
    count = int(0.14 * rate)
    return array('h', (int(5200 * math.sin(math.pi * n / count) ** 2 * math.sin(2 * math.pi * 740 * n / rate))
                       for n in range(count))).tobytes()


# ------------------------------------------------------------------ l'oreille
class Detector:
    """Sait quand tu commences à parler et quand tu as fini, au volume, en suivant le bruit de la pièce."""

    def __init__(self, silence_s: float = SILENCE, patience: float = PATIENCE, longest: float = LONGEST):
        self.frames: list[bytes] = []
        self.before: deque[bytes] = deque(maxlen=12)              # un tiers de seconde avant le premier mot
        self.levels: deque[float] = deque(maxlen=100)             # les trois dernières secondes
        self.recent: deque[bool] = deque(maxlen=8)
        self.step = FRAME / RATE
        self.quiet_limit, self.patience, self.longest = silence_s, patience, longest
        self.elapsed = self.quiet = self.voiced = 0.0
        self.speaking = False
        self.level = 0.0

    @staticmethod
    def volume(frame: bytes) -> float:
        samples = array('h', frame)
        if not samples:
            return 0.0
        mean = sum(samples) / len(samples)                        # un micro bon marché décale souvent le zéro
        return math.sqrt(sum((value - mean) ** 2 for value in samples) / len(samples))

    def feed(self, frame: bytes) -> str:
        """'attente', 'parole', 'fin' (question complète) ou 'rien' (personne n'a parlé)."""
        self.elapsed += self.step
        self.level = level = self.volume(frame)
        self.levels.append(level)
        # Le bruit de la pièce : le niveau des moments les plus calmes. Même en parlant, il y en a entre les syllabes.
        ordered = sorted(self.levels)
        noise = ordered[len(ordered) // 10]
        if not self.speaking:
            self.before.append(frame)
            self.recent.append(level > max(220.0, 3.0 * noise))
            if sum(self.recent) >= 5:
                self.speaking = True
                self.frames = list(self.before)
                self.voiced = sum(self.recent) * self.step
                return 'parole'
            return 'rien' if self.elapsed >= self.patience else 'attente'
        self.frames.append(frame)
        if level > max(160.0, 2.0 * noise):
            self.quiet, self.voiced = 0.0, self.voiced + self.step
        else:
            self.quiet += self.step
        limit = self.quiet_limit if self.voiced >= SHORT else max(self.quiet_limit, HESITATION)
        if self.quiet >= limit or len(self.frames) * self.step >= self.longest:
            return 'fin'
        return 'parole'

    def sound(self) -> bytes:
        """La question, sans le long silence qui l'a terminée : whisper.cpp y entend parfois un mot de trop."""
        extra = max(0, int((self.quiet - 0.3) / self.step))
        return b''.join(self.frames[:len(self.frames) - extra])


def ring() -> None:
    """Joue la note. Sans haut-parleur, on écoute quand même."""
    player = Player()
    try:
        player.write(chime(), 22050)
        player.finish(3)
    except OllamaError:
        pass
    finally:
        player.stop()


class Microphone:
    """Enregistre une question au micro du PC. Le son reste en mémoire : aucun fichier n'est gardé."""

    def __init__(self, command: list[str] | None = None):
        self.command = command

    def listen(self, done: threading.Event | None = None, cancelled: threading.Event | None = None, *,
               patience: float = PATIENCE, heard: Callable[[str, float], None] | None = None,
               signal: Callable[[], None] | None = None) -> bytes:
        """Le son de la question (16 kHz, une voie), ou b'' si personne n'a parlé. `done` : arrêter là et garder.

        `signal` joue la note « à toi » : le micro s'ouvre avant elle, et ce qu'il en entend est jeté."""
        command = self.command or recorder_command()
        if command is None:
            raise OllamaError('Il manque ' + sound_missing()[0])
        detector = Detector(patience=patience)
        process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,   # noqa: S603
                                   env=_sound_environment(), start_new_session=True)
        # Un micro muet ou absent peut ne rien envoyer du tout : sans ce garde-fou, la lecture attendrait toujours.
        guard = threading.Timer(patience + LONGEST + 10, process.kill)
        guard.start()
        state, received = 'attente', 0
        deaf_until: float | None = None                   # le temps que la note finisse de sonner
        try:
            while state in ('attente', 'parole'):
                if cancelled is not None and cancelled.is_set():
                    return b''
                if done is not None and done.is_set():
                    break
                frame = process.stdout.read(FRAME * 2)                           # type: ignore[union-attr]
                if len(frame) < FRAME * 2:
                    if not received:
                        reason = (process.stderr.read() or b'').decode('utf-8', 'replace').strip()   # type: ignore[union-attr]
                        raise OllamaError('Le micro ne répond pas' + (f' : {reason.splitlines()[-1][:160]}' if reason else ''))
                    break
                received += 1
                if signal is not None and received == 1:   # le micro marche : la note, puis à toi
                    threading.Thread(target=signal, daemon=True).start()
                    deaf_until = time.monotonic() + CHIME_DEAF
                if deaf_until is not None and time.monotonic() < deaf_until:
                    continue
                state = detector.feed(frame)
                if heard is not None:
                    heard(state, detector.level)
            return detector.sound() if detector.voiced >= 0.2 else b''
        finally:
            guard.cancel()
            process.kill()
            process.stdout.close()                                               # type: ignore[union-attr]
            process.stderr.close()                                               # type: ignore[union-attr]
            process.wait(timeout=10)


# ------------------------------------------------------------------ un tour de parole
@dataclass
class Heard:
    """Ce que NEXUS a compris, et la voix déjà prête à répondre."""
    text: str
    speaker: Speaker | None = None
    ended: float = 0.0                 # instant où tu as fini de parler, pour mesurer l'attente


class Dialogue:
    """L'oreille et la bouche ensemble. La fenêtre et le terminal posent la question comprise au modèle."""

    def __init__(self, voice: Any, speech: Speech, microphone: Microphone | None = None):
        self.voice, self.speech, self.microphone = voice, speech, microphone or Microphone()

    def missing(self) -> list[str]:
        return self.voice.missing(recorded_here=True) + self.speech.missing() + sound_missing()

    def listen(self, done: threading.Event | None = None, cancelled: threading.Event | None = None, *,
               signal: bool = True, heard: Callable[[str], None] | None = None) -> Heard:
        """Écoute une question et l'écrit. `heard` reçoit 'attente', 'parole' puis 'comprend' ; texte vide : rien d'entendu."""
        cancelled = cancelled or threading.Event()
        speaker: list[Speaker] = []
        shown = ['']

        def follow(state: str, _level: float = 0.0) -> None:
            if state == 'parole' and not speaker:
                speaker.append(Speaker(self.speech))       # Piper se charge pendant que tu parles
            if state in ('attente', 'parole', 'comprend') and state != shown[0]:
                shown[0] = state
                if heard is not None:
                    heard(state)

        try:
            pcm = self.microphone.listen(done, cancelled, heard=follow, signal=ring if signal else None)
            ended = time.monotonic()
            if pcm and not cancelled.is_set():
                follow('comprend')
                text = self.voice.transcribe_pcm(pcm)
                if text and not cancelled.is_set():
                    return Heard(text, speaker.pop() if speaker else Speaker(self.speech), ended)
            return Heard('', None, ended)
        finally:
            for unused in speaker:
                unused.stop()
