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

## Noms et dossiers

- Synthèses : `synthese-<boite>-AAAA-MM-JJ.json` ; l'appli prend la plus récente de chaque boîte.
- Documents : « Pièces jointes Gmail » / `AAAA-MM` / « Organisme - objet.ext » (préfixe « LaPoste - » pour ceux venus de laposte.net).
