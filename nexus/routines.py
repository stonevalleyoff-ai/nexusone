"""Tâches sur mesure (0.33) : créer une tâche planifiée en une phrase.

« Tous les vendredis, vérifie que la facture d'eau est arrivée » : le code lit l'horaire et le type
de tâche, dans une liste fermée. Le modèle n'écrit jamais la tâche. Quand le code ne reconnaît
pas la tournure, le modèle choisit un type dans un format imposé, le code vérifie que ce qu'il a
retenu est écrit dans la demande, et la tâche n'est alors que proposée.

Ce qu'une tâche sur mesure peut faire :
- guet-document : un document attendu est-il arrivé dans les papiers ?
- guet-courriel : un courriel attendu est-il arrivé ?
- apercu : la liste des rendez-vous et des choses à faire ;
- savoir-faire, courrier, echeances, sauvegarde : un passage de plus d'une tâche que NEXUS a déjà.

Elle lit et elle prévient. Elle ne commande aucun appareil et ne supprime rien : ces demandes
sont refusées, avec la raison. Un rappel régulier (« rappelle-moi… ») reste dans l'agenda.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timedelta
import json
import re
from typing import Any
import unicodedata

from .agenda import plain, without
from .planner import DAYS, Schedule

PREFIX = 'perso-'                 # identifiant des tâches créées par une phrase : les seules qui se suppriment
MAX_ROUTINES = 30
MAX_WORDS = 6
DEFAULT_HOUR = '09:00'
PART_HOURS = {'matin': '08:00', 'midi': '12:00', 'apres midi': '14:00', 'soir': '19:00', 'nuit': '23:00'}
OLD_DOCUMENT_DAYS = 60            # un document daté de plus longtemps que ça avant la période n'est pas « arrivé »
KINDS = ('guet-document', 'guet-courriel', 'apercu', 'savoir-faire', 'courrier', 'echeances', 'sauvegarde')
EXAMPLES = ('Tous les vendredis, vérifie que la facture d\'eau est arrivée',
            'Le 5 de chaque mois, regarde si j\'ai reçu un mail de la banque',
            'Chaque lundi à 8h, dis-moi ce que j\'ai à faire cette semaine',
            'Tous les jours à midi, relève le courrier')
HELP = ('Je sais planifier, chaque jour, chaque semaine ou chaque mois : guetter l\'arrivée d\'un document ou d\'un '
        'courriel, t\'envoyer ce que tu as à faire, relever le courrier, vérifier les échéances, faire une sauvegarde, '
        'lancer un savoir-faire à rapport. Par exemple : « ' + EXAMPLES[0] + ' ».')


class RoutineError(Exception):
    """Tâche impossible à créer ; le message est destiné à la personne."""


@dataclass(frozen=True)
class Routine:
    kind: str                             # un de KINDS
    schedule: dict[str, Any]              # {'type': 'hebdomadaire', 'jour': 'vendredi', 'heure': '09:00'}
    words: tuple[str, ...] = ()           # guet : mots qui désignent ce qui est attendu (sans accents)
    label: str = ''                       # les mêmes, comme la personne les a écrits
    window: str = 'passage'               # guet : 'passage' (depuis la dernière fois) ou 'mois' (ce mois-ci)
    quiet: bool = False                   # guet : ne prévenir qu'à l'arrivée (« préviens-moi quand… »)
    target: str = ''                      # savoir-faire : son identifiant
    name: str = ''                        # savoir-faire : son nom
    days: int = 7                         # aperçu : nombre de jours
    assumed: str = ''                     # ce que le code a supposé (heure, jour), à dire à la personne


@dataclass(frozen=True)
class Request:
    kind: str                             # 'creer', 'inconnu', 'rappel', 'supprimer', 'lister', 'refus'
    routine: Routine | None = None
    text: str = ''                        # rappel : phrase pour l'agenda ; supprimer : nom ; refus : explication
    schedule: dict[str, Any] = field(default_factory=dict)      # inconnu : l'horaire lu, pour le choix du modèle
    assumed: str = ''
    rest: str = ''                        # inconnu : la demande sans l'horaire


# --------------------------------------------------------------------------- lire l'horaire
_DAY = '|'.join(DAYS)
_NTH = r'(\d{1,2}|1er|premier)'
_PART = r'(matin|midi|apres midi|soir|nuit)'
_MONTHLY_DAY = re.compile(rf'\b(?:le|tous les|chaque)\s+{_NTH}s?\s+(?:de chaque mois|du mois|de tous les mois|des mois)\b')
_MONTHLY = re.compile(rf'\b(?:tous les mois|chaque mois|une fois par mois|mensuellement)(?:\s*,?\s*le\s+{_NTH}\b)?')
_MONTH_START = re.compile(r'\b(?:a |en |au |a chaque |chaque )?debut de (?:chaque )?mois\b')
_MONTH_END = re.compile(r'\b(?:a |en |a la |a chaque |chaque )?fin de (?:chaque )?mois\b')
_WEEKLY_DAY = re.compile(rf'\b(?:(?:tous les|chaque)\s+({_DAY})s?|le\s+({_DAY})\s+de chaque semaine)(?:\s+{_PART})?\b')
_WEEKLY = re.compile(r'\b(?:toutes les semaines|chaque semaine|une fois par semaine|hebdomadairement)\b')
_DAILY_PART = re.compile(rf'\b(?:tous les|chaque)\s+{_PART}s?\b')
_DAILY = re.compile(r'\b(?:tous les jours|chaque jour|quotidiennement|une fois par jour)\b')
_HOUR = re.compile(r'\b(?:a|vers|des|pour)\s+(\d{1,2})\s*(?:h|heures?|:)\s*(\d{2})?\b|\b(\d{1,2})\s*h\s*(\d{2})?\b|'
                   r'\b(?:a|vers)\s+(midi|minuit)\b')
_LOOSE_PART = re.compile(rf'\b(?:le|au|du|en)\s+{_PART}\b')
# Ce que le planificateur ne sait pas tenir : on le dit, plutôt que d'arrondir à autre chose.
_UNSUPPORTED = re.compile(r'\b(?:toutes les (?:\d+ |deux |trois |demi )?(?:heures?|minutes?|secondes?)|chaque (?:heure|minute)|'
                          r'tous les (?:quarts d heure|ans|\d+ (?:jours|mois|ans)|deux (?:jours|mois|ans))|chaque annee|'
                          r'toutes les (?:\d+|deux|trois) semaines|un jour sur deux|du lundi au vendredi|en semaine|'
                          r'(?:tous les|chaque|le) week ends?|tous les jours ouvres)\b')


@dataclass(frozen=True)
class Found:
    schedule: dict[str, Any] | None
    spans: tuple[tuple[int, int], ...]
    assumed: str = ''
    error: str = ''
    timed: bool = True                    # l'heure a été dite (sinon c'est celle par défaut)


def _nth(raw: str) -> int:
    return 1 if raw in ('1er', 'premier') else int(raw)


def find_schedule(text: str) -> Found | None:
    """L'horaire régulier dit dans la phrase ; None si elle n'en dit pas."""
    low = plain(text)
    spans: list[tuple[int, int]] = []
    schedule: dict[str, Any] | None = None
    part, notes = '', []
    match = _MONTHLY_DAY.search(low)
    if match:
        schedule = {'type': 'mensuel', 'jour_du_mois': _nth(match.group(1))}
    else:
        match = _MONTHLY.search(low)
        if match:
            schedule = {'type': 'mensuel', 'jour_du_mois': _nth(match.group(1)) if match.group(1) else 1}
            if not match.group(1):
                notes.append('le 1er du mois')
        else:
            match = _MONTH_START.search(low) or _MONTH_END.search(low)
            if match:
                last = 'fin' in match.group(0)
                schedule = {'type': 'mensuel', 'jour_du_mois': 28 if last else 1}
                if last:
                    notes.append('le 28, pour que le jour existe chaque mois')
    if schedule is None:
        match = _WEEKLY_DAY.search(low)
        if match:
            schedule, part = {'type': 'hebdomadaire', 'jour': match.group(1) or match.group(2)}, match.group(3) or ''
        else:
            match = _WEEKLY.search(low)
            if match:
                schedule = {'type': 'hebdomadaire', 'jour': 'lundi'}
                notes.append('le lundi')
    if schedule is None:
        match = _DAILY_PART.search(low)
        if match:
            schedule, part = {'type': 'quotidien'}, match.group(1)
        else:
            match = _DAILY.search(low)
            if match:
                schedule = {'type': 'quotidien'}
    if schedule is None:
        match = _UNSUPPORTED.search(low)
        if match:
            return Found(None, (match.span(),), error='Je planifie chaque jour, chaque semaine ou chaque mois, à une '
                         f'heure fixe. « {text[match.start():match.end()].strip()} » n\'est pas un rythme que je sais tenir.')
        return None
    spans.append(match.span())
    if schedule['type'] == 'mensuel' and not 1 <= schedule['jour_du_mois'] <= 28:
        return Found(None, tuple(spans), error='Pour une tâche de chaque mois, choisis un jour du 1 au 28 : les autres '
                                               'n\'existent pas tous les mois.')
    hour = ''
    for match in _HOUR.finditer(low):
        if any(a < match.end() and match.start() < b for a, b in spans):
            continue
        if match.group(5):
            hour = '12:00' if match.group(5) == 'midi' else '00:00'
        else:
            h, m = int(match.group(1) or match.group(3)), int(match.group(2) or match.group(4) or 0)
            if h > 23 or m > 59:
                continue
            hour = f'{h:02d}:{m:02d}'
        spans.append(match.span())
        break
    if not part:
        loose = _LOOSE_PART.search(low)
        if loose and not any(a < loose.end() and loose.start() < b for a, b in spans):
            part = loose.group(1)
            spans.append(loose.span())
    timed = bool(hour)
    if not hour:
        hour = PART_HOURS.get(part, DEFAULT_HOUR)
        notes.append(f"à {int(hour[:2])}h{hour[3:] if hour[3:] != '00' else ''}")
    schedule['heure'] = hour
    assumed = ('Tu n\'as pas tout précisé : j\'ai mis ' + ', '.join(notes) + '.') if notes else ''
    return Found(schedule, tuple(sorted(spans)), assumed, timed=timed)


# --------------------------------------------------------------------------- lire la demande
_VERB = r'(?:e|es|er|ez)?'
_LEAD = re.compile(r"^[\s,;:.!]*(?:et\s+|alors\s+)?(?:s il te plait[\s,]*)?"
                   r"(?:(?:je (?:veux|voudrais|souhaite|aimerais)|j aimerais|il faut|il faudrait)\s+que tu\s+|"
                   r"(?:est ce que\s+)?(?:peux tu|pourrais tu|tu peux|tu pourrais)\s+|merci de\s+|pense a\s+|n oublie pas de\s+)?"
                   r"(?:(?:planifi|programm)(?:e|es|er)\s+(?:moi\s+)?(?:une tache (?:qui|pour)\s+)?)?")
_WATCH = (r'(?:verifi(?:e|es|er)|regard(?:e|es|er)|control(?:e|es|er)|surveill(?:e|es|er)|guett(?:e|es|er)|cherch(?:e|es|er)|'
          r'vois|assure toi|dis (?:moi|nous)|previens (?:moi|nous)|signale (?:moi|nous)|alerte (?:moi|nous)|'
          r'avertis (?:moi|nous)|notifie (?:moi|nous))')
_WATCH_RE = re.compile(rf'^{_WATCH}\b')
_ALERT_RE = re.compile(r'^(?:previens|signale|alerte|avertis|notifie|dis) (?:moi|nous)\b')
_ARRIVAL = re.compile(r'\b(?:arrive[es]{0,2}|arrivent|recu[es]{0,2}|recois|recoit|nouveaux?|nouvelles?|envoye[es]{0,2}|'
                      r'dispo(?:nible)?s?|sorti[es]{0,2}|tombe[es]{0,2}|parvenu[es]{0,2}|depose[es]{0,2}|ajoute[es]{0,2}|'
                      r'(?:est|sont) la)\b')
_MAIL = re.compile(r'\b(?:(?:e )?mails?|mels?|courriels?|messages?)\b')
_WHEN = re.compile(r'\b(?:quand|des que|lorsque|lorsqu)\b')
_MONTH_WINDOW = re.compile(r'\b(?:du mois|ce mois ci|ce mois|de ce mois|du mois en cours)\b')
_REMIND = re.compile(r'^(?:(?:rappell?(?:e|es|er) (?:moi|nous)|fais moi penser|pense a me rappeler)\s+(?:de |d |que |qu |a |l |le |la |les )?'
                     r'|(?:previens|dis) (?:moi|nous)\s+(?:de |d )(?!l arrivee|la reception))(?P<what>\S.*)$')
_OVERVIEW = re.compile(r'\b(?:ce que j ai (?:a faire|de prevu|prevu)|ce qu il y a (?:a faire|de prevu)|ce qui est prevu|'
                       r'mon agenda|mes rendez vous|mes rdv|mon programme|mon planning|mon emploi du temps|ma semaine|'
                       r'ma journee|mes taches|ma liste de (?:taches|choses a faire)|les choses a faire)\b')
_OVERVIEW_LEAD = re.compile(r'^(?:dis|donn|envoi|montr|resum|fai|prepar|list|rappell|affich|recapitul)\w*\b')
_MAILBOX = re.compile(r'^(?:relev(?:e|es|er)|va chercher|recuper(?:e|es|er))\s+(?:le |mon |mes |les |ma )?'
                      r'(?:courrier|e ?mails?|courriels?|boite(?: mail| aux lettres)?|messagerie)\b')
_DEADLINES = re.compile(r'^(?:verifi|regard|control|donn|dis|list|montr|cherch|surveill)\w*\b.*\becheances?\b')
_BACKUP = re.compile(r'^(?:(?:fai|lanc|effectu|realis)\w*\s+)?(?:une |la |ma |les )?sauvegardes?\b|'
                     r'^sauvegard(?:e|es|er)\s+(?:mes|les|tout|l ordinateur|le pc|mon)\b')
_DEVICE = re.compile(r'^(?:allum|etein|ouvr|ferm|baiss|mont|augment|regl|coup|activ|desactiv)\w*\b|'
                     r'^mets?\s+(?:le |la |les |l )?(?:chauffage|thermostat|lumieres?|lampes?|volets?|prises?|clim\w*|radiateurs?)\b')
_DELETING = re.compile(r'^(?:nettoi|supprim|effac|vid|rang|tri|deplac)\w*\b|^fais le menage\b|^jett\w* (?!un (?:oeil|œil|coup))')
_AGENDA_VERB = re.compile(r'^(?:ajout(?:e|es|er|ez)|not(?:e|es|er|ez)|inscri(?:s|re|vez)|mets?|mettre|cre(?:e|es|er|ez)|'
                          r'ecri(?:s|re|vez))\b')
_IMPERATIVE = re.compile(r'^(?:verifi|regard|control|surveill|guett|cherch|vois|assure|dis|donn|envoi|previen|signal|alert|averti|'
                         r'notifi|rappell|fai|lanc|effectu|relev|sauvegard|resum|list|montr|affich|prepar|imprim|compt|calcul|'
                         r'lis|redig|telecharg|recapitul|recuper|analys|compar|trouv|jett|tiens|pass)\w*\b')
_QUESTION = re.compile(r'^(?:comment|pourquoi|est ce que|qu est ce|c est quoi|combien|quel|quelle|quels|quelles|que|qui|ou)\b')
_POLITE = re.compile(r'^\s*(?:est ce que\s+)?(?:peux tu|pourrais tu|tu peux|tu pourrais|veux tu)\b')
_LIST = re.compile(r'^(?:quelles sont|liste|montre|affiche|donne moi|dis moi|c est quoi|ou sont|voir)\b.*'
                   r'\btaches? (?:planifiees?|programmees?|automatiques?|sur mesure|regulieres?)\b')
_DELETE = re.compile(r'^(?:supprim|retir|enlev|effac|annul|arret|stopp)\w*\s+(?:la |ma |cette )?tache'
                     r'(?: planifiee| programmee| automatique| sur mesure| reguliere)?\s*(?::\s*)?(?P<name>\S.*)$')
STOP = frozenset('''
le la les l un une des de du d au aux a en et ou si que qu quand lorsque lorsqu mon ma mes ton ta tes notre nos son sa ses ce
cet cette ces j je tu on il elle nous m me moi t te y s se ai as avons est sont ete bien deja pas ne n encore enfin
arrive arrivee arrives arrivees arrivent recu recue recus recues recois recoit nouveau nouveaux nouvelle nouvelles envoye
envoyee envoyes envoyees dispo disponible disponibles sorti sortie sortis sorties tombe tombee parvenu parvenue depose deposee
ajoute ajoutee dans sur pour par avec chez document documents dossier dossiers papier papiers fichier fichiers bibliotheque
boite reception mail mails mel mels email emails e courriel courriels message messages dis previens signale alerte avertis
notifie verifie regarde puis ensuite aussi alors venant provenant part qui parle parlent sujet concernant quelque chose eu
ait soit soient mois ci cours semaine jour aujourd hui jamais toujours tout tous toute toutes y a ca cela c vois
'''.split())
_LINKS = frozenset('de du d des l le la les a au aux en'.split())


def fold_word(word: str) -> str:
    """Forme de comparaison d'un mot : sans accents, sans pluriel simple (« factures » = « facture »)."""
    word = plain(word)
    return word[:-1] if len(word) > 3 and word[-1] in 'sx' else word


def tokens(text: str) -> list[str]:
    return [fold_word(word) for word in re.findall(r'[a-z0-9]+', plain(text))]


def _expected(original: str, low: str) -> tuple[tuple[str, ...], str]:
    """Les mots qui désignent ce qui est attendu, et la façon dont la personne l'a écrit."""
    kept = [m for m in re.finditer(r'[a-z0-9]+', low) if m.group(0) not in STOP]
    if not kept:
        return (), ''
    words: list[str] = []
    for match in kept:
        word = fold_word(match.group(0))
        if word not in words:
            words.append(word)
    between = re.findall(r'[a-z0-9]+', low[kept[0].start():kept[-1].end()])
    whole = all(word in _LINKS or any(word == k.group(0) for k in kept) for word in between)
    label = (original[kept[0].start():kept[-1].end()] if whole
             else ' '.join(original[m.start():m.end()] for m in kept))
    return tuple(words[:MAX_WORDS]), ' '.join(label.split())[:60]


def _trim(original: str, low: str, start: int = 0) -> tuple[str, str]:
    """Retire le début et la ponctuation des bords, aux mêmes positions dans les deux écritures."""
    original, low = original[start:], low[start:]
    left = len(low) - len(low.lstrip(' ,;:.!'))
    right = len(low.rstrip(' ,;:.!'))
    return original[left:right], low[left:right]


def parse(question: str, skills: Any = None) -> Request | None:
    """La phrase demande-t-elle une tâche régulière (ou d'en lister, d'en supprimer une) ? None sinon."""
    text = unicodedata.normalize('NFC', ' '.join(question.split()))
    low = plain(text)
    if _LIST.search(low):
        return Request('lister')
    match = _DELETE.match(low)
    if match:
        return Request('supprimer', text=text[match.start('name'):match.end('name')].strip(' .!«»"\''))
    found = find_schedule(text)
    if found is None:
        return None
    original = without(text, found.spans)
    rest = plain(original)
    if rest.rstrip().endswith('?') and not _POLITE.match(low) and not _POLITE.match(rest):
        return None                              # une vraie question ; « Peux-tu… ? » reste une demande
    for _ in range(2):                           # « Peux-tu, tous les lundis, … » : la politesse avant ou après l'horaire
        original, rest = _trim(original, rest, _LEAD.match(rest).end())
    if not rest or _QUESTION.match(rest):
        return None
    if _DEVICE.match(rest):
        return Request('refus', text='Je ne planifie pas de commande d\'appareil : une tâche sur mesure lit et prévient, '
                                     'elle n\'agit pas. Une automatisation de Home Assistant est faite pour ça.')
    if _DELETING.match(rest):
        return Request('refus', text='Je ne planifie rien qui supprime ou déplace des fichiers : une tâche sur mesure lit '
                                     'et prévient. Le nettoyage et le rangement se font quand tu le demandes.')
    if _AGENDA_VERB.match(rest):
        return None                              # « ajoute… », « note… » : l'agenda et l'atelier, comme avant
    if found.schedule is None:
        return Request('refus', text=found.error) if _IMPERATIVE.match(rest) else None
    schedule, assumed = found.schedule, found.assumed
    match = _REMIND.match(rest)
    if match:
        if rest.startswith('rappell') and plain(text).lstrip().startswith('rappell'):
            return None                          # « Rappelle-moi tous les lundis… » : l'agenda le lit déjà seul
        what = original[match.start('what'):match.end('what')].strip(' .!')
        link = 'd\'' if plain(what)[:1] in 'aeiouyh' else 'de '
        return Request('rappel', text=f'Rappelle-moi {link}{what} {_spoken(schedule, not found.timed)}', assumed=assumed)
    if _OVERVIEW.search(rest) and _OVERVIEW_LEAD.match(rest):
        days = (1 if re.search(r'\b(?:aujourd hui|journee|du jour)\b', rest) else
                2 if re.search(r'\bdemain\b', rest) else 31 if re.search(r'\bmois\b', rest) else 7)
        return Request('creer', Routine('apercu', schedule, days=days, assumed=assumed))
    if _MAILBOX.match(rest):
        return Request('creer', Routine('courrier', schedule, assumed=assumed))
    if _DEADLINES.match(rest):
        return Request('creer', Routine('echeances', schedule, assumed=assumed))
    if _BACKUP.match(rest):
        return Request('creer', Routine('sauvegarde', schedule, assumed=assumed))
    watch = _WATCH_RE.match(rest)
    if watch:
        mail = bool(_MAIL.search(rest))
        if mail or _ARRIVAL.search(rest) or (_ALERT_RE.match(rest) and _WHEN.search(rest)):
            words, label = _expected(original[watch.end():], rest[watch.end():])
            window = 'mois' if _MONTH_WINDOW.search(rest) else 'passage'
            quiet = bool(_ALERT_RE.match(rest) and _WHEN.search(rest))
            if mail and not words:
                return Request('creer', Routine('courrier', schedule, assumed=assumed))
            if not words:
                return Request('refus', text='Dis-moi quel document attendre, par exemple : « ' + EXAMPLES[0] + ' ».')
            return Request('creer', Routine('guet-courriel' if mail else 'guet-document', schedule, words=words,
                                            label=label, window=window, quiet=quiet, assumed=assumed))
    if skills is not None:
        skill = skills.match(original)
        if skill is not None:
            from .reports import REPORTS
            if skill.rapport not in REPORTS:
                return Request('refus', text=f'« {skill.nom} » demande une réponse rédigée : seuls les savoir-faire à '
                                             'rapport calculé se planifient pour l\'instant.')
            return Request('creer', Routine('savoir-faire', schedule, target=skill.id, name=skill.nom, assumed=assumed))
    if _IMPERATIVE.match(rest):
        return Request('inconnu', schedule=schedule, assumed=assumed, rest=original)
    return None


def _spoken(schedule: dict[str, Any], no_hour: bool) -> str:
    """L'horaire redit dans les mots que l'agenda comprend (« tous les vendredis à 18h00 »)."""
    hour = '' if no_hour else f" à {int(schedule['heure'][:2])}h{schedule['heure'][3:]}"
    if schedule['type'] == 'quotidien':
        return 'tous les jours' + hour
    if schedule['type'] == 'hebdomadaire':
        return f"tous les {schedule['jour']}s" + hour
    return f"tous les mois le {schedule['jour_du_mois']}" + hour


# --------------------------------------------------------------------------- quand le code ne reconnaît pas : le modèle choisit
CHOICE = {'type': 'object', 'required': ['type', 'quoi'],
          'properties': {'type': {'type': 'string', 'enum': ['document', 'courriel', 'agenda', 'courrier', 'echeances',
                                                             'sauvegarde', 'aucune']},
                         'quoi': {'type': 'string'}}}
PROMPT = '''Tu ranges une demande de tâche régulière dans une liste fermée. Tu réponds seulement en JSON : {"type": …, "quoi": …}.

Types :
- "document" : guetter l'arrivée d'un document dans les papiers (facture, attestation, relevé, avis, bulletin…). "quoi" : les mots de la demande qui désignent ce document.
- "courriel" : guetter l'arrivée d'un courriel. "quoi" : les mots de la demande qui désignent l'expéditeur ou le sujet.
- "agenda" : envoyer la liste des rendez-vous et des choses à faire. "quoi" : "".
- "courrier" : relever la boîte mail. "quoi" : "".
- "echeances" : vérifier les fins de garantie et de contrat des documents. "quoi" : "".
- "sauvegarde" : faire une sauvegarde. "quoi" : "".
- "aucune" : tout le reste (météo, actualités, appareils de la maison, suppression, calcul, rédaction, question). "quoi" : "".

Recopie "quoi" mot pour mot depuis la demande, sans rien ajouter. Dans le doute : "aucune".

Exemples :
jette un œil pour voir si l'attestation de la CAF est là → {"type": "document", "quoi": "attestation de la CAF"}
je veux savoir si le notaire m'a écrit → {"type": "courriel", "quoi": "notaire"}
fais-moi le point sur mes rendez-vous → {"type": "agenda", "quoi": ""}
donne-moi la météo → {"type": "aucune", "quoi": ""}'''


def routine_from_choice(raw: str, request: Request, question: str) -> Routine | None:
    """La réponse du modèle, relue par le code : un type connu, et des mots qui sont dans la demande."""
    try:
        data = json.loads(raw)
    except ValueError:
        return None
    if not isinstance(data, dict) or not isinstance(data.get('quoi', ''), str):
        return None
    kind = {'document': 'guet-document', 'courriel': 'guet-courriel', 'agenda': 'apercu', 'courrier': 'courrier',
            'echeances': 'echeances', 'sauvegarde': 'sauvegarde'}.get(data.get('type'))
    if kind is None:
        return None
    if not kind.startswith('guet-'):
        return Routine(kind, request.schedule, assumed=request.assumed)
    what = ' '.join(data.get('quoi', '').split())
    words, label = _expected(what, plain(what))
    said = set(tokens(question))
    if not words or any(word not in said for word in words):       # un mot inventé : on ne crée rien
        return None
    return Routine(kind, request.schedule, words=words, label=label, assumed=request.assumed)


# --------------------------------------------------------------------------- de la demande à la tâche
def _slug(text: str) -> str:
    return re.sub(r'[^a-z0-9]+', '-', plain(text)).strip('-')


def plan(routine: Routine) -> tuple[dict[str, Any], str]:
    """Ce qui sera inscrit au planificateur, et la phrase qui l'annonce."""
    when = Schedule.parse(routine.schedule).describe()
    if routine.kind == 'guet-document':
        task_id, name = 'document-' + '-'.join(routine.words), f'Document attendu : {routine.label}'
        target: str | None = json.dumps({'mots': list(routine.words), 'libelle': routine.label, 'fenetre': routine.window,
                                         'discret': routine.quiet}, ensure_ascii=False)
        since = 'ce mois-ci' if routine.window == 'mois' else 'depuis le passage précédent'
        does = (f'je regarde si un document « {routine.label} » est arrivé {since} '
                + ('et je te préviens quand il est là' if routine.quiet else 'et je te le dis, qu\'il soit là ou non'))
    elif routine.kind == 'guet-courriel':
        task_id, name = 'courriel-' + '-'.join(routine.words), f'Courriel attendu : {routine.label}'
        target = json.dumps({'mots': list(routine.words), 'libelle': routine.label, 'fenetre': routine.window,
                             'discret': routine.quiet}, ensure_ascii=False)
        since = 'ce mois-ci' if routine.window == 'mois' else 'depuis le passage précédent'
        does = (f'je relève le courrier et je regarde si un courriel « {routine.label} » est arrivé {since} '
                + ('et je te préviens quand il est là' if routine.quiet else 'et je te le dis, qu\'il soit là ou non'))
    elif routine.kind == 'apercu':
        span = {1: 'du jour', 2: 'des 2 jours qui viennent', 7: 'des 7 jours qui viennent'}.get(routine.days, 'du mois qui vient')
        task_id, name, target = f'apercu-{routine.days}j', f'Ce que tu as à faire ({routine.days} j)', str(routine.days)
        does = f'je t\'envoie tes rendez-vous et tes choses à faire {span}'
    elif routine.kind == 'savoir-faire':
        task_id, name, target = 'savoir-' + _slug(routine.target), routine.name or routine.target, routine.target
        does = f'je lance le savoir-faire « {name} » et je dépose son rapport dans les notifications'
    elif routine.kind == 'courrier':
        task_id, name, target = 'courrier', 'Relève du courrier (en plus)', None
        does = 'je relève le courrier, en lecture seule, en plus de la relève de la nuit'
    elif routine.kind == 'echeances':
        task_id, name, target = 'echeances', 'Échéances des documents (en plus)', None
        does = 'je vérifie les fins de garantie et de contrat de tes documents'
    elif routine.kind == 'sauvegarde':
        task_id, name, target = 'sauvegarde', 'Sauvegarde (en plus)', None
        does = 'je fais une sauvegarde chiffrée, en plus de celle de la nuit, si un disque est réglé'
    else:
        raise RoutineError('type de tâche inconnu')
    task_id = (PREFIX + task_id)[:41].strip('-')
    detail = {'id': task_id, 'nom': name[:60], 'type': routine.kind, 'cible': target, 'horaire': routine.schedule,
              'note': routine.assumed}
    return detail, f'Créer la tâche « {name[:60]} » : {when}, {does}'


def routines(planner: Any) -> list[dict[str, Any]]:
    return [task for task in planner.tasks() if task['id'].startswith(PREFIX)]


def create(planner: Any, detail: dict[str, Any]) -> tuple[dict[str, Any], str]:
    """Inscrit la tâche. Renvoie (de quoi l'annuler, phrase de compte rendu)."""
    task_id = str(detail['id'])
    if not task_id.startswith(PREFIX) or detail['type'] not in KINDS:
        raise RoutineError('cette tâche ne fait pas partie de celles qui se créent par une phrase')
    before = planner.get(task_id)
    if before is None and len(routines(planner)) >= MAX_ROUTINES:
        raise RoutineError(f'tu as déjà {MAX_ROUTINES} tâches sur mesure : supprime-en une d\'abord')
    planner.add(task_id, detail['nom'], detail['type'], detail['horaire'], detail['cible'], active=True)
    undo = {**detail, 'avant': None if before is None else {
        'nom': before['nom'], 'type': before['type'], 'cible': before['cible'],
        'horaire': before['horaire'].to_dict(), 'active': before['active']}}
    when = Schedule.parse(detail['horaire']).describe()
    done = 'Tâche mise à jour' if before is not None else 'Tâche créée'
    note = f" {detail['note']}" if detail.get('note') else ''
    return undo, f"{done} : « {detail['nom']} », {when}.{note}"


def undo(planner: Any, detail: dict[str, Any]) -> str:
    before = detail.get('avant')
    if before is None:
        planner.delete(detail['id'])
        return f"Tâche retirée : « {detail['nom']} »."
    planner.add(detail['id'], before['nom'], before['type'], before['horaire'], before['cible'], active=before['active'])
    return f"Tâche remise comme avant : « {before['nom']} », {Schedule.parse(before['horaire']).describe()}."


def find(planner: Any, name: str) -> list[dict[str, Any]]:
    """Les tâches sur mesure que ce nom désigne (identifiant exact, ou tous ses mots dans le nom)."""
    wanted = [word for word in tokens(name) if word not in _LINKS]
    exact = [task for task in routines(planner) if task['id'] in (name.strip(), PREFIX + name.strip())]
    if exact or not wanted:
        return exact
    return [task for task in routines(planner) if all(word in tokens(task['nom']) for word in wanted)]


def listing(planner: Any) -> str:
    mine = routines(planner)
    others = [task for task in planner.tasks() if not task['id'].startswith(PREFIX) and task['active']]
    lines = []
    if mine:
        lines.append('Tes tâches sur mesure :')
        for task in mine:
            state = '' if task['active'] else ' (désactivée)'
            last = f" Dernier passage : {task['resultat']}." if task['resultat'] else ''
            lines.append(f"- {task['nom']} : {task['horaire'].describe()}{state}.{last}")
    else:
        lines.append('Tu n\'as pas encore de tâche sur mesure. Pour en créer une : « ' + EXAMPLES[0] + ' ».')
    lines.append(f"NEXUS a aussi {len(others)} tâche{'s' if len(others) > 1 else ''} d'origine active"
                 f"{'s' if len(others) > 1 else ''} (fenêtre Tâches planifiées, ou nexus taches liste).")
    return '\n'.join(lines)


def sentence(result: dict[str, Any] | None) -> str:
    """La réponse de NEXUS dans la conversation, pour une tâche créée, proposée ou refusée."""
    if result is None:
        return 'Ce geste est désactivé (« planifier » réglé sur « jamais » dans l\'activité de NEXUS).'
    if result['etat'] == 'propose':
        return (f"Je te le propose : {result['resume']}. Rien n'est créé sans ton « Oui » : bouton sous ce message, "
                f"activité de NEXUS dans l'appli, ou nexus activite valider {result['id']}.")
    if result['etat'] == 'fait':
        return (f"{result['resume']} Les résultats arrivent dans les notifications. Pour la retirer : « Annuler », "
                f"ou nexus activite annuler {result['id']}.")
    return 'Impossible : ' + (result.get('erreur') or 'la tâche n\'a pas pu être créée.')


# --------------------------------------------------------------------------- à l'heure dite : lire et prévenir
def _spec(task: dict[str, Any]) -> dict[str, Any]:
    try:
        spec = json.loads(task['cible'] or '{}')
    except ValueError:
        spec = {}
    return spec if isinstance(spec, dict) else {}


def _since(planner: Any, task: dict[str, Any], now: datetime, spec: dict[str, Any]) -> datetime:
    """Début de la période regardée : le passage précédent, ou une période entière la première fois."""
    if spec.get('fenetre') == 'mois':
        return now.replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    stamp = planner.stamp(f"passage:{task['id']}")
    if stamp:
        try:
            return min(datetime.fromisoformat(stamp), now)
        except ValueError:
            pass
    last_due = task['horaire'].previous(now)
    return task['horaire'].previous(last_due - timedelta(minutes=1))


def _local(stamp: str | None) -> datetime | None:
    """Une date de la base (avec ou sans fuseau) ramenée à l'heure de la machine."""
    try:
        moment = datetime.fromisoformat(stamp or '')
    except ValueError:
        return None
    return moment.astimezone().replace(tzinfo=None) if moment.tzinfo is not None else moment


def _matches(words: list[str], *fields: Any) -> bool:
    have = set(tokens(' '.join(str(value) for value in fields if value)))
    return bool(words) and all(word in have for word in words)


def _report(planner: Any, task: dict[str, Any], now: datetime, spec: dict[str, Any], since: datetime,
            found: list[tuple[str, str]], noun: str, where: str) -> str:
    """Prévient une fois par élément trouvé ; dit aussi l'absence, sauf pour une tâche discrète."""
    label, month = str(spec.get('libelle') or ' '.join(spec.get('mots', []))), spec.get('fenetre') == 'mois'
    fresh = [(key, line) for key, line in found if not planner.stamp(f"guet:{task['id']}:{key}")]
    for key, _ in fresh:
        planner.stamp_set(f"guet:{task['id']}:{key}", now.isoformat(timespec='minutes'))
    planner.stamp_set(f"passage:{task['id']}", now.isoformat(timespec='minutes'))
    period = 'ce mois-ci' if month else f"depuis le {since.strftime('%d/%m')}"
    if fresh:
        planner.notify('info', f'Arrivé : {label}', '\n'.join(line for _, line in fresh[:8])
                       + (f'\n… et {len(fresh) - 8} de plus.' if len(fresh) > 8 else ''), task['id'])
        return f'{len(fresh)} {noun}(s) arrivé(s) {period}, signalé(s)'
    if found and month:                # arrivé plus tôt dans le mois, et déjà dit : on ne le répète pas
        return f'déjà signalé {period}, rien de nouveau'
    if not spec.get('discret'):
        planner.notify('info', f"{'Pas encore arrivé' if month else 'Rien de nouveau'} : {label}",
                       f'Aucun {noun} « {label} » n\'est arrivé {period}. {where}', task['id'],
                       once_key=f"guet-absent:{task['id']}:{now.date().isoformat()}")
    return f'aucun {noun} « {label} » {period}'


def watch_documents(runner: Any, task: dict[str, Any], now: datetime) -> str:
    """Un document attendu est-il arrivé ? On regarde son nom, son titre, son émetteur, sa catégorie, son résumé."""
    from .library import CATEGORIES
    library = getattr(getattr(runner.toolbox, 'env', None), 'library', None)
    if library is None:
        return 'bibliothèque de documents non configurée'
    spec = _spec(task)
    words = [str(word) for word in spec.get('mots', [])]
    for classify in (True, False):     # ce qui a été déposé à la main depuis le dernier passage
        try:
            library.scan(classify=classify)
            break
        except Exception:              # moteur absent : on indexe sans classer ; dossier débranché : on regarde ce qui est connu
            continue
    since = _since(runner.planner, task, now, spec)
    oldest = (since - timedelta(days=OLD_DOCUMENT_DAYS)).date().isoformat()
    found = []
    for doc in library.documents():
        seen = _local(doc['indexed_at'])
        if seen is None or seen < since or (doc['doc_date'] and doc['doc_date'] < oldest):
            continue                   # déjà là avant, ou vieux papier qu'on vient seulement de ranger
        if _matches(words, doc['path'], doc['title'], doc['issuer'], doc['summary'], doc['category'],
                    CATEGORIES.get(doc['category'] or '', '')):
            title = doc['title'] or doc['path'].rsplit('/', 1)[-1]
            extra = ', '.join(part for part in (doc['issuer'], doc['doc_date']) if part)
            where = '' if title == doc['path'] else f"\n  {doc['path']}"
            found.append((doc['sha256'], f"- {title}" + (f' ({extra})' if extra else '') + where))
    return _report(runner.planner, task, now, spec, since, found, 'document',
                   'Je regarde le nom du fichier, le titre, l\'émetteur et la catégorie des documents du dossier.')


def watch_mail(runner: Any, task: dict[str, Any], now: datetime) -> str:
    """Un courriel attendu est-il arrivé ? On relève d'abord (lecture seule), puis on regarde expéditeur et objet."""
    mailbox = runner.mailbox
    if mailbox is None or not mailbox.accounts():
        return 'aucune boîte mail renseignée'
    spec = _spec(task)
    words = [str(word) for word in spec.get('mots', [])]
    runner.run({**task, 'type': 'courrier'}, now)
    since = _since(runner.planner, task, now, spec)
    found = []
    for mail in mailbox.since(since):
        if _matches(words, mail['de'], mail['adresse'], mail['objet']):
            found.append((mail['cle'], f"- {mail['de'] or mail['adresse']} : {mail['objet']}"
                          + (f" — {mail['resume']}" if mail['resume'] else '')))
    return _report(runner.planner, task, now, spec, since, found, 'courriel',
                   'Je regarde l\'expéditeur et l\'objet des courriels relevés.')


def overview(runner: Any, task: dict[str, Any], now: datetime) -> str:
    agenda = getattr(getattr(runner.toolbox, 'env', None), 'agenda', None)
    if agenda is None:
        return 'agenda non configuré'
    try:
        days = max(1, min(31, int(task['cible'] or 7)))
    except ValueError:
        days = 7
    text = agenda.overview(now, days).split('\n', 1)
    body = text[1] if len(text) > 1 else text[0]
    title = {1: 'Ta journée', 2: 'Aujourd\'hui et demain', 7: 'Ta semaine'}.get(days, f'Tes {days} prochains jours')
    runner.planner.notify('info', title, body, task['id'])
    return 'aperçu déposé dans les notifications'
