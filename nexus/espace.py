"""L'espace de travail de NEXUS : un dossier à lui, où il est libre.

Partout ailleurs, NEXUS n'écrit que par des gestes fermés : un nouveau fichier, jamais d'écrasement, une
suppression seulement après un « Oui ». Ici c'est l'inverse : le modèle crée, lit, modifie, renomme et
supprime des fichiers comme il l'entend, autant de fois qu'il faut pour arriver au résultat. Ce qui rend
cette liberté sans danger tient au code, pas au modèle :

- **Enfermé.** Un nom donné par le modèle est relatif à l'espace. Chemin absolu, « .. », nom caché, lien
  symbolique : refusés. Rien n'est lu ni écrit hors du dossier.
- **Du texte, borné.** Des fichiers texte (UTF-8), une taille maximale par fichier, pour l'ensemble, et
  un nombre maximal de fichiers. Un modèle qui boucle ne remplit pas le disque.
- **Le modèle n'exécute rien.** Il n'a aucune action pour lancer quoi que ce soit. L'essai d'un programme est
  fait à part, par le code, dans un bac à sable (nexus/bac.py) : sans réseau, sans tes fichiers, sur une copie.
- **Rien n'est perdu.** Avant chaque remplacement, suppression ou renommage, la version précédente part dans
  l'historique (.historique, trente jours). Tout le travail d'une demande s'annule d'un coup, et un fichier
  se restaure à une version passée. NEXUS ne défait pas par-dessus ton travail : un fichier que tu as
  retouché depuis n'est pas touché.

L'espace n'est jamais dans les documents (nexus/config.py le refuse) : là, NEXUS n'écrit que par les
gestes de l'atelier. Sortir un fichier de l'espace, c'est toi qui le fais.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import stat
import threading
import unicodedata
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

MAX_FILE = 400_000                 # octets pour un fichier écrit par NEXUS
MAX_KEPT = 5_000_000               # un fichier plus gros (posé là à la main) n'est ni remplacé ni supprimé : pas de copie possible
MAX_TOTAL = 50_000_000             # l'ensemble de l'espace
MAX_FILES = 400
MAX_HISTORY = 100_000_000
MAX_DEPTH = 4                      # dossier/dossier/dossier/fichier
KEEP_DAYS = 30
READ_LIMIT = 12_000                # caractères rendus au modèle par lecture
HISTORY = '.historique'
SUFFIXES = ('.txt', '.md', '.py', '.js', '.mjs', '.ts', '.html', '.htm', '.css', '.json', '.csv', '.tsv', '.xml', '.svg',
            '.yaml', '.yml', '.toml', '.ini', '.cfg', '.sh', '.sql', '.c', '.h', '.cpp', '.java', '.go', '.rs', '.lua',
            '.typ', '.tex', '.log', '.bat', '.ps1', '.scad')
_BAD_CHARS = re.compile(r'[<>:"|?*\x00-\x1f\x7f]')


class WorkspaceError(Exception):
    """Refus expliqué en clair : le modèle le lit et peut s'y prendre autrement."""


def _sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def lines_of(text: str) -> int:
    return text.count('\n') + (1 if text and not text.endswith('\n') else 0)


class Workspace:
    def __init__(self, root: Path | str, *, max_file: int = MAX_FILE, max_total: int = MAX_TOTAL, max_files: int = MAX_FILES,
                 keep_days: int = KEEP_DAYS):
        self.root = Path(root).expanduser()
        self.max_file, self.max_total, self.max_files, self.keep_days = max_file, max_total, max_files, keep_days
        self._lock = threading.RLock()
        self.root = self.root.resolve()
        self._history = self.root / HISTORY
        self._journal = self._history / 'journal.jsonl'

    def _ensure(self) -> None:
        """Le dossier n'est créé qu'au premier travail : NEXUS ne pose rien chez toi tant qu'on ne lui demande rien."""
        if (self._history / 'versions').is_dir():
            return
        if self.root.is_symlink():
            raise WorkspaceError('l\'espace de travail ne peut pas être un lien symbolique')
        (self._history / 'versions').mkdir(parents=True, exist_ok=True)
        for folder in (self.root, self._history):
            try:
                folder.chmod(0o700)
            except OSError:
                pass

    def open_file(self, name: str | Path) -> str:
        """Ouvre un fichier de l'espace dans l'éditeur de texte."""
        import shutil
        import subprocess
        from .atelier import EDITORS
        target = Path(name)
        if target.is_absolute():
            try:
                name = target.resolve().relative_to(self.root).as_posix()
            except ValueError:
                raise WorkspaceError('ce fichier n\'est pas dans l\'espace') from None
        path = self.path(str(name))
        if not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
            raise WorkspaceError(f'pas d\'écran ici : le fichier est {path}')
        program = next((found for found in (shutil.which(editor) for editor in EDITORS) if found), None) or shutil.which('xdg-open')
        if program is None:
            raise WorkspaceError('aucun éditeur de texte installé (sudo apt install mousepad)')
        subprocess.Popen([program, str(path)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,   # noqa: S603
                         stderr=subprocess.DEVNULL, start_new_session=True)
        return f'Ouvert : {path.relative_to(self.root).as_posix()}'

    def open_folder(self) -> str:
        import shutil
        import subprocess
        self._ensure()
        program = shutil.which('xdg-open')
        if program is None or not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
            raise WorkspaceError(f'pas d\'écran ici : l\'espace est le dossier {self.root}')
        subprocess.Popen([program, str(self.root)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,   # noqa: S603
                         stderr=subprocess.DEVNULL, start_new_session=True)
        return f'Ouvert : {self.root}'

    def clear(self, lot: str = '') -> str:
        """Supprime tous les fichiers de l'espace (ils restent trente jours dans l'historique)."""
        names = [item['nom'] for item in self.files()]
        refused = []
        for name in names:
            try:
                self.delete(name, lot)
            except WorkspaceError:
                refused.append(name)
        done = len(names) - len(refused)
        if not names:
            return 'L\'espace est déjà vide.'
        return (f'Espace vidé : {done} fichier' + ('s' if done > 1 else '') + f' (gardés {self.keep_days} jours dans l\'historique)'
                + (f'. Laissés en place, trop gros pour être gardés : {", ".join(refused[:4])}' if refused else '') + '.')

    # -- noms -----------------------------------------------------------------------
    def _resolve(self, name: Any, *, must_be_text: bool = True) -> tuple[str, Path]:
        """(nom propre, chemin) pour un nom donné par le modèle ; WorkspaceError s'il sort de l'espace."""
        if not isinstance(name, str) or not name.strip():
            raise WorkspaceError('il faut un nom de fichier')
        text = unicodedata.normalize('NFC', name).strip().strip('«»"\'').replace('\\', '/')
        if text.startswith(('/', '~')) or re.match(r'^[A-Za-z]:', text):
            raise WorkspaceError('donne un nom relatif à l\'espace, comme « jeu/pong.py » : pas de chemin absolu')
        parts = [part.strip() for part in text.split('/') if part.strip() not in ('', '.')]
        if not parts or len(parts) > MAX_DEPTH:
            raise WorkspaceError(f'trop de sous-dossiers ({MAX_DEPTH - 1} au plus)' if parts else 'il faut un nom de fichier')
        for part in parts:
            if part == '..' or part.startswith('.'):
                raise WorkspaceError('« .. » et les noms qui commencent par un point sont refusés : tu restes dans ton espace')
            if _BAD_CHARS.search(part) or len(part) > 80 or part.endswith(('.', ' ')):
                raise WorkspaceError(f'nom refusé : « {part[:40]} » (caractère interdit ou nom trop long)')
        clean = '/'.join(parts)
        if must_be_text and not clean.lower().endswith(SUFFIXES):
            raise WorkspaceError('l\'espace ne contient que des fichiers texte (' + ', '.join(SUFFIXES[:9]) + '…) : '
                                 'donne une extension, comme « notes.md » ou « pong.py »')
        path = self.root
        for part in parts:
            path = path / part
            try:
                mode = path.lstat().st_mode
            except FileNotFoundError:
                continue
            except OSError as exc:
                raise WorkspaceError(f'chemin illisible : {exc.strerror}') from None
            if stat.S_ISLNK(mode):
                raise WorkspaceError('ce nom passe par un lien symbolique : refusé, tu restes dans ton espace')
        return clean, path

    def path(self, name: str) -> Path:
        """Le chemin d'un fichier de l'espace (pour l'ouvrir à l'écran)."""
        clean, path = self._resolve(name, must_be_text=False)
        if not path.is_file():
            raise WorkspaceError(f'« {clean} » n\'existe pas dans l\'espace')
        return path

    # -- état -----------------------------------------------------------------------
    def files(self) -> list[dict[str, Any]]:
        """Les fichiers de l'espace : [{'nom', 'octets', 'modifie'}], triés par nom."""
        found = []
        if self.root.is_symlink() or not self.root.is_dir():
            return found
        for folder, dirs, names in os.walk(self.root, followlinks=False):
            dirs[:] = sorted(d for d in dirs if not d.startswith('.') and not (Path(folder) / d).is_symlink())
            for name in sorted(names):
                path = Path(folder) / name
                if name.startswith('.') or path.is_symlink() or not path.is_file():
                    continue
                info = path.stat()
                found.append({'nom': path.relative_to(self.root).as_posix(), 'octets': info.st_size,
                              'modifie': datetime.fromtimestamp(info.st_mtime).isoformat(timespec='minutes')})
        return sorted(found, key=lambda item: item['nom'])

    def listing(self) -> str:
        files = self.files()
        if not files:
            return 'L\'espace est vide.'
        total = sum(item['octets'] for item in files)
        return '\n'.join([f'{len(files)} fichier' + ('s' if len(files) > 1 else '') + f' ({total} octets) :']
                         + [f"- {item['nom']} ({item['octets']} octets)" for item in files[:200]])

    def _bytes(self, path: Path) -> bytes | None:
        try:
            fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
        except FileNotFoundError:
            return None
        except OSError as exc:
            raise WorkspaceError(f'fichier illisible : {exc.strerror}') from None
        with os.fdopen(fd, 'rb') as handle:
            if not stat.S_ISREG(os.fstat(handle.fileno()).st_mode):
                raise WorkspaceError('ce n\'est pas un fichier')
            data = handle.read(MAX_KEPT + 1)
        if len(data) > MAX_KEPT:
            raise WorkspaceError('ce fichier est trop gros pour que NEXUS y touche (sa version ne pourrait pas être gardée)')
        return data

    def read(self, name: str) -> str:
        clean, path = self._resolve(name, must_be_text=False)
        data = self._bytes(path)
        if data is None:
            raise WorkspaceError(f'« {clean} » n\'existe pas. ' + self.listing())
        try:
            return data.decode('utf-8')
        except UnicodeDecodeError:
            raise WorkspaceError(f'« {clean} » n\'est pas un fichier texte') from None

    # -- historique -----------------------------------------------------------------
    def _keep(self, data: bytes | None) -> str | None:
        if data is None:
            return None
        self._ensure()
        sha = _sha(data)
        blob = self._history / 'versions' / sha
        if not blob.exists():
            tmp = blob.with_name(f'.{sha}.tmp')
            tmp.write_bytes(data)
            os.replace(tmp, blob)
        return sha

    def _log(self, entry: dict[str, Any]) -> dict[str, Any]:
        self._ensure()
        entries = self.journal()
        entry = {'n': (entries[-1]['n'] + 1 if entries else 1), 'quand': datetime.now().isoformat(timespec='seconds'), **entry}
        with open(self._journal, 'a', encoding='utf-8') as out:
            out.write(json.dumps(entry, ensure_ascii=False) + '\n')
        return entry

    def journal(self) -> list[dict[str, Any]]:
        try:
            raw = self._journal.read_text(encoding='utf-8').splitlines()
        except OSError:
            return []
        entries = []
        for line in raw:
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            if isinstance(entry, dict) and isinstance(entry.get('n'), int):
                entries.append(entry)
        return entries

    def _put(self, path: Path, data: bytes | None) -> None:
        """Pose ce contenu sous ce nom (None : le fichier n'existe plus), sans jamais suivre un lien."""
        if data is None:
            path.unlink(missing_ok=True)
            self._tidy(path.parent)
            return
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_name(f'.{path.name}.nexus-tmp')
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, 'wb') as out:
            out.write(data)
            out.flush()
            os.fsync(out.fileno())
        os.replace(tmp, path)

    def _tidy(self, folder: Path) -> None:
        """Retire les dossiers restés vides, sans remonter au-dessus de l'espace."""
        while folder != self.root and self.root in folder.parents:
            try:
                folder.rmdir()
            except OSError:
                return
            folder = folder.parent

    def _room(self, name: str, size: int) -> None:
        files = self.files()
        others = [item for item in files if item['nom'] != name]
        if len(others) >= self.max_files and len(others) == len(files):
            raise WorkspaceError(f'l\'espace contient déjà {self.max_files} fichiers : supprimes-en avant d\'en créer')
        if sum(item['octets'] for item in others) + size > self.max_total:
            raise WorkspaceError('l\'espace est plein : supprime des fichiers avant d\'en écrire d\'autres')

    # -- opérations -----------------------------------------------------------------
    def write(self, name: str, content: Any, lot: str = '') -> str:
        """Crée le fichier ou le remplace en entier."""
        clean, path = self._resolve(name)
        if not isinstance(content, str):
            raise WorkspaceError('le contenu doit être du texte')
        content = content.replace('\r\n', '\n').replace('\x00', '')
        if content and not content.endswith('\n'):
            content += '\n'
        data = content.encode('utf-8')
        if len(data) > self.max_file:
            raise WorkspaceError(f'contenu trop long ({len(data)} octets, {self.max_file} au plus) : découpe en plusieurs fichiers')
        with self._lock:
            if path.is_dir():
                raise WorkspaceError(f'« {clean} » est un dossier')
            before = self._bytes(path)
            if before == data:
                return f'« {clean} » contient déjà exactement ce texte : rien à changer.'
            self._room(clean, len(data))
            entry = {'lot': lot, 'op': 'ecrire' if before is None else 'remplacer', 'nom': clean, 'avant': self._keep(before),
                     'apres': self._keep(data)}
            self._put(path, data)
            self._log(entry)
        verb = 'Créé' if before is None else 'Remplacé'
        return f'{verb} : « {clean} » ({lines_of(content)} lignes).'

    def produce(self, name: str, data: bytes, lot: str = '') -> str:
        """Range un fichier fabriqué par le code (une pièce à imprimer, son aperçu), avec le même historique que les autres."""
        clean, path = self._resolve(name, must_be_text=False)
        if len(data) > MAX_KEPT:
            raise WorkspaceError(f'« {clean} » serait trop gros ({len(data)} octets)')
        with self._lock:
            before = self._bytes(path)
            if before != data:
                self._room(clean, len(data))
                entry = {'lot': lot, 'op': 'ecrire' if before is None else 'remplacer', 'nom': clean, 'avant': self._keep(before),
                         'apres': self._keep(data)}
                self._put(path, data)
                self._log(entry)
        return clean

    def edit(self, name: str, old: Any, new: Any, lot: str = '', *, every: bool = False) -> str:
        """Remplace un passage par un autre. Le passage doit se trouver une seule fois dans le fichier, sauf avec
        `every` (corriger partout le même nom fautif). Un passage recopié avec d'autres espaces en début de ligne
        est retrouvé quand même."""
        if not isinstance(old, str) or not isinstance(new, str) or not old.strip():
            raise WorkspaceError('il faut le passage à remplacer et son remplacement')
        if old == new:
            raise WorkspaceError('« ancien » et « nouveau » sont identiques : rien ne changerait')
        text = self.read(name)
        count = text.count(old)
        if count == 0 and text.count(old.strip()):
            old, new, count = old.strip(), new.strip(), text.count(old.strip())
        if count == 0:
            # Les mêmes lignes, à l'indentation près : chaque ligne garde la sienne.
            wanted = [line.strip() for line in old.strip().split('\n')]
            lines = text.split('\n')
            spots = [index for index in range(len(lines) - len(wanted) + 1)
                     if [line.strip() for line in lines[index:index + len(wanted)]] == wanted]
            if len(spots) == 1 or (spots and every):
                fresh = new.strip('\n').split('\n')
                shift = min((len(line) - len(line.lstrip()) for line in fresh if line.strip()), default=0)
                for index in reversed(spots):
                    indent = lines[index][:len(lines[index]) - len(lines[index].lstrip())]
                    lines[index:index + len(wanted)] = [indent + line[shift:] if line.strip() else '' for line in fresh]
                self.write(name, '\n'.join(lines), lot)
                clean, _path = self._resolve(name)
                return f'Modifié : « {clean} » (' + ('un passage remplacé' if len(spots) == 1 else f'{len(spots)} passages remplacés') + ').'
            count = len(spots)
        if count == 0:
            raise WorkspaceError('ce passage n\'est pas dans le fichier tel quel : recopie exactement une ligne du fichier, '
                                 'ou réécris le fichier en entier (ecrire)')
        if count > 1 and not every:
            raise WorkspaceError(f'ce passage se trouve {count} fois : donne un passage plus long, qui ne se trouve qu\'une fois')
        self.write(name, text.replace(old, new), lot)
        clean, _path = self._resolve(name)
        return f'Modifié : « {clean} » (' + ('un passage remplacé' if count == 1 else f'{count} passages remplacés') + ').'

    def open_page(self, name: str) -> str:
        """Ouvre une page de l'espace dans le navigateur."""
        import shutil
        import subprocess
        path = self.path(str(name))
        program = shutil.which('xdg-open')
        if program is None or not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
            raise WorkspaceError(f'pas d\'écran ici : la page est {path}')
        subprocess.Popen([program, str(path)], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,   # noqa: S603
                         stderr=subprocess.DEVNULL, start_new_session=True)
        return f'Ouvert dans le navigateur : {path.relative_to(self.root).as_posix()}'

    def append(self, name: str, content: Any, lot: str = '') -> str:
        if not isinstance(content, str) or not content.strip():
            raise WorkspaceError('quoi ajouter ?')
        clean, path = self._resolve(name)
        existing = self.read(name) if path.exists() else ''
        self.write(name, existing + ('' if not existing or existing.endswith('\n') else '\n') + content, lot)
        return f'Ajouté à la fin de « {clean} » ({lines_of(content)} lignes).'

    def delete(self, name: str, lot: str = '') -> str:
        clean, path = self._resolve(name, must_be_text=False)
        with self._lock:
            if path.is_dir():
                inside = [item['nom'] for item in self.files() if item['nom'].startswith(clean + '/')]
                if not inside:
                    self._tidy(path / 'x')
                    return f'Dossier « {clean} » retiré.'
                for item in inside:
                    self.delete(item, lot)
                return f'Supprimé : le dossier « {clean} » ({len(inside)} fichiers, gardés {self.keep_days} jours dans l\'historique).'
            before = self._bytes(path)
            if before is None:
                raise WorkspaceError(f'« {clean} » n\'existe pas. ' + self.listing())
            entry = {'lot': lot, 'op': 'supprimer', 'nom': clean, 'avant': self._keep(before), 'apres': None}
            self._put(path, None)
            self._log(entry)
        return f'Supprimé : « {clean} » (gardé {self.keep_days} jours dans l\'historique).'

    def move(self, name: str, new_name: str, lot: str = '') -> str:
        clean, path = self._resolve(name, must_be_text=False)
        target_name, target = self._resolve(new_name)
        with self._lock:
            data = self._bytes(path)
            if data is None:
                raise WorkspaceError(f'« {clean} » n\'existe pas. ' + self.listing())
            if target.exists():
                raise WorkspaceError(f'« {target_name} » existe déjà : choisis un autre nom, ou supprime-le d\'abord')
            sha = self._keep(data)
            self._put(target, data)
            self._put(path, None)
            self._log({'lot': lot, 'op': 'renommer', 'nom': clean, 'vers': target_name, 'avant': sha, 'apres': sha})
        return f'Renommé : « {clean} » → « {target_name} ».'

    # -- revenir en arrière ---------------------------------------------------------
    def _blob(self, sha: str | None) -> bytes | None:
        if sha is None:
            return None
        if not re.fullmatch(r'[0-9a-f]{64}', sha):
            raise WorkspaceError('version inconnue')
        try:
            return (self._history / 'versions' / sha).read_bytes()
        except OSError:
            raise WorkspaceError('cette version n\'est plus dans l\'historique') from None

    def _state(self, name: str) -> str | None:
        _clean, path = self._resolve(name, must_be_text=False)
        data = self._bytes(path) if not path.is_dir() else None
        return None if data is None else _sha(data)

    def rollback(self, lot: str) -> str:
        """Défait tout ce qu'une demande a changé, du dernier geste au premier. Un fichier changé depuis par
        quelqu'un d'autre n'est pas touché : l'annulation s'arrête et le dit."""
        if not lot:
            raise WorkspaceError('rien à défaire')
        with self._lock:
            entries = [entry for entry in self.journal() if entry.get('lot') == lot]
            if not entries:
                raise WorkspaceError('rien à défaire')
            undone = {entry.get('defait') for entry in self.journal() if entry.get('op') == 'defaire'}
            if lot in undone:
                raise WorkspaceError('ce travail a déjà été défait')
            expected: dict[str, str | None] = {}        # d'abord vérifier, pour ne rien défaire à moitié
            for entry in entries:
                if entry['op'] == 'renommer':
                    expected[entry['nom']], expected[entry['vers']] = None, entry['apres']
                else:
                    expected[entry['nom']] = entry['apres']
            for name, sha in expected.items():
                if self._state(name) != sha:
                    raise WorkspaceError(f'« {name} » a changé depuis : NEXUS n\'y touche pas, rien n\'a été défait')
            for entry in reversed(entries):
                if entry['op'] == 'renommer':
                    self._put(self._resolve(entry['nom'], must_be_text=False)[1], self._blob(entry['avant']))
                    self._put(self._resolve(entry['vers'], must_be_text=False)[1], None)
                else:
                    self._put(self._resolve(entry['nom'], must_be_text=False)[1], self._blob(entry['avant']))
            self._log({'lot': '', 'op': 'defaire', 'nom': '', 'defait': lot, 'avant': None, 'apres': None})
        names = list(dict.fromkeys(entry.get('vers') or entry['nom'] for entry in entries))
        return 'Défait dans l\'espace : ' + ', '.join(names[:6]) + ('…' if len(names) > 6 else '')

    def versions(self, name: str) -> list[dict[str, Any]]:
        """Les versions passées d'un fichier, de la plus récente à la plus ancienne."""
        clean, _path = self._resolve(name, must_be_text=False)
        found, seen = [], set()
        for entry in reversed(self.journal()):
            if entry.get('nom') == clean and entry.get('avant') and entry['avant'] not in seen:
                seen.add(entry['avant'])
                if (self._history / 'versions' / entry['avant']).is_file():
                    size = (self._history / 'versions' / entry['avant']).stat().st_size
                    found.append({'n': entry['n'], 'quand': entry['quand'], 'octets': size, 'avant': entry['op']})
        return found

    def restore(self, name: str, number: int | None = None, lot: str = '') -> str:
        """Remet un fichier à une version passée (la dernière avant son changement, ou celle du geste n° donné)."""
        clean, path = self._resolve(name, must_be_text=False)
        with self._lock:
            entries = [entry for entry in self.journal() if entry.get('nom') == clean and entry.get('avant')
                       and (number is None or entry['n'] == number)]
            if not entries:
                raise WorkspaceError(f'aucune version passée de « {clean} » dans l\'historique')
            data = self._blob(entries[-1]['avant'])
            before = self._bytes(path) if path.exists() else None
            if before == data:
                return f'« {clean} » est déjà à cette version.'
            self._room(clean, len(data or b''))
            self._log({'lot': lot, 'op': 'restaurer', 'nom': clean, 'avant': self._keep(before), 'apres': self._keep(data)})
            self._put(path, data)
        return f'Restauré : « {clean} », version du {entries[-1]["quand"][:16].replace("T", " à ")}.'

    def prune(self, now: datetime | None = None) -> int:
        """Oublie l'historique de plus de trente jours, et le plus ancien s'il prend trop de place."""
        now = now or datetime.now()
        limit = (now - timedelta(days=self.keep_days)).isoformat(timespec='seconds')
        if not (self._history / 'versions').is_dir():
            return 0
        with self._lock:
            entries = [entry for entry in self.journal() if entry.get('quand', '') >= limit]
            store = self._history / 'versions'

            def size_of(kept: list[dict[str, Any]]) -> int:
                wanted = {sha for entry in kept for sha in (entry.get('avant'), entry.get('apres')) if sha}
                return sum((store / sha).stat().st_size for sha in wanted if (store / sha).is_file())

            while entries and size_of(entries) > MAX_HISTORY:
                entries.pop(0)
            wanted = {sha for entry in entries for sha in (entry.get('avant'), entry.get('apres')) if sha}
            removed = 0
            for blob in store.iterdir():
                if blob.name not in wanted:
                    blob.unlink(missing_ok=True)
                    removed += 1
            tmp = self._journal.with_name('journal.tmp')
            tmp.write_text(''.join(json.dumps(entry, ensure_ascii=False) + '\n' for entry in entries), encoding='utf-8')
            os.replace(tmp, self._journal)
        return removed

    def changes(self, lot: str) -> list[dict[str, Any]]:
        """Ce qu'une demande a changé, un fichier par ligne : {'nom', 'etat'} avec créé, modifié, supprimé, renommé."""
        first: dict[str, str | None] = {}
        renamed: dict[str, str] = {}
        for entry in self.journal():
            if entry.get('lot') != lot or entry.get('op') == 'defaire':
                continue
            name = entry['nom']
            if entry['op'] == 'renommer':
                origin = renamed.pop(name, name)
                renamed[entry['vers']] = origin
                first.setdefault(origin, entry['avant'])
                continue
            first.setdefault(renamed.get(name, name), entry['avant'])
        final = {origin: new for new, origin in renamed.items()}
        result = []
        for origin, before in first.items():
            name = final.get(origin, origin)
            after = self._state(name)
            if before is None and after is None:
                continue                                   # créé puis supprimé dans la même demande : rien n'a changé
            state = ('créé' if before is None else 'supprimé' if after is None else
                     'renommé' if name != origin and after == before else 'modifié' if after != before else '')
            if state:
                result.append({'nom': name, 'etat': state, **({'ancien': origin} if name != origin else {})})
        return result


def summary(changes: list[dict[str, Any]]) -> str:
    """« créé pong.py ; modifié notes.md ; supprimé brouillon.txt »"""
    groups: dict[str, list[str]] = {}
    for change in changes:
        groups.setdefault(change['etat'], []).append(change['nom'])
    return ' ; '.join(f"{state} {', '.join(names[:5])}" + ('…' if len(names) > 5 else '') for state, names in groups.items())


# ------------------------------------------------------------------------------ les actions du modèle
# Le modèle n'« appelle » pas d'outils : mesuré, un petit modèle écrit ses appels en texte une fois sur deux, et rien ne
# se passe. Il répond par UNE action à la fois, dans une forme imposée par le moteur (JSON contraint) : elle est
# toujours lisible. Le code l'exécute, lui rend le résultat, et redemande, jusqu'à « fini ».
ACTIONS: dict[str, tuple[tuple[str, ...], str]] = {      # action : (ses champs, son étiquette à l'écran)
    'ecrire': (('nom', 'contenu'), 'Espace : écriture'),
    'lire': (('nom',), 'Espace : lecture'),
    'modifier': (('nom', 'ancien', 'nouveau'), 'Espace : modification'),
    'ajouter': (('nom', 'contenu'), 'Espace : ajout'),
    'supprimer': (('nom',), 'Espace : suppression'),
    'renommer': (('nom', 'nouveau_nom'), 'Espace : renommage'),
    'fini': (('message',), ''),
}
MAX_STEPS = 12                     # actions du modèle pour une demande
PROMPT = ('Tu es NEXUS et tu travailles dans ton espace de travail : un dossier à toi, où tu crées, lis, modifies, renommes '
          'et supprimes des fichiers texte librement. Tu ne peux rien exécuter.\n'
          'Tu réponds par UNE action à la fois, en JSON :\n'
          '- {{"action": "ecrire", "nom": "NOM", "contenu": "le fichier entier"}} : crée un fichier, ou le remplace ;\n'
          '- {{"action": "lire", "nom": "NOM"}} : lit un fichier ;\n'
          '- {{"action": "modifier", "nom": "NOM", "ancien": "passage exact du fichier", "nouveau": "son remplacement"}} ;\n'
          '- {{"action": "ajouter", "nom": "NOM", "contenu": "lignes à mettre à la fin du fichier"}} ;\n'
          '- {{"action": "supprimer", "nom": "NOM"}} ;\n'
          '- {{"action": "renommer", "nom": "NOM", "nouveau_nom": "AUTRE"}} ;\n'
          '- {{"action": "fini", "message": "une ou deux phrases pour la personne"}} : quand le travail demandé est fait.\n'
          'Après chaque action tu reçois son résultat. S\'il commence par « ERREUR », corrige et réessaie autrement. Écris '
          'du contenu complet et qui fonctionne, pas un plan. Prends le nom de fichier demandé par la personne ; sinon un '
          'nom court avec son extension (.py, .html, .md…). Ne touche pas aux fichiers dont elle ne parle pas. Dans '
          '« message », en français, ne dis pas que tu as testé : tu n\'as rien exécuté.\n'
          'État de l\'espace :\n{listing}')


FIX_ROUNDS = 3                     # tours de correction sur une même erreur, avant d'abandonner
FIX_MAX = 8                        # tours de correction en tout pour un fichier (chaque erreur corrigée peut en découvrir une autre)
FIX_SECONDS = 900                  # temps laissé aux corrections d'une demande : au-delà, NEXUS s'arrête et le dit
FIX_LONG = 80                      # lignes : au-delà, une correction se fait par un passage, pas en réécrivant tout le fichier


def fix_prompt(name: str, allowed: list[str]) -> str:
    """La consigne d'une correction, selon ce qui est permis (un long fichier ne se réécrit pas en entier)."""
    forms = {'modifier': f'{{"action": "modifier", "nom": "{name}", "ancien": "la ligne fautive, recopiée exactement", "nouveau": '
                         '"la ligne corrigée"} : pour une faute localisée (un nom faux est corrigé partout dans le fichier)',
             'ecrire': f'{{"action": "ecrire", "nom": "{name}", "contenu": "le fichier entier corrigé"}} : '
                       + ('seulement si plusieurs endroits sont à reprendre' if 'modifier' in allowed else 'le fichier complet')}
    return ('Tu es NEXUS. Un fichier de ton espace de travail a un défaut, constaté par le code. Corrige-le par UNE action, '
            'en JSON :\n' + ' ;\n'.join(f'- {forms[action]}' for action in allowed) + '.\n'
            'Lis bien le message d\'erreur : il dit la ligne et souvent la correction (« Did you mean »). Ne change que ce '
            'qui est nécessaire.')


def fix_request(name: str, text: str, verdict: Any, tried: list[str]) -> str:
    """Ce que le code dit au modèle après un essai raté : le défaut constaté, et le fichier."""
    how = 'Lancé, il s\'arrête sur cette erreur' if verdict.checked == 'lancé' else 'Le code y trouve ce défaut'
    from .pieces import HELP
    rules = HELP if name.lower().endswith('.scad') else ''
    return (f'Le fichier « {name} » ne marche pas. {how} :\n{verdict.detail or verdict.defect}\n'
            + (('Déjà tenté, sans succès :\n' + '\n'.join(f'- {item}' for item in tried[-3:]) + '\n') if tried else '')
            + f'\nContenu actuel de « {name} » :\n{text}{rules}\n\nCorrige « {name} ».')


def schema(actions: list[str] | tuple[str, ...], names: list[str] | None = None) -> dict[str, Any]:
    """La forme imposée à la réponse : une des `actions` ; `names` restreint le champ « nom » à ces fichiers-là."""
    shapes = []
    for action in actions:
        fields = ACTIONS[action][0]
        properties: dict[str, Any] = {'action': {'type': 'string', 'enum': [action]}}
        for field in fields:
            properties[field] = {'type': 'string', 'enum': list(names)} if field == 'nom' and names else {'type': 'string'}
        shapes.append({'type': 'object', 'properties': properties, 'required': ['action', *fields]})
    return shapes[0] if len(shapes) == 1 else {'anyOf': shapes}


def repeating(lines: list[str]) -> int:
    """La période, en lignes, d'une répétition en boucle à la fin d'un texte ; 0 s'il n'y en a pas. Un petit modèle
    s'y enferme parfois : les mêmes lignes, encore et encore, jusqu'à sa limite de longueur."""
    for period in range(1, 41):
        need = 6 if period == 1 else 3
        if len(lines) < period * need:
            break
        block = lines[-period:]
        if sum(len(line.strip()) for line in block) < 20:
            continue
        if all(lines[len(lines) - (k + 1) * period:len(lines) - k * period] == block for k in range(need)):
            return period
    return 0


def loop_in_stream(raw: str) -> bool:
    """Vrai quand la réponse en cours d'écriture tourne en boucle (la dernière ligne, inachevée, ne compte pas)."""
    return bool(repeating(re.split(r'\\n|\n', raw)[-260:-1]))


def trim_loop(text: str) -> tuple[str, bool]:
    """Le texte sans sa répétition finale (il en reste un exemplaire) : (texte, coupé)."""
    lines = text.split('\n')[:-1]
    period = repeating(lines)
    if not period:
        return text, False
    while len(lines) >= 2 * period and lines[-period:] == lines[-2 * period:-period]:
        del lines[-period:]
    return '\n'.join(lines) + '\n', True


def read_action(raw: str) -> tuple[Any, bool]:
    """L'action écrite par le modèle : (action, coupée). Coupée net par la limite de longueur, on referme ce qui était
    ouvert pour garder ce qu'il avait déjà écrit."""
    try:
        return json.loads(raw), False
    except ValueError:
        pass
    body = raw.rstrip()
    while body.endswith('\\') and not body.endswith('\\\\'):
        body = body[:-1]                      # une barre oblique seule en bout de ligne casserait la fermeture
    for closing in ('"}', '}', '""}', '": ""}'):
        try:
            found = json.loads(body + closing)
        except ValueError:
            continue
        if isinstance(found, dict):
            return found, True
    return None, True


def mend_python(text: str) -> tuple[str, int]:
    """Un programme Python dont des chaînes sont coupées par un vrai retour à la ligne : le modèle a écrit « \\n » dans
    une chaîne, et sa réponse en JSON en a fait un saut de ligne. Il refait la même faute en corrigeant, donc c'est le
    code qui recolle chaque chaîne. Rend (le texte, le nombre de chaînes recollées). S'il reste ensuite une autre faute,
    plus bas, les chaînes recollées sont gardées (cette faute-là, le modèle sait la corriger) ; si la faute est sur une
    ligne recollée, ce n'était pas un retour à la ligne en trop : le texte d'origine est rendu, inchangé."""
    lines, mended, last = text.split('\n'), 0, -1
    for _round in range(80):
        try:
            compile('\n'.join(lines), 'programme.py', 'exec', dont_inherit=True)        # lit le programme, ne l'exécute pas
            return ('\n'.join(lines), mended) if mended else (text, 0)
        except SyntaxError as exc:
            message = exc.msg or ''
            index = (exc.lineno or 0) - 1
            if not ('unterminated' in message and 'string' in message and 'triple' not in message):
                return ('\n'.join(lines), mended) if mended and index > last else (text, 0)
            if index < 0 or index + 1 >= len(lines):
                return text, 0
            lines[index:index + 2] = [lines[index] + '\\n' + lines[index + 1]]
            mended, last = mended + 1, index
        except (ValueError, RecursionError, MemoryError):
            return text, 0
    return text, 0


def _mended(space: Workspace, name: Any, lot: str, result: str) -> str:
    """Après une écriture dans un .py : recolle les chaînes coupées, et le dit dans le résultat."""
    if not isinstance(name, str) or not name.lower().endswith('.py'):
        return result
    try:
        text, count = mend_python(space.read(name))
        if count:
            space.write(name, text, lot)
            return result + f' (Le code a recollé {count} chaîne' + ('s' if count > 1 else '') + ' coupée' + ('s' if count > 1 else '') +                 ' par un retour à la ligne : dans une chaîne, il faut écrire \\n.)'
    except (WorkspaceError, OSError):
        pass
    return result


def act(space: Workspace, action: Any, lot: str, protected: set[str] | frozenset[str] = frozenset(), *,
        every: bool = False) -> str:
    """Exécute une action du modèle ; un refus revient comme un texte « ERREUR : … » qu'il peut lire. `protected` : les
    fichiers que la personne n'a pas nommés, auxquels cette demande ne touche pas."""
    action = action if isinstance(action, dict) else {}
    kind, name = action.get('action'), action.get('nom')
    for field in ('contenu', 'nouveau', 'ancien'):
        value = action.get(field)
        if isinstance(value, str) and '\n' not in value and value.count('\\n') >= 2:
            # Un petit modèle écrit parfois « \\n » en toutes lettres au lieu d'aller à la ligne.
            action[field] = value.replace('\\n', '\n').replace('\\t', '\t')
    try:
        if kind in ('ecrire', 'modifier', 'ajouter', 'supprimer', 'renommer'):
            for touched in (name, action.get('nouveau_nom') if kind == 'renommer' else None):
                if touched in protected or any(other.startswith(f'{touched}/') for other in protected if isinstance(touched, str)):
                    return (f'ERREUR : « {touched} » existait déjà et la personne n\'en parle pas : n\'y touche pas. '
                            'Prends un autre nom de fichier.')
        if kind == 'lire':
            text = space.read(name)
            return text if len(text) <= READ_LIMIT else text[:READ_LIMIT] + f'\n[… coupé : {len(text)} caractères en tout]'
        if kind == 'ecrire':
            return _mended(space, name, lot, space.write(name, action.get('contenu'), lot))
        if kind == 'modifier':
            return _mended(space, name, lot, space.edit(name, action.get('ancien'), action.get('nouveau'), lot, every=every))
        if kind == 'ajouter':
            return _mended(space, name, lot, space.append(name, action.get('contenu'), lot))
        if kind == 'supprimer':
            return space.delete(name, lot)
        if kind == 'renommer':
            return space.move(name, action.get('nouveau_nom'), lot)
    except WorkspaceError as exc:
        return f'ERREUR : {exc}'
    except OSError as exc:
        return f'ERREUR : {exc.strerror or exc}'
    return 'ERREUR : action inconnue. Actions : ' + ', '.join(ACTIONS)


# ------------------------------------------------------------------------------ lire la demande
_POLITE = re.compile(r"^(?:(?:nexus|dis|s il te plait|stp|merci de|peux tu|tu peux|pourrais tu|tu pourrais|"
                     r"est ce que tu peux|j aimerais que tu|je voudrais que tu|je veux que tu|il faut que tu|"
                     r"il faudrait)\s*,?\s+)+")
_PLACE = (r"(?:(?:ton|votre|l|cet|son|mon)\s+(?:propre\s+)?(?:espace(?:\s+de\s+travail)?|bac\s+a\s+sable|dossier\s+de\s+travail|"
          r"atelier\s+de\s+code))")
_IN_PLACE = re.compile(rf"\s*,?\s*\b(?:dans|sur|depuis|de|a)\s+{_PLACE}\b\s*[,:]?\s*")
_NAMED = r"(?P<name>[\w][\w.\-/ ]{0,70}?\.[a-z0-9]{1,5})"
_MAKE = (r"(?:(?:me\s+|m\s+)?(?:fai[st]|faire|cree[rsz]?|genere[rsz]?|prepare[rsz]?|redige[rsz]?|ecri[rst]{0,2}|ecrire|code[rsz]?|"
         r"programme[rsz]?|developpe[rsz]?|fabrique[rsz]?|construi[rst]{0,2}|construire|invente[rsz]?))")
_PROGRAM = (r"(?:programmes?|scripts?|jeux?|pages?\s+(?:web|html)|sites?(?:\s+web)?|applications?|applis?|"
            r"calculatrices?|convertisseurs?|quiz|chronometres?|minuteurs?)")
_CHANGE = (r"(?:corrige[rsz]?|modifie[rsz]?|change[rsz]?|ameliore[rsz]?|ajoute[rsz]?|rajoute[rsz]?|enleve[rsz]?|retire[rsz]?|"
           r"renomme[rsz]?|supprime[rsz]?|efface[rsz]?|reecri[rst]{0,2}|refai[st]|continue[rsz]?|termine[rsz]?|complete[rsz]?|"
           r"repare[rsz]?|simplifie[rsz]?|commente[rsz]?|tradui[rst]{0,2}|mets?\s+a\s+jour|reessaie[rsz]?|recommence[rsz]?)")
_CODE_HINT = (r"\b(?:python|javascript|js|html|css|web|navigateur|pygame|code|script|informatique|ordinateur|pc|console|"
              r"terminal|pong|snake|serpent|morpion|pendu|tetris|casse briques|demineur|memory|puissance 4|2048)\b")
_PIECE = re.compile(r"\b(?:pieces?|objets?|modeles?|fichiers?|supports?|boitiers?|equerres?|cales?|plaques?|crochets?)\b[^.!?]{0,80}"
                    r"\b(?:3d|openscad|stl|a imprimer en 3d)\b|\b(?:en 3d|openscad|imprimante 3d)\b")
# « Un jeu en 3D » est un programme, « un film en 3D » n'est rien que NEXUS sache faire : pas des pièces à imprimer.
_NOT_PIECE = re.compile(r"\b(?:jeux?|films?|videos?|programmes?|scripts?|applis?|applications?|pages?|sites?|animations?|graphiques?|textes?|histoires?)\b")
EXAMPLES = ('« Dans ton espace, écris-moi un jeu de Pong en Python »', '« Corrige pong.py : la balle traverse la raquette »',
            '« Montre ton espace »', '« Restaure pong.py »', '« Vide ton espace »')


def _fold(text: str) -> str:
    out = []
    for char in unicodedata.normalize('NFC', text):
        base = unicodedata.normalize('NFKD', char)[0].lower()
        out.append(' ' if char in "'’`" else base if len(base) == 1 else char)
    return ''.join(out)


def parse(question: str, names: list[str] | None = None, *, implicit: bool = True) -> dict[str, str] | None:
    """Reconnaît une demande qui concerne l'espace : {'genre', 'nom', 'demande'} ou None.

    genres : lister, dossier, ouvrir, restaurer, vider, absent, lancer (lus par le code, sans modèle), tester (le code
    essaie le fichier ; le modèle ne sert que s'il faut corriger) et travail (le modèle
    travaille avec ses outils). `names` : les fichiers présents ; une demande qui en nomme un (« corrige pong.py »)
    est pour l'espace. `implicit` faux : seul « dans ton espace » y mène (niveau « demander avant »)."""
    original = unicodedata.normalize('NFC', question).strip()
    folded = re.sub(r"(?<=\w)-(?=(?:moi|tu|toi|nous|vous|le|la|les)\b)", ' ', _fold(original))
    polite = _POLITE.match(folded)
    if polite:
        original, folded = original[polite.end():], folded[polite.end():]
    bare = re.sub(r'\s+', ' ', folded.rstrip(' ?.!').replace('-', ' '))
    mentions = bool(re.search(rf"\b{_PLACE}\b", folded))

    def named(match: re.Match) -> str:
        start, end = match.span('name')
        return original[start:end].strip()

    if mentions:
        if re.fullmatch(rf"(?:(?:montre|affiche|liste|voir|regarde)[rsz]?\s+(?:moi\s+)?(?:les\s+fichiers\s+(?:de|dans)\s+|"
                        rf"le\s+contenu\s+de\s+|ce\s+qu\s+il\s+y\s+a\s+dans\s+)?{_PLACE}|"
                        rf"(?:qu\s+(?:y\s+a\s+t\s+il|est\s+ce\s+qu\s+il\s+y\s+a)|quels?\s+fichiers?(?:\s+(?:y\s+a\s+t\s+il|as\s+tu|sont))?|"
                        rf"(?:il\s+y\s+a\s+)?quoi)\s+dans\s+{_PLACE}|{_PLACE})", bare):
            return {'genre': 'lister', 'nom': '', 'demande': ''}
        if re.fullmatch(rf"ouvre[rsz]?\s+(?:moi\s+)?(?:le\s+dossier\s+(?:de\s+)?)?{_PLACE}", bare):
            return {'genre': 'dossier', 'nom': '', 'demande': ''}
        if re.fullmatch(rf"(?:vide[rsz]?|nettoie[rsz]?|efface[rsz]?)\s+(?:tout\s+)?(?:entierement\s+)?{_PLACE}", bare):
            return {'genre': 'vider', 'nom': '', 'demande': ''}
    bare = folded.rstrip(' ?.!')                           # les noms de fichiers gardent leurs traits d'union
    match = re.fullmatch(rf"ouvre[rsz]?\s+(?:moi\s+)?(?:le\s+fichier\s+)?{_NAMED}(?:\s+(?:dans|de|depuis)\s+{_PLACE})?", bare)
    if match and (mentions or (named(match) in (names or []) and not named(match).lower().endswith(('.txt', '.md', '.pdf')))):
        return {'genre': 'ouvrir', 'nom': named(match), 'demande': ''}
    for genre, verbs in (('lancer', r"lance[rsz]?|demarre[rsz]?|execute[rsz]?|fai[st]\s+tourner|affiche[rsz]?\s+la\s+page"),
                         ('tester', r"(?:teste[rsz]?|essaie[rsz]?|essaye[rsz]?|verifie[rsz]?|controle[rsz]?)"
                                    r"(?:\s+et\s+corrige[rsz]?)?")):
        match = re.fullmatch(rf"(?:{verbs})\s+(?:moi\s+)?(?:le\s+(?:fichier|programme|script|jeu)\s+|la\s+page\s+)?{_NAMED}"
                             rf"(?:\s+(?:dans|de|depuis)\s+{_PLACE})?", bare)
        if match:
            name = closest_name(named(match), [], names or [], new=False)
            if name in (names or []):
                return {'genre': genre, 'nom': name, 'demande': ''}
            if mentions or (names and not named(match).lower().endswith(('.txt', '.md', '.pdf', '.csv'))):
                return {'genre': 'absent', 'nom': named(match), 'demande': ''}
    match = re.fullmatch(rf"(?:restaure[rsz]?|remets?|recupere[rsz]?|reviens?\s+a)\s+(?:moi\s+)?(?:le\s+fichier\s+|"
                         rf"l\s+ancienne\s+version\s+de\s+|la\s+version\s+(?:precedente|d\s+avant)\s+de\s+)?{_NAMED}"
                         rf"(?:\s+(?:comme\s+avant|a\s+(?:la|sa)\s+version\s+(?:precedente|d\s+avant)|d\s+avant))?"
                         rf"(?:\s+(?:dans|de|depuis)\s+{_PLACE})?", bare)
    if match and (mentions or named(match) in (names or [])):
        return {'genre': 'restaurer', 'nom': named(match), 'demande': ''}
    if '?' in folded and not polite and not re.match(rf"^(?:{_MAKE}|{_CHANGE})\b", folded):
        return None                                        # une question : la réponse habituelle
    request = re.sub(r'\s+', ' ', original).strip(' ?')
    if mentions:
        if re.match(rf"^(?:{_MAKE}|{_CHANGE}|travaille[rsz]?|utilise[rsz]?|range[rsz]?|note[rsz]?|garde[rsz]?|mets?|"
                    rf"enregistre[rsz]?|sauvegarde[rsz]?|essaie[rsz]?|(?:dans|sur)\s+{_PLACE})\b", folded):
            return {'genre': 'travail', 'nom': '', 'demande': request}
        return None
    # Une demande qui nomme un fichier de l'espace : « corrige pong.py : la balle traverse la raquette ».
    for name in sorted(names or [], key=len, reverse=True):
        short = _fold(name.rsplit('/', 1)[-1])
        if name.lower().endswith(('.txt', '.md')):
            continue                                       # ces noms-là sont d'abord ceux de tes documents (atelier)
        if re.search(rf"(?<![\w/.-]){re.escape(short)}(?![\w-])", folded) and re.match(rf"^(?:{_CHANGE}|{_MAKE})\b", folded):
            return {'genre': 'travail', 'nom': name, 'demande': request}
    # Un programme nommé qui n'est pas là (« corrige pong.py » alors que le fichier s'appelle pong_game.py) : le code
    # le dit, au lieu de laisser un modèle répondre comme s'il l'avait lu.
    if names and re.match(rf"^{_CHANGE}\b", folded):
        for name in _FILE_NAME.findall(original):
            if not name.lower().endswith(('.txt', '.md', '.pdf', '.csv')):
                return {'genre': 'absent', 'nom': name, 'demande': request}
    if implicit and _PIECE.search(folded) and not _NOT_PIECE.search(folded) and re.match(rf"^(?:{_MAKE}|dessine[rsz]?|modelise[rsz]?|concoi[st]|imprime[rsz]?)\b", folded):
        return {'genre': 'travail', 'nom': '', 'demande': request}
    wanted = re.match(rf"^{_MAKE}\s+(?:moi\s+)?(?:(?:un|une|le|la|ce|cette|des|mon|ma)\s+)?(?:petite?\s+|nouveau\s+|nouvelle\s+|"
                      rf"vrai\s+|simple\s+|mini\s+)*(?P<what>{_PROGRAM})\b", folded)
    if implicit and wanted:
        # « un programme de musculation », « un jeu de piste » ne sont pas du code : ces deux mots demandent un indice.
        vague = re.match(r"programme|jeu", wanted.group('what'))
        if not vague or re.search(_CODE_HINT, folded):
            return {'genre': 'travail', 'nom': '', 'demande': request}
    return None


# ------------------------------------------------------------------------------ ce que le code décide avant le modèle
_FILE_NAME = re.compile(r"(?<![\w/.-])([\w][\w\-/]{0,60}\.(?:" + '|'.join(suffix[1:] for suffix in SUFFIXES) + r"))(?![\w-])")
# Un message qui affirme avoir écrit, alors que le code n'a vu aucun changement.
CLAIM = re.compile(r"\b(?:cr[ée]{1,2}s?|ajout[ée]{1,2}s?|[ée]crite?s?|enregistr[ée]{1,2}s?|modifi[ée]{1,2}s?|supprim[ée]{1,2}s?|"
                   r"renomm[ée]{1,2}s?|corrig[ée]{1,2}s?|mis(?:e)? à jour|sauvegard[ée]{1,2}s?|est (?:maintenant|désormais)|"
                   r"removed|created|saved|updated|added|written|done|successfully)\b", re.I)


# Le modèle n'a rien exécuté : une phrase qui dit que « ça fonctionne » ou que c'est « testé » n'a pas à être relayée.
UNTESTED = re.compile(r"\b(?:fonctionn\w+|test[ée]{1,2}s?|v[ée]rifi[ée]{1,2}s?|marche(?:nt)?|op[ée]rationnel\w*|sans (?:erreur|bug)s?|"
                      r"works?|tested)\b", re.I)


def honest(message: str) -> str:
    """Le message du modèle sans les phrases qui prétendent que le travail a été essayé."""
    kept = [part for part in re.split(r"(?<=[.!?])\s+", message.strip()) if part and not UNTESTED.search(part)]
    return ' '.join(kept)


def named_files(question: str) -> list[str]:
    """Les noms de fichiers dits dans la demande (« … dans idees.md »)."""
    return list(dict.fromkeys(_FILE_NAME.findall(unicodedata.normalize('NFC', question))))


def closest_name(name: Any, named: list[str], existing: list[str], *, new: bool) -> Any:
    """Le nom voulu par le modèle, ramené à celui de la demande ou de l'espace quand il n'en diffère que d'une faute
    (« ides.md » pour « idees.md »). Un fichier à créer ne se cale que sur un nom dit dans la demande."""
    import difflib
    known = named + ([] if new else existing)
    if not isinstance(name, str) or name in known or name in existing:
        return name
    suffix = name.rpartition('.')[2].lower()
    near = [other for other in known if other.rpartition('.')[2].lower() == suffix
            and difflib.SequenceMatcher(None, name.lower(), other.lower()).ratio() >= 0.8]
    if not new and not near:                 # « pong » pour « pong.py », « index.html » pour « jeu/index.html »
        near = [other for other in existing if other.rpartition('/')[2] == name or other.rpartition('.')[0] == name]
    return near[0] if len(near) == 1 else name


def _outside_place(question: str) -> tuple[str, str]:
    """La demande sans sa politesse ni « dans ton espace » : (texte d'origine, texte replié), de même longueur."""
    original = unicodedata.normalize('NFC', question).strip().rstrip(' ?.!')
    folded = re.sub(r"(?<=\w)-(?=(?:moi|tu|toi|nous|vous|le|la|les)\b)", ' ', _fold(original))
    polite = _POLITE.match(folded)
    if polite:
        original, folded = original[polite.end():], folded[polite.end():]
    while True:
        match = _IN_PLACE.search(folded)
        if not match:
            return original.strip(), folded.strip()
        gap = ' ' if match.start() and match.end() < len(folded) else ''
        original = (original[:match.start()] + gap + original[match.end():]).strip()
        folded = (folded[:match.start()] + gap + folded[match.end():]).strip()


def direct(question: str, existing: list[str]) -> dict[str, str] | None:
    """« Supprime pong.py », « renomme a.md en b.md » : le code le fait seul, sans modèle. None pour tout le reste."""
    original, folded = _outside_place(question)
    match = re.fullmatch(r"(?:supprime[rsz]?|efface[rsz]?|jette[rsz]?|retire[rsz]?|enleve[rsz]?)\s+(?:moi\s+)?(?:le\s+fichier\s+)?"
                         r"(?P<name>\S+)", folded)
    if match:
        name = closest_name(original[match.start('name'):match.end('name')], [], existing, new=False)
        return {'action': 'supprimer', 'nom': name} if name in existing else None
    match = re.fullmatch(r"renomme[rsz]?\s+(?:moi\s+)?(?:le\s+fichier\s+)?(?P<name>\S+)\s+(?:en|vers)\s+(?P<new>\S+)", folded)
    if match:
        name = closest_name(original[match.start('name'):match.end('name')], [], existing, new=False)
        new = original[match.start('new'):match.end('new')]
        if name in existing:
            if '.' not in new.rpartition('/')[2]:
                new += '.' + name.rpartition('.')[2]           # « renomme pong.py en raquettes » garde l'extension
            return {'action': 'renommer', 'nom': name, 'nouveau_nom': new}
    return None


def brief(question: str, space: Workspace) -> dict[str, Any]:
    """Ce que le code lit dans la demande avant de laisser travailler le modèle.

    cibles : les fichiers de l'espace qu'elle nomme ; nouveaux : les noms qu'elle donne et qui n'existent pas ;
    premieres : les actions permises au premier tour (une création commence par écrire) ; noms : les noms imposés ;
    proteges : les fichiers déjà là dont elle ne parle pas ; contexte : le contenu du fichier à changer."""
    existing = [item['nom'] for item in space.files()]
    targets: list[str] = []
    fresh: list[str] = []
    from .pieces import HELP
    for name in named_files(question):
        match = closest_name(name, [], existing, new=False)
        if match in existing:
            targets.append(match)
        else:
            fresh.append(name)
    _original, folded = _outside_place(question)
    if not targets and not fresh and _PIECE.search(folded) and not _NOT_PIECE.search(folded):
        # « Fais-moi une équerre en 3D » : le code choisit le nom, sinon un petit modèle écrit du Python.
        noun = re.search(r"\b(?:un|une|le|la)\s+(?:petite?\s+|simple\s+)?(?!piece|objet|modele|fichier)([a-z]{3,20})\b", folded)
        stem = noun.group(1) if noun else 'piece'
        fresh.append(next(name for n in range(1, 500) if (name := f'{stem}{n if n > 1 else ""}.scad') not in existing))
    creation = not targets and bool(fresh or re.match(rf"^{_MAKE}\b", folded))
    context = ''
    if targets:
        try:
            text = space.read(targets[0])
            if len(text) <= READ_LIMIT:
                context = f'\n\nContenu actuel de « {targets[0]} » :\n{text}'
        except WorkspaceError:
            pass
    if any(name.lower().endswith('.scad') for name in targets[:1] + fresh[:1]):
        context += HELP
    if targets:
        first, names = ['modifier', 'ajouter', 'ecrire', 'supprimer', 'renommer'] + ([] if context else ['lire']), targets + fresh
    elif creation:
        first, names = ['ecrire'], fresh
    else:
        first, names = list(ACTIONS), []
    return {'cibles': targets, 'nouveaux': fresh, 'premieres': first, 'noms': names, 'contexte': context,
            'proteges': set(existing) - set(targets) if targets or creation else set()}
