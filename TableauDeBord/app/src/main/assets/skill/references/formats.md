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

### Rappels, notes, listes et cartes (synthese-claude seulement)

```json
{
  "rappels": [
    {"id": "cl-r-20261209-101500", "texte": "Appeler le garage", "le": "2026-12-10T09:00:00+01:00", "skill": "rappel"}
  ],
  "notes": [
    {"id": "cl-n-20261209-101800", "texte": "Le code du portail change le 15 décembre", "carnet": "Maison", "le": "2026-12-09"}
  ],
  "listes": [
    {"nom": "Courses", "elements": [
      {"id": "cl-l-20261209-102000-1", "texte": "Lait", "ajoute_le": "2026-12-09"},
      {"id": "cl-l-20261209-102000-2", "texte": "Œufs", "ajoute_le": "2026-12-09"}
    ]}
  ],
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
      "epinglee": false,
      "expire_le": null,
      "maj_le": "2026-12-09T10:25:00+01:00"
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

Types :
- `le` d'un rappel : date-heure ISO **avec fuseau**. `le` d'une note, `ajoute_le`, `expire_le` : `"AAAA-MM-JJ"` ou `null`.
- `sens` : `"info"`, `"surveiller"`, `"bon"` ou `"alerte"`. `icone` : `projet`, `dossier`, `argent`, `sante`, `maison`, `voiture`, `travail`, `famille`, `voyage`, `administratif` ou `info`.
- `fait`, `epinglee` : `true`/`false`. `avancement` : entier 0 à 100, ou absent.
- `liens[].type` : `"tache"`, `"document"` (id = drive_id) ou `"agenda"`.
- Identifiants : `cl-r-…` (rappels), `cl-n-…` (notes), `cl-l-…` (éléments de liste), `cl-k-<sujet>` (cartes, **stable** d'une mise à jour à l'autre).
- L'appli affiche 12 cartes au plus et 20 lignes par carte ; les cartes épinglées d'abord, puis `alerte`, `surveiller`, `info`, `bon`.

Champs propres à la synthèse La Poste (lecture seule) : `expediteurs` = `[{"organisme","domaine","classe":"priorite|a_changer|personne|inutile","categorie","nb","dernier"}]`, plus des consignes techniques pour l'appli (`relais_traites`, `pieces_demandees`, `rangements`) à ne pas toucher.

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
    "notifications": {"resume_du_matin": true, "tempo": "rouge_blanc", "releve": true, "suivi": true},
    "mises_a_jour": {"automatique": true},
    "tarifs": {"bleuHc": 0.1356, "bleuHp": 0.1654, "blancHc": 0.1536, "blancHp": 0.1921, "rougeHc": 0.1615, "rougeHp": 0.7295,
               "base": 0.1952, "aboTempo": 0.0, "aboBase": 0.0}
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

## Noms et dossiers

- Synthèses : `synthese-<boite>-AAAA-MM-JJ.json` ; l'appli prend la plus récente de chaque boîte.
- Documents : « Pièces jointes Gmail » / `AAAA-MM` / « Organisme - objet.ext » (préfixe « LaPoste - » pour ceux venus de laposte.net).
