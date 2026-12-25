"""Réglages, lus dans l'environnement puis dans /etc/nexus (posés à la construction de l'ISO)."""
from __future__ import annotations

from dataclasses import dataclass
import os
from pathlib import Path
import re

from .assistant import DEFAULT_NUM_CTX
from .ollama import DEFAULT_URL, MODEL_RE, is_cloud

SYSTEM_DIR = Path('/etc/nexus')


def user_places(documents: Path | None) -> tuple[Path, ...]:
    """Images, Vidéos, Musique, Téléchargements et Bureau de la personne, tels que son bureau les nomme (xdg-user-dirs) :
    là où l'atelier a le droit de convertir un fichier ou de chercher des doublons, en plus de ses documents."""
    home = Path.home()
    if documents is None or home.resolve() not in Path(documents).resolve().parents:
        return ()                          # des documents rangés ailleurs (essai, autre disque) : rien d'autre n'est ouvert
    try:
        text = (_home('XDG_CONFIG_HOME', '.config') / 'user-dirs.dirs').read_text(encoding='utf-8')
    except (OSError, UnicodeDecodeError):
        text = ''
    named = dict(re.findall(r'^XDG_(\w+)_DIR="\$HOME/([^"\n]+)"', text, re.M))
    usual = {'PICTURES': 'Images', 'VIDEOS': 'Vidéos', 'MUSIC': 'Musique', 'DOWNLOAD': 'Téléchargements', 'DESKTOP': 'Bureau'}
    return tuple(p for key, name in usual.items() if (p := home / named.get(key, name)).is_dir() and p.resolve() != home.resolve())


def _home(var: str, fallback: str) -> Path:
    value = os.environ.get(var)
    return Path(value) if value and os.path.isabs(value) else Path.home() / fallback


def _int(name: str, default: int, low: int, high: int) -> int:
    raw = os.environ.get(name, '')
    try:
        value = int(raw)
    except ValueError:
        return default
    return value if low <= value <= high else default


def preferred_model(system_dir: Path = SYSTEM_DIR) -> str | None:
    raw = os.environ.get('NEXUS_MODEL')
    if raw is None:
        try:
            raw = (system_dir / 'model').read_text(encoding='utf-8').strip()
        except OSError:
            raw = None
    if raw and MODEL_RE.fullmatch(raw) and not is_cloud(raw):
        return raw
    return None


def _model_env(name: str, default: str) -> str:
    raw = os.environ.get(name, '').strip()
    return raw if raw and MODEL_RE.fullmatch(raw) and not is_cloud(raw) else default


def _engine(base: Path, idle: int):
    from .engine import Engine
    code, model = os.environ.get('NEXUS_COLIBRI_DIR'), os.environ.get('NEXUS_COLIBRI_MODELE')
    return Engine(base, idle_minutes=idle,
                  colibri_dir=Path(code).expanduser() if code and model else None,
                  model_dir=Path(model).expanduser() if code and model else None)


@dataclass(frozen=True)
class Settings:
    ollama_url: str
    model: str | None
    db_path: Path
    rules_path: Path
    num_ctx: int
    tools: bool = True  # outils de consultation en lecture seule
    library_root: Path | None = None   # dossier des documents à indexer
    library_db: Path | None = None
    technique_root: Path | None = None  # dossier des notices et schémas de travail (à part des papiers)
    workspace_root: Path | None = None  # l'espace de travail de NEXUS : un dossier à lui (nexus/espace.py)
    technique_db: Path | None = None
    embed_model: str = 'bge-m3'
    souvenirs_db: Path | None = None
    memory: bool = True  # mémoire à long terme
    skills_dir: Path | None = None  # savoir-faire de l'utilisateur (un JSON chacun)
    planner_db: Path | None = None   # tâches planifiées et notifications
    agenda_db: Path | None = None    # rendez-vous, rappels et choses à faire
    autonomy_db: Path | None = None  # journal de ce que NEXUS fait de lui-même
    autonomy_levels: Path | None = None   # niveau d'autonomie par geste (JSON)
    mail_db: Path | None = None      # courriels vus : expéditeur, objet, avis, résumé (pas le texte)
    mail_accounts: Path | None = None   # boîtes renseignées (fichier lisible par son propriétaire seul)
    backend: str = 'ollama'          # 'auto' (tous les moteurs, NEXUS choisit), 'ollama' ou 'colibri'
    measures_path: Path | None = None   # mesures des modèles sur cette machine
    colibri_url: str | None = None   # None : moteur colibrì tenu par NEXUS ; sinon un colibrì déjà lancé
    engine_dir: Path | None = None   # dossier du moteur (code, modèle, réglages, journal)
    engine_idle: int = 30            # minutes sans question avant l'arrêt du moteur (0 : jamais)
    maison_dir: Path | None = None   # Home Assistant : adresse, appareils autorisés (maison.json), clé (maison.cle)

    @classmethod
    def load(cls) -> 'Settings':
        data = _home('XDG_DATA_HOME', '.local/share') / 'nexus'
        conf = _home('XDG_CONFIG_HOME', '.config') / 'nexus'
        rules = os.environ.get('NEXUS_RULES')
        engine_dir = Path(os.environ.get('NEXUS_MOTEUR', str(data / 'moteur'))).expanduser()
        idle = _int('NEXUS_MOTEUR_VEILLE', 30, 0, 100000)
        url = os.environ.get('NEXUS_COLIBRI_URL', '').strip() or None
        wanted = os.environ.get('NEXUS_BACKEND', '').strip().lower()
        if wanted in ('colibri', 'colibrì', 'openai'):
            backend = 'colibri'
        elif wanted == 'ollama':
            backend = 'ollama'
        else:   # rien de demandé : tous les moteurs installés, et NEXUS choisit le modèle
            backend = 'colibri' if url else 'auto'
        return cls(
            ollama_url=os.environ.get('NEXUS_OLLAMA_URL', DEFAULT_URL),
            model=preferred_model(),
            db_path=Path(os.environ.get('NEXUS_DB', str(data / 'nexus.sqlite3'))),
            rules_path=Path(rules) if rules else conf / 'rules.json',
            num_ctx=_int('NEXUS_NUM_CTX', DEFAULT_NUM_CTX, 1024, 131072),
            tools=os.environ.get('NEXUS_TOOLS', '1').strip().lower() not in ('0', 'non', 'no', 'false'),
            library_root=Path(os.environ.get('NEXUS_BIBLIOTHEQUE', str(Path.home() / 'Documents'))).expanduser(),
            library_db=data / 'bibliotheque.sqlite3',
            technique_root=Path(os.environ.get('NEXUS_NOTICES', str(Path.home() / 'Notices'))).expanduser(),
            technique_db=data / 'notices.sqlite3',
            workspace_root=Path(os.environ.get('NEXUS_ESPACE', str(Path.home() / 'Espace NEXUS'))).expanduser(),
            souvenirs_db=data / 'souvenirs.sqlite3',
            skills_dir=conf / 'savoir-faire',
            planner_db=data / 'taches.sqlite3',
            agenda_db=data / 'agenda.sqlite3',
            autonomy_db=data / 'activite.sqlite3',
            autonomy_levels=conf / 'autonomie.json',
            mail_db=data / 'courrier.sqlite3',
            mail_accounts=conf / 'courrier.json',
            backend=backend,
            measures_path=data / 'modeles.json',
            colibri_url=url,
            engine_dir=engine_dir,
            engine_idle=idle,
            memory=os.environ.get('NEXUS_MEMOIRE', '1').strip().lower() not in ('0', 'non', 'no', 'false'),
            embed_model=_model_env('NEXUS_EMBED_MODEL', 'bge-m3'),
            maison_dir=conf,
        )

    def open_client(self, timeout: float = 300.0):
        """Le client du moteur de dialogue choisi. Les embeddings passent toujours par Ollama."""
        from .ollama import OllamaClient
        if self.backend == 'colibri':
            from .openai_compat import ManagedColibriClient, OpenAICompatClient
            embedder = OllamaClient(self.ollama_url, timeout)
            if self.colibri_url:   # un colibrì lancé par quelqu'un d'autre : on s'y branche tel quel
                return OpenAICompatClient(self.colibri_url, timeout, embedder=embedder,
                                          api_key=os.environ.get('NEXUS_COLIBRI_KEY'))
            return ManagedColibriClient(self.open_engine(), timeout, embedder=embedder)
        if self.backend == 'auto':
            from .fleet import Fleet
            from .openai_compat import ManagedColibriClient
            ollama = OllamaClient(self.ollama_url, timeout)
            return Fleet(ollama, ManagedColibriClient(self.open_engine(), timeout, embedder=ollama))
        return OllamaClient(self.ollama_url, timeout)

    def open_chooser(self, client, ram_mib: int | None = None, cores: int | None = None):
        """Le choix du modèle (nexus/models.py). Un modèle imposé (NEXUS_MODEL) court-circuite le choix."""
        from .models import Chooser, Measures, machine_signature
        if ram_mib is None:
            from .telemetry import Telemetry
            sample = Telemetry().sample()
            ram_mib, cores = sample.mem_total_mib, sample.cores
        return Chooser(client, Measures(self.measures_path, machine_signature(cores, ram_mib)),
                       ram_mib=ram_mib, forced=self.model)

    def open_engine(self):
        """Le moteur colibrì tenu par NEXUS (installé ou non)."""
        data = _home('XDG_DATA_HOME', '.local/share') / 'nexus'
        return _engine(self.engine_dir or data / 'moteur', self.engine_idle)

    def open_autonomy(self, library, agenda, planner):
        """Ce que NEXUS fait seul (nexus/autonomy.py), ou None si rien n'est configuré pour."""
        from .autonomy import Autonomy
        if self.autonomy_db is None or library is None:
            return None
        autonomy = Autonomy(self.autonomy_db, self.autonomy_levels, library=library, agenda=agenda, planner=planner)
        autonomy.maison = self.open_maison()
        autonomy.atelier = self.open_atelier()
        autonomy.espace = self.open_workspace()
        if autonomy.espace is not None:
            from .bac import Sandbox
            autonomy.bac = Sandbox()
        return autonomy

    def open_workspace(self):
        """L'espace de travail de NEXUS (nexus/espace.py) ; None s'il n'a pas de dossier, ou s'il serait dans tes documents."""
        from .espace import Workspace
        if self.workspace_root is None:
            return None
        root = self.workspace_root.expanduser().resolve()
        for other in (self.library_root, self.technique_root):
            if other is not None and (root == other.resolve() or other.resolve() in root.parents or root in other.resolve().parents):
                return None                  # jamais mêlé aux papiers : là, NEXUS n'écrit que par des gestes fermés
        space = Workspace(root)
        try:
            space.prune()
        except OSError:
            pass
        return space

    def open_atelier(self):
        """L'atelier (nexus/atelier.py) : PDF, fichiers texte, nettoyage ; None sans dossier de documents."""
        from .atelier import Atelier
        if self.library_root is None or self.autonomy_db is None or not self.library_root.is_dir():
            return None
        return Atelier(self.library_root, self.autonomy_db.parent, places=user_places(self.library_root))

    def open_maison(self):
        """Home Assistant (nexus/maison.py), branché ou non ; None si NEXUS n'a pas de dossier de réglages."""
        from .maison import Maison
        if self.maison_dir is None:
            return None
        return Maison(self.maison_dir / 'maison.json', self.maison_dir / 'maison.cle')

    def open_mailbox(self, client=None, chooser=None):
        """Le courrier en lecture seule (nexus/mail.py). Le tri est fait par le modèle « de fond »."""
        from .mail import Mailbox
        if self.mail_db is None:
            return None
        model = (lambda: chooser.pick('fond').name) if chooser is not None else None
        return Mailbox(self.mail_db, self.mail_accounts, client=client, model=model)

    def open_relay(self, planner):
        """Le relais d'alertes pour téléphone verrouillé (nexus/alerts.py) ; None sans planificateur."""
        from .alerts import Relay
        return Relay(self.db_path.parent / 'alertes.json', planner) if planner is not None else None

    def databases(self) -> list:
        """Toutes les bases de données de NEXUS (pour la sauvegarde et les mises à jour)."""
        data = self.db_path.parent
        return [p for p in (self.db_path, self.library_db, self.technique_db, self.souvenirs_db, self.planner_db, self.agenda_db,
                            self.autonomy_db, self.mail_db, data / 'appareils.sqlite3') if p is not None]

    def open_updater(self):
        """Les mises à jour (nexus/update.py) : versions posées côte à côte, hors des données."""
        from .update import SOURCE, Updater
        data = self.db_path.parent
        return Updater(data.parent / 'nexus-programme', data, source=os.environ.get('NEXUS_SOURCE', '').strip() or SOURCE,
                       databases=self.databases())

    def open_backup(self):
        """La sauvegarde chiffrée (nexus/backup.py) : documents, réglages et données de NEXUS."""
        from .backup import Backup
        data = self.db_path.parent
        conf = self.autonomy_levels.parent if self.autonomy_levels is not None else None
        databases = self.databases()
        # Ni les moteurs ni leurs modèles (ils se retéléchargent), ni le fichier de service.
        excluded = [data / 'voix', data / 'service', self.encyclopedia_dir] + ([self.engine_dir] if self.engine_dir is not None else [])
        return Backup(data / 'sauvegarde', documents=self.library_root, data=data, config=conf,
                      databases=databases, excluded=excluded)

    def open_extras(self) -> dict:
        """Les logiciels libres que NEXUS consulte s'ils sont installés : à donner à `tools.Env`."""
        return {'calculator': self.open_calculator(), 'encyclopedie': self.open_encyclopedie(), 'disques': self.open_disks(),
                'web': self.open_web()}

    def open_web(self):
        """La recherche sur Internet (nexus/recherche.py), installée ou non ; None sans dossier de réglages."""
        from .recherche import Web
        return Web(self.autonomy_levels.parent / 'recherche') if self.autonomy_levels is not None else None

    @staticmethod
    def open_disks():
        """La santé des disques (nexus/disques.py)."""
        from .disques import Disks
        return Disks()

    @staticmethod
    def open_calculator():
        """La calculatrice (nexus/calcul.py), présente ou non."""
        from .calcul import Calculator
        return Calculator()

    @property
    def encyclopedia_dir(self) -> Path:
        return self.db_path.parent / 'encyclopedies'

    def open_encyclopedie(self):
        """L'encyclopédie hors ligne (nexus/encyclopedie.py), installée ou non."""
        from .encyclopedie import Encyclopedie
        return Encyclopedie(self.encyclopedia_dir)

    @staticmethod
    def engine_probe(client, chooser):
        """« Le moteur répond-il, avec un modèle pour dialoguer ? » : une vraie question posée au moteur,
        pas un réglage relu (un modèle imposé ne prouve pas que le moteur tourne)."""
        from .ollama import OllamaError

        def probe() -> str:
            if not client.models():
                raise OllamaError('Aucun modèle n\'est installé (ollama pull …)')
            return chooser.pick('dialogue').name
        return probe

    def open_health(self, *, engine=None, planner=None, mailbox=None, backup=None, updater=None, maison=None):
        """La santé de NEXUS (nexus/health.py) : ce qu'il vérifie sur lui-même."""
        from .health import Health
        data = self.db_path.parent
        folders = [data] + ([self.library_root] if self.library_root is not None else [])
        return Health(engine=engine, planner=planner, mailbox=mailbox, backup=backup, folders=folders,
                      certificate=data / 'serveur' / 'certificat.pem', service=self.open_service(),
                      updater=updater if updater is not None else self.open_updater(), system_root=Path('/'),
                      maison=maison if maison is not None else self.open_maison(), disques=self.open_disks())

    def open_service(self):
        """NEXUS en service du PC (nexus/service.py)."""
        from .service import Service
        return Service(self)

    def open_vpn(self):
        """Le tunnel privé de la maison (nexus/vpn.py)."""
        from .vpn import Vpn
        return Vpn(self.db_path.parent / 'vpn')

    def open_voice(self):
        """La voix (nexus/voice.py) : transcription locale des questions dictées au téléphone."""
        from .voice import Voice
        return Voice(self.db_path.parent / 'voix')

    def open_speech(self):
        """La voix de NEXUS (nexus/parole.py) : Piper lit les réponses, sur ce PC."""
        from .parole import Speech
        return Speech(self.db_path.parent / 'voix')

    def open_dialogue(self):
        """Parler avec NEXUS au micro du PC : l'oreille (nexus/voice.py) et la bouche (nexus/parole.py)."""
        from .parole import Dialogue
        return Dialogue(self.open_voice(), self.open_speech())

    def open_press(self):
        """Le kiosque du journal du matin (nexus/journal.py)."""
        from .journal import Press
        data = self.db_path.parent
        conf = self.autonomy_levels.parent if self.autonomy_levels is not None else None
        return Press(data / 'journal', conf / 'journal.json' if conf is not None else None)

    def open_agenda(self):
        from .agenda import Agenda
        return Agenda(self.agenda_db) if self.agenda_db is not None else None

    def open_planner(self):
        from .planner import Planner
        return Planner(self.planner_db) if self.planner_db is not None else None

    def open_skills(self, toolbox):
        from .skills import SkillBook
        return SkillBook(self.skills_dir, set(toolbox.tools))

    def open_souvenirs(self, client):
        """La mémoire à long terme, ou None si elle est désactivée (NEXUS_MEMOIRE=0)."""
        from .souvenirs import Souvenirs
        if not self.memory or self.souvenirs_db is None:
            return None
        return Souvenirs(self.souvenirs_db, client, embed_model=self.embed_model)

    def open_library(self, client, llm_model: str | None):
        """La bibliothèque si son dossier existe, sinon None (aucun dossier n'est créé d'office)."""
        from .library import Library
        if self.library_root is None or self.library_db is None or not self.library_root.is_dir():
            return None
        return Library(self.library_db, self.library_root, client, embed_model=self.embed_model,
                       llm_model=llm_model, exclude=self.technique_root)

    def open_technique(self, client):
        """Les notices de travail si leur dossier existe, sinon None (aucun dossier n'est créé d'office)."""
        from .technique import Technique
        if self.technique_root is None or self.technique_db is None or not self.technique_root.is_dir():
            return None
        return Technique(self.technique_db, self.technique_root, client, embed_model=self.embed_model)
