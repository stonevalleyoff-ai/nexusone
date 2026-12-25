"""Le bac à sable : essayer ce que NEXUS écrit dans son espace, sans que cela puisse rien atteindre.

NEXUS écrit des programmes ; un petit modèle se trompe souvent (un nom d'attribut inventé, une parenthèse
oubliée). Le seul juge honnête est de lancer le programme et de lire l'erreur. Mais lancer du code écrit par
un modèle ne se fait pas à la légère. Ce qui tient au code, pas au modèle :

- **Enfermé par le noyau** (bubblewrap) : pas de réseau, pas de dossier personnel, pas de documents ; le système
  en lecture seule ; ses propres numéros de processus. Sans bubblewrap, ou s'il ne fonctionne pas, rien n'est
  lancé : il n'y a pas de mode « sans bac à sable ».
- **Sur une copie.** Le programme tourne dans une copie de l'espace, jetée ensuite : il ne peut ni abîmer ni
  remplir l'espace.
- **Borné** : quelques secondes, une mémoire et une taille d'écriture maximales, puis il est arrêté.
- **Choisi par le code** : NEXUS ne lance qu'un fichier de l'espace, avec une commande fixée ici (python3 pour
  un .py). Le modèle ne fournit ni commande ni option.

Ce qui ne se lance pas se vérifie quand même, sans rien exécuter : la syntaxe d'un programme, d'un script,
d'un fichier JSON, les balises d'une page.

Le lancement « à l'écran » (bouton Lancer, « Lance pong.py ») est le même bac à sable avec, en plus, l'accès à
l'écran : sous X11, un programme qui a l'écran peut observer le clavier des autres fenêtres. Il n'a ni réseau
ni fichiers pour en faire quoi que ce soit, mais c'est toi qui le demandes, jamais NEXUS de lui-même.
"""
from __future__ import annotations

from dataclasses import dataclass
from html.parser import HTMLParser
import json
import os
from pathlib import Path
import re
import resource
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
from typing import Any

SECONDS = 6                         # durée d'un essai : assez pour qu'un jeu démarre et tourne
MEMORY = 1_500_000_000              # mémoire d'adressage maximale du programme essayé
WRITTEN = 5_000_000                 # taille maximale d'un fichier qu'il écrit (sortie comprise)
OUTPUT = 4000                       # ce qu'on garde de ce qu'il affiche
def _python() -> str:
    """Le Python du système qui fait tourner NEXUS : c'est pour lui que les bibliothèques (pygame…) sont installées."""
    real = os.path.realpath(sys.executable or '')
    return real if real.startswith('/usr/') and os.path.isfile(real) else '/usr/bin/python3'


RUNNABLE = {'.py': (_python(), '-E', '-s', '-B')}     # ce que NEXUS sait lancer : commande fixée par le code
# Bibliothèques courantes absentes : comment les installer (paquet Debian).
PACKAGES = {'pygame': 'python3-pygame', 'numpy': 'python3-numpy', 'requests': 'python3-requests', 'PIL': 'python3-pil',
            'matplotlib': 'python3-matplotlib', 'tkinter': 'python3-tk', 'yaml': 'python3-yaml', 'pandas': 'python3-pandas'}
_NO_SCREEN = re.compile(r"no display name|couldn't connect to display|cannot open display|\$DISPLAY|No available video device|"
                        r"could not connect to display|Unable to init server|no display", re.I)


# Ce qu'on rappelle au modèle avec le défaut : un petit modèle écrit volontiers du texte dans un fichier de données.
HINTS = {'.json': '\nUn fichier .json ne contient que du JSON, sans phrase autour : des guillemets doubles, une liste entre '
                  'crochets ou un objet entre accolades. Exemple : ["Paris", "Lyon"] ou {"villes": ["Paris", "Lyon"]}.'}


class SandboxError(Exception):
    """Le bac à sable n'est pas utilisable ici : rien n'est lancé."""


@dataclass
class Trial:
    """Le résultat d'un essai. etat : ok (terminé sans erreur), tourne (tournait encore à la fin du délai), erreur,
    saisie (attendait le clavier), ecran (il lui faut un écran), manque (une bibliothèque absente)."""
    name: str
    state: str
    output: str = ''                # ce qu'il a affiché (la fin)
    error: str = ''                 # la dernière ligne de l'erreur, pour la personne
    seconds: float = 0.0
    module: str = ''                # pour « manque » : la bibliothèque

    @property
    def good(self) -> bool:
        return self.state in ('ok', 'tourne', 'saisie')

    def sentence(self) -> str:
        """Une phrase pour la personne, écrite par le code."""
        if self.state == 'ok':
            shown = ' / '.join(line for line in self.output.strip().splitlines()[:3] if line.strip())
            return f'{self.name} s\'est terminé sans erreur' + (f' ; il affiche : {shown[:160]}' if shown else '')
        if self.state == 'tourne':
            return f'{self.name} a démarré et tourné {self.seconds:.0f} s sans erreur'
        if self.state == 'saisie':
            return f'{self.name} a démarré sans erreur, puis attendu une saisie au clavier (je n\'en fais pas)'
        if self.state == 'ecran':
            return f'{self.name} a besoin d\'un écran : je ne peux pas l\'essayer sans, utilise « Lancer »'
        if self.state == 'manque':
            package = PACKAGES.get(self.module)
            return (f'{self.name} utilise la bibliothèque « {self.module} », absente de cette machine'
                    + (f' (sudo apt install {package})' if package else '') + ' : je n\'ai pas pu l\'essayer')
        return f'{self.name} plante : {self.error}'


def _limits() -> None:
    """Dans le processus du programme, avant son lancement : mémoire, taille d'écriture, pas de fichier « core »."""
    for kind, value in ((resource.RLIMIT_AS, MEMORY), (resource.RLIMIT_FSIZE, WRITTEN), (resource.RLIMIT_CORE, 0)):
        try:
            resource.setrlimit(kind, (value, value))
        except (ValueError, OSError):
            pass


class Sandbox:
    def __init__(self, bwrap: str | None = None, *, seconds: float = SECONDS):
        self.bwrap = bwrap if bwrap is not None else shutil.which('bwrap')
        self.seconds = seconds
        self._checked: str | None = None

    # ----------------------------------------------------------------------------------------- enfermement
    def _command(self, folder: Path, argv: list[str], *, display: bool = False) -> tuple[list[str], dict[str, str]]:
        """La commande bubblewrap complète, et l'environnement du programme (rien de celui de NEXUS n'y passe)."""
        env = {'PATH': '/usr/bin', 'HOME': '/travail', 'LANG': 'C.UTF-8', 'PYTHONIOENCODING': 'utf-8',
               'PYGAME_HIDE_SUPPORT_PROMPT': '1', 'TMPDIR': '/tmp'}
        command = [str(self.bwrap), '--unshare-all', '--die-with-parent', '--new-session', '--cap-drop', 'ALL',
                   '--ro-bind', '/usr', '/usr', '--symlink', 'usr/lib', '/lib', '--symlink', 'usr/bin', '/bin',
                   '--symlink', 'usr/sbin', '/sbin', '--proc', '/proc', '--dev', '/dev', '--tmpfs', '/tmp',
                   '--tmpfs', '/run', '--dir', '/var', '--bind', str(folder), '/travail', '--chdir', '/travail']
        if os.path.isdir('/usr/lib64'):
            command += ['--symlink', 'usr/lib64', '/lib64']
        for path in ('/etc/alternatives', '/etc/ld.so.cache', '/etc/fonts', '/etc/localtime'):
            command += ['--ro-bind-try', path, path]
        if display:
            shown = os.environ.get('DISPLAY', '')
            if not shown:
                raise SandboxError('pas d\'écran ici')
            env['DISPLAY'] = shown
            command += ['--ro-bind-try', '/tmp/.X11-unix', '/tmp/.X11-unix']
            authority = os.environ.get('XAUTHORITY') or str(Path.home() / '.Xauthority')
            if os.path.isfile(authority):
                command += ['--ro-bind', authority, '/run/xauthority']
                env['XAUTHORITY'] = '/run/xauthority'
        else:
            env.update({'SDL_VIDEODRIVER': 'dummy', 'SDL_AUDIODRIVER': 'dummy', 'MPLBACKEND': 'Agg'})
        command += ['--clearenv']
        for key, value in env.items():
            command += ['--setenv', key, value]
        return command + argv, env

    def enclose(self, folder: Path, argv: list[str], readonly: dict[str, str]) -> list[str]:
        """La commande enfermée d'un logiciel de conversion : il ne voit que `folder` (son travail) et les fichiers de
        `readonly` {chemin réel: chemin montré}, en lecture seule. Ni réseau, ni dossier personnel."""
        command, _env = self._command(folder, [])
        extra = ['--dir', '/entree']
        for path in ('/etc/libreoffice', '/etc/ImageMagick-6', '/etc/ImageMagick-7', '/etc/ghostscript', '/var/lib/ghostscript', '/etc/papersize'):
            extra += ['--ro-bind-try', path, path]
        for real, shown in readonly.items():
            extra += ['--ro-bind', real, shown]
        return command + extra + argv

    def available(self) -> str:
        """'' si le bac à sable fonctionne ici ; sinon la raison, en clair. Vérifié une fois, en vrai."""
        if self._checked is None:
            if not self.bwrap or not os.path.isfile(self.bwrap):
                self._checked = 'bubblewrap n\'est pas installé (sudo apt install bubblewrap)'
            else:
                with tempfile.TemporaryDirectory(prefix='nexus-bac-') as folder:
                    command, _env = self._command(Path(folder), ['/usr/bin/true'])
                    try:
                        done = subprocess.run(command, stdin=subprocess.DEVNULL, capture_output=True, timeout=20,   # noqa: S603
                                              env={})
                        self._checked = '' if done.returncode == 0 else (
                            'bubblewrap ne fonctionne pas sur cette machine : '
                            + (done.stderr.decode('utf-8', 'replace').strip().splitlines() or ['refus du système'])[-1][:160])
                    except (OSError, subprocess.TimeoutExpired) as exc:
                        self._checked = f'bubblewrap ne fonctionne pas sur cette machine ({exc})'
        return self._checked

    @staticmethod
    def runnable(name: str) -> bool:
        return Path(name).suffix.lower() in RUNNABLE

    def _copy(self, root: Path, target: Path) -> None:
        """La copie de l'espace où le programme tourne : ses fichiers, pas l'historique, pas les liens."""
        for folder, dirs, names in os.walk(root, followlinks=False):
            dirs[:] = [d for d in dirs if not d.startswith('.') and not os.path.islink(os.path.join(folder, d))]
            relative = Path(folder).relative_to(root)
            (target / relative).mkdir(parents=True, exist_ok=True)
            for name in names:
                source = Path(folder) / name
                if name.startswith('.') or source.is_symlink() or not source.is_file():
                    continue
                shutil.copyfile(source, target / relative / name)

    # ----------------------------------------------------------------------------------------- essayer
    def trial(self, root: Path, name: str, *, seconds: float | None = None) -> Trial:
        """Lance `name` (un fichier de `root`) dans le bac à sable, sans écran, et dit ce qui s'est passé."""
        reason = self.available()
        if reason:
            raise SandboxError(reason)
        suffix = Path(name).suffix.lower()
        if suffix not in RUNNABLE:
            raise SandboxError(f'je ne sais pas lancer un fichier {suffix or "sans extension"}')
        seconds = self.seconds if seconds is None else seconds
        with tempfile.TemporaryDirectory(prefix='nexus-bac-') as temporary:
            work = Path(temporary) / 'travail'
            self._copy(root, work)
            if not (work / name).is_file():
                raise SandboxError(f'« {name} » n\'est pas dans l\'espace')
            command, _env = self._command(work, [*RUNNABLE[suffix], name])
            log = Path(temporary) / 'sortie.txt'
            started = time.monotonic()
            with open(log, 'wb') as out:
                process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT,   # noqa: S603
                                           env={}, preexec_fn=_limits, start_new_session=True)
                try:
                    code: int | None = process.wait(timeout=seconds)
                except subprocess.TimeoutExpired:
                    code = None
                    try:
                        os.killpg(process.pid, signal.SIGKILL)
                    except OSError:
                        process.kill()
                    process.wait(timeout=10)
            elapsed = time.monotonic() - started
            raw = log.read_bytes()[-OUTPUT * 4:].decode('utf-8', 'replace')
        output = '\n'.join(line for line in raw.splitlines() if not line.startswith(('pygame ', 'Hello from the pygame')))[-OUTPUT:]
        if code is None:
            return Trial(name, 'tourne', output, seconds=elapsed)
        if code == 0:
            return Trial(name, 'ok', output, seconds=elapsed)
        last = next((line.strip() for line in reversed(output.splitlines()) if line.strip()), f'code de sortie {code}')
        missing = re.search(r"ModuleNotFoundError: No module named '([\w.]+)'", output)
        if missing:
            return Trial(name, 'manque', output, last, elapsed, module=missing.group(1).split('.')[0])
        if re.search(r"EOFError: EOF when reading a line", output):
            return Trial(name, 'saisie', output, seconds=elapsed)
        if _NO_SCREEN.search(output):
            return Trial(name, 'ecran', output, last, elapsed)
        if code < 0:
            last = 'arrêté par le système (mémoire ou taille d\'écriture dépassée)' if -code in (signal.SIGKILL, signal.SIGXFSZ,
                                                                                               signal.SIGSEGV) else last
        return Trial(name, 'erreur', output, last[:300], elapsed)

    def launch(self, root: Path, name: str) -> str:
        """Lance `name` à l'écran, dans le bac à sable, sur une copie ; rend la main tout de suite. S'il plante dans
        les deux secondes, l'erreur est levée."""
        reason = self.available()
        if reason:
            raise SandboxError(reason)
        suffix = Path(name).suffix.lower()
        if suffix not in RUNNABLE:
            raise SandboxError(f'je ne sais pas lancer un fichier {suffix or "sans extension"}')
        temporary = Path(tempfile.mkdtemp(prefix='nexus-bac-'))
        work = temporary / 'travail'
        self._copy(root, work)
        if not (work / name).is_file():
            shutil.rmtree(temporary, ignore_errors=True)
            raise SandboxError(f'« {name} » n\'est pas dans l\'espace')
        try:
            command, _env = self._command(work, [*RUNNABLE[suffix], name], display=True)
        except SandboxError:
            shutil.rmtree(temporary, ignore_errors=True)
            raise
        log = temporary / 'sortie.txt'
        with open(log, 'wb') as out:
            process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT, env={},   # noqa: S603
                                       preexec_fn=_limits, start_new_session=True)
        try:
            code = process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            def tidy() -> None:                  # la copie est jetée quand le programme s'arrête
                process.wait()
                shutil.rmtree(temporary, ignore_errors=True)
            threading.Thread(target=tidy, daemon=True).start()
            return f'Lancé dans le bac à sable : {name} (sans réseau, sur une copie de l\'espace). Ferme sa fenêtre pour l\'arrêter.'
        output = log.read_bytes()[-OUTPUT:].decode('utf-8', 'replace')
        shutil.rmtree(temporary, ignore_errors=True)
        if code == 0:
            shown = ' / '.join(line for line in output.strip().splitlines()[:6] if line.strip())
            return f'{name} s\'est terminé tout de suite, sans erreur' + (f'. Il affiche : {shown[:300]}' if shown else '.')
        last = next((line.strip() for line in reversed(output.splitlines()) if line.strip()), f'code de sortie {code}')
        raise SandboxError(f'{name} plante au démarrage : {last[:300]}')


# ------------------------------------------------------------------------------ vérifier sans rien exécuter
class _Tags(HTMLParser):
    """Les balises qui doivent se refermer, et le texte des scripts."""
    PAIRED = {'html', 'head', 'body', 'script', 'style', 'div', 'span', 'table', 'button', 'a', 'h1', 'h2', 'h3', 'ul', 'ol',
              'form', 'select', 'textarea', 'canvas', 'section', 'main', 'header', 'footer', 'nav', 'title', 'label'}

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.open: list[str] = []
        self.problems: list[str] = []
        self.scripts: list[str] = []
        self._script = False

    def handle_starttag(self, tag: str, attrs: Any) -> None:
        if tag in self.PAIRED:
            self.open.append(tag)
        self._script = tag == 'script' and not any(key == 'src' for key, _value in attrs)

    def handle_endtag(self, tag: str) -> None:
        if tag == 'script':
            self._script = False
        if tag not in self.PAIRED:
            return
        if tag in self.open:
            while self.open and self.open.pop() != tag:
                pass
        else:
            self.problems.append(f'</{tag}> ferme une balise qui n\'est pas ouverte')

    def handle_data(self, data: str) -> None:
        if self._script and data.strip():
            self.scripts.append(data)


def _node() -> str | None:
    return shutil.which('node') or shutil.which('nodejs')


def _js_syntax(source: str) -> str:
    """'' si le JavaScript se lit ; l'erreur sinon. Sans Node.js sur la machine : '' (non vérifié)."""
    node = _node()
    if node is None:
        return ''
    with tempfile.TemporaryDirectory(prefix='nexus-js-') as folder:
        path = Path(folder) / 'script.js'
        path.write_text(source, encoding='utf-8')
        try:
            done = subprocess.run([node, '--check', str(path)], stdin=subprocess.DEVNULL, capture_output=True, timeout=20,   # noqa: S603
                                  env={'PATH': '/usr/bin:/bin'})
        except (OSError, subprocess.TimeoutExpired):
            return ''
    if done.returncode == 0:
        return ''
    lines = [line for line in done.stderr.decode('utf-8', 'replace').splitlines() if line.strip()]
    error = next((line for line in lines if 'Error' in line), lines[-1] if lines else 'erreur de syntaxe')
    where = re.search(r'script\.js:(\d+)', '\n'.join(lines))
    return f'JavaScript, ligne {where.group(1)} : {error.strip()}' if where else f'JavaScript : {error.strip()}'


def syntax(name: str, text: str) -> tuple[str, str]:
    """Ce qui se vérifie sans rien exécuter : (ce qui a été vérifié, le défaut trouvé ou '').

    Le premier élément est vide quand ce genre de fichier ne se vérifie pas (une note, un tableau)."""
    suffix = Path(name).suffix.lower()
    if suffix == '.py':
        try:
            compile(text, name, 'exec', dont_inherit=True)          # lit le programme, ne l'exécute pas
        except SyntaxError as exc:
            return 'syntaxe', f'erreur de syntaxe ligne {exc.lineno} : {exc.msg}' + (f' ({exc.text.strip()[:80]})' if exc.text else '')
        except (ValueError, RecursionError, MemoryError) as exc:
            return 'syntaxe', f'illisible par Python : {exc}'
        return 'syntaxe', ''
    if suffix == '.json':
        try:
            json.loads(text)
        except json.JSONDecodeError as exc:
            return 'JSON', f'ce n\'est pas du JSON valide (ligne {exc.lineno}, colonne {exc.colno} : {exc.msg})'
        except ValueError as exc:
            return 'JSON', f'ce n\'est pas du JSON valide ({exc})'
        return 'JSON', ''
    if suffix in ('.html', '.htm'):
        parser = _Tags()
        try:
            parser.feed(text)
            parser.close()
        except Exception as exc:     # noqa: BLE001 : un analyseur de HTML peut lever beaucoup de choses
            return 'balises', f'page illisible : {exc}'
        problems = parser.problems + [f'<{tag}> n\'est pas refermée' for tag in parser.open if tag in ('script', 'style', 'title',
                                                                                                    'textarea', 'select', 'table')]
        if problems:
            return 'balises', problems[0]
        for script in parser.scripts:
            problem = _js_syntax(script)
            if problem:
                return 'balises et JavaScript', problem
        return ('balises et JavaScript' if parser.scripts and _node() else 'balises'), ''
    if suffix in ('.js', '.mjs'):
        return ('JavaScript', _js_syntax(text)) if _node() else ('', '')
    if suffix == '.sh':
        bash = shutil.which('bash')
        if bash is None:
            return '', ''
        try:
            done = subprocess.run([bash, '-n'], input=text.encode('utf-8'), capture_output=True, timeout=20,   # noqa: S603
                                  env={'PATH': '/usr/bin:/bin'})
        except (OSError, subprocess.TimeoutExpired):
            return '', ''
        error = done.stderr.decode('utf-8', 'replace').strip().splitlines()
        return 'syntaxe', ('' if done.returncode == 0 else (error[0] if error else 'erreur de syntaxe')[:200])
    return '', ''


# Ce qui a été vérifié sans rien lancer, dit à la personne.
DONE = {'syntaxe': 'syntaxe vérifiée, non lancé', 'JSON': 'JSON valide', 'JavaScript': 'syntaxe vérifiée, non lancé',
        'balises': 'balises vérifiées (page non ouverte)', 'balises et JavaScript': 'balises et JavaScript vérifiés (page non ouverte)'}


@dataclass
class Verdict:
    """Ce que le code a pu vérifier d'un fichier, et le défaut à corriger s'il y en a un."""
    name: str
    checked: str = ''               # « lancé », « syntaxe », « balises »… ; vide : rien à vérifier pour ce genre de fichier
    defect: str = ''                # le défaut, pour la personne ; vide : rien trouvé
    detail: str = ''                # pour le modèle : la fin de ce que le programme a affiché
    sentence: str = ''              # la phrase pour la personne
    fixable: bool = False           # vrai : une correction par le modèle a un sens
    piece: Any = None               # nexus/pieces.py : la pièce construite, pour un .scad


def _verify_piece(sandbox: Sandbox | None, root: Path, name: str) -> Verdict:
    """Une pièce OpenSCAD : construite pour de vrai dans le bac à sable, et mesurée."""
    from .pieces import PieceError, build
    if sandbox is None or sandbox.available():
        return Verdict(name, '', sentence=f'{name} : pièce non construite ({sandbox.available() if sandbox else "essai désactivé"})')
    try:
        piece = build(sandbox, root, name, _limits)
    except FileNotFoundError as exc:
        return Verdict(name, '', sentence=f'{name} : pièce non construite, {exc}')
    except PieceError as exc:
        return Verdict(name, 'construite', str(exc), sentence=f'{name} ne se construit pas : {exc}', fixable=True)
    return Verdict(name, 'construite', sentence=piece.sentence(name), piece=piece)


def verify(sandbox: Sandbox | None, root: Path, name: str, text: str, *, run: bool = True) -> Verdict:
    """Vérifie un fichier de l'espace : sa syntaxe, puis, pour un programme, un vrai lancement dans le bac à sable."""
    if name.lower().endswith('.scad'):
        return _verify_piece(sandbox if run else None, root, name)
    checked, defect = syntax(name, text)
    if defect:
        return Verdict(name, checked, defect, defect + HINTS.get(Path(name).suffix.lower(), ''), f'{name} : {defect}', fixable=True)
    if not (Sandbox.runnable(name) and run and sandbox is not None):
        return Verdict(name, checked, sentence=f'{name} : {DONE[checked]}' if checked else '')
    try:
        trial = sandbox.trial(root, name)
    except SandboxError as exc:
        return Verdict(name, checked, sentence=f'{name} : syntaxe vérifiée, non lancé ({exc})')
    if trial.state == 'erreur':
        return Verdict(name, 'lancé', trial.error, trial.output[-1500:], trial.sentence(), fixable=True)
    return Verdict(name, 'lancé', sentence=trial.sentence())
