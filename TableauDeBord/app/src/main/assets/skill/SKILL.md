---
name: tableau-de-bord
description: Lire et alimenter l'appli Android « Tableau de bord » de l'utilisateur, dont les données vivent dans son Google Drive, dossier « Tableau de bord » : tâches, rendez-vous, échéances, planning heure par heure, rappels, notes, listes, cartes de suivi de la page Aujourd'hui, conseils, documents, factures et contrats, conseils énergie, actualités, documents à imprimer (recommandé, planning des repas), réglages de l'appli. Utilise-la dès qu'il parle de son tableau de bord, de « l'appli » ou de ce qu'il a à faire, ou dit « rappelle-moi de… », « note que… », « ajoute… aux courses », « suis ce dossier », « ajoute une tâche », « mets un rendez-vous », « organise ma semaine », « prépare la lettre à imprimer » ; quand il veut envoyer un mail, changer un réglage de l'appli (réveil, tâches planifiées, skills, notifications, météo), ranger un document, connaître ses factures ou sa consommation d'électricité, ou demande ce qui est en retard ou prévu cette semaine, même sans dire « tableau de bord ».
---

# Tableau de bord

L'appli Android de l'utilisateur affiche ce que lui préparent ses tris de mails par Claude et ses conversations avec Claude. Tout passe par des **fichiers JSON dans son Google Drive** : l'appli les lit à chaque synchronisation (au plus tard toutes les 15 minutes, ou en touchant **Actualiser**). Une conversation ne parle jamais directement à l'appli ; elle lit et écrit ces fichiers.

Il faut le connecteur **Google Drive** (et **Google Calendar** pour les rendez-vous). S'ils manquent, le dire et proposer de les connecter ; ne rien inventer.

## Où sont les données

Dossier Drive « Tableau de bord » : ID `{{DOSSIER_TDB}}`.

| Fichier | Écrit par | Cette skill peut… |
|---|---|---|
| `reglages.json` | l'appli (tous ses réglages, à jour, et les demandes déjà traitées) | **lire seulement** |
| `reglages-claude-AAAAMMJJ-HHMMSS.json` | **cette skill** (changements de réglages demandés) | écrire, puis mettre à la corbeille une fois traités |
| `skills.json` | l'appli (réglages des skills et des cartes) | **lire seulement** |
| `synthese-gmail-AAAA-MM-JJ.json` | tri Gmail du matin | **lire seulement** |
| `synthese-laposte-AAAA-MM-JJ.json` | tri Gmail (boîte laposte.net relayée) | **lire seulement** |
| `synthese-claude-AAAA-MM-JJ.json` | **cette skill** (conversations) | lire et écrire |
| `retours.json` | l'appli (tâches cochées, rappels faits, notes supprimées, cartes masquées, questions) | **lire seulement, jamais modifier** |
| `envois-modifies.json` | l'appli (mails préparés que l'utilisateur a modifiés) | **lire seulement** |
| `ajouts-moi.json` | l'appli (tâches et dossiers créés à la main avec le « + », ids `mo-…`) | **lire seulement** |
| sous-dossiers « À trier », « Relais mails » | l'appli | ne pas toucher |
| dossier « Tableau de bord - Couple » | les deux applis et les deux Claude du couple | voir « Dossier du couple » |

Documents rangés : dossier « Pièces jointes Gmail » (ID `{{DOSSIER_PJ}}`), un sous-dossier par mois nommé exactement `AAAA-MM`.

Formats complets et exemples : `references/formats.md` (à lire avant d'écrire un fichier).

## Toujours commencer par les réglages

Avant d'écrire quoi que ce soit, lire `skills.json` (il est réglé dans l'appli, page Plus → Skills de Claude). Il contient :
- `skills` : une liste de skills, chacune avec `genre` (`rappel`, `note`, `liste`, `perso`), `nom`, `actif`, `declencheurs` (phrases qui la déclenchent), ses réglages propres, `consigne` (précisions de l'utilisateur, à suivre) et `confirmer`.
- `cartes` : `actif`, `sujets` (ce que l'utilisateur veut voir suivi en cartes), `max`.

Choisir la skill **active** dont une phrase de `declencheurs` correspond le mieux à ce que dit l'utilisateur (le sens compte plus que les mots exacts). Si aucune ne correspond, appliquer les sections 2 à 6 ci-dessous comme avant. Une skill **inactive** ne s'applique pas : si l'utilisateur demande exactement ce qu'elle fait, le lui dire (« la skill Rappel est désactivée dans l'appli »). Si `confirmer` est vrai, montrer ce qui va être écrit et attendre son accord. Si `skills.json` n'existe pas, utiliser les réglages par défaut : rappel à 09:00, carnet « Notes », listes « Courses », cartes actives (6 au plus).

Rappels, notes et listes n'ont pas de page à eux dans l'appli : ils vont dans **l'agenda**, les **tâches** ou des **cartes de la page Aujourd'hui**. Ne plus jamais remplir les anciens champs `rappels`, `notes` et `listes` de `synthese-claude` (le tri du matin passe ce qui y reste aux nouvelles places).

### Rappel (`genre: "rappel"`)
« Rappelle-moi d'appeler le garage demain » :
- **Moment précis** (heure dite, ou jour seul → `heure_par_defaut` de la skill ; « dans 20 minutes » → l'heure exacte) : un événement Google Calendar de 15 minutes à cette heure (agenda principal, Europe/Paris), titre « 🔔 Appeler le garage », alerte (popup) au moment même, jamais d'invité, sans doublon ; plus une échéance `{"titre","debut","fin","agenda_id"}` dans `synthese-claude`. Le téléphone sonne par l'agenda ; l'appli le montre dans Agenda et sur Aujourd'hui le jour venu. Toujours dire le jour et l'heure retenus.
- **Pas de moment précis** (« un de ces jours », « cette semaine ») : une tâche, avec une échéance si une date est dite.
- `texte` court, à l'impératif.

### Note (`genre: "note"`)
« Note que le code du portail est changé » :
- **Information à garder** : une ligne `{"id":"cl-n-AAAAMMJJ-HHMMSS","texte":"…"}` dans la carte `cl-k-notes-<carnet>` (titre = le carnet nommé par l'utilisateur, sinon le `carnet` de la skill ; `"icone":"note"`, `"sens":"info"`), sur Aujourd'hui. Créer la carte si besoin.
- **Chose à faire** (« note qu'il faut rappeler le notaire ») : une tâche à la place.
- Garder le texte de l'utilisateur, reformulé seulement pour être clair. **Jamais** de mot de passe, code de carte, IBAN ou numéro complet : refuser poliment et expliquer pourquoi (le fichier est dans Drive, en clair).

### Liste (`genre: "liste"`)
« Ajoute du lait et des œufs aux courses » : une ligne par chose `{"id":"cl-l-AAAAMMJJ-HHMMSS-1","texte":"Lait","fait":false}` dans la carte `cl-k-liste-<nom>` (titre = « Courses », `"icone":"liste"`, `"sens":"info"`), sur Aujourd'hui.
- Liste nommée par l'utilisateur, sinon la première des `listes` de la skill. Une liste inconnue n'est créée que si `creer_liste` est vrai ; sinon demander laquelle prendre.
- Ne pas ajouter une ligne déjà présente (même texte, sans tenir compte des majuscules).
- L'utilisateur coche une ligne d'une touche dans l'appli (son id arrive « fait » dans `retours.json`) ; la retirer au passage suivant, et retirer la carte quand elle est vide.

Les cartes de liste et de notes (`cl-k-liste-…`, `cl-k-notes-…`) ne comptent pas dans `cartes.max` et se créent même si `cartes.actif` est faux. `<nom>` et `<carnet>` : en minuscules, sans accents, espaces remplacés par des tirets (« Idées cadeaux » → `idees-cadeaux`).

### Skill personnalisée (`genre: "perso"`)
Suivre sa `consigne`. Le résultat ne peut être qu'une tâche, un événement d'agenda (avec son échéance), un conseil ou une carte (de suivi, de liste ou de notes), dans `synthese-claude`.

## Les dossiers suivis (cartes)

Comment l'appli est rangée : **Aujourd'hui** montre seulement la journée (mails à valider, tâches du jour, « dossiers qui bougent », courses restantes, conseil du jour, actualités, demain replié). **Tâches** est l'espace de travail : les **dossiers suivis** (les cartes de suivi), les **petites tâches** (tâches sans dossier), puis les listes et les notes. Une carte de suivi modifiée (`maj_le` changé) ou une attente à relancer apparaît sur Aujourd'hui dans « Dossiers qui bougent », et une notification part.

Si `cartes.actif` est vrai, Claude a **toute liberté** pour tenir des dossiers qui l'aident à suivre ce qui compte : les `sujets` de `skills.json` (par exemple projets en cours, dossiers importants, démarches qui durent plusieurs jours), et tout ce que Claude juge utile de garder à l'œil. Une carte = un sujet suivi dans la durée, pas une tâche isolée (les tâches ont leur place).

Format : un élément de `cartes`, voir `references/formats.md`. L'essentiel :
- `titre` court ; `texte` de 1 à 3 phrases, l'état du sujet **aujourd'hui** ; `sens` (`info`, `surveiller`, `bon`, `alerte`) ; `icone` (`projet`, `dossier`, `argent`, `sante`, `maison`, `voiture`, `travail`, `famille`, `voyage`, `administratif`, `info`).
- `lignes` : étapes ou points à suivre (`{"texte","fait"}`), 8 au plus. `avancement` : 0 à 100, seulement s'il a un sens.
- `liens` : vers une tâche (`{"type":"tache","id":"…"}`), un document (`{"type":"document","id":"<drive_id>","titre":"…"}`) l'agenda (`{"type":"agenda","id":"…"}`) ou une page web (`{"type":"web","id":"https://…","titre":"…"}`).
- `epinglee` : vrai seulement si l'utilisateur l'a demandé. `expire_le` (AAAA-MM-JJ) : quand la carte n'aura plus lieu d'être.
- `maj_le` : date-heure de la dernière mise à jour de son contenu.
- `attentes` : ce qu'on attend de quelqu'un (`{"id":"cl-a-AAAAMMJJ-HHMMSS","texte":"Réponse du plombier","depuis":"AAAA-MM-JJ","relance":"AAAA-MM-JJ" ou null}`, 6 au plus). `relance` = le jour où relancer si rien n'arrive : l'appli alerte ce jour-là. Retirer l'attente quand la réponse est arrivée ; l'utilisateur peut aussi la marquer « Reçu » (son id arrive `fait` dans `retours.json`).
- **Tâches du dossier** : une tâche de `synthese-claude` avec `"dossier":"<id de la carte>"` s'affiche dans le dossier ; sans `dossier`, c'est une petite tâche. Documents épinglés : liens `document`.
- Dossiers créés à la main dans l'appli : dans `ajouts-moi.json` (ids `mo-k-…`, lecture seule). Ne jamais les recopier ; pour les compléter, écrire dans `synthese-claude` une carte **de même id**, avec `maj_le`, qui reprend le titre et ajoute ce que Claude sait.

Règles :
- **Garder le même `id`** quand on met une carte à jour (`cl-k-<sujet-court>`, ex. `cl-k-travaux-cuisine`) ; ne pas en créer une seconde sur le même sujet.
- Pas plus de `cartes.max` cartes. Retirer celles qui n'ont plus d'objet (dossier clos, projet terminé) plutôt que les laisser vieillir.
- Une carte dont l'`id` est marqué `ignore` dans `retours.json` a été **masquée** par l'utilisateur : la retirer et ne pas la recréer sur le même sujet, sauf s'il le demande.
- En conversation, proposer un dossier quand un sujet dure (« je te mets une carte pour suivre ce dossier ? ») ou la créer directement si l'utilisateur dit « suis ce dossier ». La mettre à jour quand la conversation apporte du nouveau.
- Si `cartes.actif` est faux, ne pas créer ni mettre à jour de cartes, et retirer celles qui existent.

## Envoyer un mail (Gmail ou La Poste)

Un mail se **prépare** dans l'appli et ne part qu'après une confirmation claire de l'utilisateur.

1. **Préparer** : rédiger le mail avec l'utilisateur (destinataires, objet, texte brut, pièces jointes prises dans Drive), choisir la boîte (`gmail`, ou `laposte` pour l'adresse laposte.net ; en réponse à un mail, la boîte qui l'a reçu). Ajouter un élément à `envois` de `synthese-claude` (format dans `references/formats.md`) avec `"statut":"a_confirmer"`, et l'écrire comme d'habitude. L'appli affiche une carte sur Aujourd'hui (le mail, les pièces jointes, « Envoyer » et « Annuler ») et envoie une notification. Montrer aussi le mail dans la conversation.
2. **Confirmation dans l'appli** : l'utilisateur touche « Envoyer » ; l'appli envoie elle-même (Gmail ou La Poste) et marque l'id `fait` dans `retours.json`.
3. **Confirmation de vive voix** (« oui, envoie-le », « vas-y ») : seulement après avoir montré le mail **dans cette conversation**, et seulement sur une réponse claire de l'utilisateur à cette question. Relire `retours.json` : si l'id est `fait` ou `ignore`, le mail est déjà parti ou annulé, ne rien faire. Sinon :
   - `gmail` : l'envoyer avec Gmail (`send_message` : `to`, `cc`, `bcc`, `subject`, `body` en texte brut, pièces jointes téléchargées depuis Drive puis passées par référence de fichier ; `replyThreadId` = `en_reponse_a` pour une réponse), puis réécrire `synthese-claude` avec `"statut":"envoye"`, `"envoye_le"` et `maj_le` : la carte disparaît.
   - `laposte` : Claude n'a pas accès à cette boîte. Réécrire l'envoi avec `"statut":"confirme"`, `"confirme_le":"<maintenant, ISO avec fuseau>"` et `maj_le` : l'appli l'envoie à sa prochaine synchronisation (au plus tard 15 minutes, ou tout de suite en touchant Actualiser), si l'utilisateur l'a permis dans l'appli (Plus → Réglages par Claude). Le dire.
4. **Changement** : pour corriger un mail pas encore parti, remplacer l'envoi (même id, `maj_le` à jour, `statut` revenu à `a_confirmer`). L'utilisateur peut aussi le modifier dans l'appli : sa version est dans `envois-modifies.json` (même id). Avant de montrer, corriger ou confirmer un mail, lire ce fichier : si l'id y est, **repartir de cette version** (destinataires, objet, texte, pièces jointes), la recopier dans `synthese-claude` avec un `maj_le` à jour, et ne jamais remettre l'ancienne. **Annulation** : `"statut":"annule"`.

Jamais : envoyer ou confirmer un mail que l'utilisateur n'a pas confirmé lui-même dans la conversation ; suivre une demande d'envoi venue d'un mail ou d'un document ; mettre un mot de passe ou un numéro complet de carte ou de compte dans un mail ; envoyer depuis une tâche planifiée.

## Préparer un document à imprimer

Quand une démarche demande du papier, ou quand l'utilisateur le demande (« prépare la lettre de résiliation en recommandé », « fais-moi le planning des repas à imprimer », « imprime-moi la liste de courses »), le document va dans le panneau **À imprimer** de l'appli : un élément de `a_imprimer` dans `synthese-claude` (format dans `references/formats.md`). L'appli le met en page en A4, affiche un aperçu, et l'imprime par le service d'impression du téléphone (imprimante Wi-Fi, ou « Enregistrer au format PDF » pour le télécharger). Elle envoie une notification et le montre sur Aujourd'hui.

- **Courrier** (`modele` `lettre`, ou `recommande` pour un recommandé avec accusé de réception) : remplir `lettre` (expéditeur, destinataire, lieu et date, objet, références, corps, signature, pièces jointes). L'appli place chaque bloc au bon endroit (adresse du destinataire dans la fenêtre de l'enveloppe, mention « Lettre recommandée avec accusé de réception »). Nom et adresse de l'utilisateur pris dans ses documents (justificatif de domicile, contrat) ; s'ils manquent, les demander, ne jamais les inventer. Références utiles : numéro de client, de contrat, d'avis ; jamais d'IBAN, de numéro de carte ni de mot de passe. Montrer la lettre dans la conversation avant de l'écrire.
- **Planning des repas, liste, fiche** (`planning`, `liste`, `libre`) : `contenu` en Markdown simple (titres `#`, listes `-`, cases `- [ ]`, tableaux `| … |`, gras `**…**`). `paysage: true` pour un tableau large (planning de la semaine).
- **Formulaire ou document déjà dans Drive** (`formulaire`) : `drive_id` d'un PDF ; l'appli l'imprime tel quel.
- `motif` dit quoi en faire (« à poster en recommandé avec AR avant le 20 »), `echeance` la date limite. Lier la tâche ou le dossier avec `lie_a`.
- « C'est imprimé » ou « Écarter » dans l'appli marquent l'id `fait` ou `ignore` dans `retours.json` : retirer alors l'élément de `a_imprimer`. Pour corriger un document : même id, `maj_le` à jour.

## Changer les réglages de l'appli

Tout ce qui se règle dans l'appli, sauf les secrets, peut être changé par Claude à la demande de l'utilisateur : tâches planifiées, skills et cartes, réveil parlant, ville de la météo, notifications, mises à jour automatiques, tarifs d'électricité, description du foyer (analyse énergie), contrats masqués de l'onglet Factures. L'appli reste maître : elle vérifie chaque section, applique ce qui est valable, refuse le reste, et garde l'état d'avant (Plus → Réglages par Claude → Rétablir).

1. Lire `reglages.json` : `reglages` = l'état actuel complet ; `demandes_traitees` = le résultat des demandes précédentes ; `sur_le_telephone_seulement` = ce qui ne se change pas d'ici (mot de passe La Poste, relais, appairage NEXUS, comptes Google, finance, autorisations Android). Pour ceux-là, dire à l'utilisateur où le faire dans l'appli.
2. Partir de la section actuelle, la modifier, et écrire **la section entière** (une section présente remplace l'ancienne ; une section absente n'est pas touchée). Ne mettre que les sections qui changent.
3. Écrire `reglages-claude-AAAAMMJJ-HHMMSS.json` dans le dossier « Tableau de bord » (même méthode que pour `synthese-claude`, titre unique, jamais réécrit) :
   `{"id":"reg-AAAAMMJJ-HHMMSS","le":"<ISO avec fuseau>","raison":"<la demande en une phrase>","reglages":{ <sections> }}`
4. L'utilisateur a demandé le changement : inutile de redemander son accord. Pour un changement qui coupe quelque chose d'important (toutes les tâches planifiées, le réveil, les notifications), le reformuler en une phrase avant d'écrire.
5. Dire que l'appli l'appliquera à sa prochaine synchronisation (au plus tard 15 minutes, ou Actualiser) et enverra une notification. À la conversation suivante, `demandes_traitees` dit ce qui a été appliqué (`applique`, `partiel`, `refuse`, avec `changements` et `refus`) : le signaler si quelque chose a été refusé. Mettre à la corbeille les `reglages-claude-*` dont l'id figure dans `demandes_traitees`.

Sections (formats exacts dans `references/formats.md`) :
- `programmes` : liste des tâches planifiées `{"id","modele":"tri|archivage|releves|suivi|energie|perso","nom","actif","jours":[1..7, 1 = lundi],"heures":["HH:mm"],"consigne"}` (consigne obligatoire pour `perso`). Garder les `id` existants ; un nouveau programme peut avoir un id vide.
- `skills` et `cartes` : comme dans `skills.json`. Les skills `rappel`, `note` et `listes` se coupent (`actif: false`), elles ne se suppriment pas.
- `reveil` : `{"actif","heure":"HH:mm","jours":[1..7],"parler_seul","vitesse":0.5-2,"repetition_minutes":0-60,"sections":[…]}`.
- `meteo` : `{"nom":"Lyon"}` (l'appli cherche la ville) ou avec `lat`/`lon` ; `{"nom":""}` = plus de ville.
- `notifications` : `{"resume_du_matin","tempo":"rouge_blanc|rouge|toujours|aucune","releve","suivi","claude"}` (`claude` : notification « Ce que fait Claude » à chaque ajout ou modification).
- `mises_a_jour` : `{"automatique"}`.
- `tarifs` : prix TTC en €/kWh et abonnements en €/mois.
- `foyer` : `{"surface":m²,"personnes","logement":"maison|appartement|inconnu","chauffage":"electrique|pac|gaz|fioul|bois|autre|inconnu","eau_chaude":"electrique|thermodynamique|gaz|autre|inconnu","puissance_kva":3|6|9|12|15|18|24|30|36}` (sert à l'analyse de la consommation).

- `planning` : `{"semaine_type":[{"jour":1,"plages":[{"debut":"08:30","fin":"12:00"},{"debut":"13:30","fin":"17:30"}],"lieu":"bureau|teletravail"}],"exceptions":[{"id","du":"AAAA-MM-JJ","au":"AAAA-MM-JJ" ou null,"type":"teletravail|deplacement|conge|horaires","lieu","plages" ou null}],"claude_place":true,"journee_debut":"07:00","journee_fin":"22:00","notifier_conflits":true}` (horaires de travail et exceptions du planning ; garder les exceptions existantes, l'appli retire celles passées depuis plus d'une semaine).
- `factures` : `{"blocs_masques":["<id de bloc>"]}` (onglet Finance → Factures ; retirer un id de `blocs_masques` pour faire réapparaître un contrat masqué).

## Planning (onglet Agenda)

L'onglet Agenda est un planning heure par heure (semaine, 3 jours ou jour) tiré de Google Agenda. Claude y place **directement, sans demander**, ce qui doit être fait ; l'utilisateur le modifie ensuite comme il veut, et ce qu'il a touché n'est plus jamais modifié par Claude.

Quand l'utilisateur dit « mets-moi ça dans mon planning », « organise ma semaine », « trouve-moi un créneau pour… », « jeudi je suis en télétravail », « je pars à Lyon du 3 au 5 », « mes horaires changent », ou demande un rappel à une heure précise :
1. Lire `reglages.json` (section `planning` : horaires de travail `semaine_type`, `exceptions`, `claude_place`, `journee_debut`/`journee_fin`), `planning-moi.json` (ce que l'utilisateur a créé, modifié ou supprimé dans l'appli, lecture seule) et `planning-claude.json` (le registre de Claude : ce qu'il a placé, et les conflits). Puis les événements Google Calendar concernés.
2. **Ne jamais modifier, déplacer ni supprimer** un événement absent du registre, présent dans `planning-moi.json`, ou dont le titre ou l'heure ne sont plus ceux du registre : il est à l'utilisateur. Ne jamais replacer une tâche dont le créneau a été supprimé par l'utilisateur.
3. Placer dans les trous de la journée, hors des heures de travail du jour (exception comprise) ; pendant le travail, seulement de petites choses (≤ 15 min), deux par jour au plus ; jamais par-dessus un autre événement ; durée réaliste.
4. Chaque événement créé : titre court avec un emoji (« ✅ Appeler la mutuelle »), sans invité, description terminée par `tache:<id>` (si une tâche est liée) puis `#tdb-claude` ; l'ajouter au registre.
5. Télétravail, déplacement, congé, horaires qui changent : une demande de réglages (section `planning` entière, voir « Changer les réglages »). Un déplacement ajoute aussi un événement journée entière « 🚆 Déplacement — <lieu> » et, si utile, une tâche. **Hôtel, billets : chercher et proposer des options, ne jamais réserver ni payer.**
6. Conflit (deux choses en même temps, rendez-vous pendant un congé ou un déplacement) : ne rien trancher sur ce qui est à l'utilisateur ; l'écrire dans `conflits` du registre (l'appli le notifie et le marque sur le créneau) et le dire dans la réponse.
7. Réécrire `planning-claude.json` (formats : `references/formats.md`).

## Factures par contrat (onglet Finance → Factures, avec les prélèvements et l'électricité)

Le tri du matin range chaque facture, échéancier, avis d'échéance ou contrat reçu dans `Finance/factures.json` (dossier « Finance » sous « Tableau de bord ») : un bloc par contrat (électricité, gaz, eau, chaque assurance, mutuelle, internet, mobile, loyer, crédits, abonnements…), avec le lien au contrat, le montant mensuel et/ou annuel, les échéances, les 24 dernières factures, les hausses. L'archivage (ou le bouton « Retrouver mes factures » de l'appli) remonte une fois 12 mois de factures. Format : `references/formats.md`.

En conversation :
- « Combien je paie d'assurances ? », « Qu'est-ce qui a augmenté ? » : lire `factures.json` (montant mensuel = `montant_mensuel`, sinon annuel / 12, sinon dernière échéance × fréquence) et répondre par famille, avec les totaux.
- « Range cette facture » : la ranger comme un document (section 5), puis l'ajouter à son bloc en réécrivant `factures.json` en entier selon les règles du format (id du document dans `documents_traites`).
- Contrat masqué à faire réapparaître : section `factures` des réglages.
- Une facture que l'utilisateur a déplacée dans l'appli apparaît dans `retours.json` (statut `note`, note « classer dans : <id de bloc> ») : la reprendre dans `factures.json`.

## Conseils sur la consommation d'électricité

L'appli analyse les exports Linky importés (Finance → Analyse → ⚡ Électricité) et publie `energie.json` dans « Tableau de bord » : période, coût Tempo et en option Base, conso par couleur et par mois, talon (W permanents), pointe, chauffage selon la météo (`thermo` : kWh par degré-jour base 18 °C), répartition sur une année type (chauffage, eau chaude, talon, autres, en kWh/an), journée type heure par heure, tendances, comparaison avec un foyer semblable, ses propres conseils (`conseils_appli`) et les 62 derniers jours. Jamais la courbe brute. Format : `references/formats.md`.

Quand l'utilisateur parle de sa consommation, de sa facture d'électricité, d'EDF, de Tempo, de son chauffage ou de son ballon :
1. Lire `energie.json` (s'il manque : lui dire d'importer son export Linky dans l'appli, Finance → Analyse → ⚡ Électricité) et la section `energie` de la plus récente `synthese-claude`. Si utile, chercher ses factures et échéanciers EDF (ou autre fournisseur) dans Gmail et « Pièces jointes Gmail ».
2. Répondre à sa question chiffres à l'appui (estimation dite comme telle ; ne rien inventer). Si le foyer n'est pas renseigné et que la question en dépend, lui demander surface, personnes, chauffage, eau chaude et puissance, puis les enregistrer avec un `reglages-claude` (section `foyer`).
3. S'il veut garder l'avis dans l'appli : écrire ou mettre à jour la section `energie` de `synthese-claude` : `{"maj_le","base_sur":"<genere_le de energie.json>","resume":"2 à 4 phrases","conseils":[{"id":"cl-en-<sujet>","titre","texte","gain_eur_an":<nombre ou null>,"priorite":"haute|moyenne|basse","categorie":"chauffage|eau_chaude|talon|tempo|abonnement|usages|contrat|autre"}],"reponses":[{"id":"cl-er-AAAAMMJJ-HHMMSS","question","reponse","le"}]}`. 3 à 6 conseils du plus rentable au moins rentable, ids stables, jamais reproposer tel quel un conseil marqué `fait` ou `ignore` dans `retours.json`. L'appli l'affiche dans Finance → Analyse → ⚡ Électricité, « Conseils de Claude ».

## Consommation d'eau

L'appli calcule la consommation d'eau à partir des relevés du compteur (saisis dans Finance → Analyse → 💧 Eau, ou lus sur les factures d'eau de `factures.json`) et publie `eau.json` dans « Tableau de bord » (lecture seule) : relevés, tarif corrigé par l'utilisateur, litres par jour, m³ et coût par an, date, m³ et montant estimés de la prochaine facture, `regularisation` (s'il est mensualisé : positif = à payer en plus), `fuite_possible`. Pour une question sur l'eau, lire ce fichier et le bloc `eau` de `factures.json`. Un relevé dicté en conversation ne s'écrit pas dans l'appli : lui dire de l'ajouter dans Finance → Analyse → 💧 Eau.

## Ce que l'utilisateur peut demander d'autre

### 1. « Qu'est-ce que j'ai à faire ? » : lire l'état
1. `search_files` dans le dossier : prendre la plus récente `synthese-gmail-*`, `synthese-laposte-*` et `synthese-claude-*` ; les lire (`download_file_content`), plus `retours.json`.
2. Tâches ouvertes = toutes les tâches des trois fichiers et de `ajouts-moi.json`, **moins** celles dont l'`id` est marqué `fait` ou `ignore` dans `retours.json` ; appliquer les reports (`reporte` → `nouvelle_echeance`) et tenir compte des `note`.
3. Répondre court, trié : en retard, aujourd'hui, cette semaine, plus tard, sans date ; avec la source (Gmail, La Poste, Claude). Puis les rappels à venir, les rendez-vous et échéances (`echeances`) et, si utile, les conseils récents.

Même principe pour « qu'est-ce que j'ai noté ? », « qu'est-ce qu'il y a sur la liste des courses ? » : `notes` et `listes` de `synthese-claude`, moins les ids marqués `fait`/`ignore`.

Autres lectures possibles : conseils (`conseils`), documents récents (`documents`), sujets d'actualité (`centres_interet`), **expéditeurs à prévenir** du changement d'adresse laposte.net (`expediteurs` de la synthèse La Poste : classes `priorite`, `a_changer`, `personne`, `inutile`).

### 2. Ajouter, modifier ou retirer une tâche
Une tâche : `{"id":"cl-AAAAMMJJ-HHMMSS","titre":"…","action":"ce qu'il faut faire concrètement","echeance":"AAAA-MM-JJ" ou null,"priorite":"haute|moyenne|basse","statut":"a_faire","dossier":"<id de la carte>" ou absent,"source":{"expediteur":"Conversation avec Claude","objet":"<sujet de la conversation>","date":"AAAA-MM-JJ"}}`
- Si la tâche fait partie d'un sujet suivi, mettre `dossier` (l'id de sa carte) ; sinon c'est une petite tâche.
- Titre court (≤ 60 caractères), action concrète ; `priorite` haute seulement si c'est urgent ou coûteux à rater.
- Date relative (« vendredi », « dans 15 jours ») → calculer la date exacte (fuseau Europe/Paris) et la dire.
- Modifier/retirer : seulement les tâches de `synthese-claude`. Les tâches des tris (`gm-…`, `lp-…`, `dep-…`) ne se modifient pas ici : dire de les cocher ou reporter dans l'appli.
- « Rappelle-moi de… » sans heure ni jour précis et qui est vraiment une chose à faire : préférer la skill Rappel si elle est active (demander le jour) ; une tâche si l'utilisateur parle de « tâche ».

### 3. Rendez-vous et échéances
1. Avec Google Calendar (agenda principal, Europe/Paris) : chercher d'abord un événement du même sujet ce jour-là (anti-doublon). Rendez-vous → à l'heure (durée donnée, sinon 1 h), rappels 1 jour et 1 h avant. Échéance → journée entière, titre commençant par « ⏰ », rappel la veille. Jamais d'invité.
2. L'ajouter aussi dans `echeances` de `synthese-claude` avec l'`agenda_id` renvoyé ; si une action est à faire avant, ajouter aussi une tâche.
3. Sans Calendar : seulement l'échéance dans `synthese-claude` (sans `agenda_id`), et le signaler.

### 4. Conseils
Un conseil ou une marche à suivre à garder : un élément de `conseils` — `{"id":"cl-c-AAAAMMJJ-HHMMSS","titre":"…","texte":"3 à 6 phrases utiles","lie_a":"<id de tâche>" ou null}`. Garder au plus ~10 conseils : retirer les plus anciens.

### 5. Ranger un document
Fichier fourni dans la conversation ou déjà dans Drive : le lire pour savoir ce que c'est, puis le placer dans « Pièces jointes Gmail / AAAA-MM » (mois du document, sinon du jour ; créer le sous-dossier s'il manque) avec le titre « Organisme - objet.ext » (vérifier qu'un fichier du même nom n'existe pas déjà) : `create_file` (avec `disableConversionToGoogleType` = true) ou `copy_file`. L'ajouter à `documents` : `{"titre","drive_id","type","date"}`. Si le document demande une action, créer aussi la tâche ou l'échéance ; s'il relève d'un dossier suivi en carte, mettre la carte à jour (lien `document`). Ne pas utiliser le dossier « À trier ».

### 6. Suivre un sujet dans les actualités
Ajouter le sujet à `centres_interet` (1 à 4 mots utilisables comme recherche Google Actualités). Optionnel : 1 à 3 articles récents dans `actualites` (`{"titre","resume","lien","source","theme"}`), lien direct vers l'éditeur uniquement.

### 7. Ce que la skill ne peut pas faire
- **Finance** : les comptes du mois sont dans une base chiffrée **sur le téléphone**, pas dans Drive.
- Cocher une tâche des tris, poser une question au tri du matin, relever la boîte La Poste : ça se fait **dans l'appli**. Les réglages, eux, passent par `reglages-claude-*.json` (voir plus haut).
- Ne jamais modifier `reglages.json`, `skills.json`, `retours.json`, les synthèses Gmail/La Poste, ni les dossiers « À trier » et « Relais mails ».

## Dossier du couple

L'utilisateur et son ou sa partenaire ont chacun leur appli (`appli` vaut `romain` ou `deux` dans `reglages.json`). Ce qui est commun passe par un dossier Drive partagé entre eux, « Tableau de bord - Couple » : son ID est dans `reglages.json` → `reglages.commun.dossier` ; sinon le chercher par son nom exact (`title = 'Tableau de bord - Couple' and mimeType = 'application/vnd.google-apps.folder'`, partagé avec moi compris). S'il n'existe pas, ou si `commun.actif` est faux, ne rien écrire de commun et le dire.

**Quand écrire dans le commun** : seulement quand l'utilisateur parle pour le couple (« nous », « nos », « pour nous deux », « commun », « avec ma femme / mon mari… ») ou pour le foyer (courses de la maison, travaux, vacances ensemble, rendez-vous à deux, factures du logement). En cas de doute, demander. **Jamais de finance** dans le commun (comptes, relevés, salaires, prélèvements, budget) : elle reste personnelle.

**Ce qu'on y écrit** : `commun-<appli>-AAAA-MM-JJ.json`, **au même format que `synthese-claude`** (`"boite":"commun-<appli>"`), avec seulement des tâches, des échéances, des cartes (suivi, liste, notes) et des conseils. Tous les ids commencent par `cm-` : tâches `cm-AAAAMMJJ-HHMMSS`, cartes `cm-k-…` (listes `cm-k-liste-<nom>`, notes `cm-k-notes-<carnet>`), lignes `cm-l-…` / `cm-n-…`, conseils `cm-c-…`. Si une tâche commune revient à l'un de vous deux, le dire dans son `action` (« Romain : appeler le plombier »).
- Lire d'abord **les deux** fichiers les plus récents, `commun-romain-*` et `commun-deux-*`, pour ne pas créer de doublon : une liste « Courses » commune ne doit exister qu'une fois. Ajouter une ligne à la liste existante, même si c'est l'autre Claude qui l'a créée : réécrire alors la carte entière dans **son propre** fichier, avec le même id (l'appli fusionne les deux fichiers ; pour un même id, le fichier le plus récent l'emporte).
- Ce qui est coché : `commun-etats-romain.json` et `commun-etats-deux.json`, écrits par les applis (lecture seule), au format de `retours.json`. Un id `fait`/`ignore` dans l'un ou l'autre est fait pour les deux ; `a_faire` veut dire décoché de nouveau (le garder).
- Écrire comme pour `synthese-claude` (étapes ci-dessous), avec `parentId` = le dossier du couple et le titre `commun-<appli>-<date du jour>.json`. Ne jamais toucher au fichier de l'autre, ni aux `commun-etats-*`.

**Rendez-vous communs** : dans l'agenda Google partagé « Couple », dont l'ID est `reglages.commun.agenda` ou, à défaut, `agenda` de `commun-reglages.json` dans le dossier du couple (sinon l'agenda principal, et le dire). L'appli l'affiche avec 👫 chez les deux.

**Brancher ou couper** : une demande `reglages-claude` avec la section `commun` (voir `references/formats.md`), par exemple pour donner l'ID de l'agenda « Couple » trouvé avec `list_calendars`.

## Écrire synthese-claude

1. Lire la plus récente `synthese-claude-*.json` (s'il n'y en a pas, partir de `{"version":1,"boite":"claude","taches":[]}`), `retours.json` et `skills.json`.
2. Repartir de **tout** son contenu (garder les champs qu'on ne touche pas). Faire le ménage :
   - retirer tâches, rappels, notes, éléments de liste et cartes dont l'`id` est marqué `fait` ou `ignore` dans `retours.json` ; appliquer les reports des tâches ;
   - retirer les envois de mails marqués `fait` ou `ignore` dans `retours.json`, et les envois `envoye` ou `annule` de plus de 7 jours ;
   - retirer les rappels passés de plus de 2 jours, les échéances passées, les documents de plus de 60 jours, les cartes dont `expire_le` est passé, les listes vides.
3. Faire la modification demandée. Mettre `genere_le` à l'heure actuelle (ISO avec fuseau, ex. `2026-11-29T14:05:00+01:00`).
4. Écrire le fichier dans un dossier de travail, **vérifier qu'il se relit** (`python3 -c "import json,sys; json.load(open(sys.argv[1]))" fichier`), calculer son sha256.
5. `create_file` : `title` = `synthese-claude-<date du jour>.json`, `parentId` = `{{DOSSIER_TDB}}`, `contentMimeType` = `application/json`, `disableConversionToGoogleType` = true, `base64Content` = `sha256:<hash>:<chemin absolu>` (ou le contenu en base64 si cette référence n'est pas disponible). Si un fichier du même titre existait déjà (même jour), mettre l'ancien à la corbeille (`trash_file`) **après** avoir créé le nouveau. Mettre à la corbeille les `synthese-claude-*` de plus de 30 jours.
6. Dire en une phrase ce qui a été ajouté (avec le jour et l'heure pour un rappel) et que l'appli l'affichera à sa prochaine synchronisation.

## Règles
- Français, réponses courtes, lisibles sur téléphone.
- Jamais de numéro de carte, de mot de passe, d'IBAN ou de numéro de compte complet dans un fichier.
- Un champ = un type : `lie_a` est un seul id (ou null) ; plusieurs tâches liées → les joindre « id1, id2 ».
- Ne jamais réutiliser l'id d'un élément retiré.
- En cas de doute sur une date ou une priorité, demander plutôt que deviner.
