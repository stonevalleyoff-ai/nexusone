"""Lit une encyclopédie hors ligne (fichier .zim de Kiwix) : cherche, puis rend le texte des pages trouvées.

Lancé par nexus/encyclopedie.py dans un processus à part (python3 -I), avec le Python du système : la bibliothèque
`libzim` y est installée par le paquet Debian python3-libzim, et une page abîmée ne fait tomber que ce processus.
Entrée et sortie : du JSON. Ne dépend de rien d'autre dans NEXUS.
"""
import html
from html.parser import HTMLParser
import json
import re
import sys

SKIPPED = {'script', 'style', 'figure', 'nav', 'footer', 'noscript', 'svg', 'math', 'button', 'select', 'audio', 'video'}
VOID = {'br', 'img', 'meta', 'link', 'hr', 'input', 'source', 'wbr', 'area', 'base', 'col', 'embed', 'param', 'track'}
SKIPPED_CLASSES = {'reference', 'mw-ref', 'prononciation', 'API', 'catlinks', 'liste-portail', 'noprint', 'navbox', 'homonymie', 'metadata', 'mw-editsection', 'hatnote', 'toc', 'images', 'legend',
                   'thumbcaption', 'navigation-not-searchable', 'autres-projets', 'mw-indicator', 'bandeau-container', 'mw-empty-elt'}
BLOCKS = {'p', 'li', 'h1', 'h2', 'h3', 'h4', 'dd', 'dt', 'caption', 'blockquote'}
MAX_HTML = 3_000_000


class Text(HTMLParser):
    """Le texte d'une page : [(titre de section, paragraphe)], et l'encadré de droite en lignes « Hauteur : 330 m »."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.stack, self.skip = [], 0
        self.section, self.paragraphs, self.facts = '', [], []
        self.buffer, self.block = [], None
        self.box = 0                    # profondeur dans l'encadré
        self.row, self.cell = [], None

    def handle_starttag(self, tag, attrs):
        if tag in VOID:
            if tag == 'br':
                self.handle_data(' ')
            return
        attributes = dict(attrs)
        classes = attributes.get('class') or ''
        hidden = 'display:none' in (attributes.get('style') or '').replace(' ', '')
        skipped = tag in SKIPPED or hidden or bool(SKIPPED_CLASSES & set(classes.split()))
        box = not self.box and 'infobox' in classes
        self.stack.append((tag, skipped, box))
        self.skip += skipped
        self.box += box
        if self.skip:
            return
        if self.box and tag == 'tr':
            self.row = []
        elif self.box and tag in ('th', 'td'):
            self.cell = []
        elif tag in BLOCKS and not self.box:
            self.flush()
            self.block = tag

    def handle_endtag(self, tag):
        if tag in VOID or not any(name == tag for name, _s, _b in self.stack):
            return
        while self.stack:
            name, skipped, box = self.stack.pop()
            if not self.skip:
                if self.box and name in ('th', 'td') and self.cell is not None:
                    self.row.append(tidy(''.join(self.cell)))
                    self.cell = None
                elif self.box and name == 'tr':
                    cells = [c for c in self.row if c]
                    if len(cells) == 2 and len(cells[0]) < 60 and len(cells[1]) < 300:
                        self.facts.append(f'{cells[0]} : {cells[1]}')
                    self.row = []
                elif name in BLOCKS and not self.box:
                    self.flush()
            self.skip -= skipped
            self.box -= box
            if name == tag:
                break

    def flush(self):
        text, block = tidy(''.join(self.buffer)), self.block
        self.buffer, self.block = [], None
        if not text or block is None:
            return
        if block in ('h1', 'h2', 'h3', 'h4'):
            self.section = '' if block == 'h1' else text
        elif len(text) > 1:
            self.paragraphs.append((self.section, text))

    def handle_data(self, data):
        if self.skip:
            return
        if self.box:
            if self.cell is not None:
                self.cell.append(data)
        elif self.block is not None:
            self.buffer.append(data)


def tidy(text):
    return re.sub(r'\s+([,.)])', r'\1', ' '.join(html.unescape(text).split()))


def article(entry, limit):
    item = entry.get_item()
    if not item.mimetype.startswith('text/html'):
        return None
    parser = Text()
    parser.feed(bytes(item.content)[:MAX_HTML].decode('utf-8', 'replace'))
    parser.flush()
    paragraphs, size = [], 0
    for section, text in parser.paragraphs:
        paragraphs.append([section, text[:4000]])
        size += len(text)
        if size > limit:
            break
    return {'titre': entry.title, 'chemin': item.path, 'faits': parser.facts[:40], 'paragraphes': paragraphs}


def search(book, titles, queries, count, limit):
    from libzim.reader import Archive
    from libzim.search import Query, Searcher
    from libzim.suggestion import SuggestionSearcher
    archive = Archive(book)
    paths = []

    def add(found):
        for path in found:
            if path not in paths and not re.match(r'(?:_|(?:Catégorie|Portail|Modèle|Fichier|Aide|Projet|Wikipédia|Category)[:_])', path):
                paths.append(path)

    for title in titles:                # un article qui porte ce nom, à la majuscule près
        for variant in dict.fromkeys((title, title[:1].upper() + title[1:], title.title())):
            path = variant.replace(' ', '_')
            if archive.has_entry_by_path(path):
                add([path])
                break
    if archive.has_title_index:
        for title in titles:
            add(SuggestionSearcher(archive).suggest(title).getResults(0, 4))
    if archive.has_fulltext_index:
        for query in queries:
            add(Searcher(archive).search(Query().set_query(query)).getResults(0, 8))
    pages, seen = [], set()
    for path in paths[:count * 2]:
        entry = archive.get_entry_by_path(path)
        for _hop in range(5):
            if not entry.is_redirect:
                break
            entry = entry.get_redirect_entry()
        if entry.is_redirect or entry.path in seen:
            continue
        seen.add(entry.path)
        page = article(entry, limit)
        if page is not None and (page['faits'] or sum(len(text) for _s, text in page['paragraphes']) > 60):
            pages.append(page)
        if len(pages) >= count:
            break
    return pages


def describe(book):
    from libzim.reader import Archive
    archive = Archive(book)

    def meta(name):
        return bytes(archive.get_metadata(name)).decode('utf-8', 'replace') if name in archive.metadata_keys else ''
    return {'titre': meta('Title'), 'nom': meta('Name'), 'variante': meta('Flavour'), 'date': meta('Date'), 'langue': meta('Language'),
            'articles': archive.article_count, 'recherche': bool(archive.has_fulltext_index)}


def main():
    asked = json.load(sys.stdin)
    if asked['action'] == 'decrire':
        answer = describe(asked['livre'])
    else:
        answer = search(asked['livre'], asked['titres'], asked['requetes'], int(asked['nombre']), int(asked['taille']))
    json.dump(answer, sys.stdout, ensure_ascii=False)


if __name__ == '__main__':
    main()
