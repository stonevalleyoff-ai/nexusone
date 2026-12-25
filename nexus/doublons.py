"""Doublons et photos ressemblantes dans les documents, les images, les vidéos et les téléchargements.

Les copies exactes sont trouvées par le code (même taille, puis même empreinte du contenu entier) : aucun risque de se
tromper. Les copies réduites ou recompressées d'une photo (envoyée par messagerie, par exemple) sont trouvées par
Czkawka, un logiciel libre ; NEXUS les montre, il ne propose jamais de les enlever : c'est à toi de choisir la bonne.

Rien n'est supprimé : après ton accord, les copies en trop partent dans la corbeille du système, un exemplaire de chaque
reste toujours en place, et le geste s'annule.
"""
from __future__ import annotations

from datetime import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from typing import Any
from urllib.parse import quote

from .convertir import IMAGE

MIN_BYTES = 1024                    # en dessous, l'espace gagné ne vaut pas la question
MAX_FILES = 200_000
MAX_MOVED = 2_000
# « photo (1).jpg », « photo - copie.jpg », « Copie de photo.jpg » : c'est la copie qui part, pas l'original.
COPY_NAME = re.compile(r'(?i)(?:\(\d+\)|[-_ ]copie?(?: ?\(?\d+\)?)?|[-_ ]copy)$|^copie? (?:\(\d+\) )?de |^copy of ')
_SAID = re.compile(r"\b(?:doublons?|(?:fichiers?|photos?|images?|videos?|documents?) (?:en double|identiques?|en plusieurs exemplaires)|copies? (?:en trop|en double))\b")
_ALIKE = re.compile(r"\b(?:(?:photos?|images?) (?:qui se ressemblent|ressemblantes?|similaires?|presque (?:identiques?|pareilles?)|semblables?)|copies? reduites?)\b")
_CLEAN = re.compile(r"^(?:supprime|supprimer|enleve|enlever|retire|retirer|vire|efface|nettoie|nettoyer|debarrasse|jette|fais le menage)\w*\b")
_LOOK = re.compile(r"^(?:cherche|recherche|trouve|liste|montre|affiche|detecte|repere|regarde|verifie|combien|quels?|quelles?|y a t il|est ce qu|ai je|j ai)\w*\b")
_WHERE = re.compile(r"(?:du|dans(?: le)?|de mon) dossier\s+(?P<folder>.+)$")


def parse(text: str) -> dict[str, Any] | None:
    """« trouve les doublons du dossier Vacances », « supprime les photos en double » ; None si autre chose."""
    from .atelier import _POLITE, fold
    original = ' '.join(text.split()).rstrip('!?. ')
    folded = re.sub(r"(?<=\w)-(?=\w)", ' ', fold(original))
    polite = _POLITE.match(folded)
    if polite:
        original, folded = original[polite.end():], folded[polite.end():]
    if len(folded) > 200 or not (_CLEAN.match(folded) or _LOOK.match(folded)):
        return None
    alike = bool(_ALIKE.search(folded))
    if not alike and not _SAID.search(folded):
        return None
    where = _WHERE.search(folded)
    kinds = 'images' if re.search(r'\b(?:photos?|images?)\b', folded) else ''
    return {'action': 'ressemblances' if alike else 'enlever' if _CLEAN.match(folded) else 'chercher',
            'dossier': original[where.start('folder'):].strip(' «»"') if where else '', 'genre': kinds}


def _digest(path: Path, first: int = 0) -> str:
    sha = hashlib.blake2b(digest_size=20)
    with open(path, 'rb') as handle:
        if first:
            sha.update(handle.read(first))
        else:
            while block := handle.read(1 << 20):
                sha.update(block)
    return sha.hexdigest()


def exact(roots: list[Path], suffixes: tuple[str, ...] = ()) -> list[list[Path]]:
    """Les groupes de fichiers au contenu strictement identique, l'exemplaire à garder en tête."""
    sizes: dict[int, list[Path]] = {}
    seen: set[tuple[int, int]] = set()
    count = 0
    for root in roots:
        for folder, dirs, names in os.walk(root):
            # Un dépôt de code ou un dossier de programme a ses propres copies, voulues : on n'y touche pas.
            dirs[:] = [d for d in sorted(dirs) if not d.startswith('.') and d not in ('node_modules', '__pycache__') and not (Path(folder) / d / '.git').exists()]
            for name in sorted(names):
                path = Path(folder) / name
                if name.startswith('.') or (suffixes and not name.lower().endswith(suffixes)):
                    continue
                try:
                    info = path.lstat()
                except OSError:
                    continue
                # Lien symbolique, ou deuxième nom du même fichier (lien dur) : l'enlever ne libérerait rien.
                if not os.path.isfile(path) or path.is_symlink() or info.st_size < MIN_BYTES or (info.st_dev, info.st_ino) in seen:
                    continue
                seen.add((info.st_dev, info.st_ino))
                sizes.setdefault(info.st_size, []).append(path)
                count += 1
                if count > MAX_FILES:
                    break
    groups = []
    for size, paths in sizes.items():
        if len(paths) < 2:
            continue
        for whole in (False, True):               # le début d'abord : évite de lire en entier des vidéos différentes
            if whole and size <= 65536:
                break
            batches = [paths] if not whole else candidates
            candidates = []
            for batch in batches:
                found: dict[str, list[Path]] = {}
                for path in batch:
                    try:
                        found.setdefault(_digest(path, 0 if whole else 65536), []).append(path)
                    except OSError:
                        continue
                candidates += [same for same in found.values() if len(same) > 1]
        groups += [sorted(same, key=_keep_first) for same in candidates]
    return sorted(groups, key=lambda g: -(g[0].stat().st_size * (len(g) - 1)))


def _keep_first(path: Path) -> tuple:
    """L'exemplaire gardé : pas une « copie », pas dans Téléchargements, le mieux rangé, le plus ancien."""
    folded = str(path.parent).lower()
    return (bool(COPY_NAME.search(path.stem)), 'téléchargements' in folded or 'downloads' in folded, -len(path.parts), path.stat().st_mtime, str(path))


def alike(roots: list[Path], timeout: int = 1800) -> list[list[Path]] | None:
    """Les groupes de photos ressemblantes, d'après Czkawka ; None s'il n'est pas installé."""
    program = shutil.which('czkawka_cli')
    if program is None:
        return None
    with tempfile.TemporaryDirectory(prefix='nexus-photos-') as tmp:
        report = Path(tmp) / 'photos.json'
        # Recherche seule : l'option de suppression (-D) n'est jamais donnée. Réglage mesuré sur 23 photos et leurs
        # copies réduites : 21 retrouvées, aucun sujet mélangé (4 seulement avec le réglage d'origine).
        argv = [program, 'image', *[part for root in roots for part in ('--directories', str(root))], '--similarity-preset', 'Small', '--hash-size', '8', '--compact-file-to-save', str(report)]
        try:
            subprocess.run(argv, stdin=subprocess.DEVNULL, capture_output=True, timeout=timeout, check=False,   # noqa: S603
                           env={'PATH': '/usr/bin:/bin', 'HOME': tmp, 'LANG': 'C.UTF-8'})
            data = json.loads(report.read_text('utf-8'))
        except (OSError, ValueError, subprocess.SubprocessError):
            return []
    groups = []
    for group in data if isinstance(data, list) else []:
        paths = [Path(item['path']) for item in group if isinstance(item, dict) and item.get('path')]
        paths = [p for p in paths if p.is_file() and any(root in p.parents for root in roots)]
        unique: dict[str, Path] = {}                   # les copies identiques relèvent de « trouve les doublons »
        for path in sorted(paths, key=_keep_first):
            unique.setdefault(_digest(path), path)
        if len(unique) > 1:
            groups.append(sorted(unique.values(), key=lambda p: -p.stat().st_size))
    return groups


def _roots(atelier: Any, folder: str) -> list[Path]:
    return [atelier.find_folder(folder)] if folder else [atelier.root, *atelier.places]


def look(atelier: Any, wanted: dict[str, Any]) -> str:
    """La réponse à « trouve les doublons » : ce qu'il y a, sans rien toucher."""
    from .atelier import octets
    roots = _roots(atelier, wanted['dossier'])
    where = f'dans « {atelier.shown(roots[0])} »' if wanted['dossier'] else 'dans ' + ', '.join(r.name for r in roots)
    if wanted['action'] == 'ressemblances':
        groups = alike(roots)
        if groups is None:
            return 'Pour comparer les photos, il manque un logiciel. Sur le PC : sudo apt install czkawka-cli'
        if not groups:
            return f'Je ne trouve pas de photos ressemblantes {where}.'
        lines = [f'{len(groups)} groupe(s) de photos ressemblantes {where} (la plus grosse en premier) :']
        for group in groups[:12]:
            lines.append('- ' + ' ; '.join(f'{atelier.shown(p)} ({octets(p.stat().st_size)})' for p in group[:5]) + (f' et {len(group) - 5} autres' if len(group) > 5 else ''))
        if len(groups) > 12:
            lines.append(f'… et {len(groups) - 12} autres groupes.')
        return '\n'.join(lines) + '\nElles se ressemblent, mais ne sont pas identiques : je n\'en supprime aucune, à toi de choisir.'
    groups = exact(roots, IMAGE if wanted['genre'] == 'images' else ())
    if not groups:
        return f'Aucun doublon {where}.'
    extra = sum(len(g) - 1 for g in groups)
    lines = [f'{extra} copie(s) en trop {where}, soit {octets(sum(g[0].stat().st_size * (len(g) - 1) for g in groups))} à récupérer :']
    for group in groups[:12]:
        lines.append(f'- {atelier.shown(group[0])} ({octets(group[0].stat().st_size)}), aussi : ' + ' ; '.join(atelier.shown(p) for p in group[1:4])
                     + (f' et {len(group) - 4} autres' if len(group) > 4 else ''))
    if len(groups) > 12:
        lines.append(f'… et {len(groups) - 12} autres fichiers.')
    again = f' du dossier {wanted["dossier"]}' if wanted['dossier'] else ''
    return '\n'.join(lines) + f'\nPour mettre les copies à la corbeille en gardant le premier de chaque ligne : « supprime les doublons{again} ».'


def plan(atelier: Any, wanted: dict[str, Any]) -> tuple[dict[str, Any], str]:
    from .atelier import AtelierError, octets
    roots = _roots(atelier, wanted['dossier'])
    groups = exact(roots, IMAGE if wanted['genre'] == 'images' else ())
    if not groups:
        raise AtelierError('aucun doublon ' + (f'dans « {atelier.shown(roots[0])} »' if wanted['dossier'] else 'dans ' + ', '.join(r.name for r in roots)))
    pairs = [[str(copy), str(group[0])] for group in groups for copy in group[1:]]
    if len(pairs) > MAX_MOVED:
        raise AtelierError(f'{len(pairs)} copies : trop d\'un coup. Dis un dossier : « supprime les doublons du dossier … »')
    size = sum(g[0].stat().st_size * (len(g) - 1) for g in groups)
    sample = ' ; '.join(f'{atelier.shown(copy)} (je garde {atelier.shown(kept)})' for copy, kept in pairs[:4])
    return ({'operation': 'doublons', 'paires': pairs, 'octets': size},
            f'mettre à la corbeille {len(pairs)} copie(s) identique(s) ({octets(size)}) : {sample}' + (f' et {len(pairs) - 4} autres' if len(pairs) > 4 else ''))


def _trash() -> Path:
    base = os.environ.get('XDG_DATA_HOME')
    return (Path(base) if base else Path.home() / '.local' / 'share') / 'Trash'


def _to_trash(path: Path) -> list[str]:
    """Range un fichier dans la corbeille du système, comme le ferait le gestionnaire de fichiers."""
    trash = _trash()
    (trash / 'files').mkdir(parents=True, exist_ok=True, mode=0o700)
    (trash / 'info').mkdir(parents=True, exist_ok=True, mode=0o700)
    for number in range(1, 10000):
        name = path.name if number == 1 else f'{path.stem}.{number}{path.suffix}'
        try:
            with open(trash / 'info' / f'{name}.trashinfo', 'x', encoding='utf-8') as info:
                info.write(f'[Trash Info]\nPath={quote(str(path))}\nDeletionDate={datetime.now().isoformat(timespec="seconds")}\n')
        except FileExistsError:
            continue
        target = trash / 'files' / name
        if target.exists():
            continue
        try:
            shutil.move(str(path), str(target))
        except OSError:
            (trash / 'info' / f'{name}.trashinfo').unlink(missing_ok=True)
            raise
        return [str(path), str(target)]
    raise OSError('corbeille pleine')


def do(atelier: Any, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
    """Met les copies à la corbeille, après avoir relu les deux exemplaires de chaque paire en entier."""
    from .atelier import octets
    moved, skipped, freed = [], 0, 0
    for copy, kept in detail['paires']:
        copy, kept = atelier._inside(Path(copy)), atelier._inside(Path(kept))
        try:
            same = (copy.is_file() and kept.is_file() and not copy.is_symlink() and not os.path.samefile(copy, kept)
                    and copy.stat().st_size == kept.stat().st_size and _digest(copy) == _digest(kept))
            size = copy.stat().st_size if same else 0
            if same:
                moved.append(_to_trash(copy))
                freed += size
            else:
                skipped += 1                       # l'un des deux a changé depuis l'aperçu : on ne touche à rien
        except OSError:
            skipped += 1
    if not moved:
        from .atelier import AtelierError
        raise AtelierError('rien n\'a été enlevé : les fichiers ont changé depuis l\'aperçu')
    summary = f'{len(moved)} copie(s) à la corbeille ({octets(freed)}), un exemplaire de chaque est resté en place'
    if skipped:
        summary += f' ; {skipped} laissée(s), modifiée(s) entre-temps'
    return {**detail, 'deplaces': moved}, summary


def undo(atelier: Any, detail: dict[str, Any]) -> str:
    from .atelier import AtelierError
    back, lost = 0, 0
    for original, trashed in detail.get('deplaces', []):
        original, trashed = atelier._inside(Path(original)), Path(trashed)
        if not trashed.is_file() or original.exists():
            lost += 1
            continue
        original.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(str(trashed), str(original))
        (trashed.parent.parent / 'info' / f'{trashed.name}.trashinfo').unlink(missing_ok=True)
        back += 1
    if not back:
        raise AtelierError('la corbeille a été vidée, ou les fichiers sont déjà revenus')
    return f'{back} fichier(s) remis à leur place' + (f' ; {lost} introuvable(s) dans la corbeille' if lost else '')
