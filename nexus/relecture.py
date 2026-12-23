"""La relecture : ce que le code peut constater dans un texte écrit par le modèle.

Demander à un petit modèle de se relire ne sert à rien : il se trouve bon. Une boucle de correction ne vaut
que ce que vaut son juge. Ici le juge est le code, et il ne juge que ce qui se mesure :

- une réponse **coupée** (le modèle a atteint sa limite, souvent en tournant en rond) ;
- des **phrases répétées** mot pour mot ;
- un tableau dont les **lignes sont identiques** (les mêmes repas sept jours de suite), ou à moitié vide ;
- une lettre **trop courte** pour en être une ;
- des **mots inconnus du dictionnaire** français (hunspell) : « Signalation », « tonalitée ». Les noms propres,
  les sigles et les mots que la personne a elle-même écrits ne comptent pas.

Chaque défaut est rendu au modèle, en clair, qui réécrit ; le code relit de nouveau et garde la version qui a
le moins de défauts. Ce qui reste est dit à la personne. Le code ne juge ni le fond ni le style : un texte
sans défaut mesurable peut être mauvais, et il ne dit jamais le contraire.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import os
import re
import shutil
import subprocess
from typing import Any, Iterable

from .atelier import fold

ROUNDS = 2                          # réécritures demandées au plus
MAX_WORDS = 8                       # mots inconnus cités au plus
_DICTIONARIES = ('fr_FR', 'fr', 'fr-classique', 'fr-toutesvariantes')
_FOLDERS = ('/usr/share/hunspell', '/usr/share/myspell/dicts', '/usr/share/myspell')
_WORD = re.compile(r"[^\W\d_]+(?:[-'’][^\W\d_]+)*")
_ELISION = re.compile(r"^(?:l|d|j|n|s|c|m|t|qu|jusqu|lorsqu|puisqu|quoiqu|presqu|quelqu)['’]", re.I)
_SENTENCE = re.compile(r"[^.!?\n]+[.!?]*")


class Speller:
    """Le dictionnaire français de hunspell. Absent de la machine : aucun mot n'est signalé."""

    def __init__(self, program: str | None = None, dictionary: str | None = None):
        self.program = program if program is not None else shutil.which('hunspell')
        self.dictionary = dictionary if dictionary is not None else next(
            (name for name in _DICTIONARIES for folder in _FOLDERS if os.path.isfile(os.path.join(folder, name + '.dic'))), '')
        self._works: bool | None = None

    def _run(self, words: list[str]) -> list[str] | None:
        try:
            done = subprocess.run([str(self.program), '-d', self.dictionary, '-i', 'UTF-8', '-l'],   # noqa: S603
                                  input='\n'.join(words).encode('utf-8'), capture_output=True, timeout=30,
                                  env={'PATH': '/usr/bin:/bin', 'LANG': 'C.UTF-8'})
        except (OSError, subprocess.TimeoutExpired):
            return None
        return done.stdout.decode('utf-8', 'replace').split() if done.returncode == 0 else None

    def available(self) -> bool:
        if self._works is None:
            self._works = bool(self.program and self.dictionary and os.path.isfile(str(self.program))
                               ) and self._run(['bonjour', 'xqzwv']) == ['xqzwv']
        return self._works

    def unknown(self, text: str, known: Iterable[str] = ()) -> list[str]:
        """Les mots du texte que le dictionnaire ne connaît pas, dans l'ordre, sans les noms propres ni les sigles."""
        if not self.available():
            return []
        given = {fold(word) for item in known for word in _WORD.findall(item)}
        given |= {part for word in list(given) for part in re.split(r"[-' ]", word)}
        candidates: dict[str, str] = {}             # mot à vérifier → mot tel qu'écrit
        for line in text.split('\n'):
            line = re.sub(r"\[[^\]]*\]", ' ', line)                      # « [Nom] » : un trou, pas un mot
            start = True
            for match in re.finditer(r"[^\W\d_]+(?:[-'’][^\W\d_]+)*|[.!?:;]|\d+", line):
                token = match.group()
                if not token[0].isalpha():
                    start = token in '.!?:' if len(token) == 1 else False
                    continue
                first = start
                start = False
                word = _ELISION.sub('', token)
                for part in word.split('-'):
                    part = part.strip("'’")
                    if len(part) < 4 or part.isupper() or fold(part) in given or "'" in part or '’' in part:
                        continue
                    if part[0].isupper():
                        if not first:
                            continue                # une majuscule au milieu d'une phrase : un nom propre
                        part = part[0].lower() + part[1:]
                    candidates.setdefault(part, token if token[0].isupper() else part)
        if not candidates:
            return []
        wrong = self._run(list(candidates))
        if wrong is None:
            return []
        missing = set(wrong)
        return [written for word, written in candidates.items() if word in missing][:MAX_WORDS * 2]


def repeated(text: str) -> list[str]:
    """Les phrases d'au moins six mots écrites deux fois ou plus, mot pour mot."""
    seen: dict[str, int] = {}
    shown: dict[str, str] = {}
    for sentence in _SENTENCE.findall(text):
        sentence = sentence.strip()
        key = fold(sentence)
        if len(key.split()) >= 6:
            seen[key] = seen.get(key, 0) + 1
            shown.setdefault(key, sentence)
    return [shown[key] for key, count in seen.items() if count > 1]


def without_repeats(text: str) -> str:
    """Le texte sans les phrases déjà écrites plus haut (la première est gardée) : un texte coupé en pleine boucle."""
    seen: set[str] = set()
    paragraphs = []
    for paragraph in text.split('\n'):
        kept = []
        for sentence in _SENTENCE.findall(paragraph):
            key = fold(sentence.strip())
            if len(key.split()) >= 6:
                if key in seen:
                    continue
                seen.add(key)
            kept.append(sentence)
        if kept or not paragraph.strip():
            paragraphs.append(''.join(kept).strip() if kept else '')
    return re.sub(r"\n{3,}", '\n\n', '\n'.join(paragraphs)).strip()


@dataclass
class Review:
    """Ce que le code a constaté. `defects` : en clair, pour le modèle et pour la personne."""
    defects: list[str] = field(default_factory=list)
    labels: list[str] = field(default_factory=list)        # les mêmes, en quelques mots, pour la personne
    words: list[str] = field(default_factory=list)         # les mots inconnus (déjà cités dans defects)
    weight: int = 0
    spelling: bool = False                                  # le dictionnaire était disponible

    @property
    def clean(self) -> bool:
        return not self.defects

    def add(self, defect: str, weight: int, label: str = '') -> None:
        self.defects.append(defect)
        self.labels.append(label or defect.split(' : ')[0])
        self.weight += weight


def _texts(data: dict[str, Any]) -> list[str]:
    """Tout le texte d'un contenu mis en page (nexus/gabarits.py)."""
    texts = [str(data.get('titre') or ''), str(data.get('sous_titre') or ''), str(data.get('pied') or '')]
    for block in data.get('blocs') or []:
        if block.get('genre') in ('texte', 'titre'):
            texts.append(str(block.get('texte') or ''))
        elif block.get('genre') == 'points':
            texts += [str(point) for point in block.get('points') or []]
        elif block.get('genre') == 'tableau':
            texts += [str(cell) for row in block.get('lignes') or [] for cell in row]
    return [text for text in texts if text.strip()]


def review_text(text: str, speller: Speller | None, *, known: Iterable[str] = (), cut: bool = False,
                min_words: int = 0, prose: str | None = None) -> Review:
    """La relecture d'un texte libre (une lettre, une note). `min_words` : en dessous, ce n'est pas le texte demandé.
    `prose` : la partie du texte où chercher les répétitions (tout le texte par défaut)."""
    review = Review(spelling=speller is not None and speller.available())
    words = len(re.sub(r"\[[^\]]*\]", ' ', text).split())
    if min_words and words < min_words:
        review.add(f'le texte ne fait que {words} mots : écris le texte demandé en entier, pas une phrase qui l\'annonce', 3,
                   f'un texte de {words} mots seulement')
    if cut:
        review.add('la réponse a été coupée avant la fin : écris plus court, sans rien répéter', 3, 'une réponse coupée avant la fin')
    again = repeated(text if prose is None else prose)
    if again:
        review.add(f'{len(again)} phrase' + ('s sont répétées' if len(again) > 1 else ' est répétée') + ' mot pour mot (« '
                   + again[0][:80] + ' ») : ne l\'écris qu\'une fois', 2 * min(len(again), 3),
                   f'{len(again)} phrase' + ('s répétées' if len(again) > 1 else ' répétée') + ' mot pour mot')
    if speller is not None:
        review.words = speller.unknown(text, known)[:MAX_WORDS]
        if review.words:
            review.add(('mots inconnus du dictionnaire français : ' if len(review.words) > 1 else
                        'mot inconnu du dictionnaire français : ') + ', '.join(f'« {word} »' for word in review.words)
                       + ' : corrige l\'orthographe ou emploie un autre mot', min(len(review.words), 5),
                       'des mots que le dictionnaire ne connaît pas (' + ', '.join(review.words) + ')')
    return review


def review_layout(template: str, data: dict[str, Any], speller: Speller | None, *, known: Iterable[str] = (),
                  cut: bool = False) -> Review:
    """La relecture d'un contenu mis en page : le texte, plus ce qui tient à sa forme (tableau, lettre)."""
    from .gabarits import DEFAULT_CLOSING, DEFAULT_GREETING
    texts = _texts(data)
    blocks = data.get('blocs') or []
    # Les cases d'un tableau se répètent sans que ce soit une faute (« Soupe » trois soirs) : ses lignes sont jugées à part.
    prose = '\n'.join(_texts(dict(data, blocs=[block for block in blocks if block.get('genre') != 'tableau'])))
    review = review_text('\n'.join(texts), speller, known=known, cut=cut, prose=prose)
    if template == 'planning':
        rows = next((block.get('lignes') or [] for block in blocks if block.get('genre') == 'tableau'), [])[1:]
        bodies = [tuple(fold(str(cell)) for cell in row[1:]) for row in rows if len(row) > 1]
        if len(bodies) >= 3:
            same = len(bodies) - len(set(bodies))
            if same * 2 >= len(bodies):
                review.add(f'{same + 1} lignes du tableau ont exactement le même contenu : chaque ligne doit être différente', 3,
                           f'{same + 1} lignes du tableau identiques')
            cells = [cell for body in bodies for cell in body]
            empty = sum(1 for cell in cells if not cell.strip(' -–—'))
            if cells and empty * 3 > len(cells):
                review.add(f'{empty} cases du tableau sur {len(cells)} sont vides : remplis-les', 2, f'{empty} cases du tableau vides')
    elif template == 'lettre':
        body = [str(block.get('texte') or '') for block in blocks if block.get('genre') == 'texte'
                and block.get('texte') not in (DEFAULT_GREETING, DEFAULT_CLOSING)]
        words = sum(len(paragraph.split()) for paragraph in body)
        if words < 25:
            review.add(f'la lettre ne fait que {words} mots : développe la demande en deux ou trois paragraphes', 2,
                       f'une lettre de {words} mots seulement')
    return review


def strip_repeats(data: dict[str, Any]) -> int:
    """Retire d'un contenu mis en page les phrases déjà écrites plus haut ; rend le nombre de phrases retirées."""
    seen: set[str] = set()
    removed = 0
    kept_blocks = []
    for block in data.get('blocs') or []:
        if block.get('genre') == 'texte':
            kept = []
            for sentence in _SENTENCE.findall(str(block.get('texte') or '')):
                key = fold(sentence.strip())
                if len(key.split()) >= 6:
                    if key in seen:
                        removed += 1
                        continue
                    seen.add(key)
                kept.append(sentence)
            text = ''.join(kept).strip()
            if not text:
                continue
            block = dict(block, texte=text)
        kept_blocks.append(block)
    if removed:
        data['blocs'] = kept_blocks
    return removed


def request(review: Review) -> str:
    """Ce que le code dit au modèle : les défauts constatés, et ce qu'il doit rendre."""
    return ('Le code a relu ta réponse et constate :\n' + '\n'.join(f'- {defect}' for defect in review.defects)
            + '\nRéécris toute ta réponse en corrigeant ces points, dans la même forme. Ne change rien d\'autre.')


def report(first: Review, last: Review, rounds: int) -> str:
    """La phrase pour la personne, écrite par le code : ce qui a été relu, corrigé, et ce qui reste."""
    scope = 'répétitions, orthographe' if first.spelling else 'répétitions ; pas de dictionnaire sur cette machine pour l\'orthographe'
    if first.clean:
        return f'Relu par le code ({scope}) : aucun défaut mesurable. Le fond n\'est pas jugé.'
    if last.clean:
        return (f'Relu par le code ({scope}) : ' + ('1 défaut constaté' if len(first.defects) == 1 else f'{len(first.defects)} défauts constatés')
                + f', corrigé' + ('s' if len(first.defects) > 1 else '') + f' en {rounds} réécriture' + ('s' if rounds > 1 else '') + '.')
    return (f'Relu par le code ({scope}) : ' + (f'après {rounds} réécriture' + ('s' if rounds > 1 else '') + ', ' if rounds else '')
            + 'il reste ' + ' ; '.join(last.labels) + '. À vérifier avant de t\'en servir.')


def system_speller() -> Speller | None:
    speller = Speller()
    return speller if speller.available() else None


__all__ = ['ROUNDS', 'Review', 'Speller', 'repeated', 'report', 'request', 'review_layout', 'review_text', 'strip_repeats',
           'system_speller', 'without_repeats']
