"""Interface graphique Tk de NEXUS.

Tout ce qui touche à Ollama tourne dans des fils d'exécution secondaires ;
les widgets ne sont manipulés que par le fil principal, via une file.
"""
from __future__ import annotations

import base64
from pathlib import Path
from queue import Empty, Queue
import re
import threading
import tkinter as tk
from tkinter import messagebox, ttk
from typing import Callable

from . import __version__
from .assistant import Assistant, ToolUse, Turn, machine_context
from .config import Settings
from .memory import Store
from .models import AUTO
from .ollama import OllamaClient, OllamaError, pick_model
from .parole import CONSENT_NOTE, is_consent, is_goodbye
from .telemetry import Sample, Telemetry, gib
from .tools import Env, Toolbox
from .watch import Watcher, load_rules_file

BG = '#0d1520'
PANEL = '#132030'
FIELD = '#1a2b3f'
LINE = '#24384f'
INK = '#e6eef7'
MUTED = '#8ea3b8'
ACCENT = '#6cc7f0'
OK = '#5fd39a'
WARN = '#f2b84b'
BAD = '#ff7b72'
FONT = 'DejaVu Sans'
SYSTEM_RESERVE_GIB = 2.5  # bureau XFCE, navigateur, couche d'écriture Live


class Gauge(tk.Frame):
    def __init__(self, master, label: str):
        super().__init__(master, bg=PANEL)
        top = tk.Frame(self, bg=PANEL)
        top.pack(fill='x')
        self.label = tk.Label(top, text=label, bg=PANEL, fg=MUTED, font=(FONT, 9))
        self.label.pack(side='left')
        self.value = tk.Label(top, text='—', bg=PANEL, fg=INK, font=(FONT, 9))
        self.value.pack(side='right')
        self.bar = tk.Canvas(self, height=6, bg=FIELD, highlightthickness=0)
        self.bar.pack(fill='x', pady=(3, 0))

    def set(self, text: str, fraction: float | None, colour: str = ACCENT) -> None:
        self.value.configure(text=text)
        self.bar.delete('all')
        if fraction is not None:
            width = max(1, self.bar.winfo_width())
            self.bar.create_rectangle(0, 0, width * max(0.0, min(1.0, fraction)), 6,
                                      fill=colour, width=0)


def level_colour(fraction: float | None, warn: float, bad: float) -> str:
    if fraction is None:
        return ACCENT
    return BAD if fraction >= bad else WARN if fraction >= warn else ACCENT


AUTO_LABEL = 'Automatique'      # dans la liste des modèles : NEXUS choisit lui-même


class NexusDesktop:
    def __init__(self, root: tk.Tk, settings: Settings):
        self.root, self.settings = root, settings
        self.events: Queue = Queue()
        self.client = settings.open_client()
        if getattr(self.client, 'engine', None) is not None:   # moteur colibrì tenu par NEXUS
            self.client.on_progress = lambda text: self.events.put(('status', text))
        self.store = Store(settings.db_path)
        self.chooser = settings.open_chooser(self.client)
        self.auto_model = ''      # le modèle que le choix automatique utilise pour dialoguer
        self.library = settings.open_library(self.client, lambda: self.chooser.pick('fond').name)
        self.agenda = settings.open_agenda()
        self.mailbox = settings.open_mailbox(self.client, self.chooser)
        self.technique = settings.open_technique(self.client)
        toolbox = Toolbox(Env(library=self.library, agenda=self.agenda, mailbox=self.mailbox,
                              maison=settings.open_maison(), technique=self.technique, **settings.open_extras()))
        self.assistant = Assistant(self.client, self.store, num_ctx=settings.num_ctx, toolbox=toolbox,
                                   souvenirs=settings.open_souvenirs(self.client), agenda=self.agenda,
                                   skills=settings.open_skills(toolbox), chooser=self.chooser)
        self.telemetry = Telemetry()
        self.watcher = Watcher(load_rules_file(settings.rules_path))
        self.sample: Sample | None = None
        self.models: dict[str, int] = {}
        self.connected = False
        self.conversation: int | None = None
        self.cancel = threading.Event()
        self.generating = False
        self.checking = False
        # Parler avec NEXUS : le micro n'est ouvert que le temps d'une question (nexus/parole.py).
        self.dialogue = settings.open_dialogue()
        self.voice_state = ''                 # '', 'ecoute', 'comprend' ou 'parle'
        self.voice_done, self.voice_cancel = threading.Event(), threading.Event()
        self.speaker = None                   # la voix de la réponse en cours
        self.question_ended = 0.0
        self.awaiting_act = False             # un geste proposé attend un clic
        self.installing_voice = False

        root.title(f'NEXUS {__version__}')
        root.geometry('1120x720')
        root.minsize(860, 560)
        root.configure(bg=BG)
        root.protocol('WM_DELETE_WINDOW', self.close)
        style = ttk.Style(root)
        style.theme_use('clam')
        style.configure('TCombobox', fieldbackground=FIELD, background=FIELD, foreground=INK,
                        arrowcolor=INK, bordercolor=LINE, lightcolor=FIELD, darkcolor=FIELD)
        style.map('TCombobox', fieldbackground=[('readonly', FIELD)], foreground=[('readonly', INK)])
        root.option_add('*TCombobox*Listbox.background', FIELD)
        root.option_add('*TCombobox*Listbox.foreground', INK)
        style.configure('Vertical.TScrollbar', background=LINE, troughcolor=PANEL, bordercolor=PANEL,
                        lightcolor=LINE, darkcolor=LINE, arrowcolor=MUTED, gripcount=0)
        style.map('Vertical.TScrollbar', background=[('active', MUTED)])

        self._build_sidebar()
        self._build_main()
        self._welcome()
        self.refresh_conversations()
        self.root.after(100, self._poll)
        self.root.after(200, self._tick)
        self.root.after(300, self.check_ollama)
        self._start_planner()

    # -- construction --------------------------------------------------------
    def _button(self, master, text, command, primary=False):
        return tk.Button(master, text=text, command=command, relief='flat', bd=0,
                         bg='#1f7fa8' if primary else LINE, fg=INK,
                         activebackground=ACCENT, activeforeground=BG,
                         font=(FONT, 10, 'bold' if primary else 'normal'),
                         padx=14, pady=6, cursor='hand2', highlightthickness=0)

    def _section(self, master, title):
        tk.Label(master, text=title.upper(), bg=PANEL, fg=MUTED,
                 font=(FONT, 8, 'bold')).pack(anchor='w', pady=(18, 6))

    def _build_sidebar(self):
        side = tk.Frame(self.root, bg=PANEL, width=270, padx=18, pady=16)
        side.pack(side='left', fill='y')
        side.pack_propagate(False)
        tk.Label(side, text='◉ NEXUS', bg=PANEL, fg=ACCENT, font=(FONT, 20, 'bold')).pack(anchor='w')
        tk.Label(side, text='IA locale · rien ne quitte la machine', bg=PANEL, fg=MUTED,
                 font=(FONT, 9)).pack(anchor='w')

        self._section(side, 'Machine')
        self.gauges = {}
        for key, label in (('cpu', 'Processeur'), ('mem', 'Mémoire'), ('disk', 'Espace'),
                           ('temp', 'Température'), ('battery', 'Batterie')):
            gauge = Gauge(side, label)
            self.gauges[key] = gauge
        for key in ('cpu', 'mem', 'disk'):
            self.gauges[key].pack(fill='x', pady=4)

        self._section(side, 'Alertes')
        self.alerts = tk.Label(side, text='Aucune alerte', bg=PANEL, fg=MUTED, justify='left',
                               anchor='w', wraplength=230, font=(FONT, 9))
        self.alerts.pack(fill='x')

        self._section(side, 'Assistant')
        # Serré, les libellés courts deux par deux : sur un écran de 800 points de haut, la liste des conversations
        # disparaissait sous les boutons.
        rows = tk.Frame(side, bg=PANEL)
        rows.pack(fill='x')
        for column in (0, 1):
            rows.columnconfigure(column, weight=1, uniform='boutons')
        for row, entries in enumerate(([('Ce que NEXUS sait de moi', self.open_memory)],
                                       [('Savoir-faire', self.open_skills), ('Agenda', self.open_agenda)],
                                       [('Atelier', self.open_atelier), ('Espace', self.open_espace)],
                                       [('Notices techniques', self.open_notices)],
                                       [('Activité de NEXUS', self.open_activity)],
                                       [('Tâches planifiées', self.open_tasks)],
                                       [('Notifications', self.open_notifications)])):
            for column, (text, command) in enumerate(entries):
                button = self._button(rows, text, command)
                button.configure(pady=3, padx=6, font=(FONT, 9))
                button.grid(row=row, column=column, columnspan=1 if len(entries) > 1 else 2, sticky='ew',
                            padx=(4 if column else 0, 0), pady=(0, 4))
        self.notes_button = button

        self._section(side, 'Conversations')
        buttons = tk.Frame(side, bg=PANEL)
        buttons.pack(side='bottom', fill='x', pady=(8, 0))
        self._button(buttons, 'Nouvelle', self.new_conversation).pack(side='left')
        self._button(buttons, 'Tout effacer', self.forget_all).pack(side='right')
        self.session_note = tk.Label(side, text='', bg=PANEL, fg=WARN, justify='left',
                                     wraplength=230, font=(FONT, 8))
        self.session_note.pack(side='bottom', fill='x', pady=(8, 0))
        self.history = tk.Listbox(side, bg=FIELD, fg=INK, selectbackground=LINE,
                                  selectforeground=INK, relief='flat', highlightthickness=0,
                                  activestyle='none', font=(FONT, 9), bd=0)
        self.history.pack(fill='both', expand=True)
        self.history.bind('<<ListboxSelect>>', self.open_conversation)
        self.history_ids: list[int] = []

    def _build_main(self):
        main = tk.Frame(self.root, bg=BG, padx=20, pady=16)
        main.pack(side='left', fill='both', expand=True)

        top = tk.Frame(main, bg=BG)
        top.pack(fill='x')
        tk.Label(top, text='Modèle', bg=BG, fg=MUTED, font=(FONT, 10)).pack(side='left')
        self.model = tk.StringVar()
        self.model_box = ttk.Combobox(top, textvariable=self.model, state='readonly', width=18)
        self.model_box.pack(side='left', padx=10)
        self.model_box.bind('<<ComboboxSelected>>', lambda e: self.model_changed())
        self.dot = tk.Label(top, text='●', bg=BG, fg=MUTED, font=(FONT, 12))
        self.dot.pack(side='left', padx=(8, 4))
        self.status = tk.Label(top, text='Recherche du moteur d\'IA…', bg=BG, fg=MUTED, font=(FONT, 10))
        self.status.pack(side='left')
        self.use_tools = tk.BooleanVar(value=self.settings.tools)
        tk.Checkbutton(top, text='Consulter la machine', variable=self.use_tools, bg=BG, fg=MUTED,
                       selectcolor=FIELD, activebackground=BG, activeforeground=INK,
                       highlightthickness=0, bd=0, font=(FONT, 9)).pack(side='right')
        # Coché : NEXUS ne répond qu'à partir des notices de travail, page à l'appui, ou dit qu'il ne trouve pas.
        self.tech_mode = tk.BooleanVar(value=False)
        tk.Checkbutton(top, text='Notices seulement', variable=self.tech_mode, bg=BG, fg=MUTED,
                       selectcolor=FIELD, activebackground=BG, activeforeground=INK,
                       highlightthickness=0, bd=0, font=(FONT, 9)).pack(side='right', padx=(0, 12))

        self.banner = tk.Label(main, text='', bg='#3a2a10', fg=WARN, justify='left', anchor='w',
                               padx=12, pady=8, font=(FONT, 9), wraplength=760)

        bottom = tk.Frame(main, bg=BG)
        bottom.pack(side='bottom', fill='x', pady=(12, 0))
        side = tk.Frame(bottom, bg=BG)  # placé avant le champ, sinon le champ prend toute la largeur
        side.pack(side='right', padx=(10, 0), fill='y')
        self.send_button = self._button(side, 'Envoyer', self.send, primary=True)
        self.send_button.pack(fill='x', ipady=6)
        self.voice_button = self._button(side, 'Parler', self.talk)
        self.voice_button.configure(width=13)      # la colonne garde sa largeur quand le bouton change de nom
        self.voice_button.pack(fill='x', pady=(6, 0), ipady=2)
        # Coché : NEXUS réécoute après chaque réponse, jusqu'à « merci, c'est tout » ou un silence.
        self.hands_free = tk.BooleanVar(value=False)
        tk.Checkbutton(side, text='Mains libres', variable=self.hands_free, bg=BG, fg=MUTED,
                       selectcolor=FIELD, activebackground=BG, activeforeground=INK,
                       highlightthickness=0, bd=0, font=(FONT, 9)).pack(pady=(4, 0))
        self.root.bind('<Escape>', lambda e: self.hush())
        box = tk.Frame(bottom, bg=FIELD, padx=10, pady=8)
        box.pack(side='left', fill='x', expand=True)
        self.entry = tk.Text(box, height=3, bg=FIELD, fg=INK, insertbackground=INK, relief='flat',
                             wrap='word', font=(FONT, 11), highlightthickness=0, bd=0)
        self.entry.pack(fill='x')
        self.entry.bind('<Return>', self._on_return)
        self.entry.focus_set()

        frame = tk.Frame(main, bg=PANEL)
        frame.pack(fill='both', expand=True, pady=(12, 0))
        self.chat_frame = frame
        scroll = ttk.Scrollbar(frame, orient='vertical')
        scroll.pack(side='right', fill='y')
        self.transcript = tk.Text(frame, bg=PANEL, fg=INK, relief='flat', wrap='word',
                                  padx=18, pady=14, font=(FONT, 11), state='disabled',
                                  highlightthickness=0, bd=0, yscrollcommand=scroll.set,
                                  spacing3=4, cursor='arrow')
        self.transcript.pack(fill='both', expand=True)
        scroll.configure(command=self.transcript.yview)
        self.transcript.tag_configure('who_user', foreground=ACCENT, font=(FONT, 9, 'bold'), spacing1=14)
        self.transcript.tag_configure('who_nexus', foreground=OK, font=(FONT, 9, 'bold'), spacing1=14)
        self.transcript.tag_configure('user', foreground=INK)
        self.transcript.tag_configure('nexus', foreground=INK)
        self.transcript.tag_configure('note', foreground=MUTED, font=(FONT, 9, 'italic'))
        self.transcript.tag_configure('tool', foreground=ACCENT, font=(FONT, 9))
        self.transcript.tag_configure('h1', foreground=ACCENT, font=(FONT, 13, 'bold'), spacing1=6, spacing3=4)
        self.transcript.tag_configure('h2', foreground=INK, font=(FONT, 11, 'bold'), spacing1=8, spacing3=2)
        self.transcript.tag_configure('bold', font=(FONT, 11, 'bold'))
        self.transcript.tag_configure('bullet', lmargin1=14, lmargin2=28)
        self.transcript.tag_configure('error', foreground=BAD)

    # -- transcript ------------------------------------------------------------
    def _write(self, text: str, tag: str) -> None:
        self.transcript.configure(state='normal')
        self.transcript.insert('end', text, tag)
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    def _message(self, role: str, text: str) -> None:
        who, tag = ('VOUS', 'user') if role == 'user' else ('NEXUS', 'nexus')
        self._write(f'{who}\n', 'who_' + tag)
        self._write(text + '\n', tag)

    def _clear(self) -> None:
        self.transcript.configure(state='normal')
        self.transcript.delete('1.0', 'end')
        self.transcript.configure(state='disabled')

    def _welcome(self) -> None:
        self._clear()
        self._write('NEXUS\n', 'who_nexus')
        self._write('Bonjour. Je tourne entièrement sur cet ordinateur : tes questions ne partent pas sur Internet, '
                    'sauf si tu me demandes d\'y chercher. Je peux expliquer, rédiger, calculer, retrouver ou convertir '
                    'tes fichiers, et examiner la machine quand quelque chose ne va pas. Ce que je fais sur tes fichiers '
                    'est noté dans « Activité de NEXUS » et peut être défait, sauf un nettoyage que tu as validé.\n', 'nexus')

    # -- Ollama -------------------------------------------------------------------
    def _set_status(self, text: str, colour: str = MUTED) -> None:
        self.status.configure(text=text)
        self.dot.configure(fg=colour)

    def check_ollama(self) -> None:
        if self.checking:
            return
        self.checking = True
        threading.Thread(name='nexus-check_worker', target=self._check_worker, daemon=True).start()

    def _check_worker(self) -> None:
        try:
            # Seulement les modèles qui dialoguent (pas le modèle de sens bge-m3).
            self.events.put(('models', {c.name: c.size for c in self.chooser.candidates()}))
        except OllamaError as exc:
            self.events.put(('offline', str(exc)))

    def model_changed(self) -> None:
        self._memory_banner()
        model = self.model.get()
        if model:
            self._set_status('NEXUS choisit son modèle…' if model == AUTO_LABEL
                             else f'Chargement de {model} en mémoire…', WARN)
            threading.Thread(name='nexus-load_worker', target=self._load_worker, args=(model,), daemon=True).start()

    def _ready_text(self) -> str:
        label = self.model.get()
        return f'Prêt · automatique ({self.auto_model})' if label == AUTO_LABEL and self.auto_model else f'Prêt · {label}'

    def _load_worker(self, label: str) -> None:
        try:
            model = label
            if label == AUTO_LABEL:
                choice = self.chooser.pick('dialogue')
                model = self.auto_model = choice.name
                self.events.put(('status', f'Chargement de {model} ({choice.reason})…'))
            self.assistant.load(model)
            ahead = getattr(self.client, 'reads_ahead_for', None)
            if ahead(model) if ahead is not None else getattr(self.client, 'reads_ahead', False):
                self.events.put(('status', f'{model} lit ses consignes (une fois par démarrage, quelques minutes)…'))
                try:
                    self.assistant.warm_up(model, use_tools=self.settings.tools)
                except OllamaError:
                    pass   # lecture d'avance interrompue (bouton Arrêter) : la question la refera
            self.events.put(('loaded', label))
        except OllamaError as exc:
            self.events.put(('load_failed', str(exc)))

    def _memory_banner(self) -> None:
        size = self.models.get(self.model.get(), 0)
        total = self.sample.mem_total_mib if self.sample else None
        message = ''
        if not self.connected:
            message = ''
        elif not self.models:
            message = ('Aucun modèle n\'est installé. Avec une connexion Internet, ouvrez un terminal '
                       'et tapez : ollama pull qwen3:1.7b')
        elif size and total and size / 2**30 + SYSTEM_RESERVE_GIB > total / 1024:
            message = (f'Ce modèle ({size / 2**30:.1f} Go) risque de ne pas tenir dans la mémoire de '
                       f'cette machine ({total / 1024:.1f} Go). Choisissez-en un plus petit si les '
                       'réponses échouent ou si tout ralentit.')
        if message:
            self.banner.configure(text=message)
            self.banner.pack(fill='x', pady=(12, 0), before=self.chat_frame)
        else:
            self.banner.pack_forget()

    # -- conversations -------------------------------------------------------------
    def refresh_conversations(self) -> None:
        rows = self.store.conversations()
        self.history.delete(0, 'end')
        self.history_ids = [row['id'] for row in rows]
        for row in rows:
            self.history.insert('end', ' ' + row['title'])
        if self.conversation in self.history_ids:
            index = self.history_ids.index(self.conversation)
            self.history.selection_set(index)

    def open_conversation(self, _event=None) -> None:
        selection = self.history.curselection()
        if self.generating or not selection:
            return
        self.conversation = self.history_ids[selection[0]]
        self._clear()
        for message in self.store.messages(self.conversation):
            self._message(message['role'], message['content'])

    def new_conversation(self) -> None:
        if self.generating:
            return
        self.conversation = None
        self.history.selection_clear(0, 'end')
        self._welcome()
        self.entry.focus_set()

    # -- tâches planifiées -------------------------------------------------------------
    def _start_planner(self) -> None:
        """Vérifie les tâches chaque minute, dans un fil qui ne référence pas la fenêtre."""
        from .planner import Runner
        self.planner_stop = threading.Event()
        self.planner = self.settings.open_planner()
        if self.planner is None:
            return
        self.autonomy = self.settings.open_autonomy(self.library, self.agenda, self.planner)
        self.assistant.toolbox.env.autonomy = self.autonomy
        from .journal import publisher
        backup = self.settings.open_backup()
        health = self.settings.open_health(engine=self.settings.engine_probe(self.client, self.chooser),
                                           planner=self.planner, mailbox=self.mailbox, backup=backup)
        self.publish = publisher(self.settings, client=self.client, chooser=self.chooser, library=self.library,
                                 agenda=self.agenda, autonomy=self.autonomy, souvenirs=self.assistant.souvenirs,
                                 mailbox=self.mailbox, health=health)
        self.runner = Runner(self.planner, toolbox=self.assistant.toolbox, skills=self.assistant.skills,
                             souvenirs=self.assistant.souvenirs, autonomy=self.autonomy, journal=self.publish,
                             mailbox=self.mailbox, backup=backup, health=health)
        runner, planner, stop, events = self.runner, self.planner, self.planner_stop, self.events

        def loop() -> None:
            while not stop.is_set():
                try:
                    before = planner.unread()
                    runner.tick()
                    fresh = planner.notifications(unread_only=True, limit=1)
                    events.put(('notes', fresh[0]['titre'] if planner.unread() > before and fresh else ''))
                except Exception:  # le planificateur ne doit jamais s'arrêter ni faire tomber l'interface
                    pass
                stop.wait(60)

        threading.Thread(target=loop, name='planificateur', daemon=True).start()

    def _update_notes_button(self) -> None:
        count = self.planner.unread() if getattr(self, 'planner', None) else 0
        self.notes_button.configure(text=f'Notifications ({count})' if count else 'Notifications',
                                    bg='#1f7fa8' if count else LINE)

    # -- notices techniques ---------------------------------------------------------
    def _offer_sheets(self, sheets: list[dict]) -> None:
        """Sous la réponse : un bouton par page ou planche à regarder."""
        line = tk.Frame(self.transcript, bg=PANEL)
        tk.Label(line, text='Voir :', bg=PANEL, fg=MUTED, font=(FONT, 9)).pack(side='left')
        for sheet in sheets[:4]:
            title = sheet['titre'] if len(sheet['titre']) <= 46 else sheet['titre'][:20] + '…' + sheet['titre'][-24:]
            tk.Button(line, text=title, relief='flat', bd=0, bg=LINE, fg=INK, font=(FONT, 9), padx=8,
                      highlightthickness=0, cursor='hand2',
                      command=lambda s=sheet: self.open_sheet(s['fichier'], s['page'], s.get('cadre'), s['titre'])
                      ).pack(side='left', padx=(8, 0))
        self.transcript.configure(state='normal')
        self.transcript.window_create('end', window=line)
        self.transcript.insert('end', '\n')
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    def open_sheet(self, path: str, page: int, box=None, title: str = '') -> None:
        """La page ou la planche en image, le repère encadré ; on bascule entre la vue entière et le zoom."""
        if self.technique is None:
            return
        window = tk.Toplevel(self.root, bg=BG, padx=12, pady=10)
        window.title(title or f'{path}, page {page}')
        window.geometry('1100x760')
        bar = tk.Frame(window, bg=BG)
        bar.pack(fill='x')
        info = tk.Label(bar, text=f'{path} — page {page}', bg=BG, fg=MUTED, font=(FONT, 9))
        info.pack(side='left')
        frame = tk.Frame(window, bg=PANEL)
        frame.pack(fill='both', expand=True, pady=(8, 0))
        scroll_y = ttk.Scrollbar(frame, orient='vertical')
        scroll_x = ttk.Scrollbar(frame, orient='horizontal')
        canvas = tk.Canvas(frame, bg='#ffffff', highlightthickness=0, xscrollcommand=scroll_x.set,
                           yscrollcommand=scroll_y.set)
        scroll_y.configure(command=canvas.yview)
        scroll_x.configure(command=canvas.xview)
        scroll_y.pack(side='right', fill='y')
        scroll_x.pack(side='bottom', fill='x')
        canvas.pack(fill='both', expand=True)
        canvas.bind('<ButtonPress-1>', lambda event: canvas.scan_mark(event.x, event.y))     # glisser pour déplacer
        canvas.bind('<B1-Motion>', lambda event: canvas.scan_dragto(event.x, event.y, gain=1))
        state = {'zoom': box is not None}

        def show(data, error: str = '') -> None:
            if not window.winfo_exists():
                return
            canvas.delete('all')
            if error:
                info.configure(text=error, fg=BAD)
                return
            image = tk.PhotoImage(data=base64.b64encode(data))
            canvas.image = image        # sans cette référence, Tk efface l'image
            canvas.create_image(0, 0, image=image, anchor='nw')
            canvas.configure(scrollregion=(0, 0, image.width(), image.height()))
            if box is not None and not state['zoom']:       # amener le repère dans la fenêtre
                canvas.xview_moveto(max(0.0, (box[0] + box[2]) / 2 - 0.35))
                canvas.yview_moveto(max(0.0, (box[1] + box[3]) / 2 - 0.35))
            info.configure(text=f'{path} — page {page}' + (' — autour du repère' if state['zoom'] else ''), fg=MUTED)

        def load() -> None:
            info.configure(text='Préparation de l\'image…', fg=MUTED)
            zoom = state['zoom']

            def work() -> None:
                try:
                    data = self.technique.render(path, page, tuple(box) if box else None, zoom=zoom)
                    self.events.put(('call', lambda: show(data)))
                except Exception as exc:
                    self.events.put(('call', lambda text=str(exc): show(None, f'Image impossible : {text}')))
            threading.Thread(name='nexus-planche', target=work, daemon=True).start()

        def toggle() -> None:
            state['zoom'] = not state['zoom']
            switch.configure(text='Voir la planche entière' if state['zoom'] else 'Zoom sur le repère')
            load()

        if box is not None:
            switch = self._button(bar, 'Voir la planche entière', toggle)
            switch.pack(side='right')
        load()

    def open_notices(self) -> None:
        """Les notices de travail : ce qui est indexé, mise à jour de l'index, recherche d'un repère."""
        if self.technique is None:
            folder = self.settings.technique_root
            if folder is None or not messagebox.askyesno(
                    'Notices techniques', f'Le dossier des notices n\'existe pas encore.\n\nCréer {folder} ?\n\n'
                    'Tu y déposeras ensuite tes notices et tes schémas (PDF, scans, photos).', parent=self.root):
                return
            folder.mkdir(parents=True, exist_ok=True)
            self.technique = self.settings.open_technique(self.client)
            if self.technique is None:
                return
            self.assistant.toolbox.env.technique = self.technique
        tech = self.technique
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Notices techniques')
        window.geometry('760x600')
        tk.Label(window, text='Notices techniques', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text=f'Dépose tes notices et tes schémas (PDF, scans, photos) dans {tech.root} puis '
                              'touche « Mettre à jour ». Coche « Notices seulement » au-dessus de la conversation : '
                              'NEXUS ne répond alors qu\'à partir d\'elles, page à l\'appui. Il retrouve et montre les '
                              'planches, mais ne lit pas le câblage à ta place.',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=720, justify='left').pack(anchor='w', pady=(2, 8))
        summary = tk.Label(window, text='', bg=BG, fg=INK, font=(FONT, 10), justify='left', wraplength=720)
        summary.pack(anchor='w')
        row = tk.Frame(window, bg=BG)
        row.pack(fill='x', pady=(10, 0))
        tk.Label(row, text='Repère', bg=BG, fg=MUTED, font=(FONT, 10)).pack(side='left')
        entry = tk.Entry(row, bg=FIELD, fg=INK, insertbackground=INK, relief='flat', font=(FONT, 11), width=18)
        entry.pack(side='left', padx=(8, 0), ipady=5)
        progress = tk.Label(window, text='', bg=BG, fg=ACCENT, font=(FONT, 9), wraplength=720, justify='left')
        progress.pack(anchor='w', pady=(6, 0))
        frame = tk.Frame(window, bg=PANEL)
        frame.pack(fill='both', expand=True, pady=(8, 0))
        scroll = ttk.Scrollbar(frame, orient='vertical')
        scroll.pack(side='right', fill='y')
        listing = tk.Listbox(frame, bg=PANEL, fg=INK, selectbackground=LINE, selectforeground=INK, relief='flat',
                             highlightthickness=0, activestyle='none', font=(FONT, 10), bd=0,
                             yscrollcommand=scroll.set)
        listing.pack(fill='both', expand=True, padx=10, pady=8)
        scroll.configure(command=listing.yview)
        rows: list = []          # ce que chaque ligne ouvre : (fichier, page, cadre, titre) ou None

        def alive() -> bool:
            return bool(window.winfo_exists())

        def overview() -> None:
            if not alive():
                return
            stats = tech.stats()
            summary.configure(text=(
                f"{stats['notices']} notice(s) · {stats['pages']} page(s) · {stats['planches']} planche(s) de schéma · "
                f"{stats['repères']} repère(s)"
                + ('' if stats['sens'] else '\nRecherche par mots seulement : le modèle de recherche par le sens '
                                            '(bge-m3) n\'est pas installé.')
                + ('' if stats['reconnaissance'] else '\nLes scans ne sont pas lus : tesseract n\'est pas installé.')))
            listing.delete(0, 'end')
            rows.clear()
            for doc in tech.notices():
                scanned = ' · scan' if doc['ocr'] else ''
                state = '' if doc['status'] == 'indexé' else f" · {doc['status']}"
                listing.insert('end', f"{doc['path']}   ({doc['pages']} p., {doc['planches']} planche(s), "
                                      f"{doc['repères']} repère(s){scanned}{state})")
                rows.append((doc['path'], 1, None, doc['path']) if doc['status'] == 'indexé' else None)
            if not rows:
                listing.insert('end', 'Aucune notice indexée pour l\'instant.')

        def find(_event=None) -> None:
            label = entry.get().strip()
            if not label:
                overview()
                return
            hits = tech.find_label(label, 40)
            listing.delete(0, 'end')
            rows.clear()
            progress.configure(text=f'{len(hits)} endroit(s) pour « {label} » — touche une ligne pour voir la planche.'
                               if hits else f'« {label} » ne figure dans aucune notice.')
            for hit in hits:
                listing.insert('end', hit.describe())
                rows.append((hit.path, hit.page, list(hit.box), f'{label} — {hit.path}, page {hit.page}'))

        def pick(_event=None) -> None:
            chosen = listing.curselection()
            if chosen and chosen[0] < len(rows) and rows[chosen[0]] is not None:
                self.open_sheet(*rows[chosen[0]])

        def update() -> None:
            button.configure(state='disabled')

            def say(text: str) -> None:
                self.events.put(('call', lambda: alive() and progress.configure(text=text.strip())))

            def work() -> None:
                try:
                    stats = tech.scan(progress=say)
                    text = (f"Terminé : {stats['nouveaux']} nouvelle(s), {stats['modifiés']} modifiée(s), "
                            f"{stats['retirés']} retirée(s)"
                            + (f", {stats['erreurs']} illisible(s)" if stats['erreurs'] else '') + '.')
                except Exception as exc:
                    text = f'Mise à jour interrompue : {exc}'

                def done() -> None:
                    if alive():
                        progress.configure(text=text)
                        button.configure(state='normal')
                        overview()
                self.events.put(('call', done))
            threading.Thread(name='nexus-notices', target=work, daemon=True).start()

        self._button(row, 'Chercher', find).pack(side='left', padx=(8, 0))
        self._button(row, 'Toutes les notices', lambda: (entry.delete(0, 'end'), progress.configure(text=''),
                                                         overview())).pack(side='left', padx=(8, 0))
        button = self._button(row, 'Mettre à jour', update, primary=True)
        button.pack(side='right')
        entry.bind('<Return>', find)
        listing.bind('<<ListboxSelect>>', pick)
        overview()
        entry.focus_set()

    def open_agenda(self) -> None:
        """Rendez-vous et choses à faire ; ajout par une phrase (« Dentiste demain à 14h »)."""
        if self.agenda is None:
            return
        from datetime import datetime
        from .agenda import quick_add
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Agenda')
        window.geometry('700x560')
        tk.Label(window, text='Agenda', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Ajoute par une phrase : « Dentiste demain à 14h », « acheter du pain », « raye le pain ». '
                              'Les rappels arrivent dans Notifications.',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=660, justify='left').pack(anchor='w', pady=(2, 8))
        row = tk.Frame(window, bg=BG)
        row.pack(fill='x')
        entry = tk.Entry(row, bg=FIELD, fg=INK, insertbackground=INK, relief='flat', font=(FONT, 11))
        entry.pack(side='left', fill='x', expand=True, ipady=6)
        message = tk.Label(window, text='', bg=BG, fg=ACCENT, font=(FONT, 9), wraplength=660, justify='left')
        message.pack(anchor='w', pady=(6, 0))
        frame = tk.Frame(window, bg=PANEL)
        frame.pack(fill='both', expand=True, pady=(8, 0))
        text = tk.Text(frame, bg=PANEL, fg=INK, relief='flat', wrap='word', padx=14, pady=10, font=(FONT, 10),
                       highlightthickness=0, bd=0)
        text.pack(fill='both', expand=True)

        def show() -> None:
            text.configure(state='normal')
            text.delete('1.0', 'end')
            text.insert('end', self.agenda.overview(datetime.now(), 30))
            text.configure(state='disabled')

        def add(_event=None) -> None:
            phrase = entry.get().strip()
            if phrase:
                message.configure(text=quick_add(self.agenda, phrase, datetime.now()).replace('**', ''))
                entry.delete(0, 'end')
                show()

        self._button(row, 'Ajouter', add).pack(side='left', padx=(8, 0))
        entry.bind('<Return>', add)
        show()
        entry.focus_set()

    def open_activity(self) -> None:
        """Ce que NEXUS a fait de lui-même ; chaque geste se défait d'un clic."""
        autonomy = getattr(self, 'autonomy', None)
        if autonomy is None:
            return
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Activité de NEXUS')
        window.geometry('760x560')
        tk.Label(window, text='Activité de NEXUS', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Ce que NEXUS a fait de lui-même, et ce qu\'il propose. Rien n\'est supprimé : tout se défait. '
                              'Niveaux d\'autonomie : nexus activite niveau.',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=720, justify='left').pack(anchor='w', pady=(2, 10))
        body = tk.Frame(window, bg=BG)
        body.pack(fill='both', expand=True)

        def refresh(message: str = '') -> None:
            for child in body.winfo_children():
                child.destroy()
            if message:
                tk.Label(body, text=message, bg=BG, fg=ACCENT, font=(FONT, 9), wraplength=720,
                         justify='left').pack(anchor='w', pady=(0, 8))
            acts = autonomy.acts(12)
            if not acts:
                tk.Label(body, text='Rien pour l\'instant.', bg=BG, fg=MUTED, font=(FONT, 10)).pack(anchor='w')
            for act in acts:
                row = tk.Frame(body, bg=PANEL, padx=10, pady=6)
                row.pack(fill='x', pady=(0, 6))
                faded = act['etat'] in ('annule', 'refuse', 'perime', 'echec')      # rien à décider
                state = {'propose': 'Proposition : ', 'annule': 'Annulé : ', 'refuse': 'Écarté : ',
                         'perime': 'Périmé : ', 'echec': 'Sans succès : '}.get(act['etat'], '')
                tk.Label(row, text=state + act['resume'], bg=PANEL, fg=MUTED if faded else INK, font=(FONT, 10),
                         wraplength=520, justify='left').pack(side='left', anchor='w')
                if act['etat'] == 'fait':
                    self._button(row, 'Annuler', lambda a=act['id']: refresh(autonomy.undo(a))).pack(side='right')
                elif act['etat'] == 'propose':
                    self._button(row, 'Non', lambda a=act['id']: (autonomy.dismiss(a), refresh('Écarté.'))).pack(side='right')
                    self._button(row, 'Oui', lambda a=act['id']: refresh(autonomy.confirm(a))).pack(side='right', padx=(0, 6))

        refresh()

    def open_notifications(self) -> None:
        if getattr(self, 'planner', None) is None:
            return
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Notifications')
        window.geometry('700x560')
        tk.Label(window, text='Notifications', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        frame = tk.Frame(window, bg=PANEL)
        frame.pack(fill='both', expand=True, pady=(10, 0))
        scroll = ttk.Scrollbar(frame, orient='vertical')
        scroll.pack(side='right', fill='y')
        text = tk.Text(frame, bg=PANEL, fg=INK, relief='flat', wrap='word', padx=14, pady=10, font=(FONT, 10),
                       highlightthickness=0, bd=0, yscrollcommand=scroll.set)
        text.pack(fill='both', expand=True)
        scroll.configure(command=text.yview)
        colours = {'critical': BAD, 'warning': WARN, 'info': ACCENT}
        for level, colour in colours.items():
            text.tag_configure(level, foreground=colour, font=(FONT, 11, 'bold'), spacing1=12)
        text.tag_configure('date', foreground=MUTED, font=(FONT, 8))
        notes = self.planner.notifications(limit=40)
        if not notes:
            text.insert('end', 'Aucune notification pour l\'instant.')
        for note in notes:
            text.insert('end', ('● ' if not note['lue'] else '') + note['titre'] + '\n',
                        note['niveau'] if note['niveau'] in colours else 'info')
            text.insert('end', note['creee'].replace('T', ' ') + '\n', 'date')
            body = re.sub(r'^#+\s*', '', note['texte'], flags=re.M)
            text.insert('end', body + '\n')
        text.configure(state='disabled')
        self.planner.mark_read()
        self._update_notes_button()

    def open_tasks(self) -> None:
        if getattr(self, 'planner', None) is None:
            return
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Tâches planifiées')
        window.geometry('720x640')
        tk.Label(window, text='Tâches planifiées', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Elles lisent et préviennent (Notifications). Elles tournent tant que NEXUS est '
                              'ouvert ; sur un serveur maison, en permanence. Pour en créer une, écris-la dans la '
                              'conversation : « Tous les vendredis, vérifie que la facture d\'eau est arrivée ».',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=660, justify='left').pack(anchor='w', pady=(2, 10))
        # La liste défile : avec les tâches sur mesure, elle dépasse vite la hauteur de la fenêtre.
        frame = tk.Frame(window, bg=BG)
        frame.pack(fill='both', expand=True)
        scroll = ttk.Scrollbar(frame, orient='vertical')
        scroll.pack(side='right', fill='y')
        canvas = tk.Canvas(frame, bg=BG, highlightthickness=0, yscrollcommand=scroll.set)
        canvas.pack(side='left', fill='both', expand=True)
        scroll.configure(command=canvas.yview)
        body = tk.Frame(canvas, bg=BG)
        inner = canvas.create_window((0, 0), window=body, anchor='nw')
        body.bind('<Configure>', lambda event: canvas.configure(scrollregion=canvas.bbox('all')))
        canvas.bind('<Configure>', lambda event: canvas.itemconfigure(inner, width=event.width))

        def wheel(event) -> None:
            canvas.yview_scroll(-1 if (event.num == 4 or getattr(event, 'delta', 0) > 0) else 1, 'units')

        for sequence in ('<MouseWheel>', '<Button-4>', '<Button-5>'):
            window.bind(sequence, wheel)

        def toggle(task) -> None:
            if not task['active'] and task['type'] == 'tempo' and not messagebox.askyesno(
                    'Veille Tempo', 'Chaque soir, NEXUS lira sur Internet la couleur Tempo du lendemain '
                    '(service communautaire api-couleur-tempo.fr). Aucune donnée personnelle n\'est envoyée.\n\n'
                    'Activer ?', parent=window):
                return
            self.planner.set_active(task['id'], not task['active'])
            refresh()

        def remove(task) -> None:
            if messagebox.askyesno('Supprimer la tâche', f"Supprimer « {task['nom']} » ?", parent=window):
                self.planner.delete(task['id'])
                refresh()

        def run_now(task, button) -> None:
            button.configure(text='En cours…', state='disabled')
            runner, events = self.runner, self.events

            def work() -> None:
                try:
                    result = runner.run_now(task['id'])
                except Exception as exc:
                    result = f'échec : {exc}'
                events.put(('notes', f"{task['nom']} : {result}"))

            threading.Thread(target=work, name='nexus-tache', daemon=True).start()
            window.after(1500, refresh)

        def refresh() -> None:
            for child in body.winfo_children():
                child.destroy()
            # Les tâches sur mesure d'abord : ce sont celles que la personne a demandées.
            for task in sorted(self.planner.tasks(), key=lambda t: (not t['id'].startswith('perso-'), t['id'])):
                box = tk.Frame(body, bg=PANEL, padx=10, pady=8)
                box.pack(fill='x', pady=3)
                state = 'active' if task['active'] else 'inactive'
                mine = ' · sur mesure' if task['id'].startswith('perso-') else ''
                tk.Label(box, text=f"{task['nom']}   ({state}{mine})", bg=PANEL, fg=INK if task['active'] else MUTED,
                         font=(FONT, 10, 'bold')).pack(anchor='w')
                detail = task['horaire'].describe()
                if task['derniere']:
                    detail += f" · dernière fois {task['derniere'].replace('T', ' ')} : {task['resultat'] or '—'}"
                tk.Label(box, text=detail, bg=PANEL, fg=MUTED, font=(FONT, 8), wraplength=640,
                         justify='left').pack(anchor='w')
                row = tk.Frame(box, bg=PANEL)
                row.pack(anchor='e')
                tk.Button(row, text='Désactiver' if task['active'] else 'Activer', relief='flat', bd=0,
                          bg=LINE if task['active'] else '#1f7fa8', fg=INK, padx=10, highlightthickness=0,
                          command=lambda t=task: toggle(t)).pack(side='left', padx=3)
                now_button = tk.Button(row, text='Lancer maintenant', relief='flat', bd=0, bg=LINE, fg=INK,
                                       padx=10, highlightthickness=0)
                now_button.configure(command=lambda t=task, b=now_button: run_now(t, b))
                now_button.pack(side='left', padx=3)
                if task['id'].startswith('perso-'):         # une tâche sur mesure : la seule sorte qui se supprime
                    tk.Button(row, text='Supprimer', relief='flat', bd=0, bg=LINE, fg=INK, padx=10, highlightthickness=0,
                              command=lambda t=task: remove(t)).pack(side='left', padx=3)

        refresh()

    def _mark_reply_start(self) -> None:
        self.transcript.mark_set('reply_start', 'end-1c')
        self.transcript.mark_gravity('reply_start', 'left')  # reste avant le texte qui arrive

    def _render_reply(self) -> None:
        """Remet en forme la réponse terminée : titres, gras, puces (Markdown simple)."""
        try:
            start = self.transcript.index('reply_start')
        except tk.TclError:
            return
        text = self.transcript.get(start, 'end-1c')
        if not re.search(r'^#{1,3} |\*\*|^\s*[-*] ', text, re.M):
            return
        self.transcript.configure(state='normal')
        self.transcript.delete(start, 'end-1c')
        for line in text.split('\n'):
            heading = re.match(r'^(#{1,3})\s+(.*)$', line)
            if heading:
                self.transcript.insert('end', heading.group(2).replace('**', '') + '\n',
                                       'h1' if len(heading.group(1)) == 1 else 'h2')
                continue
            bullet = re.match(r'^(\s*)[-*]\s+(.*)$', line)
            tags = ('nexus', 'bullet') if bullet else ('nexus',)
            if bullet:
                line = '• ' + bullet.group(2)
            for index, part in enumerate(re.split(r'\*\*', line)):
                if part:
                    self.transcript.insert('end', part, tags + (('bold',) if index % 2 else ()))
            self.transcript.insert('end', '\n', 'nexus')
        self.transcript.delete('end-2c', 'end-1c')  # pas de ligne vide en trop
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    # -- mémoire -----------------------------------------------------------------------
    def _propose_memory(self, souvenir_id: int, text: str) -> None:
        """« Retenir : … ? [Retenir] [Non] », directement dans la conversation."""
        souvenirs = self.assistant.souvenirs
        line = tk.Frame(self.transcript, bg=PANEL)
        label = tk.Label(line, text=f'Retenir « {text} » ?', bg=PANEL, fg=ACCENT, font=(FONT, 9),
                         wraplength=520, justify='left')
        label.pack(side='left')

        def answer(keep: bool) -> None:
            (souvenirs.confirm if keep else souvenirs.reject)(souvenir_id)
            for child in line.winfo_children()[1:]:
                child.destroy()
            label.configure(text=('Retenu : « ' if keep else 'Non retenu : « ') + text + ' »', fg=MUTED)

        for caption, keep in (('Retenir', True), ('Non', False)):
            tk.Button(line, text=caption, command=lambda k=keep: answer(k), relief='flat', bd=0,
                      bg=LINE, fg=INK, font=(FONT, 9), padx=8, highlightthickness=0,
                      cursor='hand2').pack(side='left', padx=(8, 0))
        self.transcript.configure(state='normal')
        self.transcript.window_create('end', window=line)
        self.transcript.insert('end', '\n')
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    # -- l'atelier : PDF, fichiers texte, nettoyage (nexus/atelier.py) -----------------------
    def _line(self, line: tk.Frame) -> None:
        self.transcript.configure(state='normal')
        self.transcript.window_create('end', window=line)
        self.transcript.insert('end', '\n')
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    def _offer_act(self, act_id: int) -> None:
        """Sous une proposition de NEXUS : « Oui » le fait, « Non » l'écarte. Rien ne se fait sans le clic."""
        autonomy = getattr(self, 'autonomy', None)
        if autonomy is None:
            return
        line = tk.Frame(self.transcript, bg=PANEL)
        label = tk.Label(line, text='Je le fais ?', bg=PANEL, fg=ACCENT, font=(FONT, 9), wraplength=620, justify='left')
        label.pack(side='left')

        def done(text: str, files: list[str]) -> None:
            if not label.winfo_exists():
                return
            label.configure(text=text, fg=MUTED)
            if files:
                self._offer_files(files)

        def answer(yes: bool) -> None:
            self.awaiting_act = False
            for child in line.winfo_children()[1:]:
                child.destroy()
            if not yes:
                autonomy.dismiss(act_id)
                label.configure(text='Écarté : rien n\'a été fait.', fg=MUTED)
                return
            label.configure(text='En cours…', fg=MUTED)

            def work() -> None:           # un gros PDF ou un nettoyage prend du temps : pas dans le fil de l'écran
                try:
                    text = autonomy.confirm(act_id)
                    act = autonomy.get(act_id) or {}
                    atelier = getattr(autonomy, 'atelier', None)
                    files = atelier.created(act.get('detail', {})) if atelier and act.get('etat') == 'fait' else []
                except Exception as exc:   # noqa: BLE001 : l'écran doit toujours recevoir une réponse
                    text, files = f'Impossible : {exc}', []
                self.events.put(('call', lambda: done(text, files)))
            threading.Thread(target=work, daemon=True).start()

        for caption, yes in (('Oui', True), ('Non', False)):
            tk.Button(line, text=caption, command=lambda y=yes: answer(y), relief='flat', bd=0,
                      bg='#1f7fa8' if yes else LINE, fg=INK, font=(FONT, 9, 'bold' if yes else 'normal'), padx=10,
                      highlightthickness=0, cursor='hand2').pack(side='left', padx=(8, 0))
        self._line(line)

    def _offer_files(self, files: list[str], undo: int | None = None) -> None:
        """Sous la réponse : ouvrir le fichier que NEXUS vient de créer (éditeur de texte, lecteur PDF), et
        défaire le geste d'un clic."""
        autonomy = getattr(self, 'autonomy', None)
        atelier = getattr(autonomy, 'atelier', None)
        espace = getattr(autonomy, 'espace', None)
        if atelier is None and espace is None:
            return
        line = tk.Frame(self.transcript, bg=PANEL)
        if undo is not None:
            def cancel() -> None:
                text = autonomy.undo(undo)
                for child in line.winfo_children():
                    child.destroy()
                tk.Label(line, text=text, bg=PANEL, fg=MUTED, font=(FONT, 9), wraplength=640, justify='left').pack(side='left')
            tk.Button(line, text='Annuler', relief='flat', bd=0, bg=LINE, fg=INK, font=(FONT, 9), padx=8,
                      highlightthickness=0, cursor='hand2', command=cancel).pack(side='right', padx=(16, 0))
        if files:
            tk.Label(line, text='Ouvrir :', bg=PANEL, fg=MUTED, font=(FONT, 9)).pack(side='left')

        def in_space(path: str) -> bool:
            return espace is not None and espace.root in Path(path).resolve().parents

        def open_it(path: str) -> None:
            try:
                espace.open_file(path) if in_space(path) else atelier.open_file(path)
            except Exception as exc:     # noqa: BLE001 : AtelierError, ou l'éditeur qui ne démarre pas
                messagebox.showinfo('Atelier', str(exc)[:1].upper() + str(exc)[1:], parent=self.root)

        for path in files[:3]:
            name = (Path(path).resolve().relative_to(espace.root).as_posix() if in_space(path)
                    else atelier.shown(path) if atelier is not None else Path(path).name)
            title = name if len(name) <= 52 else name[:22] + '…' + name[-28:]
            tk.Button(line, text=title, relief='flat', bd=0, bg=LINE, fg=INK, font=(FONT, 9), padx=8,
                      highlightthickness=0, cursor='hand2', command=lambda p=path: open_it(p)
                      ).pack(side='left', padx=(8, 0))
        self._line(line)

    def open_espace(self) -> None:
        """L'espace de travail de NEXUS : ses fichiers, leurs versions passées, et comment lui demander d'y travailler."""
        from .espace import EXAMPLES, WorkspaceError
        autonomy = getattr(self, 'autonomy', None)
        espace = getattr(autonomy, 'espace', None)
        sandbox = getattr(autonomy, 'bac', None)
        if espace is None:
            messagebox.showinfo('Espace', 'Pas d\'espace de travail ici : il lui faut un dossier hors de tes documents '
                                          '(variable NEXUS_ESPACE).', parent=self.root)
            return
        window = tk.Toplevel(self.root, bg=BG, padx=16, pady=12)
        window.title('Espace de travail')
        window.geometry('820x640')
        tk.Label(window, text='Espace de travail', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Un dossier à NEXUS, où il crée, modifie et supprime des fichiers texte librement, autant de fois '
                              'qu\'il faut. Il ne peut pas en sortir. « Tester » essaie un programme dans un bac à sable (sans réseau, sans '
                              'tes fichiers) et le fait corriger ; « Lancer » l\'y ouvre à l\'écran. Chaque version remplacée ou supprimée '
                              'est gardée trente jours : tout se restaure.',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=760, justify='left').pack(anchor='w', pady=(2, 8))
        status = tk.Label(window, text=f'Dossier : {espace.root}', bg=BG, fg=MUTED, font=(FONT, 9), wraplength=760, justify='left')
        tools = tk.Frame(window, bg=BG)
        tools.pack(fill='x', pady=(0, 8))
        holder = tk.Frame(window, bg=BG)
        holder.pack(fill='both', expand=True)
        canvas = tk.Canvas(holder, bg=BG, highlightthickness=0)
        bar = ttk.Scrollbar(holder, orient='vertical', command=canvas.yview)
        body = tk.Frame(canvas, bg=BG)
        inner = canvas.create_window((0, 0), window=body, anchor='nw')
        canvas.configure(yscrollcommand=bar.set)
        body.bind('<Configure>', lambda _e: canvas.configure(scrollregion=canvas.bbox('all')))
        canvas.bind('<Configure>', lambda event: canvas.itemconfigure(inner, width=event.width))
        canvas.pack(side='left', fill='both', expand=True)
        bar.pack(side='right', fill='y')
        status.pack(anchor='w', pady=(8, 0))

        def say(text: str) -> None:
            status.configure(text=text[:1].upper() + text[1:])

        def attempt(action: Callable[[], str]) -> None:
            try:
                say(action())
            except (WorkspaceError, OSError) as exc:
                say(str(exc))
            fill()

        def ask(phrase: str) -> None:
            if self.generating:
                say('NEXUS répond déjà : attends la fin de sa réponse.')
                return
            window.destroy()
            self.entry.delete('1.0', 'end')
            self.entry.insert('1.0', phrase)
            self.entry.focus_set()

        def delete(name: str) -> None:
            if messagebox.askyesno('Espace', f'Supprimer « {name} » ? Il reste trente jours dans l\'historique.', parent=window):
                attempt(lambda: espace.delete(name))

        def launch(name: str) -> None:
            """À l'écran, dans le bac à sable (sans réseau, sur une copie) ; une page s'ouvre dans le navigateur."""
            from .bac import SandboxError
            try:
                if autonomy.levels().get('lancer') == 'jamais':
                    say('Le lancement est désactivé (« lancer » réglé sur « jamais » dans Activité).')
                elif name.lower().endswith(('.html', '.htm')):
                    say(espace.open_page(name))
                elif sandbox is None:
                    say('Pas de bac à sable ici : je ne lance rien sans lui.')
                else:
                    status.configure(text=sandbox.launch(espace.root, name))     # tel quel : il commence par un nom de fichier
                    autonomy.record_run(name, source='bouton Lancer')
            except SandboxError as exc:
                status.configure(text=f'{exc} — « Tester » le fait corriger par NEXUS.' if 'plante' in str(exc) else str(exc))
            except (WorkspaceError, OSError) as exc:
                say(str(exc))

        def fill() -> None:
            for child in body.winfo_children():
                child.destroy()
            files = espace.files()
            if not files:
                tk.Label(body, text='L\'espace est vide. Demande par exemple :', bg=BG, fg=MUTED, font=(FONT, 10)).pack(anchor='w')
            for item in files:
                name = item['nom']
                box = tk.Frame(body, bg=PANEL, padx=10, pady=6)
                box.pack(fill='x', pady=(0, 6))
                past = len(espace.versions(name))
                # Les boutons d'abord : ils gardent leur place quand le nom est long.
                self._button(box, 'Supprimer', lambda n=name: delete(n)).pack(side='right')
                if past:
                    self._button(box, 'Version précédente', lambda n=name: attempt(lambda: espace.restore(n))).pack(side='right', padx=(0, 6))
                self._button(box, 'Ouvrir', lambda n=name: attempt(lambda: espace.open_file(n))).pack(side='right', padx=(0, 6))
                if name.lower().endswith(('.py', '.html', '.htm')):
                    if name.lower().endswith('.py'):
                        self._button(box, 'Tester', lambda n=name: ask(f'Teste {n}')).pack(side='right', padx=(0, 6))
                    self._button(box, 'Lancer', lambda n=name: launch(n)).pack(side='right', padx=(0, 6))
                text = tk.Frame(box, bg=PANEL)
                text.pack(side='left', fill='x', expand=True)
                tk.Label(text, text=name, bg=PANEL, fg=INK, font=(FONT, 10, 'bold'), anchor='w').pack(fill='x')
                tk.Label(text, text=f"{item['octets']} octets · {item['modifie'].replace('T', ' ')}"
                                    + (f' · {past} version' + ('s' if past > 1 else '') + ' gardée' + ('s' if past > 1 else '') if past else ''),
                         bg=PANEL, fg=MUTED, font=(FONT, 9), anchor='w').pack(fill='x')
            row = tk.Frame(body, bg=BG)
            row.pack(fill='x', pady=(6, 0))
            for index, phrase in enumerate(example.strip('« »') for example in EXAMPLES[:4]):
                tk.Button(row, text=phrase, relief='flat', bd=0, bg=LINE, fg=INK, font=(FONT, 9), padx=8, highlightthickness=0,
                          cursor='hand2', anchor='w', command=lambda p=phrase: ask(p)).grid(row=index // 2, column=index % 2,
                                                                                         sticky='w', padx=(0, 6), pady=(0, 4))

        self._button(tools, 'Ouvrir le dossier', lambda: attempt(espace.open_folder)).pack(side='left')
        self._button(tools, 'Actualiser', fill).pack(side='left', padx=(6, 0))
        fill()

    def open_atelier(self) -> None:
        """Les logiciels libres que NEXUS utilise : présents ou non, ce qu'il en fait, comment le lui demander."""
        atelier = getattr(getattr(self, 'autonomy', None), 'atelier', None)
        if atelier is None:
            messagebox.showinfo('Atelier', 'L\'atelier travaille dans le dossier de documents, introuvable ici : '
                                f'{self.settings.library_root}', parent=self.root)
            return
        window = tk.Toplevel(self.root, bg=BG, padx=16, pady=12)
        window.title('Atelier')
        window.geometry('820x740')
        tk.Label(window, text='Atelier', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Des logiciels libres que NEXUS utilise par des gestes fermés. Un PDF ou un texte créé est '
                              'toujours un nouveau fichier : tes originaux ne sont jamais modifiés. Pour un PDF mis en '
                              'page, NEXUS écrit le contenu et un gabarit fait la page. Le nettoyage '
                              'supprime pour de bon : NEXUS montre d\'abord ce qui partirait et attend ton « Oui ».',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=720, justify='left').pack(anchor='w', pady=(2, 10))
        status = tk.Label(window, text=f'Dossier de travail : {atelier.root}', bg=BG, fg=MUTED, font=(FONT, 9),
                          wraplength=720, justify='left')
        status.pack(side='bottom', anchor='w', pady=(8, 0))
        # Une quinzaine de logiciels : la liste défile.
        canvas = tk.Canvas(window, bg=BG, highlightthickness=0)
        bar = ttk.Scrollbar(window, orient='vertical', command=canvas.yview)
        bar.pack(side='right', fill='y')
        canvas.pack(side='left', fill='both', expand=True)
        body = tk.Frame(canvas, bg=BG)
        inside = canvas.create_window((0, 0), window=body, anchor='nw')
        canvas.configure(yscrollcommand=bar.set)
        body.bind('<Configure>', lambda _event: canvas.configure(scrollregion=canvas.bbox('all')))
        canvas.bind('<Configure>', lambda event: canvas.itemconfigure(inside, width=event.width - 6))
        for wheel, step in (('<Button-4>', -3), ('<Button-5>', 3)):
            window.bind(wheel, lambda _event, s=step: canvas.yview_scroll(s, 'units'))
        env = self.assistant.toolbox.env if self.assistant.toolbox is not None else None
        examples = {
            'PdfCraft': ['Fusionne facture-edf.pdf et facture-eau.pdf', 'Extrais les pages 3 à 7 de bail.pdf',
                         'Enlève la dernière page de contrat.pdf', 'Le scan impots.pdf est à l\'envers',
                         'Découpe dossier.pdf en morceaux de 10 pages'],
            'Typst': ['Mets en page courses.txt en liste orange', 'Fais-moi une lettre de résiliation pour ma salle de '
                      'sport en PDF', 'Prépare une affiche pour le vide-grenier du 14 juin',
                      'Fais un planning des repas de la semaine en PDF, en vert'],
            'BleachBit': ['Nettoie l\'ordinateur', 'Vide la corbeille', 'Vide le cache'],
            'Éditeur de texte': ['Crée un fichier texte courses.txt avec : lait, pain', 'Ajoute à courses.txt : beurre',
                                 'Rédige une lettre de résiliation pour ma salle de sport dans un fichier',
                                 'Ouvre courses.txt'],
            'Encyclopédie': ['Quelle est la hauteur du mont Blanc ?', 'Qui a découvert la pénicilline ?'],
            'Recherche sur Internet': ['Cherche sur internet le prix du timbre vert'],
            'Qalculate!': ['17 % de 2480', '72 °F en °C', 'Combien font 12 fois 34 ?', '3 m³ en litres'],
            'FFmpeg': ['Convertis film.avi en mp4', 'Extrais le son de film.mp4', 'Coupe film.mp4 de 1:10 à 2:30',
                       'Allège film.mp4 pour l\'envoyer par mail'],
            'ImageMagick': ['Convertis photo.heic en jpg', 'Redimensionne les photos du dossier Vacances à 1200 pixels',
                            'Allège photo.jpg', 'Fais un PDF avec les photos du dossier Recettes'],
            'ExifTool': ['Où a été prise photo.jpg ?', 'Enlève la localisation de photo.jpg'],
            'LibreOffice': ['Convertis lettre.docx en pdf', 'Convertis budget.csv en xlsx'],
            'Ghostscript': ['Allège bail.pdf'],
            'OCRmyPDF': ['Rends scan.pdf cherchable'],
            'Czkawka': ['Trouve les doublons', 'Montre les photos qui se ressemblent'],
            'OpenSCAD': ['Fais-moi une plaque en 3D de 60 x 40 x 5 mm avec deux trous de 4 mm',
                         'Crée une boîte en 3D de 80 x 60 x 40 mm avec un couvercle'],
            'UDisks': ['Mes disques vont bien ?'],
        }

        def catalogue() -> list[dict]:
            tools = atelier.tools()
            if env is not None and env.encyclopedie is not None:
                tools.insert(4, {'nom': 'Encyclopédie', 'present': env.encyclopedie.available(), 'installer': 'nexus encyclopedie installer',
                                 'sert': 'répondre aux questions de culture générale avec Wikipédia, sans Internet'})
            if env is not None and env.web is not None:
                tools.insert(5, {'nom': 'Recherche sur Internet', 'present': env.web.available(), 'installer': 'nexus internet installer',
                                 'sert': 'chercher sur Internet, seulement quand tu le demandes'})
            return tools

        def ask(phrase: str) -> None:
            if self.generating:
                status.configure(text='NEXUS répond déjà : attends la fin de sa réponse.')
                return
            window.destroy()
            self.entry.delete('1.0', 'end')
            self.entry.insert('1.0', phrase)
            self.entry.focus_set()

        def install(name: str) -> None:
            status.configure(text=f'Téléchargement de {name}…')

            def work() -> None:
                try:
                    done = (atelier.install_pdfcraft() if name == 'PdfCraft' else atelier.install_typst() if name == 'Typst' else
                            env.encyclopedie.install('essentiel', lambda text: None))
                    text = f'{name} installé : {done}'
                except Exception as exc:   # noqa: BLE001 : réseau coupé, empreinte différente, disque plein
                    text = f'{name} non installé : {exc}'
                self.events.put(('call', lambda: window.winfo_exists() and (status.configure(text=text), fill())))
            threading.Thread(target=work, daemon=True).start()

        def sender() -> None:
            try:
                status.configure(text=atelier.edit_sender() + ' (une ligne par ligne d\'adresse ; enregistre, puis '
                                      'redemande la lettre).')
            except Exception as exc:       # noqa: BLE001 : pas d'éditeur, pas d'écran
                status.configure(text=str(exc)[:1].upper() + str(exc)[1:])

        def fill() -> None:
            for child in body.winfo_children():
                child.destroy()
            for tool in catalogue():
                box = tk.Frame(body, bg=PANEL, padx=10, pady=8)
                box.pack(fill='x', pady=(0, 8))
                head = tk.Frame(box, bg=PANEL)
                head.pack(fill='x')
                tk.Label(head, text=tool['nom'], bg=PANEL, fg=INK, font=(FONT, 11, 'bold')).pack(side='left')
                tk.Label(head, text='présent' if tool['present'] else 'absent', bg=PANEL,
                         fg=OK if tool['present'] else WARN, font=(FONT, 9)).pack(side='left', padx=(10, 0))
                if not tool['present'] and tool['nom'] in ('PdfCraft', 'Typst', 'Encyclopédie'):
                    self._button(head, 'Installer', lambda n=tool['nom']: install(n)).pack(side='right')
                elif tool['nom'] == 'Typst':
                    self._button(head, 'Mes coordonnées (lettres)', sender).pack(side='right')
                elif not tool['present']:
                    tk.Label(head, text=tool['installer'], bg=PANEL, fg=MUTED, font=(FONT, 9)).pack(side='right')
                tk.Label(box, text=tool['sert'][:1].upper() + tool['sert'][1:] + '.', bg=PANEL, fg=MUTED, font=(FONT, 9),
                         wraplength=700, justify='left').pack(anchor='w', pady=(2, 4))
                row = tk.Frame(box, bg=PANEL)
                row.pack(fill='x')
                for index, phrase in enumerate(examples.get(tool['nom'], [])[:4]):     # deux par ligne : rien n'est coupé
                    tk.Button(row, text=phrase if len(phrase) <= 52 else phrase[:50] + '…', relief='flat', bd=0, bg=LINE,
                              fg=INK, font=(FONT, 9), padx=8, highlightthickness=0, cursor='hand2', anchor='w',
                              command=lambda p=phrase: ask(p)).grid(row=index // 2, column=index % 2, sticky='w',
                                                                    padx=(0, 6), pady=(0, 4))
        fill()

    def _propose_skill(self, skill_id: str) -> None:
        book = self.assistant.skills
        line = tk.Frame(self.transcript, bg=PANEL)
        label = tk.Label(line, text='Activer ce savoir-faire ?', bg=PANEL, fg=ACCENT, font=(FONT, 9))
        label.pack(side='left')

        def answer(keep: bool) -> None:
            (book.confirm if keep else book.delete)(skill_id)
            for child in line.winfo_children()[1:]:
                child.destroy()
            label.configure(text='Savoir-faire activé.' if keep else 'Savoir-faire supprimé.', fg=MUTED)

        for caption, keep in (('Activer', True), ('Supprimer', False)):
            tk.Button(line, text=caption, command=lambda k=keep: answer(k), relief='flat', bd=0, bg=LINE,
                      fg=INK, font=(FONT, 9), padx=8, highlightthickness=0).pack(side='left', padx=(8, 0))
        self.transcript.configure(state='normal')
        self.transcript.window_create('end', window=line)
        self.transcript.insert('end', '\n')
        self.transcript.configure(state='disabled')
        self.transcript.see('end')

    def open_skills(self) -> None:
        """Fenêtre « Savoir-faire » : recettes lisibles, Lancer / Activer / Supprimer."""
        book, toolbox = self.assistant.skills, self.assistant.toolbox
        labels = {name: toolbox.label(name) for name in toolbox.tools}
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Savoir-faire')
        window.geometry('680x560')
        tk.Label(window, text='Savoir-faire', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Des recettes en plusieurs étapes, en lecture seule. Pour en créer une : pose ta '
                              'question, puis dis « enregistre ça comme savoir-faire ».',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=640, justify='left').pack(anchor='w', pady=(2, 10))
        body = tk.Frame(window, bg=BG)
        body.pack(fill='both', expand=True)

        def launch(skill) -> None:
            window.destroy()
            self.entry.delete('1.0', 'end')
            self.entry.insert('1.0', f'Lance le savoir-faire {skill.nom}')
            self.send()

        def refresh() -> None:
            for child in body.winfo_children():
                child.destroy()
            for skill in book.all():
                box = tk.Frame(body, bg=PANEL, padx=10, pady=8)
                box.pack(fill='x', pady=3)
                state = {'integre': 'intégré', 'utilisateur': 'créé par toi'}[skill.origine]
                if skill.statut != 'valide':
                    state += ' · à activer'
                tk.Label(box, text=f'{skill.nom}   ({state})', bg=PANEL, fg=INK,
                         font=(FONT, 10, 'bold')).pack(anchor='w')
                tk.Label(box, text=skill.recipe(labels).split('\n', 1)[1], bg=PANEL, fg=MUTED, font=(FONT, 8),
                         justify='left', wraplength=620).pack(anchor='w')
                row = tk.Frame(box, bg=PANEL)
                row.pack(anchor='e')
                if skill.statut == 'valide':
                    tk.Button(row, text='Lancer', relief='flat', bd=0, bg='#1f7fa8', fg=INK, padx=10,
                              highlightthickness=0, command=lambda s=skill: launch(s)).pack(side='left', padx=3)
                else:
                    tk.Button(row, text='Activer', relief='flat', bd=0, bg=LINE, fg=INK, padx=10, highlightthickness=0,
                              command=lambda s=skill: (book.confirm(s.id), refresh())).pack(side='left', padx=3)
                if skill.origine == 'utilisateur':
                    tk.Button(row, text='Supprimer', relief='flat', bd=0, bg=LINE, fg=INK, padx=10,
                              highlightthickness=0,
                              command=lambda s=skill: (book.delete(s.id), refresh())).pack(side='left', padx=3)

        refresh()

    def open_memory(self) -> None:
        """Fenêtre « Ce que NEXUS sait de moi » : tout se lit et s'efface."""
        from .souvenirs import CATEGORIES
        souvenirs = self.assistant.souvenirs
        if souvenirs is None:
            messagebox.showinfo('Mémoire', 'La mémoire est désactivée (NEXUS_MEMOIRE=0).', parent=self.root)
            return
        window = tk.Toplevel(self.root, bg=BG, padx=18, pady=16)
        window.title('Ce que NEXUS sait de moi')
        window.geometry('620x460')
        tk.Label(window, text='Ce que NEXUS sait de moi', bg=BG, fg=ACCENT, font=(FONT, 14, 'bold')).pack(anchor='w')
        tk.Label(window, text='Dis « retiens que … » ou « oublie que … » dans la conversation. '
                              'Seul ce que tu dis ou valides est retenu.',
                 bg=BG, fg=MUTED, font=(FONT, 9), wraplength=580, justify='left').pack(anchor='w', pady=(2, 10))
        body = tk.Frame(window, bg=BG)
        body.pack(fill='both', expand=True)

        def refresh() -> None:
            for child in body.winfo_children():
                child.destroy()
            rows = souvenirs.list(None)
            if not rows:
                tk.Label(body, text='Rien pour l\'instant.', bg=BG, fg=MUTED, font=(FONT, 10)).pack(anchor='w')
            for row in rows:
                line = tk.Frame(body, bg=PANEL, padx=10, pady=6)
                line.pack(fill='x', pady=2)
                state = '' if row['statut'] == 'valide' else '  (proposé)'
                tk.Label(line, text=f"{CATEGORIES[row['categorie']]}{state}", bg=PANEL, fg=MUTED,
                         font=(FONT, 8)).pack(anchor='w')
                tk.Label(line, text=row['texte'], bg=PANEL, fg=INK, font=(FONT, 10), wraplength=440,
                         justify='left').pack(side='left', anchor='w')
                tk.Button(line, text='Effacer', relief='flat', bd=0, bg=LINE, fg=INK, padx=8,
                          highlightthickness=0, command=lambda i=row['id']: (souvenirs.delete(i), refresh())
                          ).pack(side='right')
                if row['statut'] == 'propose':
                    tk.Button(line, text='Retenir', relief='flat', bd=0, bg=LINE, fg=INK, padx=8,
                              highlightthickness=0, command=lambda i=row['id']: (souvenirs.confirm(i), refresh())
                              ).pack(side='right', padx=4)

        def forget_everything() -> None:
            if messagebox.askyesno('Tout oublier', 'Effacer définitivement toute la mémoire de NEXUS ?',
                                   parent=window):
                souvenirs.forget_all()
                refresh()

        self._button(window, 'Tout oublier', forget_everything).pack(anchor='e', pady=(10, 0))
        refresh()

    def forget_all(self) -> None:
        if self.generating:
            return
        if not messagebox.askyesno('Tout effacer', 'Effacer définitivement toutes les conversations ?',
                                   parent=self.root):
            return
        self.store.delete_all()
        self.new_conversation()
        self.refresh_conversations()

    # -- dialogue -------------------------------------------------------------------
    def _on_return(self, event):
        if event.state & 0x0001:  # Maj enfoncée : saut de ligne normal
            return None
        self.send()
        return 'break'

    def send(self) -> None:
        if self.generating:
            self.cancel.set()
            self.client.abort()  # coupe aussi l'attente du premier mot
            self.send_button.configure(text='Arrêt…')
            return
        question = self.entry.get('1.0', 'end').strip()
        if not question or not self._ready_to_ask():
            return
        self.hush()                 # une question tapée coupe la voix et le micro
        self.entry.delete('1.0', 'end')
        self._ask(question)

    def _ready_to_ask(self) -> bool:
        if self.connected and self.model.get():
            return True
        self._write(f'{self.client.name} ou le modèle n\'est pas encore prêt. Patientez quelques secondes.\n', 'error')
        return False

    def _ask(self, question: str, speaker=None) -> None:
        """Pose une question, tapée ou dite. `speaker` : la voix qui lira la réponse au fur et à mesure."""
        model = self.model.get()
        shown = (self.auto_model or 'NEXUS') if model == AUTO_LABEL else model
        if self.conversation is None:
            self.conversation = self.store.new_conversation()
        self.awaiting_act = False
        self._message('user', question)
        self._write('NEXUS\n', 'who_nexus')
        self._mark_reply_start()
        self.generating = True
        self.cancel.clear()
        self.send_button.configure(text='Arrêter')
        self._set_status(f'{shown} réfléchit…', WARN)
        model = AUTO if model == AUTO_LABEL else model
        context = machine_context(self.sample, self.watcher.active())
        threading.Thread(name='nexus-reply_worker', target=self._reply_worker,
                         args=(self.conversation, model, question, context, self.use_tools.get(),
                               self.tech_mode.get(), speaker),
                         daemon=True).start()

    # -- parler avec NEXUS -------------------------------------------------------------
    def _voice(self, state: str) -> None:
        self.voice_state = state
        self.voice_button.configure(text={'': 'Parler', 'ecoute': 'J\'écoute…', 'comprend': 'Un instant…',
                                          'parle': 'Couper la voix'}[state])

    def talk(self) -> None:
        """Le bouton « Parler » : écouter ; pendant l'écoute, finir tout de suite ; pendant la réponse, faire taire."""
        if self.voice_state == 'ecoute':
            self.voice_done.set()
        elif self.voice_state == 'parle':
            self.hush()
        elif not self.voice_state and not self.generating:
            missing = self.dialogue.missing()
            if missing:
                self._offer_voice(missing)
            elif self._ready_to_ask():
                self._listen()

    def hush(self) -> None:
        """Échap, ou une question tapée : plus de micro, plus de voix. La réponse continue à l'écran."""
        self.voice_cancel.set()
        self.hands_free.set(False)
        if self.speaker is not None:
            self.speaker.stop()
            self.speaker = None
        if self.voice_state:
            self._voice('')
            if not self.generating and self.connected:
                self._set_status(self._ready_text(), OK)

    def _listen(self) -> None:
        self.voice_done, self.voice_cancel = done, cancel = threading.Event(), threading.Event()
        model = AUTO if self.model.get() == AUTO_LABEL else self.model.get()
        self._voice('ecoute')
        self._set_status('J\'ouvre le micro…', WARN)

        def work() -> None:
            try:
                threading.Thread(name='nexus-reveil', target=self.assistant.get_ready, args=(model,), daemon=True).start()
                heard = self.dialogue.listen(done, cancel, heard=lambda state: self.events.put(('voice', (cancel, state))))
                self.events.put(('heard', (cancel, heard, '')))
            except Exception as exc:   # noqa: BLE001 : l'écran doit toujours recevoir une réponse
                reason = str(exc) if isinstance(exc, OllamaError) else f'Micro : {type(exc).__name__} : {exc}'
                self.events.put(('heard', (cancel, None, reason)))
        threading.Thread(name='nexus-ecoute', target=work, daemon=True).start()

    def _heard(self, cancel: threading.Event, heard, problem: str) -> None:
        if cancel.is_set():            # annulé pendant la transcription
            if heard is not None and heard.speaker is not None:
                heard.speaker.stop()
            return
        self._voice('')
        if problem or heard is None or not heard.text:
            self.hands_free.set(False)
            if problem:
                self._write(problem + '\n', 'error')
            self._set_status('Je n\'ai rien entendu' if not problem else 'Micro indisponible', WARN)
            return
        speaker, self.question_ended = heard.speaker, heard.ended
        if self.hands_free.get() and is_goodbye(heard.text):
            speaker.stop()
            self.hands_free.set(False)
            self._message('user', heard.text)
            self._set_status(self._ready_text(), OK)
            return
        self.speaker = speaker
        self._voice('parle')
        if self.awaiting_act and is_consent(heard.text):
            # Un « oui » entendu ne vaut pas un clic, et le modèle ne doit pas prétendre avoir agi.
            self._message('user', heard.text)
            self._message('assistant', CONSENT_NOTE)
            speaker.feed(CONSENT_NOTE)
            self._finish_speech(speaker)
            return
        self._ask(heard.text, speaker)

    def _finish_speech(self, speaker) -> None:
        speaker.finish()

        def work() -> None:
            speaker.wait()
            self.events.put(('spoken', speaker))
        threading.Thread(name='nexus-fin-parole', target=work, daemon=True).start()

    def _spoken(self, speaker) -> None:
        """La réponse a été lue en entier : en mains libres, à toi."""
        if speaker is not self.speaker:       # coupée entre-temps
            return
        self.speaker = None
        self._voice('')
        if not self.generating:
            self._set_status(self._ready_text(), OK)
        if speaker.error:
            self._write(f'Voix : {speaker.error}\n', 'error')
            self.hands_free.set(False)
        elif self.hands_free.get() and not self.generating:
            self._listen()

    def _offer_voice(self, missing: list[str]) -> None:
        """La voix n'est pas encore là : dire ce qu'il manque, et proposer de l'installer d'un clic."""
        self._write('Pour parler avec moi, il manque : ' + ' ; '.join(missing) + '\n', 'note')
        if self.voice_state or self.installing_voice:
            return
        line = tk.Frame(self.transcript, bg=PANEL)
        label = tk.Label(line, text='Installer la voix (environ 700 Mo, une seule fois) ?', bg=PANEL, fg=ACCENT,
                         font=(FONT, 9), wraplength=620, justify='left')
        label.pack(side='left')

        def show(text: str) -> None:
            if label.winfo_exists():
                label.configure(text=text, fg=MUTED)

        def install() -> None:
            button.destroy()
            self.installing_voice = True

            def say(text: str) -> None:
                self.events.put(('call', lambda: show(text)))

            def work() -> None:
                try:
                    if self.dialogue.voice.missing(recorded_here=True):
                        self.dialogue.voice.install(say=say)
                    self.dialogue.speech.install(say=say)
                    left = self.dialogue.missing()
                    say('Il manque encore : ' + ' ; '.join(left) if left else 'La voix est prête : clique sur « Parler ».')
                except Exception as exc:   # noqa: BLE001
                    say(f'Impossible : {exc}')
                finally:
                    self.installing_voice = False
            threading.Thread(name='nexus-voix-installation', target=work, daemon=True).start()

        button = tk.Button(line, text='Installer', command=install, relief='flat', bd=0, bg='#1f7fa8', fg=INK,
                           font=(FONT, 9, 'bold'), padx=10, highlightthickness=0, cursor='hand2')
        button.pack(side='left', padx=(8, 0))
        self._line(line)

    def _reply_worker(self, conversation: int, model: str, question: str, context: str,
                      use_tools: bool, technique: bool = False, speaker=None) -> None:
        turn = Turn()
        try:
            for item in self.assistant.reply(conversation, model, question, context,
                                             cancelled=self.cancel.is_set, use_tools=use_tools,
                                             turn=turn, technique=technique, spoken=speaker is not None):
                if isinstance(item, ToolUse):
                    self.events.put(('tool', item.label))
                    if speaker is not None:
                        speaker.busy()
                else:
                    self.events.put(('chunk', item))
                    if speaker is not None:
                        speaker.feed(item)
            self.events.put(('reply_done', turn))
        except OllamaError as exc:
            self.events.put(('reply_error', str(exc)))
        except Exception as exc:   # sinon le bouton resterait bloqué sur « Arrêter »
            self.events.put(('reply_error', f'Erreur interne ({type(exc).__name__}) : {exc}'))

    # -- boucle d'événements ---------------------------------------------------------
    def _poll(self) -> None:
        try:
            while True:
                kind, value = self.events.get_nowait()
                self._handle(kind, value)
        except Empty:
            pass
        self.root.after(60, self._poll)

    def _handle(self, kind: str, value) -> None:
        if kind == 'models':
            self.checking = False
            first = not self.connected
            self.connected, self.models = True, value
            names = ([AUTO_LABEL] if value else []) + list(value)
            self.model_box['values'] = names
            current = self.model.get()
            # Par défaut NEXUS choisit ; un modèle imposé (NEXUS_MODEL) ou pris dans la liste prime.
            chosen = current if current in names else (
                pick_model(list(value), self.settings.model) if self.settings.model else (AUTO_LABEL if value else None))
            if chosen:
                self.model.set(chosen)
                if first or chosen != current:
                    self.model_changed()
            else:
                self.model.set('')
                self._set_status(f'{self.client.name} prêt, mais aucun modèle installé', WARN)
            self._memory_banner()
        elif kind == 'call':       # un fil secondaire demande au fil principal d'exécuter ceci
            value()
        elif kind == 'notes':
            self._update_notes_button()
            if value:
                self._set_status(f'Nouvelle notification : {value}', ACCENT)
        elif kind == 'offline':
            self.checking = False
            self.connected = False
            managed = getattr(self.client, 'engine', None) is not None
            self._set_status(str(value)[:110] if managed else f'{self.client.name} ne répond pas — nouvel essai…', BAD)
            self.root.after(15000 if managed else 3000, self.check_ollama)
        elif kind == 'status':
            if value and not self.generating:
                self._set_status(value, WARN)
        elif kind == 'loaded':
            if value == self.model.get() and not self.generating:
                self._set_status(self._ready_text(), OK)
        elif kind == 'load_failed':
            self._set_status('Échec du chargement du modèle', BAD)
            self._write(f'{value}\n', 'error')
        elif kind == 'voice':
            cancel, state = value
            if not cancel.is_set():
                if state == 'comprend':
                    self._voice('comprend')
                self._set_status({'attente': 'À toi, je t\'écoute (Échap pour annuler)', 'parole': 'Je t\'entends…',
                                  'comprend': 'J\'écris ce que tu as dit…'}[state], ACCENT)
        elif kind == 'heard':
            self._heard(*value)
        elif kind == 'spoken':
            self._spoken(value)
        elif kind == 'chunk':
            self._write(value, 'nexus')
        elif kind == 'tool':
            self._write(f'↳ consulte : {value}\n', 'tool')
            self._mark_reply_start()
            self._set_status(f'Consultation : {value}…', WARN)
        elif kind in ('reply_done', 'reply_error'):
            self.generating = False
            self.send_button.configure(text='Envoyer')
            speaker = self.speaker
            if speaker is not None and (kind == 'reply_error' or value.cancelled):
                self.hush()
            elif speaker is not None:
                self._finish_speech(speaker)
            if kind == 'reply_error':
                self._write(f'\n{value}\n', 'error')
                self._set_status('Erreur pendant la réponse', BAD)
                self.check_ollama()
            else:
                turn: Turn = value
                note = ' (interrompu)' if turn.cancelled else ''
                if turn.stats and turn.stats.tokens:
                    note += f'  ·  {turn.stats.tokens} jetons, {turn.stats.tokens_per_second:.1f}/s'
                    if turn.stats.done_reason == 'length':
                        note += ' — réponse coupée (longueur maximale)'
                if turn.model_reason and turn.model:      # choix automatique : dire quel modèle a répondu
                    note += f'  ·  {turn.model}'
                    self.auto_model = (turn.model if 'approfondie' not in turn.model_reason and not turn.model_reason.startswith('relais')
                                       else self.auto_model)
                self._render_reply()
                self._write('\n', 'nexus')
                if turn.recalled:
                    self._write('Souvenirs utilisés : ' + ' · '.join(f'« {t} »' for t in turn.recalled) + '\n',
                                'tool')
                if turn.sources:
                    self._write('Sources consultées : ' + ' · '.join(turn.sources) + '\n', 'tool')
                if turn.planches:
                    self._offer_sheets(turn.planches)
                if turn.act is not None:
                    self.awaiting_act = True
                    self._offer_act(turn.act)
                if turn.files or turn.undo is not None:
                    self._offer_files(turn.files, turn.undo)
                for souvenir_id, text in turn.proposals:
                    self._propose_memory(souvenir_id, text)
                if turn.skill_proposal:
                    self._propose_skill(turn.skill_proposal)
                if note.strip():
                    self._write(note.strip(' ·') + '\n', 'note')
                self._set_status(self._ready_text(), OK)
            self.refresh_conversations()

    def _tick(self) -> None:
        engine = getattr(self.client, 'engine', None)
        if engine is not None and self.connected:
            engine.touch()   # fenêtre ouverte : le moteur reste prêt (pas de mise en veille)
        self.sample = s = self.telemetry.sample()
        self.watcher.update(s)
        if s.cpu_percent is not None:
            self.gauges['cpu'].set(f'{s.cpu_percent:.0f} %', s.cpu_percent / 100,
                                   level_colour(s.cpu_percent / 100, 0.85, 0.97))
        used = s.mem_used_percent
        if used is not None:
            self.gauges['mem'].set(f'{gib(s.mem_total_mib - s.mem_available_mib)} / {gib(s.mem_total_mib)}',
                                   used / 100, level_colour(used / 100, 0.8, 0.9))
        free = s.disk_free_percent
        if free is not None:
            self.gauges['disk'].label.configure(text='Espace de session' if s.live_session else 'Disque')
            self.gauges['disk'].set(f'{gib(s.disk_free_mib)} libres', 1 - free / 100,
                                    level_colour(1 - free / 100, 0.8, 0.9))
        if s.temp_c is not None:
            self.gauges['temp'].pack(fill='x', pady=4, after=self.gauges['disk'])
            self.gauges['temp'].set(f'{s.temp_c:.0f} °C', s.temp_c / 100,
                                    level_colour(s.temp_c / 100, 0.8, 0.9))
        if s.battery_percent is not None:
            self.gauges['battery'].pack(fill='x', pady=4, after=self.gauges['disk'])
            self.gauges['battery'].set(f'{s.battery_percent} %' + (' · batterie' if s.on_battery else ' · secteur'),
                                       s.battery_percent / 100,
                                       BAD if s.battery_percent < 15 else ACCENT)
        active = self.watcher.active()
        if active:
            self.alerts.configure(text='\n\n'.join(f'{a.text}\n{a.rule.advice}' for a in active),
                                  fg=BAD if any(a.rule.level == 'critical' for a in active) else WARN)
        else:
            self.alerts.configure(text='Aucune alerte', fg=MUTED)
        self.session_note.configure(text="Session Live sans persistance : tout est effacé à l'extinction."
                                    if s.live_session and not s.persistent else '')
        self.root.after(2000, self._tick)

    def close(self) -> None:
        self.planner_stop.set()
        self.hush()
        self.cancel.set()
        self.client.abort()
        engine = getattr(self.client, 'engine', None)
        if engine is not None:   # le moteur démarré par cette fenêtre s'arrête avec elle
            threading.Thread(name='nexus-moteur-arret', target=engine.release, daemon=False).start()
        try:
            self.store.close()
        finally:
            self.root.destroy()


def main() -> None:
    root = tk.Tk()
    NexusDesktop(root, Settings.load())
    root.mainloop()


if __name__ == '__main__':
    main()
