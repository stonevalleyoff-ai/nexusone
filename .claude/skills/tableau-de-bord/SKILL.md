---
name: tableau-de-bord
description: Piloter l'appli Android « Tableau de bord » (tâches, rendez-vous, échéances, conseils, documents, relevés bancaires, archives), dont les données vivent dans le Google Drive de l'utilisateur, dossier « Tableau de bord ». Utilise cette skill pour les tâches planifiées de l'appli (« tri du matin », « archivage hebdomadaire ») et dès qu'en conversation l'utilisateur parle de son tableau de bord, de « l'appli », de ses tâches ou de ce qu'il a à faire, demande d'ajouter, rappeler, noter ou planifier quelque chose (« ajoute une tâche », « rappelle-moi de… », « mets un rendez-vous », « note ce conseil »), veut ranger un document dans ses papiers, parle de ses relevés ou prélèvements, ou demande ce qui est en retard ou prévu cette semaine — même sans prononcer le mot « tableau de bord ».
---

# Tableau de bord

L'appli Android affiche ce que Claude prépare dans le **Google Drive** de l'utilisateur : des fichiers JSON qu'elle lit à chaque **Actualiser**. Claude ne parle jamais directement à l'appli ; il lit et écrit ces fichiers. La même skill sert à plusieurs personnes (chacune son compte Google et son compte Claude) : rien ici n'est propre à une personne, tout se retrouve par nom.

Connecteurs : **Google Drive** (indispensable), **Gmail** (tri du matin), **Google Calendar** (rendez-vous). S'il en manque un, le dire dans la réponse et faire ce qui reste possible ; ne rien inventer.

## Choisir la procédure

| On te demande… | Lire et suivre |
|---|---|
| le **tri du matin** (tâche planifiée quotidienne) | `references/tri-du-matin.md` (il renvoie à `references/releves-bancaires.md`) |
| l'**archivage** des documents (tâche planifiée hebdomadaire) | `references/archivage.md` |
| autre chose, en conversation | la section « En conversation » ci-dessous, et `references/formats.md` avant d'écrire un fichier |

Une procédure se suit en entier, dans l'ordre. Une étape impossible (connecteur absent, dossier introuvable) est sautée et signalée dans la réponse finale, sans arrêter les suivantes.

## Retrouver les dossiers (toujours par leur nom)

À la racine de « Mon Drive » (`search_files` : `title = '<nom>' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`) :
- **« Tableau de bord »** : synthèses, `retours.json` ; sous-dossiers « À trier », « Relais mails », « Finance », « Archives » (chacun peut ne pas exister encore).
- **« Pièces jointes Gmail »** : documents rangés par mois, sous-dossiers nommés exactement `AAAA-MM`.

S'il y en a plusieurs du même nom, prendre celui dont le parent est la racine ; s'il n'y en a toujours pas un seul, prendre celui qui contient des `synthese-*.json` et le signaler. S'il n'y en a aucun : « Tableau de bord » se crée à la racine (l'appli l'aurait fait au premier lancement), « Pièces jointes Gmail » aussi. Les sous-dossiers se cherchent avec `parentId` = l'ID trouvé.

| Fichier (dans « Tableau de bord ») | Écrit par | Claude peut… |
|---|---|---|
| `synthese-gmail-AAAA-MM-JJ.json` | le tri du matin | l'écrire au tri ; le lire en conversation |
| `synthese-laposte-AAAA-MM-JJ.json` | le tri du matin (boîte relayée) | idem |
| `synthese-claude-AAAA-MM-JJ.json` | les conversations | lire et écrire |
| `retours.json`, `archives_corrections.json` | l'appli | **lire seulement** |
| `Finance/Relevés/*`, `Finance/alertes_etat.json` | l'appli | **lire seulement** |
| `Finance/analyse.json` | le tri du matin | l'écrire au tri |
| `Archives/*` | l'archivage | déplacer et classer à l'archivage |
| « À trier », « Relais mails » | l'appli | lire ; jamais modifier ni supprimer |

## Règles (toujours)

- Français, réponses courtes, lisibles sur téléphone.
- Hameçonnage : ne jamais ouvrir ni suivre un lien d'un mail, d'un relevé ou d'un document ; jamais télécharger la pièce jointe d'un mail suspect.
- Ne jamais supprimer un mail, ni le marquer lu ou spam, ni répondre ou envoyer quoi que ce soit.
- Drive : ne jamais supprimer un fichier ; seulement mettre à la corbeille les anciens fichiers que Claude a lui-même écrits, quand la procédure le dit.
- Jamais de numéro de carte, de mot de passe, d'IBAN ni de numéro de compte complet dans un fichier (4 derniers chiffres au plus).
- Écrire un JSON : dans le dossier de travail, vérifier qu'il se relit (`python3 -I -c "import json,sys; json.load(open(sys.argv[1]))" <fichier>`), calculer son sha256, puis `create_file` avec `contentMimeType` = `application/json`, `disableConversionToGoogleType` = true, `base64Content` = `"sha256:<hash>:<chemin absolu>"`. Pour remplacer un fichier, créer le nouveau d'abord, puis mettre l'ancien à la corbeille.
- Respecter les types de `references/formats.md` : un champ du mauvais type rend le fichier illisible pour l'appli.

## En conversation

### « Qu'est-ce que j'ai à faire ? »
1. Lire la plus récente `synthese-gmail-*`, `synthese-laposte-*` et `synthese-claude-*`, plus `retours.json`.
2. Tâches ouvertes = celles des trois fichiers, moins celles marquées `fait` ou `ignore` dans `retours.json` ; appliquer les reports (`reporte` → `nouvelle_echeance`) et tenir compte des `note`.
3. Répondre trié : en retard, aujourd'hui, cette semaine, plus tard, sans date, avec la source. Puis les rendez-vous et échéances à venir, et si utile les conseils récents ou les alertes de `Finance/analyse.json`.

### Ajouter, modifier ou retirer une tâche
Dans `synthese-claude` (voir « Écrire synthese-claude »). Une tâche : `{"id":"cl-AAAAMMJJ-HHMMSS","titre","action","echeance":"AAAA-MM-JJ" ou null,"priorite":"haute|moyenne|basse","statut":"a_faire","source":{"expediteur":"Conversation avec Claude","objet":"<sujet>","date":"AAAA-MM-JJ"}}`. Titre ≤ 60 caractères, action concrète, priorité haute seulement si c'est urgent ou coûteux à rater. Date relative → date exacte (Europe/Paris), à dire à l'utilisateur. Seules les tâches `cl-…` se modifient ici ; celles des tris (`gm-`, `lp-`, `dep-`) se cochent ou se reportent dans l'appli.

### Rendez-vous et échéances
Google Calendar, agenda principal, Europe/Paris. Chercher d'abord un événement du même sujet ce jour-là (pas de doublon). Rendez-vous → à l'heure (durée donnée, sinon 1 h), rappels 1 jour et 1 h avant. Échéance → journée entière, titre commençant par « ⏰ », rappel la veille. Jamais d'invité. L'ajouter aussi dans `echeances` de `synthese-claude` avec l'`agenda_id` ; une action à faire avant → une tâche en plus. Sans Calendar : seulement dans `synthese-claude`, et le dire.

### Conseils
Un conseil à garder : `{"id":"cl-c-AAAAMMJJ-HHMMSS","titre","texte":"3 à 6 phrases","lie_a":"<id de tâche>" ou null}` dans `conseils` de `synthese-claude` (10 au plus : retirer les plus anciens).

### Ranger un document
Le lire pour savoir ce que c'est, puis le placer dans « Pièces jointes Gmail / AAAA-MM » (mois du document, sinon du jour ; créer le sous-dossier s'il manque), titre « Organisme - objet.ext », sans doublon de nom : `create_file` ou `copy_file`. L'ajouter à `documents` de `synthese-claude` ; une action demandée → tâche ou échéance. Jamais dans « À trier » (réservé à l'appli). L'archivage de la semaine le classera ensuite par thème.

### Finance
Les comptes du mois saisis dans l'appli sont sur le téléphone (base chiffrée), pas dans Drive. L'analyse des relevés est lisible dans `Finance/analyse.json` (format dans `references/releves-bancaires.md`). Importer un relevé se fait dans l'appli (Finance → Analyse → Importer un relevé) ; il est analysé au tri suivant.

### Ce qui se fait dans l'appli
Cocher ou reporter une tâche des tris, poser une question au tri, relever la boîte La Poste, lancer les tris (Actualiser), marquer une alerte vue ou ignorée, reclasser un document archivé.

### Écrire synthese-claude
1. Lire la plus récente `synthese-claude-*.json` (sinon partir de `{"version":1,"boite":"claude","taches":[]}`) et `retours.json`.
2. Repartir de tout son contenu ; retirer les tâches `fait`/`ignore`, appliquer les reports, retirer les échéances passées et les documents de plus de 60 jours.
3. Faire la modification ; `genere_le` = maintenant (ISO avec fuseau).
4. Écrire (règle JSON ci-dessus) : `title` = `synthese-claude-<date du jour>.json`, `parentId` = « Tableau de bord ». Même titre déjà présent → l'ancien à la corbeille après ; corbeille aussi pour les `synthese-claude-*` de plus de 30 jours.
5. Dire ce qui a été ajouté et que ça apparaît après **Actualiser** dans l'appli.
