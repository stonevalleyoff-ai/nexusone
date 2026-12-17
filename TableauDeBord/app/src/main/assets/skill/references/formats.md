# Formats des fichiers du Tableau de bord

Tous les fichiers sont du JSON UTF-8. L'appli ignore les champs qu'elle ne connaît pas, mais un champ connu avec un mauvais type peut rendre le fichier illisible : respecter les types ci-dessous.

## synthese-*.json (gmail, laposte, claude)

```json
{
  "version": 1,
  "boite": "claude",
  "genere_le": "2026-11-29T14:05:00+01:00",
  "taches": [
    {
      "id": "cl-20261129-140500",
      "titre": "Rappeler le garage Peugeot",
      "action": "Demander le devis pour les plaquettes et fixer un rendez-vous",
      "echeance": "2026-12-04",
      "priorite": "moyenne",
      "statut": "a_faire",
      "source": {"expediteur": "Conversation avec Claude", "objet": "Entretien de la voiture", "date": "2026-11-29"}
    }
  ],
  "echeances": [
    {"titre": "RDV garage Peugeot", "debut": "2026-12-05T09:00:00+01:00", "fin": "2026-12-05T10:00:00+01:00", "agenda_id": "abc123"},
    {"titre": "⏰ Payer la taxe foncière", "date": "2026-12-15", "agenda_id": null}
  ],
  "documents": [
    {"titre": "GMF - Avis d'échéance 2027.pdf", "drive_id": "1AbC…", "type": "assurance", "date": "2026-11-29"}
  ],
  "conseils": [
    {"id": "cl-c-20261129-141000", "titre": "Comparer l'assurance auto avant l'échéance", "texte": "…", "lie_a": "cl-20261129-140500"}
  ],
  "centres_interet": ["voiture électrique", "Annecy"],
  "actualites": [
    {"titre": "…", "resume": "…", "lien": "https://…", "source": "Le Monde", "theme": "voiture électrique"}
  ]
}
```

Types :
- `echeance`, `date` : `"AAAA-MM-JJ"` ou `null`. `debut`/`fin` : date-heure ISO avec fuseau.
- `priorite` : `"haute"`, `"moyenne"` ou `"basse"`. `statut` : toujours `"a_faire"`.
- `lie_a` : un seul texte ou `null`.
- Identifiants des tâches : `gm-…` (tri Gmail), `lp-…` (La Poste), `dep-…` (fichier déposé depuis l'appli), `cl-…` (conversations : cette skill). Ne jamais réutiliser un id.

### Cartes, listes et notes (synthese-claude seulement)

Une carte de suivi est un **dossier** de l'onglet Tâches. Les tâches du sujet y sont rattachées par leur champ `"dossier": "<id de la carte>"` ; `attentes` liste ce qu'on attend (avec `relance`, le jour où l'appli alerte si rien n'est arrivé).

`actualites` (dans les synthèses des tris) : `[{"titre","resume","lien","source"}]`, 0 à 4 points marquants des newsletters, affichés en bas de la page Aujourd'hui.

`ajouts-moi.json` (écrit par l'appli, lecture seule) : même format que `synthese-claude`, `"boite":"moi"`, avec les tâches (`mo-…`) et les dossiers (`mo-k-…`) créés à la main. Dans le dossier du couple, chaque appli écrit de même `commun-moi-<appli>.json` (ids `cm-mo-…`).

Les anciens champs `rappels`, `notes` et `listes` ne se remplissent plus : un rappel va dans l'agenda (événement « 🔔 … » avec alerte, plus une échéance) ou devient une tâche ; notes et listes sont des cartes à lignes cochables.

```json
{
  "cartes": [
    {
      "id": "cl-k-travaux-cuisine",
      "titre": "Travaux de la cuisine",
      "texte": "Devis de l'électricien reçu, celui du plombier attendu. Début des travaux prévu fin janvier.",
      "sens": "surveiller",
      "icone": "maison",
      "lignes": [
        {"texte": "Devis électricien", "fait": true},
        {"texte": "Devis plombier", "fait": false},
        {"texte": "Choisir le carrelage", "fait": false}
      ],
      "avancement": 30,
      "liens": [
        {"type": "tache", "id": "cl-20261205-090000"},
        {"type": "document", "id": "1AbC…", "titre": "Devis électricien"}
      ],
      "attentes": [
        {"id": "cl-a-20261209-102500", "texte": "Devis du plombier", "depuis": "2026-12-05", "relance": "2026-12-12"}
      ],
      "epinglee": false,
      "expire_le": null,
      "maj_le": "2026-12-09T10:25:00+01:00"
    },
    {
      "id": "cl-k-liste-courses", "titre": "Courses", "icone": "liste", "sens": "info",
      "lignes": [
        {"id": "cl-l-20261209-102000-1", "texte": "Lait", "fait": false},
        {"id": "cl-l-20261209-102000-2", "texte": "Œufs", "fait": false}
      ],
      "maj_le": "2026-12-09T10:20:00+01:00"
    },
    {
      "id": "cl-k-notes-maison", "titre": "Maison", "icone": "note", "sens": "info",
      "lignes": [{"id": "cl-n-20261209-101800", "texte": "Le code du portail change le 15 décembre"}],
      "maj_le": "2026-12-09T10:18:00+01:00"
    }
  ]
}
```

### Envois de mails (synthese-claude seulement)

```json
{
  "envois": [
    {
      "id": "cl-e-20261209-103000",
      "boite": "laposte",
      "a": ["contact@garage-exemple.fr"],
      "cc": [],
      "cci": [],
      "objet": "Rendez-vous pour les plaquettes",
      "corps": "Bonjour,\n\nJe vous confirme le rendez-vous de jeudi 9 h.\n\nCordialement",
      "pieces_jointes": [{"drive_id": "1AbC…", "titre": "Devis.pdf", "mime": "application/pdf"}],
      "raison": "Confirmer le rendez-vous au garage",
      "statut": "a_confirmer",
      "confirme_le": null,
      "envoye_le": null,
      "en_reponse_a": "<message-id@laposte.net>",
      "maj_le": "2026-12-09T10:30:00+01:00"
    }
  ]
}
```

- `boite` : `gmail` ou `laposte`. `a`, `cc`, `cci` : adresses e-mail (20 au plus en tout). `corps` : texte brut, sans Markdown.
- `pieces_jointes` : fichiers de Drive (10 au plus, 20 Mo en tout).
- `statut` : `a_confirmer` (carte avec « Envoyer »), `confirme` (confirmé de vive voix, avec `confirme_le` : l'appli l'envoie si moins de 48 h), `envoye` (envoyé par Claude), `annule`.
- `en_reponse_a` : pour Gmail, l'id du fil ; pour La Poste, le Message-ID entre chevrons.
- La version qui a le `maj_le` le plus récent l'emporte ; un id marqué `fait` dans `retours.json` est parti depuis l'appli.
- `envois-modifies.json` (écrit par l'appli) : `{"version":1,"maj_le":"…","envois":[<envoi complet, même format>]}`, les mails que l'utilisateur a modifiés dans l'appli (statut remis à `a_confirmer`). Dans l'appli, cette version l'emporte tant que `synthese-claude` n'a pas un `maj_le` plus récent pour le même id.

Types :
- `le` d'un rappel : date-heure ISO **avec fuseau**. `le` d'une note, `ajoute_le`, `expire_le` : `"AAAA-MM-JJ"` ou `null`.
- `sens` : `"info"`, `"surveiller"`, `"bon"` ou `"alerte"`. `icone` : `projet`, `dossier`, `argent`, `sante`, `maison`, `voiture`, `travail`, `famille`, `voyage`, `administratif`, `info`, `liste` ou `note`.
- `fait`, `epinglee` : `true`/`false`. `avancement` : entier 0 à 100, ou absent.
- `liens[].type` : `"tache"`, `"document"` (id = drive_id), `"agenda"` ou `"web"` (id = adresse `https://…`, ouverte dans le navigateur).
- `pour` (dossier du couple seulement) : `"romain"` ou `"deux"` pour ne montrer la carte que sur ce téléphone.
- Identifiants : `cl-k-<sujet>` (cartes, **stable** d'une mise à jour à l'autre), `cl-k-liste-<nom>` et `cl-k-notes-<carnet>` (listes et carnets), `cl-l-…` et `cl-n-…` (leurs lignes).
- Une ligne avec un `id` se coche dans l'appli : son id arrive dans `retours.json` (`fait`, ou `a_faire` si elle est décochée). Les cartes de liste et de notes passent hors du maximum, 60 lignes au plus.
- L'appli affiche 12 cartes au plus et 20 lignes par carte ; les cartes épinglées d'abord, puis `alerte`, `surveiller`, `info`, `bon`.

Champs propres à la synthèse La Poste (lecture seule) : `expediteurs` = `[{"organisme","domaine","classe":"priorite|a_changer|personne|inutile","categorie","nb","dernier"}]`, plus des consignes techniques pour l'appli (`relais_traites`, `pieces_demandees`, `rangements`) à ne pas toucher.

### Documents à imprimer (synthese-claude seulement)

```json
{
  "a_imprimer": [
    {
      "id": "cl-i-20261217-100000",
      "titre": "Résiliation box internet",
      "modele": "recommande",
      "motif": "À poster en recommandé avec AR avant le 20 décembre",
      "echeance": "2026-12-19",
      "lie_a": "cl-20261215-090000",
      "lettre": {
        "expediteur": ["Prénom Nom", "12 rue des Lilas", "69000 Lyon"],
        "destinataire": ["Opérateur Exemple", "Service résiliation", "BP 100", "75000 Paris"],
        "lieu_date": "Lyon, le 17 décembre 2026",
        "objet": "Résiliation de mon abonnement",
        "references": ["N° client : 123456"],
        "recommande": true,
        "accuse_reception": true,
        "formule": "Madame, Monsieur,",
        "corps": "Je vous demande de résilier mon abonnement…\n\nJe vous prie d'agréer…",
        "signature": "Prénom Nom",
        "pieces_jointes": ["Copie de la pièce d'identité"]
      },
      "maj_le": "2026-12-17T10:00:00+01:00"
    },
    {
      "id": "cl-i-20261217-100500",
      "titre": "Planning des repas (21-27 déc.)",
      "modele": "planning",
      "paysage": true,
      "contenu": "# Semaine du 21 décembre\n\n| Jour | Midi | Soir |\n|---|---|---|\n| Lundi | Gratin | Soupe |\n\n## Courses\n- [ ] Poireaux",
      "maj_le": "2026-12-17T10:05:00+01:00"
    },
    {"id": "cl-i-20261217-101000", "titre": "Formulaire de la CAF", "modele": "formulaire", "drive_id": "1AbC…", "motif": "À remplir et renvoyer"}
  ]
}
```

- `modele` : `recommande`, `lettre`, `planning`, `liste`, `formulaire` ou `libre`.
- Il faut au moins un de `lettre` (avec un `corps`), `contenu` ou `drive_id` ; sinon l'appli l'ignore.
- `contenu` et `lettre.corps` : Markdown simple (titres, paragraphes, `**gras**`, `*italique*`, listes `-` ou `1.`, cases `- [ ]` / `- [x]`, tableaux, `---`). Pas de HTML : il est affiché tel quel.
- `copies` : nombre d'exemplaires conseillé ; `paysage` : `true`/`false` ; `pour` (dossier du couple) : `"romain"` ou `"deux"`.
- La version au `maj_le` le plus récent l'emporte ; les plus pressés (échéance) d'abord. Un id `fait` (imprimé) ou `ignore` (écarté) dans `retours.json` disparaît : le retirer du fichier.

### Avis sur l'énergie (synthese-claude seulement)

```json
"energie": {
  "maj_le": "2026-12-09T18:20:00+01:00",
  "base_sur": "2026-12-09T18:15:02+01:00",
  "resume": "Ton chauffage fait plus de la moitié de ta consommation, et ton talon est deux fois plus haut que la normale.",
  "conseils": [
    {"id": "cl-en-talon", "titre": "Trouver ce qui tourne en permanence (320 W)", "texte": "…", "gain_eur_an": 180,
     "priorite": "haute", "categorie": "talon"}
  ],
  "reponses": [
    {"id": "cl-er-20261209-182000", "question": "Mon ballon est-il bien réglé ?", "reponse": "…", "le": "2026-12-09T18:20:00+01:00"}
  ]
}
```

- `categorie` : `chauffage`, `eau_chaude`, `talon`, `tempo`, `abonnement`, `usages`, `contrat` ou `autre`. `priorite` : `haute`, `moyenne` ou `basse`.
- `gain_eur_an` : estimation en euros par an, ou `null`. Ids stables (`cl-en-<sujet>`) ; un conseil marqué `fait` ou `ignore` dans `retours.json` disparaît de l'appli.
- L'appli montre l'avis le plus récent (`maj_le`), les conseils encore ouverts et les 5 dernières réponses.

## Finance/factures.json (écrit par Claude, lu par l'appli)

```json
{
  "schema_version": 1, "genere_le": "2026-12-09T07:10:00+01:00", "inventaire_fait": true,
  "blocs": [
    {"id": "assurance_auto-maif-clio", "categorie": "assurance_auto", "nom": "Assurance auto — Clio", "fournisseur": "MAIF",
     "contrat": {"suivi_id": "ct-maif-clio", "titre": "Conditions particulières 2026", "drive_id": "…", "debut": "2021-03-01", "introuvable": false},
     "montant_mensuel": null, "montant_annuel": 540.0, "frequence": "annuel", "mode_paiement": "prelevement",
     "prochaine_echeance": "2027-01-05", "resiliation_avant": "2027-01-04",
     "factures": [{"id": "<id Drive ou id du fil Gmail>", "date": "2026-01-05", "periode": "2026", "montant": 540.0,
                   "type": "avis_echeance", "drive_id": "…", "titre": "MAIF - avis d'échéance 2026.pdf"}],
     "hausse": {"ancien": 510.0, "nouveau": 540.0, "depuis": "2026-01-05", "pourcentage": 5.9},
     "note": "Cotisation en hausse de 30 € ; bonus inchangé.", "statut": "actif"}
  ],
  "documents_traites": [{"id": "…", "bloc": "assurance_auto-maif-clio"}]
}
```

- Eau (et tout contrat au compteur) : ajouter au bloc `"prix_unitaire"` (€ TTC du m³, eau + assainissement + taxes) et `"abonnement_annuel"` (parts fixes TTC par an), et à chaque facture `"index_compteur"` (nouvel index en m³), `"date_releve"` (AAAA-MM-JJ) et `"quantite"` (m³ facturés), quand la facture les donne. L'appli en tire l'estimation annuelle et la prochaine facture (Finance → Analyse → 💧 Eau).

- `categorie` : `electricite`, `gaz`, `chauffage`, `eau`, `internet`, `mobile`, `assurance_habitation`, `assurance_auto`, `assurance_moto`, `mutuelle`, `assurance_emprunteur`, `prevoyance`, `assurance_scolaire`, `protection_juridique`, `assurance_animaux`, `garantie`, `assurance_autre`, `loyer`, `charges`, `credit_immobilier`, `credit`, `impots_locaux`, `entretien`, `streaming`, `presse`, `sport`, `transport`, `logiciel`, `abonnement`, `banque`, `autre`.
- Un bloc = un contrat (un fournisseur pour un objet) ; id stable `<categorie>-<fournisseur>[-<objet>]`, minuscules sans accents.
- `frequence` : `mensuel`, `bimestriel`, `trimestriel`, `semestriel`, `annuel` ou `ponctuel`. `type` d'un document : `facture`, `echeancier`, `avis_echeance`, `regularisation`, `contrat`, `avenant` ou `resiliation`. `statut` : `actif`, `resilie` ou `a_verifier`.
- Un seul des deux montants connu : l'autre à `null`, l'appli calcule (affiché avec « ≈ »). Jamais de numéro de contrat complet, d'IBAN ni d'adresse.

## energie.json (écrit par l'appli, lecture seule)

Publié dans « Tableau de bord » quand l'analyse change. Agrégats seulement :

```json
{
  "version": 1, "genere_le": "2026-12-09T18:15:02+01:00",
  "debut": "2025-12-01", "fin": "2026-12-07", "jours_complets": 370, "jours_horaires": 370,
  "foyer": {"surface": 80, "personnes": 2, "logement": "maison", "chauffage": "electrique", "eau_chaude": "electrique", "puissance_kva": 9},
  "tarifs": {"bleuHc": 0.1356, "…": 0},
  "cout_tempo": 1520.4, "cout_base": 1655.1,
  "par_couleur": [{"couleur": "rouge", "jours": 22, "hp_kwh": 410.2, "hc_kwh": 180.5, "cout": 328.4}],
  "mois": [{"mois": "2026-01", "kwh": 1210.5, "cout_tempo": 260.1, "cout_base": 236.3}],
  "kwh_jour": 24.6, "prix_moyen_kwh": 0.1692,
  "talon_w": 320, "talon_eur_an": 474, "pointe_w": 6100, "pointe_le": "2026-01-12",
  "thermo": {"kwh_par_dju": 2.1, "base_kwh_jour": 11.8, "r2": 0.86, "jours": 365},
  "repartition": {"chauffage": 4830, "eau_chaude": 1460, "talon": 2803, "autres": 1050},
  "profil_semaine_kwh": [0.61, "… 24 valeurs, indice 0 = 0h-1h"], "profil_weekend_kwh": ["…"],
  "tendances": [{"libelle": "30 derniers jours, par rapport à l'an dernier", "kwh_jour": 31.2, "kwh_jour_avant": 28.0, "corrige_meteo": true}],
  "comparaison": {"toi_kwh_an": 10143, "reference_kwh_an": 9300, "detail": "chauffage, eau chaude et usages, année type"},
  "conseils_appli": [{"id": "talon", "titre": "…", "texte": "…", "gain_eur_an": 205, "priorite": "moyenne", "categorie": "talon"}],
  "jours_recents": [{"jour": "2026-12-07", "couleur": "blanc", "hp_kwh": 22.4, "hc_kwh": 9.1, "temperature": 3.2}]
}
```

- Heures creuses Tempo : 22h-6h ; un « jour » Tempo va de 6h à 6h le lendemain.
- `thermo` absent : pas assez de jours avec météo, ou pas de chauffage électrique visible. `repartition` sur une année type de 2 300 degrés-jours, estimation.
- `foyer` à `"inconnu"` ou champs absents : non renseigné.

## retours.json (écrit par l'appli, lecture seule)

```json
{
  "version": 1,
  "maj_le": "2026-11-29T12:30:00+01:00",
  "taches": [
    {"id": "gm-1a22…", "statut": "fait", "le": "…"},
    {"id": "cl-20261129-140500", "statut": "reporte", "nouvelle_echeance": "2026-12-10", "le": "…"},
    {"id": "lp-12541", "statut": "note", "note": "déjà payé par virement", "le": "…"}
  ],
  "questions": [{"id": "…", "boite": "gmail|laposte|null", "texte": "…", "le": "…"}]
}
```

Les rappels faits ou annulés, les notes supprimées et les éléments de liste cochés y arrivent avec `fait` ou `ignore`, comme les tâches ; une carte masquée par l'utilisateur arrive avec `ignore`.

`statut` : `fait` et `ignore` = tâche terminée (ne plus l'afficher) ; `reporte` = nouvelle date ; `note` = tâche gardée, avec une remarque de l'utilisateur à prendre en compte.

## skills.json (écrit par l'appli, lecture seule)

```json
{
  "version": 1,
  "maj_le": "2026-12-09T10:00:00+01:00",
  "skills": [
    {"id": "rappel", "genre": "rappel", "nom": "Rappel", "actif": true,
     "declencheurs": ["rappelle-moi", "fais-moi penser", "préviens-moi"],
     "heure_par_defaut": "09:00", "consigne": null, "confirmer": false},
    {"id": "note", "genre": "note", "nom": "Note", "actif": true,
     "declencheurs": ["note", "prends note", "retiens"], "carnet": "Notes", "consigne": null, "confirmer": false},
    {"id": "listes", "genre": "liste", "nom": "Listes", "actif": true,
     "declencheurs": ["ajoute à la liste", "ajoute aux courses", "il faut acheter"],
     "listes": ["Courses", "Cadeaux", "Bricolage"], "creer_liste": true, "consigne": null, "confirmer": false},
    {"id": "s-…", "genre": "perso", "nom": "Idée de cadeau", "actif": true,
     "declencheurs": ["idée de cadeau"], "consigne": "Ajoute l'idée à la liste Cadeaux avec le prénom de la personne.", "confirmer": false}
  ],
  "cartes": {"actif": true, "sujets": "projets en cours, dossiers importants, démarches qui durent plusieurs jours", "max": 6}
}
```

Les champs absents prennent ces valeurs par défaut ; un genre inconnu se traite comme `perso`.

## reglages.json (écrit par l'appli, lecture seule) et reglages-claude-*.json (écrit par Claude)

`reglages.json` :

```json
{
  "version": 1,
  "maj_le": "2026-12-09T10:00:00+01:00",
  "appli": "romain",
  "version_appli": 52,
  "reglages": {
    "programmes": [
      {"id": "tri", "modele": "tri", "nom": "Tri boîte mail", "actif": true, "jours": [1,2,3,4,5,6,7], "heures": ["06:42"]},
      {"id": "p-1", "modele": "perso", "nom": "Veille prix du fioul", "actif": true, "jours": [1], "heures": ["08:00"], "consigne": "…"}
    ],
    "skills": [ … comme dans skills.json … ],
    "cartes": {"actif": true, "sujets": "projets en cours, dossiers importants", "max": 6},
    "reveil": {"actif": true, "heure": "07:00", "jours": [1,2,3,4,5], "parler_seul": true, "vitesse": 1.0, "repetition_minutes": 10,
               "sections": ["METEO", "AGENDA", "CLAUDE", "TACHES", "FINANCE", "SUIVI", "SALAIRE", "CONSEIL"]},
    "meteo": {"nom": "Annecy", "lat": 45.9, "lon": 6.12},
    "notifications": {"resume_du_matin": true, "tempo": "rouge_blanc", "releve": true, "suivi": true, "claude": true},
    "mises_a_jour": {"automatique": true},
    "tarifs": {"bleuHc": 0.1356, "bleuHp": 0.1654, "blancHc": 0.1536, "blancHp": 0.1921, "rougeHc": 0.1615, "rougeHp": 0.7295,
               "base": 0.1952, "aboTempo": 0.0, "aboBase": 0.0},
    "foyer": {"surface": 80, "personnes": 2, "logement": "maison", "chauffage": "electrique", "eau_chaude": "electrique", "puissance_kva": 9},
    "factures": {"blocs_masques": []},
    "planning": {"semaine_type": [{"jour": 1, "plages": [{"debut": "08:30", "fin": "12:00"}, {"debut": "13:30", "fin": "17:30"}], "lieu": "bureau"}],
                 "exceptions": [{"id": "ex-1", "du": "2026-12-17", "au": "2026-12-19", "type": "deplacement", "lieu": "Lyon", "plages": null}],
                 "claude_place": true, "journee_debut": "07:00", "journee_fin": "22:00", "notifier_conflits": true}
  },
  "sur_le_telephone_seulement": ["mot de passe de la boîte La Poste", "…"],
  "demandes_traitees": [
    {"id": "reg-20261209-101500", "le": "…", "resultat": "partiel", "raison": "Réveil à 7 h 30",
     "changements": ["Réveil : 07:30, en semaine"], "refus": ["Météo : ville « Xyz » introuvable"]}
  ]
}
```

`reglages-claude-20261209-101500.json` (une demande ; seules les sections présentes changent, chacune remplacée en entier) :

```json
{"id": "reg-20261209-101500", "le": "2026-12-09T10:15:00+01:00", "raison": "Réveil à 7 h 30 en semaine",
 "reglages": {"reveil": {"actif": true, "heure": "07:30", "jours": [1,2,3,4,5], "parler_seul": true, "vitesse": 1.0,
                         "repetition_minutes": 10, "sections": ["METEO", "AGENDA", "CLAUDE", "TACHES"]}}}
```

Règles de l'appli : heures « HH:mm » ; jours 1 (lundi) à 7 (dimanche) ; 20 tâches planifiées et 20 skills au plus ; `perso` sans consigne refusé ; vitesse 0,5 à 2 ; répétition 0 à 60 minutes ; prix entre 0 et 5 €/kWh. Une section invalide est refusée en entier (sauf les tâches planifiées, vérifiées une par une) ; le reste de la demande s'applique.

Section `commun` (dossier du couple, jamais de finance) : `{"actif": true, "dossier": "<ID du dossier « Tableau de bord - Couple »>" ou null, "agenda": "<ID de l'agenda Google « Couple »>" ou null}`. `dossier` null : l'appli cherche le dossier par son nom. `actif` faux : rien de commun n'est affiché ni publié.

## Dossier du couple (« Tableau de bord - Couple », partagé)

| Fichier | Écrit par |
|---|---|
| `commun-romain-AAAA-MM-JJ.json`, `commun-deux-AAAA-MM-JJ.json` | le Claude de chacun, format `synthese-claude` avec `"boite":"commun-<appli>"` |
| `commun-etats-romain.json`, `commun-etats-deux.json` | l'appli de chacun (lecture seule) |
| `commun-reglages.json` | Claude, une fois : `{"agenda": "<ID de l'agenda Google « Couple »>"}` ; les deux applis le prennent si leur propre réglage `commun.agenda` est vide |

```json
{"version":1,"boite":"commun-romain","genere_le":"2026-12-13T10:00:00+01:00",
 "taches":[{"id":"cm-20261213-100000","titre":"Réserver le gîte de février","action":"Comparer les 3 annonces et réserver","echeance":"2026-12-20","priorite":"moyenne","statut":"a_faire",
            "source":{"expediteur":"Conversation avec Claude","objet":"Vacances","date":"2026-12-13"}}],
 "cartes":[{"id":"cm-k-liste-courses","titre":"Courses","icone":"liste","sens":"info",
            "lignes":[{"id":"cm-l-20261213-100000-1","texte":"Lait","fait":false}]}]}
```

`commun-etats-<appli>.json` : `{"version":1,"maj_le":"…","taches":[{"id":"cm-l-20261213-100000-1","statut":"fait","le":"…"}]}`. Statuts : `fait`, `ignore`, `a_faire` (décoché de nouveau). Pour un même id, l'état le plus récent des deux fichiers l'emporte.

## planning-claude.json (écrit par Claude) et planning-moi.json (écrit par l'appli, lecture seule)

`planning-claude.json`, le registre de Claude dans « Tableau de bord » (titre fixe ; nouveau fichier puis l'ancien à la corbeille) :

```json
{"version": 1, "maj_le": "2026-12-10T07:05:00+01:00",
 "evenements": [{"id": "<id Google Calendar>", "titre": "✅ Appeler la mutuelle", "debut": "2026-12-11T12:15:00+01:00",
                 "fin": "2026-12-11T12:30:00+01:00", "tache": "gm-18c2…"}],
 "conflits": [{"ids": ["<id>", "<id>"], "texte": "Jeu. 11 à 14 h : dentiste pendant la réunion d'équipe", "le": "2026-12-10T07:05:00+01:00"}]}
```

- `evenements` : ce que Claude a placé (à venir, et des 7 derniers jours), avec le titre et les heures tels qu'il les a écrits. Un événement dont le titre ou l'heure ne correspondent plus a été changé par l'utilisateur : il n'est plus à Claude.
- `conflits` : affichés sur les créneaux et notifiés une fois chacun ; retirer ceux qui sont résolus ou passés.
- Description de chaque événement placé : terminée par `tache:<id>` (si une tâche est liée) puis `#tdb-claude`.

`planning-moi.json` (écrit par l'appli à chaque modification dans le planning) :

```json
{"version": 1, "genere_le": "…",
 "touches": [{"event_id": "…", "action": "cree|modifie|supprime", "titre": "…", "debut": "…", "fin": "…", "tache": "gm-…", "le": "…"}]}
```

Un événement de `touches` est à l'utilisateur : ne jamais le modifier ni le supprimer, et ne jamais replacer la tâche d'un créneau « supprime ».

## Noms et dossiers

- Synthèses : `synthese-<boite>-AAAA-MM-JJ.json` ; l'appli prend la plus récente de chaque boîte.
- Documents : « Pièces jointes Gmail » / `AAAA-MM` / « Organisme - objet.ext » (préfixe « LaPoste - » pour ceux venus de laposte.net).
