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
  ]
}
```

Types :
- `echeance`, `date` : `"AAAA-MM-JJ"` ou `null`. `debut`/`fin` : date-heure ISO avec fuseau.
- `priorite` : `"haute"`, `"moyenne"` ou `"basse"`. `statut` : toujours `"a_faire"`.
- `lie_a` : un seul texte ou `null`.
- Identifiants des tâches : `gm-…` (tri Gmail), `lp-…` (La Poste), `dep-…` (fichier déposé depuis l'appli), `cl-…` (conversations : cette skill). Ne jamais réutiliser un id.

Champs propres à la synthèse La Poste (lecture seule) : `expediteurs` = `[{"organisme","domaine","classe":"priorite|a_changer|personne|inutile","categorie","nb","dernier"}]`, plus des consignes techniques pour l'appli (`relais_traites`, `pieces_demandees`, `rangements`) à ne pas toucher.

## synthese-gmail (écrite par le tri du matin)

`{"version":1,"boite":"gmail","genere_le":"<ISO avec fuseau>","taches":[{"id":"gm-<threadId>","titre","action","echeance":"AAAA-MM-JJ" ou null,"priorite":"haute|moyenne|basse","statut":"a_faire","source":{"expediteur","objet","date","fil":"<threadId>"}}],"echeances":[{"titre","debut","fin"} ou {"titre","date"}, avec "agenda_id"],"documents":[{"titre","drive_id","type","date"}],"conseils":[{"id","titre","texte","lie_a"}],"depots_traites":[{"origine":"<id du fichier déposé>","drive_id":"<id de la copie>","titre","le":"AAAA-MM-JJ"}],"bilan":{"date_tri","recus","libelles":{"<libellé>":n},"suspects":n}}`

## synthese-laposte (boîte relayée, écrite par le tri du matin)

`{"version":1,"boite":"laposte","genere_le","taches":[… id "lp-<uid>", source {"expediteur","objet","date","uid"}],"echeances":[…],"documents":[…],"conseils":[…],"relais_traites":["<id des lots traités aujourd'hui>"],"pieces_demandees":[{"dossier","uid","partie"}],"rangements":[{"dossier","uid","vers"}],"expediteurs":[{"organisme","domaine","classe":"priorite|a_changer|personne|inutile","categorie","nb","dernier":"AAAA-MM-JJ"}],"bilan":{"date_tri","recus","ranges":{"<dossier>":n},"quarantaine":n,"rattrapage":"<lots index restants>"}}`

Formats de `Finance/analyse.json` : `releves-bancaires.md`. Formats des archives (`themes.json`, `archives_journal.json`, `archives_corrections.json`) : `archivage.md`.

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

`statut` : `fait` et `ignore` = tâche terminée (ne plus l'afficher) ; `reporte` = nouvelle date ; `note` = tâche gardée, avec une remarque de l'utilisateur à prendre en compte.

## Noms et dossiers

- Synthèses : `synthese-<boite>-AAAA-MM-JJ.json` ; l'appli prend la plus récente de chaque boîte.
- Documents : « Pièces jointes Gmail » / `AAAA-MM` / « Organisme - objet.ext » (préfixe « LaPoste - » pour ceux venus de laposte.net).
