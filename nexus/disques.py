"""Santé des disques : ce que chaque disque dit de lui-même (SMART), pour prévenir avant la panne.

Un disque qui remappe des secteurs ou un SSD usé le signale souvent des semaines avant de lâcher. NEXUS lit ces
compteurs par UDisks, le service du système qui les relève déjà : aucun droit d'administrateur n'est demandé et rien
n'est écrit sur le disque. Une clé USB ou un disque virtuel n'en donnent pas : NEXUS dit alors qu'il ne sait pas,
jamais que « tout va bien ».
"""
from __future__ import annotations

from dataclasses import dataclass, field
import json
import re
import shutil
import subprocess
from typing import Any, Callable

Run = Callable[[list[str]], tuple[int, str]]
SERVICE = 'org.freedesktop.UDisks2'
ROOT = '/org/freedesktop/UDisks2'
WORN = 90                           # % d'usure annoncé par un SSD : il reste utilisable, mais il faut prévoir la suite
HOT = {'disque': 60, 'ssd': 75}     # °C
# Les alertes qu'un SSD NVMe lève lui-même.
WARNINGS = {'spare': 'sa réserve de cellules de secours est presque épuisée', 'temperature': 'il est trop chaud', 'degraded': 'sa fiabilité est dégradée',
            'readonly': 'il est passé en lecture seule', 'volatile_mem': 'sa mémoire de secours est en panne', 'pmr_readonly': 'sa mémoire persistante est en lecture seule'}
SERIOUS = {'spare', 'degraded', 'readonly', 'volatile_mem'}


@dataclass
class Disk:
    """Un disque et ce qu'il dit de lui. `state` : bon, surveiller, mauvais, inconnu."""
    name: str
    bytes: int = 0
    kind: str = 'disque'            # disque, ssd, amovible
    state: str = 'inconnu'
    reasons: list[str] = field(default_factory=list)
    temperature: int | None = None
    hours: int | None = None
    worn: int | None = None         # % d'usure (SSD NVMe)
    path: str = ''

    def line(self) -> str:
        facts = [_sold_as(self.bytes)] if self.bytes else []
        if self.temperature is not None:
            facts.append(f'{self.temperature} °C')
        if self.hours is not None:
            facts.append(f'{self.hours} h de marche' if self.hours < 48 else f'{self.hours // 24} jours de marche')
        if self.worn is not None:
            facts.append(f'usé à {self.worn} %')
        state = {'bon': 'aucun signe de panne', 'surveiller': 'à surveiller', 'mauvais': 'EN DANGER', 'inconnu': 'ne donne pas son état de santé'}[self.state]
        return f'{self.name} ({", ".join(facts) or "taille inconnue"}) : {state}' + (f', {" ; ".join(self.reasons)}' if self.reasons else '')


def _exec(argv: list[str]) -> tuple[int, str]:
    try:
        done = subprocess.run(argv, stdin=subprocess.DEVNULL, capture_output=True, timeout=25, check=False)   # noqa: S603
        return done.returncode, done.stdout.decode('utf-8', 'replace')
    except (OSError, subprocess.SubprocessError):
        return 1, ''


def _plain(value: Any) -> Any:
    """{'type': 's', 'data': 'x'} → 'x', à tous les étages (format JSON de busctl)."""
    if isinstance(value, dict) and set(value) == {'type', 'data'}:
        return _plain(value['data'])
    if isinstance(value, dict):
        return {key: _plain(inner) for key, inner in value.items()}
    if isinstance(value, list):
        return [_plain(inner) for inner in value]
    return value


class Disks:
    def __init__(self, run: Run | None = None):
        self._run = run or _exec
        self.fake = run is not None

    def available(self) -> bool:
        return self.fake or shutil.which('busctl') is not None

    def _call(self, path: str, interface: str, method: str, *arguments: str) -> Any:
        code, output = self._run(['busctl', '--system', '--json=short', '--timeout=20', 'call', SERVICE, path, interface, method, *arguments])
        if code != 0:
            return None
        try:
            return _plain(json.loads(output)['data'])
        except (ValueError, KeyError, TypeError):
            return None

    def read(self) -> list[Disk] | None:
        """Les disques du PC ; None si le service UDisks ne répond pas (rien n'est alors connu)."""
        answer = self._call(ROOT, 'org.freedesktop.DBus.ObjectManager', 'GetManagedObjects')
        if not isinstance(answer, list) or not answer or not isinstance(answer[0], dict):
            return None
        disks = []
        sizes: dict[str, int] = {}                     # UDisks annonce « 0 » pour certains SSD : la taille est alors celle du volume
        for interfaces in answer[0].values():
            block = interfaces.get(f'{SERVICE}.Block') or {}
            if isinstance(block.get('Drive'), str) and isinstance(block.get('Size'), int):
                sizes[block['Drive']] = max(sizes.get(block['Drive'], 0), block['Size'])
        for path, interfaces in answer[0].items():
            drive = interfaces.get(f'{SERVICE}.Drive')
            if drive is None or drive.get('Optical') or 'optical' in ' '.join(drive.get('MediaCompatibility') or []):
                continue
            size = int(drive.get('Size') or 0) or sizes.get(path, 0)
            if not size and f'{SERVICE}.NVMe.Controller' not in interfaces and f'{SERVICE}.Drive.Ata' not in interfaces:
                continue                               # un lecteur de cartes vide
            name = ' '.join(f"{drive.get('Vendor') or ''} {drive.get('Model') or ''}".split()) or 'Disque sans nom'
            removable = bool(drive.get('Removable') or drive.get('MediaRemovable') or drive.get('ConnectionBus') == 'usb')
            disk = Disk(name[:60], size, 'amovible' if removable else 'ssd' if drive.get('RotationRate') == 0 else 'disque', path=path)
            ata, nvme = interfaces.get(f'{SERVICE}.Drive.Ata'), interfaces.get(f'{SERVICE}.NVMe.Controller')
            if nvme is not None and nvme.get('SmartUpdated'):
                disk.kind = 'ssd'
                self._nvme(disk, nvme)
            elif ata is not None and ata.get('SmartSupported') and ata.get('SmartEnabled') and ata.get('SmartUpdated'):
                self._ata(disk, ata)
            disks.append(disk)
        return disks

    def _nvme(self, disk: Disk, data: dict[str, Any]) -> None:
        disk.hours = int(data.get('SmartPowerOnHours') or 0) or None
        disk.temperature = _celsius(data.get('SmartTemperature'))
        details = self._call(disk.path, f'{SERVICE}.NVMe.Controller', 'SmartGetAttributes', 'a{sv}', '0')
        details = details[0] if isinstance(details, list) and details and isinstance(details[0], dict) else {}
        if isinstance(details.get('percent_used'), int):
            disk.worn = min(details['percent_used'], 255)
        warnings = [str(w) for w in data.get('SmartCriticalWarning') or []]
        disk.reasons = [WARNINGS.get(w, w) for w in warnings]
        disk.state = 'mauvais' if SERIOUS & set(warnings) else 'surveiller' if warnings else 'bon'
        if disk.worn is not None and disk.worn >= WORN:
            disk.reasons.append(f'il a déjà servi {disk.worn} % de la durée de vie prévue')
            disk.state = 'surveiller' if disk.state == 'bon' else disk.state
        errors = details.get('media_errors')
        if isinstance(errors, int) and errors > 0:
            disk.reasons.append(f'{errors} erreur(s) de lecture ou d\'écriture')
            disk.state = 'surveiller' if disk.state == 'bon' else disk.state
        self._heat(disk)

    def _ata(self, disk: Disk, data: dict[str, Any]) -> None:
        disk.hours = int(data.get('SmartPowerOnSeconds') or 0) // 3600 or None
        disk.temperature = _celsius(data.get('SmartTemperature'))
        bad = data.get('SmartNumBadSectors')
        bad = bad if isinstance(bad, int) and 0 < bad < 1 << 40 else 0
        failing = data.get('SmartNumAttributesFailing')
        disk.state = 'bon'
        if bad:
            disk.reasons.append(f'{bad} secteur(s) défectueux')
            disk.state = 'surveiller'
        if isinstance(failing, int) and failing > 0:
            disk.reasons.append(f'{failing} indicateur(s) hors limites')
            disk.state = 'mauvais'
        if data.get('SmartFailing'):
            disk.reasons.insert(0, 'il annonce lui-même une panne prochaine')
            disk.state = 'mauvais'
        self._heat(disk)

    @staticmethod
    def _heat(disk: Disk) -> None:
        if disk.temperature is not None and disk.temperature >= HOT.get(disk.kind, 60) and 'il est trop chaud' not in disk.reasons:
            disk.reasons.append(f'il est trop chaud ({disk.temperature} °C)')
            disk.state = 'surveiller' if disk.state == 'bon' else disk.state


def _sold_as(size: int) -> str:
    """La taille telle qu'elle est écrite sur le disque : 500 Go, 2 To (et non 466 Go ou 1,8 To)."""
    for unit, one in (('To', 10 ** 12), ('Go', 10 ** 9), ('Mo', 10 ** 6)):
        if size >= one:
            return f'{size / one:.1f}'.rstrip('0').rstrip('.').replace('.', ',') + f' {unit}' if size < 10 * one else f'{size / one:.0f} {unit}'
    return f'{size} octets'


def _celsius(kelvin: Any) -> int | None:
    value = round(float(kelvin) - 273.15) if isinstance(kelvin, (int, float)) and kelvin > 0 else None
    return value if value is not None and 0 < value < 120 else None


def report(disks: Disks) -> str:
    """La réponse à « mes disques vont bien ? »."""
    found = disks.read() if disks.available() else None
    if found is None:
        return 'Je ne peux pas lire l\'état des disques ici : le service UDisks ne répond pas (sudo apt install udisks2).'
    if not found:
        return 'Aucun disque visible par le système.'
    order = {'mauvais': 0, 'surveiller': 1, 'bon': 2, 'inconnu': 3}
    lines = ['- ' + disk.line() for disk in sorted(found, key=lambda d: order[d.state])]
    if any(d.state == 'mauvais' for d in found):
        lines.append('Un disque est en danger : copie tes fichiers ailleurs aujourd\'hui, puis remplace-le.')
    elif any(d.state == 'surveiller' for d in found):
        lines.append('Vérifie que ta sauvegarde est récente, et prévois un remplacement.')
    elif all(d.state == 'inconnu' for d in found):
        lines.append('Sans ces relevés, je ne peux pas dire s\'ils vont bien.')
    else:
        lines.append('Un disque peut aussi lâcher sans prévenir : la sauvegarde reste indispensable.')
    return '\n'.join(lines)


_ASKED = re.compile(r"\b(?:etat|sante|usure|uses?|panne|vont bien|va bien|fatigues?|fatigue|smart|lacher|mourir|fiables?|en forme|secteurs? defectueux|durer|temperature|chauffent?)\b")


def concerns(question: str) -> bool:
    """« Mes disques vont bien ? », « dans quel état est le SSD ? » (la place libre est l'affaire d'un autre outil)."""
    from .router import normalize
    text = ' '.join(re.sub(r'[^\w\s]', ' ', normalize(question)).split())
    return len(text) < 160 and bool(re.search(r'\b(?:disques?(?: durs?)?|ssd|nvme)\b', text)) and bool(_ASKED.search(text)) \
        and not re.search(r'\b(?:place|espace|plein|libre|combien de go|externe a acheter|acheter|c est quoi|qu est ce)\b', text)
