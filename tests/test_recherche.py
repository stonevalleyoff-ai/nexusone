"""La recherche sur Internet : seulement à la demande, et jamais vers une machine de la maison."""
import http.server
import io
import json
from pathlib import Path
import tempfile
import threading
import unittest

from nexus import recherche
from nexus.recherche import RechercheError, Web, choose, install, page_text, quadlet, remove, settings_yaml, wants


class Answer(io.BytesIO):
    pass


def engine(results, **more):
    return lambda asked, timeout=0: Answer(json.dumps({'results': results, **more}).encode())


class Sentences(unittest.TestCase):
    def test_internet_is_used_only_when_asked(self):
        self.assertEqual(wants('Cherche sur internet le prix du timbre vert'), 'le prix du timbre vert')
        self.assertEqual(wants('Va voir en ligne les horaires de la piscine'), 'les horaires de la piscine')
        for question in ('Quel est le prix du timbre vert ?', 'Cherche facture edf', 'ma connexion internet est lente', 'Qui est Marie Curie ?'):
            self.assertIsNone(wants(question), question)


class Results(unittest.TestCase):
    def web(self, results, **more):
        return Web(Path('/nulle-part'), local=engine(results, **more))

    def test_results_are_cleaned(self):
        found = self.web([{'title': 'Un  site', 'url': 'https://www.exemple.fr/a', 'content': 'Du   texte'}, {'title': 'Pistage', 'url': '/url?q=1'},
                          {'title': 'Autre', 'url': 'file:///etc/passwd'}, {'title': 'b', 'url': 'https://www.exemple.fr/b'},
                          {'title': 'c', 'url': 'https://www.exemple.fr/c'}]).search('x')
        self.assertEqual([r['adresse'] for r in found], ['https://www.exemple.fr/a', 'https://www.exemple.fr/b'])      # deux pages par site au plus
        self.assertEqual((found[0]['titre'], found[0]['site'], found[0]['resume']), ('Un site', 'exemple.fr', 'Du texte'))

    def test_engines_that_do_not_answer_are_not_an_empty_result(self):
        with self.assertRaisesRegex(RechercheError, 'réessaie'):
            self.web([], unresponsive_engines=[['bing', 'timeout']]).search('x')
        self.assertEqual(self.web([]).search('x'), [])

    def test_a_dead_engine_is_said_simply(self):
        def dead(asked, timeout=0):
            raise OSError('refusé')
        with self.assertRaisesRegex(RechercheError, 'nexus internet etat'):
            Web(Path('/x'), local=dead).search('x')

    def test_the_text_of_a_page_without_its_menus(self):
        title, texts = page_text('<html><head><title>Tarifs</title><script>var x="secret";</script></head><body><nav>Menu Accueil Contact</nav>'
                                 '<h1>Tarifs 2027</h1><p>Le timbre vert coûte 1,52 € pour une lettre de 20 g maximum.</p><footer>Mentions</footer></body></html>')
        self.assertEqual(title, 'Tarifs')
        whole = ' '.join(texts)
        self.assertIn('1,52 €', whole)
        for absent in ('secret', 'Menu', 'Mentions'):
            self.assertNotIn(absent, whole)

    def test_the_source_shown_is_the_page_that_says_it(self):
        results = [{'titre': 'Blog', 'adresse': 'https://blog.exemple/x', 'resume': 'On parle du timbre.', 'site': 'blog.exemple'},
                   {'titre': 'Tarifs', 'adresse': 'https://poste.exemple/t', 'resume': '', 'site': 'poste.exemple'}]
        found = choose('prix du timbre vert', results, [['Le timbre a une longue histoire dans le pays.'], ['Le timbre vert coûte 1,52 € depuis janvier.']], 3000)
        self.assertIn('1,52 €', found.excerpts())
        self.assertIn('https://poste.exemple/t', found.sources('Le timbre vert coûte 1,52 €.')[0])


class HomeNetwork(unittest.TestCase):
    """Un résultat piégé ne doit pas faire lire à NEXUS la box, l'imprimante ou Home Assistant."""
    def setUp(self):
        hits = self.hits = []

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                hits.append(self.path)
                self.send_response(200)
                self.send_header('Content-Type', 'text/html')
                self.end_headers()
                self.wfile.write(b'<html><body><p>Page interne de la maison, avec un mot de passe dedans.</p></body></html>')

            def log_message(self, *_args):
                pass
        self.server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.port = self.server.server_address[1]

    def test_a_local_address_is_refused_before_anything_is_asked(self):
        web = Web(Path('/x'))
        for address in (f'http://127.0.0.1:{self.port}/', f'http://localhost:{self.port}/admin', f'http://[::ffff:127.0.0.1]:{self.port}/'):
            self.assertEqual(web.read(address), [], address)
        self.assertEqual(self.hits, [])                 # la connexion est coupée avant d'envoyer la demande

    def test_other_schemes_are_not_read(self):
        for address in ('file:///etc/passwd', 'ftp://exemple.fr/x', 'javascript:alert(1)'):
            self.assertEqual(Web(Path('/x')).read(address), [])


class Installing(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.web, self.units, self.calls = Web(Path(tmp.name) / 'recherche'), Path(tmp.name) / 'systemd', []

    def run_(self, argv):
        self.calls.append(argv)
        return 0, ''

    def test_the_container_is_pinned_locked_down_and_local(self):
        text = quadlet(Path('/home/x/.config/nexus/recherche'))
        self.assertIn('searxng@sha256:', text)
        self.assertIn(f'PublishPort=127.0.0.1:{recherche.PORT}:8080', text)
        for line in ('ReadOnly=true', 'NoNewPrivileges=true', 'DropCapability=all'):
            self.assertIn(line + '\n', text)
        self.assertNotIn('google', settings_yaml('x'))

    def test_install_then_remove(self):
        unit = install(self.web, self.units, self.run_)
        self.assertTrue(unit.is_file() and self.web.available())
        self.assertEqual(self.calls[-1], ['systemctl', '--user', 'restart', 'nexus-recherche.service'])
        key = self.web.settings.read_text(encoding='utf-8')
        install(self.web, self.units, self.run_)
        self.assertEqual(self.web.settings.read_text(encoding='utf-8'), key)      # une réinstallation garde la configuration
        remove(self.web, self.units, self.run_)
        self.assertFalse(unit.exists() or self.web.available())

    def test_without_podman_nothing_is_written(self):
        with self.assertRaisesRegex(RechercheError, 'sudo apt install podman'):
            install(self.web, self.units, lambda argv: (127, ''))
        self.assertFalse(self.web.available())


if __name__ == '__main__':
    unittest.main()
