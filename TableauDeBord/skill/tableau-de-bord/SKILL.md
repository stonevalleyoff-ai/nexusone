---
name: tableau-de-bord
description: Lire et alimenter l'appli Android « Tableau de bord » de Romain (tâches, rendez-vous, échéances, conseils, documents, sujets d'actualité, expéditeurs à prévenir), dont les données vivent dans son Google Drive, dossier « Tableau de bord ». Utilise cette skill dès que Romain parle de son tableau de bord, de « l'appli », de ses tâches ou de ce qu'il a à faire, demande d'ajouter, rappeler, noter ou planifier quelque chose (« ajoute une tâche », « rappelle-moi de… », « mets un rendez-vous », « note ce conseil »), veut ranger un document dans ses papiers, suivre un sujet dans ses actualités, ou demande ce qui est en retard, prévu cette semaine, ou à qui signaler son changement d'adresse mail — même s'il ne prononce pas le mot « tableau de bord ».
---

# Tableau de bord (appli de Romain)

L'appli Android de Romain affiche ce que lui préparent ses tris de mails par Claude. Tout passe par des **fichiers JSON dans son Google Drive** : l'appli les lit à chaque **Actualiser**. Une conversation ne parle jamais directement à l'appli ; elle lit et écrit ces fichiers.

Il faut le connecteur **Google Drive** (et **Google Calendar** pour les rendez-vous). S'ils manquent, le dire et proposer de les connecter ; ne rien inventer.

## Où sont les données

Dossier Drive « Tableau de bord » : ID `1VPyS80MAIqZa9JpLlSm5PZyxaHtxg7aL`.

| Fichier | Écrit par | Cette skill peut… |
|---|---|---|
| `synthese-gmail-AAAA-MM-JJ.json` | tri Gmail du matin (6h42) | **lire seulement** |
| `synthese-laposte-AAAA-MM-JJ.json` | tri Gmail (boîte laposte.net relayée) | **lire seulement** |
| `synthese-claude-AAAA-MM-JJ.json` | **cette skill** (conversations) | lire et écrire |
| `retours.json` | l'appli (tâches cochées, reportées, notes, questions) | **lire seulement, jamais modifier** |
| sous-dossiers « À trier », « Relais mails » | l'appli | ne pas toucher |

Documents rangés : dossier « Pièces jointes Gmail » (ID `1hjpan16e1q9PohbBuPOf7Xj6Wy5X9YoR`), un sous-dossier par mois nommé exactement `AAAA-MM`.

Formats complets et exemples : `references/formats.md` (à lire avant d'écrire un fichier).

## Ce que Romain peut demander

### 1. « Qu'est-ce que j'ai à faire ? » — lire l'état
1. `search_files` dans le dossier : prendre la plus récente `synthese-gmail-*`, `synthese-laposte-*` et `synthese-claude-*` ; les lire (`download_file_content`), plus `retours.json`.
2. Tâches ouvertes = toutes les tâches des trois fichiers, **moins** celles dont l'`id` est marqué `fait` ou `ignore` dans `retours.json` ; appliquer les reports (`reporte` → `nouvelle_echeance`) et tenir compte des `note`.
3. Répondre court, trié : en retard, aujourd'hui, cette semaine, plus tard, sans date ; avec la source (Gmail, La Poste, Claude). Puis les rendez-vous/échéances à venir (`echeances`) et, si utile, les conseils récents.

Autres lectures possibles : conseils (`conseils`), documents récents (`documents`), sujets d'actualité (`centres_interet`), **expéditeurs à prévenir** du changement d'adresse laposte.net (`expediteurs` de la synthèse La Poste : classes `priorite`, `a_changer`, `personne`, `inutile`).

### 2. Ajouter, modifier ou retirer une tâche
Toujours dans `synthese-claude` (voir « Écrire synthese-claude » plus bas). Une tâche :
`{"id":"cl-AAAAMMJJ-HHMMSS","titre":"…","action":"ce qu'il faut faire concrètement","echeance":"AAAA-MM-JJ" ou null,"priorite":"haute|moyenne|basse","statut":"a_faire","source":{"expediteur":"Conversation avec Claude","objet":"<sujet de la conversation>","date":"AAAA-MM-JJ"}}`
- Titre court (≤ 60 caractères), action concrète ; `priorite` haute seulement si c'est urgent ou coûteux à rater.
- Date relative (« vendredi », « dans 15 jours ») → calculer la date exacte (fuseau Europe/Paris) et la dire à Romain.
- Modifier/retirer : seulement les tâches de `synthese-claude`. Les tâches venues des tris (`gm-…`, `lp-…`, `dep-…`) ne se modifient pas ici : dire à Romain de les cocher ou reporter dans l'appli.

### 3. Rendez-vous et échéances
1. Avec Google Calendar (agenda principal, Europe/Paris) : chercher d'abord un événement du même sujet ce jour-là (anti-doublon). Rendez-vous → à l'heure (durée donnée, sinon 1 h), rappels 1 jour et 1 h avant. Échéance → journée entière, titre commençant par « ⏰ », rappel la veille. Jamais d'invité.
2. L'ajouter aussi dans `echeances` de `synthese-claude` avec l'`agenda_id` renvoyé ; si une action est à faire avant, ajouter aussi une tâche.
3. Sans Calendar : seulement l'échéance dans `synthese-claude` (sans `agenda_id`), et le signaler.

### 4. Conseils
Quand Romain veut garder un conseil ou une marche à suivre issue de la conversation : un élément de `conseils` dans `synthese-claude` — `{"id":"cl-c-AAAAMMJJ-HHMMSS","titre":"…","texte":"3 à 6 phrases utiles","lie_a":"<id de tâche>" ou null}`. Il apparaît dans le fil « Aujourd'hui » de l'appli (on le touche pour le lire). Garder au plus ~10 conseils dans le fichier : retirer les plus anciens.

### 5. Ranger un document
Fichier fourni dans la conversation ou déjà dans Drive : le lire pour savoir ce que c'est, puis le placer dans « Pièces jointes Gmail / AAAA-MM » (mois du document, sinon du jour ; créer le sous-dossier s'il manque) avec le titre « Organisme - objet.ext » (vérifier qu'un fichier du même nom n'existe pas déjà) : `create_file` (avec `disableConversionToGoogleType` = true) ou `copy_file` pour un fichier déjà dans Drive. L'ajouter à `documents` de `synthese-claude` : `{"titre","drive_id","type","date"}`. Si le document demande une action (facture à payer, échéance), créer aussi la tâche ou l'échéance. Ne pas utiliser le dossier « À trier » (réservé à l'appli).

### 6. Suivre un sujet dans les actualités
Ajouter le sujet à `centres_interet` de `synthese-claude` (1 à 4 mots utilisables comme recherche Google Actualités, ex. « voiture électrique »). L'appli le montre avec ✦ et charge les articles. Optionnel : 1 à 3 articles récents dans `actualites` (`{"titre","resume","lien","source","theme"}`), lien direct vers l'éditeur uniquement. Pour retirer un sujet : l'enlever de la liste (s'il vient d'un tri, Romain peut le masquer dans l'appli).

### 7. Ce que la skill ne peut pas faire
- **Finance** : les comptes du mois sont dans une base chiffrée **sur le téléphone**, pas dans Drive. On peut seulement relire l'historique importé de l'Excel (`finance-import.json`, figé à fin novembre 2026) si Romain le demande ; pour le mois en cours, il faut l'appli.
- Cocher une tâche des tris, poser une question au tri du matin, relever la boîte La Poste, lancer un tri : ça se fait **dans l'appli** (Tâches, « Demander à Claude », Actualiser).
- Ne jamais modifier `retours.json`, les synthèses Gmail/La Poste, ni les dossiers « À trier » et « Relais mails ».

## Écrire synthese-claude

1. Lire la plus récente `synthese-claude-*.json` (s'il n'y en a pas, partir de `{"version":1,"boite":"claude","taches":[]}`) et `retours.json`.
2. Repartir de **tout** son contenu (garder les champs qu'on ne touche pas). Retirer les tâches marquées `fait`/`ignore` dans `retours.json`, appliquer les reports, retirer les échéances passées et les documents de plus de 60 jours.
3. Faire la modification demandée. Mettre `genere_le` à l'heure actuelle (ISO avec fuseau, ex. `2026-11-29T14:05:00+01:00`).
4. Écrire le fichier dans un dossier de travail, **vérifier qu'il se relit** (`python3 -c "import json,sys; json.load(open(sys.argv[1]))" fichier`), calculer son sha256.
5. `create_file` : `title` = `synthese-claude-<date du jour>.json`, `parentId` = `1VPyS80MAIqZa9JpLlSm5PZyxaHtxg7aL`, `contentMimeType` = `application/json`, `disableConversionToGoogleType` = true, `base64Content` = `sha256:<hash>:<chemin absolu>` (ou le contenu en base64 si cette référence n'est pas disponible). Si un fichier du même titre existait déjà (même jour), mettre l'ancien à la corbeille (`trash_file`) **après** avoir créé le nouveau. Mettre à la corbeille les `synthese-claude-*` de plus de 30 jours.
6. Dire à Romain ce qui a été ajouté (titre, date) et qu'il le verra en touchant **Actualiser** dans l'appli.

## Règles
- Français, réponses courtes, lisibles sur téléphone.
- Jamais de numéro de carte, de mot de passe, d'IBAN ou de numéro de compte complet dans un fichier.
- Un champ = un type : `lie_a` est un seul id (ou null) ; plusieurs tâches liées → les joindre « id1, id2 ».
- En cas de doute sur une date ou une priorité, demander plutôt que deviner.
