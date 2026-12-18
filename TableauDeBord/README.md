# Tableau de bord

Appli Android personnelle qui affiche ce que Claude tire chaque matin de tes boîtes mail : tâches, échéances, documents et conseils.

- Les données viennent du dossier Google Drive « Tableau de bord », écrit par Claude : l'appli lance elle-même ses tâches (tri du matin, archivage, analyses) aux heures choisies (voir « Tâches planifiées dans l'appli »).
- L'appli ne lit pas tes mails Gmail : c'est Claude qui les trie. Seule la boîte laposte.net, si tu la configures, est relevée par le téléphone (voir plus bas). Côté Google, l'appli demande : lecture de Drive, écriture de ses propres fichiers dans Drive (retours, demandes, dépôts, corrections), lecture de l'agenda.
- Tout reste sur le téléphone, dans une base chiffrée (SQLCipher) dont la clé est dans le coffre Android. Verrou par empreinte ou code. Pas de serveur, pas de statistiques.

## Mise en route (une seule fois, environ 30 minutes)

### 1. Créer ta clé de signature

La clé sert à signer l'appli. Google la reconnaît grâce à son empreinte SHA-1 : garde-la précieusement, sans elle il faudra tout reconfigurer.

Dans PowerShell (keytool est fourni avec Android Studio) :

```powershell
cd $HOME\Documents
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore tdb.jks -alias tdb -keyalg RSA -keysize 2048 -validity 10000
```

Choisis un mot de passe et note-le. Puis affiche l'empreinte SHA-1 :

```powershell
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -list -v -keystore tdb.jks -alias tdb
```

Copie la ligne `SHA1: AA:BB:...`.

### 2. Projet Google Cloud

1. Va sur https://console.cloud.google.com, connecté avec ton compte Google, et crée un projet « Tableau de bord ».
2. **API et services → Bibliothèque** : active **Google Drive API**, **Google Calendar API** et **Gmail API** (la dernière sert seulement à envoyer les mails préparés par Claude ; sans elle, l'envoi Gmail depuis l'appli est refusé).
3. **Écran de consentement OAuth** : type **Externe**, nom « Tableau de bord », ton adresse en contact. Dans **Utilisateurs test**, ajoute ton adresse Gmail. Laisse l'appli en mode **Test**.
4. **Identifiants → Créer des identifiants → ID client OAuth** : type **Android**, nom de package `fr.rbb.tableaudebord`, empreinte SHA-1 de l'étape 1.

En mode Test, Google peut redemander ton accord environ une fois par semaine : l'appli affiche alors l'écran de connexion Google, il suffit de valider.

### 3. Dépôt GitHub

1. Le code vit dans le sous-dossier `TableauDeBord/` du dépôt `nexusone`. Ce dépôt est **public** : jamais de mot de passe, de jeton ni de donnée personnelle dans le code ou les tests (exemples inventés seulement).
2. Le fichier `tdb.jks` n'est jamais envoyé (il est dans `.gitignore`).
3. Dans le dépôt : **Settings → Secrets and variables → Actions → New repository secret**, crée 4 secrets :

| Secret | Valeur |
| --- | --- |
| `KEYSTORE_BASE64` | le fichier tdb.jks encodé (commande ci-dessous) |
| `KEYSTORE_PASSWORD` | le mot de passe de l'étape 1 |
| `KEY_ALIAS` | `tdb` |
| `KEY_PASSWORD` | le même mot de passe |

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\Documents\tdb.jks")) | Set-Clipboard
```

(la valeur est copiée dans le presse-papiers, colle-la dans le secret).

### 4. Compiler et installer

- Onglet **Actions** du dépôt → **Build APK Tableau de bord** → **Run workflow** (ou tout simplement un nouveau `git push`).
- Quand c'est vert, télécharge `app-romain-release.apk` dans la dernière Release `tdb-N` (lien direct dans « Mise à jour automatique » plus bas) ; l'artefact `TableauDeBord-N` du run contient les mêmes APK.
- Ouvre l'APK sur le téléphone et autorise l'installation depuis cette source.

Au premier lancement : empreinte, puis écran Google pour autoriser Drive et l'agenda.

## Compiler sur ton PC (facultatif)

Ouvre le dossier dans Android Studio. Pour signer avec ta clé, crée un fichier `keystore.properties` à la racine (jamais commité) :

```
storeFile=C:/Users/<toi>/Documents/tdb.jks
storePassword=...
keyAlias=tdb
keyPassword=...
```

### Voir les écrans sans téléphone

```
./gradlew recordPaparazziRomainDebug -Pcaptures
```

Dessine chaque écran, en clair et en sombre, avec des données inventées (`app/src/captures/`), dans `app/src/test/snapshots/images/` (dossier non versionné). Sans `-Pcaptures`, rien de tout cela n'entre dans la compilation de l'appli.

## Maison : NEXUS et Home Assistant (page Plus → Maison)

L'appli est aussi l'appli téléphone de **NEXUS**, l'assistant qui tourne sur le PC de la maison (dossier `nexus/` de ce dépôt). Rien ne change pour Drive et les tris de Claude : la page **Maison** s'ajoute, et ne parle qu'à NEXUS, sur le réseau de la maison ou par son tunnel privé. Aucun cloud.

**Appairer, une fois :**

1. Sur le PC : `nexus serveur lancer --reseau` (ou le service), puis `nexus serveur appairer`. Il affiche un code (valable 10 minutes) et l'**empreinte de l'autorité de la maison**.
2. Dans l'appli, page Plus → Maison : l'adresse du PC (ex. `192.168.1.20` ; le port 8765 est pris par défaut), **Continuer**.
3. L'appli affiche l'empreinte qu'elle a reçue : elle doit être **exactement** celle du PC. Si elle diffère, quelqu'un s'interpose : annuler.
4. Le code du PC, puis **appairer**.

Ensuite l'appli ne fait confiance qu'à cette autorité pour parler à NEXUS (pas aux autorités publiques), et sa clé d'appareil est chiffrée dans le coffre du téléphone. **Oublier NEXUS** en bas de la page efface tout ; côté PC, `nexus serveur appareils` puis `nexus serveur revoquer N`.

**Dans la page :**

- en haut, les **propositions de NEXUS** : quand tu lui demandes dans la discussion « éteins la lumière du salon », il propose, et attend ton **Oui, fais-le** (ou **Non**). La ligne Maison de la page Plus porte un badge tant qu'une proposition attend ;
- le résumé de la maison : températures, ce qui est resté allumé ou ouvert, piles à changer, appareils injoignables ;
- les appareils par type : une bascule pour allumer ou éteindre, ouvrir ou fermer ; **−** et **+** pour la consigne d'un chauffage (de 7 à 25 °C, par demi-degré). Un appui est ta décision : NEXUS l'exécute tout de suite ;
- un cadenas sur les serrures, alarmes, portails et portes de garage : jamais commandés depuis NEXUS ;
- **Choisir ce que NEXUS peut commander…** : une case par appareil. Cochée, NEXUS peut le commander quand tu le lui demandes dans la discussion (après ton accord, par défaut).

La page se rafraîchit toutes les 20 secondes tant qu'elle est affichée, et plus du tout ensuite.

Code : `nexus/Nexus.kt` (réponses de NEXUS, adresse, empreinte), `nexus/ClientNexus.kt` (appairage, appels, confiance limitée à l'autorité de la maison), `ui/MaisonViewModel.kt`, `ui/screens/Maison.kt`. Tests : `nexus/NexusTest.kt` (`./gradlew testRomainDebugUnitTest`).

Pas encore essayé sur un vrai téléphone : l'appli a été compilée et ses tests passent, et chacune de ses requêtes a été rejouée contre un vrai NEXUS branché à un vrai Home Assistant.

## Échanges avec Claude

| Fichier dans Drive « Tableau de bord » | Écrit par | Lu par |
| --- | --- | --- |
| `synthese-gmail-AAAA-MM-JJ.json` | tri Gmail de Claude | l'appli (le plus récent) |
| `synthese-laposte-AAAA-MM-JJ.json` | tri laposte.net de Claude | l'appli (le plus récent) |
| `synthese-claude-AAAA-MM-JJ.json` | Claude en conversation (skill) et tri du matin | l'appli (le plus récent) |
| `skills.json` | l'appli (page Skills de Claude) | Claude, à chaque conversation et au tri |
| `reglages.json` | l'appli (tous ses réglages, à jour) | Claude, avant de changer un réglage |
| `reglages-claude-AAAAMMJJ-HHMMSS.json` | Claude (réglage demandé) | l'appli, qui vérifie puis applique |
| `retours.json` | l'appli | Claude, au tri suivant |

Dans `retours.json`, chaque tâche a un statut : `fait`, `ignore`, `reporte` (avec `nouvelle_echeance`) ou `note`. Une question posée avec « Demander à Claude » part tout de suite au relais s'il est configuré ; sinon (ou si l'envoi échoue) elle attend dans `retours.json` et Claude y répond dans les conseils du tri suivant.

## Skills de Claude (page Plus → Skills de Claude)

Quand tu parles à Claude sur claude.ai (« rappelle-moi d'appeler le garage demain », « note que… », « ajoute du lait aux courses »), la skill **tableau-de-bord** de ton compte écrit le résultat dans `synthese-claude-*.json` (et dans ton agenda pour un rappel), et l'appli l'affiche à la synchronisation suivante (au plus tard 15 minutes, ou Actualiser).

- **Réglages dans l'appli :** chaque skill a un nom, un interrupteur, ses phrases déclencheuses (une par ligne), ses réglages propres et des précisions libres pour Claude ; « Demander confirmation » fait que Claude montre ce qu'il va écrire avant de l'écrire. L'appli les envoie dans `skills.json` ; Claude les relit à chaque fois, donc rien à réinstaller quand tu les changes.
Rappels, notes et listes n'ont pas de page dans le menu : Claude les range là où ils servent.

- **Rappel :** à un moment précis (l'heure dite, ou l'heure par défaut quand seul le jour est dit), Claude crée un événement « 🔔 … » dans ton agenda Google avec une alerte à l'heure : c'est le téléphone qui sonne, et l'appli le montre dans Agenda et sur Aujourd'hui le jour venu. Sans moment précis, c'est une tâche.
- **Note :** une ligne dans la carte de son carnet (par défaut « Notes ») sur Aujourd'hui ; une note qui demande une action devient une tâche.
- **Listes :** une carte par liste sur Aujourd'hui (Courses, Cadeaux, Bricolage, la première par défaut ; Claude en crée une nouvelle si tu le permets). Touche une ligne pour la cocher (une seconde fois pour la décocher) ; Claude retire les lignes cochées à son passage, et la carte quand elle est vide. Les cartes de liste et de notes ne comptent pas dans le maximum de cartes et restent même si les cartes libres sont coupées.
- **Personnalisée :** ta propre consigne et tes phrases ; le résultat ne peut être qu'une tâche, un événement d'agenda, un conseil ou une carte.
- **Ce qui revient à Claude :** ligne cochée, carte masquée et tâche faite partent dans `retours.json` (`fait` ou `ignore`) ; Claude les retire et ne les recrée pas.
- **Anciens rappels, notes et listes :** les notes et listes déjà écrites s'affichent tout de suite en cartes ; les rappels déjà programmés sonnent encore par l'appli. Au tri suivant, Claude les passe dans l'agenda et les cartes.

**Installer la skill dans Claude (une fois) :** Plus → Skills de Claude → « Envoyer la skill tableau-de-bord ». L'appli prépare `tableau-de-bord.zip` avec les identifiants de **tes** dossiers Drive (le modèle est dans `app/src/main/assets/skill/`, sans aucun identifiant) ; enregistre-le, puis claude.ai → Réglages → Capacités → Skills → téléverser (il remplace l'ancienne). À refaire seulement quand une mise à jour de l'appli change ce modèle.

## Mails préparés par Claude (page Aujourd'hui)

Dis à Claude « réponds au garage que jeudi me va », « envoie la facture à la mutuelle » : il rédige le mail avec toi et le met dans `synthese-claude` (`envois`). Une **carte** apparaît en haut d'Aujourd'hui, avec une notification : la boîte d'envoi (Gmail ou La Poste), les destinataires, l'objet, le texte, les pièces jointes (touche-les pour les ouvrir), et les boutons **Annuler** et **Envoyer** (avec une confirmation).

- **Envoyer depuis l'appli :** l'appli envoie elle-même. Gmail passe par l'API Gmail (au premier envoi, Google demande le droit « envoyer des e-mails en ton nom », et la **Gmail API** doit être activée dans le projet Google Cloud) ; La Poste passe par `smtp.laposte.net` avec le mot de passe déjà rangé dans le coffre, et une copie va dans le dossier des messages envoyés. Les pièces jointes sont prises dans Drive (10 au plus, 20 Mo en tout).
- **Confirmer de vive voix :** après avoir vu le mail dans la conversation, dis « oui, envoie-le ». Un mail Gmail, Claude l'envoie lui-même ; un mail La Poste (Claude n'a pas accès à cette boîte) est marqué confirmé et l'appli l'envoie à la synchronisation suivante (au plus tard 15 minutes, ou Actualiser), avec une notification. Une confirmation de plus de 48 heures ne vaut plus. Ce départ sans toucher l'appli se coupe dans Plus → Réglages par Claude ; ce réglage reste sur le téléphone, Claude ne peut pas le changer.
- **Garde-fous :** un mail ne part jamais deux fois (son id est retenu avant l'envoi) ; adresses, objet et nombre de destinataires sont vérifiés avant ; les tâches planifiées (tri du matin, relais) peuvent préparer un mail mais jamais l'envoyer ni le confirmer, et la tâche relais de ton compte interdit toujours tout envoi.
- **Modifier avant d'envoyer :** le bouton « Modifier » de la carte ouvre le mail en entier : destinataires (séparés par des virgules), objet, texte, et pièces jointes (on peut en décocher ; pour en ajouter une, demande à Claude). Ta version remplace celle de Claude dans l'appli (pastille « ✏️ Modifié par toi »), repasse « à confirmer » (elle ne part qu'en touchant « Envoyer ») et est publiée dans `envois-modifies.json` pour que Claude reparte d'elle. « Version de Claude » annule tes changements. Si Claude réécrit le mail après toi, c'est sa nouvelle version qui s'affiche.
- **En cas d'échec**, la carte affiche la vraie cause de l'erreur (type et message, ou l'endroit où ça a cassé) ; le mail n'est pas marqué envoyé et peut être renvoyé.
- Code : `data/Envois.kt` (vérifications, modifications et composition testées dans `EnvoisTest`).

Pas encore essayé avec les vrais serveurs : l'envoi Gmail et l'envoi La Poste ont été compilés et leur composition testée, pas envoyés pour de vrai.

## À imprimer : courriers, recommandés, planning des repas (page Plus → À imprimer)

Quand une démarche demande du papier (lettre de résiliation en recommandé, contestation, formulaire à renvoyer), ou quand tu le demandes (« fais-moi le planning des repas de la semaine à imprimer »), Claude prépare le document dans `synthese-claude` (champ `a_imprimer`). L'appli :

- le montre sur **Aujourd'hui** (les deux plus pressés) et dans le panneau **Plus → À imprimer**, et envoie une notification ;
- le **met en page en A4** elle-même : un courrier a l'adresse du destinataire à la place de la fenêtre d'enveloppe et, pour un recommandé, la mention « Lettre recommandée avec accusé de réception » ; un planning ou une liste devient un tableau ou des cases à cocher (paysage si besoin) ; un formulaire déjà dans Drive est imprimé tel quel ;
- affiche un **aperçu**, puis **Imprimer** ouvre le service d'impression d'Android : ton imprimante Wi-Fi, ou « Enregistrer au format PDF » pour le télécharger ;
- pour un courrier, **Envoyer en recommandé en ligne** (ou « Envoyer par La Poste en ligne » pour une lettre simple) guide l'envoi sans imprimante : enregistrer la lettre et les pièces de la même démarche (`lie_a`) en PDF, signer, puis importer et payer sur laposte.fr. L'appli ouvre seulement la page, elle n'envoie et ne paie rien ; « C'est envoyé » retire le courrier ;
- « C'est imprimé » ou « Écarter » le retire (retour `fait` ou `ignore`), et Claude l'enlève de son fichier au passage suivant.

Le texte écrit par Claude n'est jamais exécuté : il est échappé, seule une petite partie du Markdown est reconnue, et la page s'affiche sans réseau ni script.

## Skill de Claude tenue à jour depuis Drive

Dans chaque compte claude.ai est installée une petite skill d'amorce « tableau-de-bord ». Au début de chaque conversation, elle lit le vrai mode d'emploi dans le dossier partagé « Tableau de bord - Couple », sous-dossier « Skill Claude » : `mode-emploi.md` (tiré de `app/src/main/assets/skill/SKILL.md`, les dossiers étant retrouvés par leur nom) et `formats.md` (tiré de `references/formats.md`). Après tout changement de ces deux fichiers, les republier dans ce dossier (remplacer les anciens) : plus besoin de réinstaller la skill. L'amorce n'est à réinstaller que si sa description (les mots qui la déclenchent) change.

## Réglages pilotés par Claude (page Plus → Réglages par Claude)

L'appli se règle aussi depuis Drive : dis à Claude « décale le réveil à 7 h 30 », « lance le tri à midi en semaine », « ajoute une skill pour les idées de cadeaux », « coupe les notifications Tempo », « mets la météo de Lyon »…

- **L'appli publie** `reglages.json` dans le dossier « Tableau de bord » : tous ses réglages à jour (tâches planifiées, skills, cartes, réveil parlant, ville de la météo, notifications, mises à jour automatiques, tarifs d'électricité) et le résultat des demandes de Claude.
- **Claude écrit** une demande `reglages-claude-<horodatage>.json` avec seulement les sections qui changent, chacune en entier.
- **L'appli décide** : à la synchronisation (ouverture, Actualiser, ou toutes les 15 minutes en arrière-plan), elle vérifie chaque section (heures, jours, modèles connus, consignes présentes, bornes), applique ce qui est valable, refuse le reste avec la raison, réarme les alarmes et envoie une notification. Les skills Rappel, Note et Listes se coupent mais ne se suppriment pas.
- **Retour en arrière** : Plus → Réglages par Claude liste les 20 derniers changements, avec ce qui a été refusé, et « Rétablir comme avant » remet les sections touchées.
- **Jamais par Drive** : mot de passe La Poste, adresse et jeton du relais, appairage NEXUS, comptes Google, finance (base chiffrée sur le téléphone) et autorisations Android. Ils ne figurent pas dans `reglages.json`.

L'appli ne lit Drive qu'en lecture seule pour ce qui n'est pas à elle : c'est Claude qui met ses demandes traitées à la corbeille. Formats : `app/src/main/assets/skill/references/formats.md`. Code : `data/ReglagesDrive.kt` (validation testée dans `ReglagesDriveTest`).

## Tâches : dossiers suivis, petites tâches, listes

L'onglet **Tâches** est l'espace de travail :

- **Dossiers suivis** : les cartes de suivi de Claude (projets en cours, démarches qui durent). Un dossier se déplie : état du sujet, étapes, **tâches du dossier**, **en attente** (un mail, un retour, une réponse, avec un jour de relance ; « Reçu » la retire), **documents** épinglés et liens. Menu : ajouter une tâche au dossier, clore le dossier. Claude les crée, les met à jour et les retire au tri et en conversation (« suis ce dossier ») ; la croix ou « Clore » le masque, Claude ne le recrée pas.
- **Petites tâches** : les tâches sans dossier. **Glisser vers la droite** = faite, **vers la gauche** = reportée à demain ; toucher ouvre le menu (reporter à une date, ignorer, noter).
- **Listes et notes** (Courses, carnets) : une touche coche ou décoche une ligne.
- Filtre **Tout / Moi / 👫 Nous** quand le couple est branché.
- Un seul bouton **+** : « Petite tâche » (avec une date : aucune, aujourd'hui, demain ou au choix) ou « Dossier à suivre » ; « Pour nous deux » le met dans le dossier commun. Ces ajouts partent dans `ajouts-moi.json` (ou `commun-moi-<appli>.json`) ; Claude peut reprendre un dossier créé ainsi et le compléter.

Réglages (Plus → Skills de Claude → Cartes) : interrupteur, ce que Claude doit suivre (texte libre) et le nombre de dossiers au plus. Format exact : `app/src/main/assets/skill/references/formats.md`.

## Navigation et apparence

Cinq onglets en bas : **Aujourd'hui**, **Tâches**, **Agenda**, **Documents**, **Finance**. Tout le reste (suivi administratif, expéditeurs à prévenir, réveil, météo, notifications, tâches planifiées, tris et consignes de Claude, boîte La Poste, mises à jour) est rangé dans la page **Plus**, ouverte par l'icône ☰ en haut à droite : chaque ligne y affiche son état du moment (heure du réveil, prochaine tâche planifiée, version installée…). Un point rouge sur l'icône signale une mise à jour disponible.

L'allure est la même sur tous les téléphones, en clair comme en sombre (l'appli suit le réglage du téléphone) : fond crème, cartes blanc chaud, vert sauge, caramel et terre cuite. Les couleurs ont toujours le même sens : rouge = en retard ou dépassement, ambre = à surveiller, vert = bonne nouvelle. Les polices Fraunces (titres) et Figtree (texte) sont libres (SIL Open Font License, textes dans `licences/`) et embarquées dans l'appli. Thème et composants communs : `ui/theme/Theme.kt` et `ui/Composants.kt`.

## Agenda : le planning heure par heure

L'onglet Agenda est un planning tiré de Google Agenda, en **semaine**, **3 jours** ou **jour** (flèches pour changer de période, « Aujourd'hui » pour revenir). Les heures de travail sont grisées ; en haut de chaque jour : journées entières, télétravail 🏠, déplacement 🚆, congé 🌴, tâches à échéance ✓. Un trait rouge marque l'heure qu'il est.

- **Lisible sur téléphone** : la vue **3 jours** s'ouvre par défaut, et l'appli garde la dernière vue choisie. En semaine, les colonnes gardent une largeur lisible et la grille défile de côté, calée sur aujourd'hui.
- **Agrandir** : pince la grille pour grandir ou réduire les heures ; la taille est gardée.
- **Changer de période** : glisse la grille vers la gauche ou la droite (en 3 jours et en jour), ou utilise les flèches.
- **Voir un jour en grand** : touche son en-tête, ou « +N autres » quand il y a plus de journées entières que de place.
- **Ajouter** : touche une case vide, l'événement commence à la demi-heure touchée.
- **Créneaux** : titre en gras et horaire dessous ; un créneau court tient sur une ligne. Ceux qui se chevauchent sont décalés en cascade au lieu d'être coupés en bandes étroites ; un conflit est entouré de rouge.

- **Claude organise** : au tri du matin (et quand tu le lui demandes : « organise ma semaine », « trouve-moi un créneau pour… »), il place **directement, sans demander**, tes tâches, démarches et rappels dans les trous de la semaine, hors de tes heures de travail ; pendant le travail, seulement de petites choses (15 min au plus, deux par jour au plus, plutôt vers midi). Ses créneaux sont marqués ✦.
- **Tu modifies comme tu veux** : touche un créneau pour le modifier (titre, jour, heures, lieu), le supprimer ou l'ouvrir dans Google Agenda ; touche une heure vide, ou +, pour ajouter quelque chose. Ce que tu crées, modifies ou supprimes est noté (`planning-moi.json`) : **Claude n'y touche plus jamais**, et ne replace pas une tâche dont tu as supprimé le créneau. Ce que tu changes directement dans Google Agenda est aussi respecté (Claude compare avec ce qu'il avait écrit). La première modification demande l'autorisation Google de modifier ton agenda.
- **Conflits** : deux choses en même temps sont encadrées en rouge avec ⚠ ; Claude signale aussi les conflits qu'il voit (rendez-vous pendant un congé ou un déplacement) sans rien trancher. Chaque conflit envoie **une notification**, une seule fois (canal « Planning : conflits »), sauf ceux que tu crées toi-même.
- **Mes horaires** (bouton 🕘) : semaine type (« 08:30-12:00 13:30-17:30 », case 🏠 pour un jour de télétravail habituel), plage de la journée, exceptions (télétravail, déplacement avec le lieu, congé, horaires changés), « Claude place lui-même » et « Me notifier des conflits ». Tout se dit aussi à Claude (« jeudi je suis en télétravail », « déplacement à Lyon du 3 au 5 ») : section `planning` de `reglages.json`. Pour un déplacement, Claude ajoute la journée au planning et peut chercher hôtel et trains, mais ne réserve et ne paie jamais.

## Aujourd'hui (page d'accueil)

Seulement la journée, pour se vider au fil des heures : les **mails préparés par Claude** en tête tant qu'ils ne sont pas envoyés, le résumé du jour, la météo et la couleur Tempo, puis :

- **Dossiers qui bougent** : un dossier nouveau, mis à jour par Claude ou dont une attente est à relancer. Toucher ouvre le dossier dans Tâches et l'alerte disparaît ; la croix la marque vue. Déplier le dossier dans Tâches compte aussi comme vu.
- **Raccourci courses**, seulement s'il reste quelque chose à acheter.
- **Aujourd'hui** : tâches du jour, en retard ou prioritaires (on les glisse comme dans Tâches), rendez-vous et échéances du jour, alertes bancaires, à anticiper.
- **Conseil du jour** (la dernière réponse de Claude à une question, sinon son dernier conseil), puis les **actualités** des newsletters résumées par Claude au tri.
- **Demain**, replié. En bas : « Demander à Claude ».

## Notifications et jours Tempo

Page **Plus → Notifications** (l'autorisation Android est demandée au premier lancement) :

- **Résumé du matin**, vers 7h20 (après le tri du matin) : tâches en retard et du jour, rendez-vous du jour, échéances de demain, couleur Tempo d'aujourd'hui et de demain, conseil de Claude (notification dépliable).
- **Jours Tempo EDF**, vers 11h30, dès que la couleur du lendemain est publiée (réessai toutes les 30 min jusqu'à 20h) : jours rouges et blancs par défaut (réglable : rouges seulement, tous les jours, aucune), avec les heures pleines 6h–22h, des conseils pour décaler les gros appareils et les jours restants dans la saison.
- **Ce que fait Claude** (activé par défaut) : dès que Claude ajoute ou modifie quelque chose, une notification le dit, en une ligne par changement (six lignes affichées, puis « … et N autres ») :
  - ✅ nouvelle tâche ou tâche modifiée (titre, échéance, priorité) ;
  - 📅 rendez-vous ou échéance ajouté à l'agenda ;
  - 🗂 nouveau dossier suivi ou dossier mis à jour (listes et notes comprises ; cocher une ligne soi-même ne compte pas), ⏳ attente ajoutée, ⏰ attente à relancer ;
  - 📁 document rangé, 💡 conseil, ⚡ nouvel avis sur la consommation d'électricité ;
  - 💶 nouveau contrat ou nouvelle facture rangée (Finance → Factures) ;
  - 🏦 alerte bancaire (hausse, nouveau prélèvement, débit inattendu), 💼 bulletin de salaire analysé ;
  - 🗓 créneau placé ou déplacé dans le planning ;
  - 📂 documents archivés par thème (regroupés au-delà de trois), 📋 contrat suivi, ✉️ lettre de résiliation prête.

  Deux niveaux : ce qui demande d'agir (échéance proche, tâche prioritaire, relance, alerte bancaire, lettre de résiliation) arrive en notification **visible**, une par chose jusqu'à trois ; le reste est regroupé dans une notification **discrète**, sans son. Toucher une notification ouvre le bon endroit : le dossier ou la tâche dans Tâches, le mail à valider, l'agenda, Finance…

  L'appli compare ce que Claude a écrit dans Drive avec la fois précédente : toutes les 15 minutes environ (même appli fermée, s'il y a du réseau), à chaque Actualiser et au résumé du matin. Une même chose n'est signalée qu'une fois ; la toute première vérification, après la mise à jour, ne notifie rien.
- **À anticiper** : contrat à résilier, papier à renouveler, ordonnance, retour de colis, remboursement en retard ; une fois par élément, dans le quart d'heure où Claude l'ajoute.
- **Problème de relève La Poste** (mot de passe refusé, accès IMAP coupé), une alerte par jour au plus.
- **Toujours envoyées**, sans réglage ici : mails préparés par Claude (à confirmer, envoyés, ratés), réglages changés par Claude, conflits dans le planning, rappels, réveil parlant, mises à jour de l'appli.
- Bouton « Envoyer une notification de test ». Chaque catégorie est aussi réglable dans les paramètres Android de l'appli.

Le fil « Aujourd'hui » affiche la couleur Tempo du jour et du lendemain, les jours restants, et une ligne quand aujourd'hui ou demain est rouge ou blanc. Source : api-couleur-tempo.fr (reprend les publications officielles RTE/EDF, sans compte ni clé).

## Le bouton Actualiser lance le tri de Claude

Le bouton Actualiser synchronise, relève la boîte La Poste si elle est configurée, puis envoie la consigne du tri au relais Claude (pas l'ouverture de l'appli, pour ne pas consommer le forfait à chaque fois). L'appli revérifie Drive toutes les 2 minutes (20 minutes au plus) et affiche la nouvelle synthèse dès qu'elle arrive.

Une fois : sur https://claude.ai/code/routines, ouvrir la tâche « relais » → menu → **Modifier** → ligne **Déclencheur** → **+** → **API** → **Générer un jeton**, copier le jeton (`sk-ant-oat01-…`, affiché une seule fois), puis dans l'appli page **Plus → Tris de Claude**, coller l'adresse de lancement et le jeton. Le jeton est chiffré dans le coffre du téléphone, jamais dans le code.

- Pas de relance moins de 10 minutes après la précédente (Claude limite à 30 lancements par heure).
- Chaque lancement consomme le forfait Claude comme un tri normal.

## Boîte laposte.net relayée par l'appli (IMAP)

laposte.net n'a pas de redirection et le cloud de Claude ne peut pas se connecter en IMAP : c'est donc le téléphone qui relève la boîte.

1. Page **Plus → Boîte La Poste** : adresse et mot de passe (chiffré dans le coffre du téléphone), **Tester**, **Enregistrer**. L'accès IMAP doit être autorisé dans les paramètres de laposte.net.
2. Chaque matin vers 6h05 (alarme Android, nouvel essai si le réseau manque), avant chaque tri lancé par l'appli et à chaque **Actualiser**, l'appli :
   - applique les consignes de la dernière `synthese-laposte-*.json` : supprime définitivement les lots traités (`relais_traites`), envoie les pièces demandées (`pieces_demandees`), range les mails (`rangements`) ;
   - relève les nouveaux mails de la boîte de réception (texte + pièces utiles) et les dépose dans Drive « Tableau de bord / Relais mails » (`laposte-mails-*.json`, `laposte-pj-*`) ;
   - au premier passage, indexe toute la boîte (`laposte-index-*.json` : expéditeur, objet, date, dossier, noms des pièces ; sans texte), une seule fois.
3. Le tri du matin traite le relais (étapes 6 bis et 8 bis de sa consigne) et écrit `synthese-laposte-AAAA-MM-JJ.json` (tâches, échéances, documents, `expediteurs` à prévenir, consignes pour l'appli).

Rien n'est jamais marqué comme lu ni supprimé dans la boîte. Les relais sont supprimés de Drive après traitement : seules les pièces jointes rangées restent. Page **Plus → Expéditeurs à prévenir** : la liste des organismes qui écrivent encore à l'adresse laposte.net, à cocher au fur et à mesure du changement d'adresse.

Code : `courrier/Imap.kt` (lecture IMAP), `courrier/Relais.kt` (cycle), `courrier/Boites.kt` (réglages, Drive, relève du matin). Tests avec un faux serveur IMAP : `./gradlew testRomainDebugUnitTest`.

## Claude et l'appli

Claude travaille pour l'appli par une seule tâche « relais », sans horaire : l'appli la lance à l'heure de chaque programme et lui envoie la consigne complète, remplie avec les dossiers Drive de la personne (page Plus → *Consignes pour Claude* : le texte du relais à coller et un aperçu du tri). En conversation, la skill « tableau-de-bord » téléversée dans le compte Claude permet d'ajouter une tâche, un rendez-vous ou un conseil : Claude écrit alors `synthese-claude-AAAA-MM-JJ.json` dans le dossier « Tableau de bord ».

## Déposer des fichiers pour Claude

Onglet Documents → « Déposer des fichiers pour Claude », ou depuis n'importe quelle appli : Partager → Tableau de bord. Une précision facultative accompagne le dépôt (ex. « facture du garage, à payer avant le 15 »).

1. L'appli envoie les fichiers dans le dossier Drive « Tableau de bord / À trier » (créé au premier dépôt) ; la précision va dans la description du fichier.
2. Au tri Gmail du matin, Claude lit chaque fichier, en fait une copie renommée « Organisme - objet.ext » dans le dossier du mois de « Pièces jointes Gmail », l'ajoute aux documents de la synthèse et crée une tâche (et une échéance dans l'agenda) s'il y a quelque chose à faire. Il liste les fichiers traités dans `depots_traites`.
3. À la synchro suivante, l'appli met à la corbeille les originaux listés dans `depots_traites` (uniquement dans « À trier » ; récupérables 30 jours dans Drive).

Claude copie au lieu de déplacer : son connecteur Drive peut refuser de déplacer un fichier créé par l'appli, alors que l'appli peut toujours supprimer ses propres fichiers.

## Finance

L'onglet Finance reprend le fonctionnement de l'Excel « Finance » :

- **Mois** : salaire, prélèvements (catégorie, organisme, banque), dépenses courantes et épargne ; bilan avec la part du salaire, l'argent de poche (salaire − dépenses − épargne) et l'objectif d'épargne de 15 %. Flèches pour changer de mois. « Préparer à partir de… » reprend les prélèvements du mois précédent. « Archiver » verrouille le mois (« Rouvrir » pour le modifier).
- **Année** : totaux et moyennes, comparaison avec l'année précédente, graphique mois par mois, tableau des mois et de toutes les années.
- **Factures** : contrats, prélèvements et électricité au même endroit (voir « Factures, prélèvements et énergie » plus bas).

Les données sont dans une base chiffrée à part (`finance.db`, même clé que la base principale). L'import initial lit `finance-import.json` dans le dossier Drive « Tableau de bord » (bouton « Importer les données de l'Excel »). « Réimporter » en bas de l'onglet Prélèvements demande confirmation puis remplace les mois présents dans le fichier ; les mois saisis seulement dans l'appli sont gardés. Ce fichier n'est jamais mis dans le dépôt.

Pour les mois archivés venus de l'Excel, les totaux affichés sont ceux de l'onglet annuel de l'Excel ; ils sont recalculés à partir des lignes dès que le mois est modifié dans l'appli.

### Carte à débit différé (carte affaire)

Dans Finance → Mois, la rubrique **Carte à débit différé** note les dépenses de la carte le mois où elles sont faites (hôtel, train, restaurant…, avec le nom de la carte, repris d'une fois sur l'autre). Elles ne pèsent pas sur ce mois-là : l'appli les compte dans les **prélèvements de la fin du mois qui suit de deux mois** (dépenses d'octobre → prélevées fin décembre), sous la forme d'une ligne « 💳 Carte à débit différé » calculée, et l'argent de poche en tient compte.

- La carte **Prochains prélèvements de la carte** donne les trois prochaines fins de mois : les deux premières portent sur des mois terminés (montant connu), la troisième sur le mois en cours (« ≥ », peut encore monter). Toucher une ligne ouvre le mois des dépenses.
- La dernière semaine du mois, la page Aujourd'hui rappelle le montant prélevé à la fin du mois.
- Préparer un nouveau mois ne reprend pas les dépenses de carte. Les mois repris de l'Excel gardent leurs totaux d'origine.

## Factures et prélèvements (Finance → Factures)

Un seul onglet réunit ce que tu paies chaque mois :

- **En haut** : le total par mois (contrats + autres prélèvements) et par an.
- **Les contrats, par famille** (énergie et eau, télécom, assurances, logement et crédits, abonnements…), chacun avec le prélèvement qui le paie (« prélevé 92 € »). L'appli rapproche le contrat du prélèvement par le nom du fournisseur, sinon par la catégorie quand elle est sans ambiguïté ; elle signale un prélèvement qui ne correspond pas au montant des factures.
- **Autres prélèvements** : ceux qu'aucun contrat n'explique, des mois saisis (Excel) et des relevés bancaires analysés par Claude réunis quand ils désignent le même fournisseur. Toucher → prix d'année en année ou « Préparer la résiliation… ». Puis les prélèvements arrêtés et « Réimporter l'Excel ».

Chaque contrat : électricité, gaz, eau, chaque assurance (habitation, auto, moto, mutuelle, emprunteur, prévoyance, scolaire, juridique, animaux, garanties), internet, mobile, loyer et charges, crédits, impôts locaux, entretien, abonnements, banque… Chaque bloc donne le fournisseur, le montant par mois et par an (« ≈ » quand il est calculé), et une pastille « Hausse », « Échéance » (résiliation dans les 45 jours) ou « À vérifier ». Le volet se replie sur une ligne.

- **Qui le remplit** : Claude, au tri du matin. Chaque facture, échéancier, avis d'échéance ou contrat reçu (mail, boîte relayée, fichier déposé) va dans le bloc de son contrat, dans `Finance/factures.json`. L'archivage du dimanche, ou le bouton « Retrouver mes factures des 12 derniers mois », fait une fois l'inventaire des 12 derniers mois.
- **Le détail d'un bloc** : montants, fréquence et mode de paiement, hausse, contrat (ouvrable dans Drive, avec l'échéance et la date limite de résiliation du suivi administratif), factures et documents (ouvrables), évolution des 12 dernières échéances. Le prélèvement qui le paie (relevés bancaires et mois saisis, avec le prix d'année en année). Actions : « Voir ma consommation d'électricité », « Poser une question à Claude », « Préparer la résiliation », « Masquer ce contrat ».
- **Une facture dans le mauvais contrat** : menu de la facture → « Pas le bon contrat… ». Elle change de bloc tout de suite, et Claude reprend la correction au tri suivant.
- **Réglable par Claude** : section `factures` de `reglages.json` (contrats masqués).

## Analyse des relevés bancaires (Finance → Analyse)

- **Dépôt unique :** relevés, bulletins de salaire, contrats, factures… passent tous par le même dépôt (Documents,
  Finance, ou Partager → *Déposer pour Claude*). Claude lit chaque document, reconnaît son type et le range : relevés dans
  `Finance/Relevés` (`banque_AAAA-MM.ext`), bulletins dans `Finance/Bulletins de salaire` (`AAAA-MM_Employeur_bulletin.ext`),
  le reste dans `Pièces jointes Gmail/AAAA-MM`. Même règle pour les pièces jointes reçues par mail.
- **Dépôt dans Drive :** le relevé part tel quel dans « À trier », avec la précision éventuelle ; Claude reconnaît la
  banque et le mois et le copie dans `Tableau de bord/Finance/Relevés/banque_AAAA-MM.ext`. L'appli ne lit pas les
  relevés : elle les transporte. (Les relevés déposés par une ancienne version ont un `….meta.json` à côté.)
- **Analyse par Claude :** au tri du matin (étape « Relevés bancaires »), Claude lit les nouveaux relevés et écrit
  `Finance/analyse.json`. Le format est versionné par `schema_version` (1) ; il est décrit dans `data/Consignes.kt`
  et lu par `data/AnalyseFinance.kt`. Il contient :
  - les prélèvements récurrents, avec leur historique mois par mois ;
  - les alertes : hausse, nouveau, inattendu, illisible ;
  - les conseils, avec une économie estimée ;
  - la synthèse mensuelle par catégorie.
- **Affichage :**
  - Onglet Analyse : alertes (Vu / Ignorer), conseils, prélèvements avec mini-courbe, synthèse du mois et historique.
  - Page Aujourd'hui : les alertes non lues et un conseil.
  - Ailleurs : une ligne dans le widget et une dans le résumé du matin.
- **Alertes vues ou ignorées :** leur état est gardé sur le téléphone et dans `Finance/alertes_etat.json`, pour que
  Claude ne recrée pas une alerte ignorée.
- **Données bancaires :** l'analyse est gardée chiffrée sur le téléphone (Keystore). Rien ne sort du Drive de
  l'utilisateur, et l'appli n'a aucun identifiant bancaire.

## Tâches planifiées dans l'appli (page Plus → Tâches planifiées)

L'appli décide quand Claude travaille. Sur claude.ai, il ne reste qu'**une tâche « relais »**, sans horaire. Sa consigne est le texte de *Consignes pour Claude… → Relais à coller*. À l'heure dite, l'appli la lance par son déclencheur API et lui envoie la consigne complète du programme. Le message commence par `CONSIGNE DE L'APPLI TABLEAU DE BORD`.
- **Modèles :**
  - Tri de la boîte mail : Gmail, la boîte relayée si elle est configurée, dépôts, agenda, relevés, suivi, synthèse.
  - Archivage des documents.
  - Analyse des relevés.
  - Suivi administratif.
  - **Tâche personnalisée** : ta propre consigne, encadrée par l'appli. Le résultat ne peut être que des tâches, rendez-vous, conseils, rappels, notes, éléments de liste, cartes, documents rangés ou brouillons Gmail, écrits dans `synthese-claude-*.json`.
- **Horaires :** jours au choix (raccourcis Tous les jours, Jours ouvrés, Week-end) et une ou plusieurs heures. Une alarme Android réveille le téléphone à l'heure du prochain programme, même verrouillé. Les programmes manqués de moins de 20 minutes sont rattrapés.
- **Tri avec boîte relayée :** l'appli fait d'abord la relève IMAP, puis envoie le tri. La relève a 4 minutes au plus avant un tri et passe devant une relève de rattrapage en cours : le tri part toujours, le rattrapage reprend après.
- **Alarme exacte et gardien :** l'alarme des programmes est exacte quand Android l'autorise. Un gardien passe toutes les 30 minutes environ, et à chaque démarrage ou mise à jour de l'appli : il réarme l'alarme et lance tout programme dont l'heure est passée depuis moins de 3 heures sans aucune trace dans l'historique (alarme perdue à une mise à jour, retardée par la veille d'Android).
- **Journal :** l'appli note ses passages (alarme armée, alarme reçue, rattrapage, mise à jour, relève coupée…) et les publie avec l'historique dans `journal-appli.json`, dossier « Tableau de bord », pour comprendre à distance un tri qui n'est pas parti.
- **« Demander à Claude »** (page Aujourd'hui) : la question part tout de suite au relais. La réponse revient en conseil « Réponse : … ».
- **Bouton Actualiser :** il envoie aussi la consigne du tri.
- **Écran Tâches planifiées :** « Lancer » exécute un programme tout de suite. L'écran garde l'historique des 30 derniers lancements.

## Mise à jour automatique (page Plus → Mises à jour)

Chaque build signé poussé sur `main` ou sur la branche de travail publie une **Release GitHub** `tdb-<n° de build>` : les deux APK, chacun avec son empreinte `.sha256`, et le message du commit en notes. Seules les 5 dernières sont gardées.
- L'appli vérifie toutes les 6 heures et à l'ouverture (API publique de GitHub, sans jeton). Le n° de version de l'appli est le n° de build.
- Si une version plus récente existe pour sa variante (`app-romain-release.apk` ou `app-deux-release.apk`), elle la télécharge, vérifie l'empreinte et l'installe avec l'installateur d'Android.
- La première fois, Android demande d'autoriser « Installer des applis inconnues » pour Tableau de bord, puis de confirmer l'installation. Ensuite (Android 12 et plus), les mises à jour se font sans rien demander.
- Le réglage « Installer automatiquement » peut être coupé : l'appli prévient alors seulement par une notification.
- Lien direct vers la dernière version : `https://github.com/stonevalleyoff-ai/nexusone/releases/latest/download/app-romain-release.apk` (ou `app-deux-release.apk`).

## Suivi administratif (page Plus → Suivi administratif)

Claude tient à jour `Tableau de bord/suivi.json` : au tri du matin (mails et documents du jour), et à l'archivage du dimanche (passe complète ; la première fois, inventaire de tous les documents et de 18 mois de mails).
- **Contrats** : échéance, préavis, date limite pour résilier avant reconduction (lois Chatel et Hamon), hausse de prix (rapprochée des relevés bancaires). Rappel un mois avant.
- **Papiers** : carte d'identité, passeport, permis, carte grise, contrôle technique… Rappel à la date où lancer la démarche (3 mois avant pour CNI et passeport) ou 60 jours avant l'expiration.
- **Santé** : ordonnances à renouveler (7 jours avant), remboursements de soins attendus puis signalés en retard après 21 jours sans décompte.
- **Colis** : dernier jour de retour (3 jours avant), remboursement de retour en retard.
- **Résiliation assistée** : depuis un contrat (Suivi) ou un prélèvement récurrent (Finance → Analyse), « Préparer la résiliation » ; au tri suivant, Claude écrit la lettre en **brouillon Gmail**, jamais envoyée.

Les éléments à anticiper apparaissent dans Aujourd'hui, dans le résumé du matin et dans une notification « À anticiper » (une fois par élément). « Fait » / « Ignorer » sont envoyés à Claude via `demandes.json`. Le suivi (données de santé) est gardé chiffré sur le téléphone.

## Bulletins de salaire (Finance → Salaire)

Au tri, Claude relève chaque nouveau bulletin et écrit `Finance/salaires.json` (chiffré ensuite sur le téléphone). Il y met :
- **les chiffres du bulletin :** brut, primes, cotisations, net imposable, prélèvement à la source et son taux, net à payer, heures, congés et RTT ;
- **un commentaire** de 2 à 4 phrases par bulletin : ce qui a changé et pourquoi ;
- **des points à vérifier :** baisse inexpliquée, taux de prélèvement, heures supplémentaires, prime absente, congés à perdre, erreur apparente ;
- **des commentaires généraux.**

L'onglet Salaire montre le bulletin du mois choisi avec la variation, le commentaire de Claude, la courbe net/brut, les points à vérifier et les cumuls par année. Un nouveau bulletin apparaît aussi dans Aujourd'hui.

La première fois, l'archivage du dimanche reprend les bulletins et relevés déjà présents dans les archives et dans Gmail (24 derniers mois).

## Analyse : banque, électricité, eau (Finance → Analyse)

L'onglet Analyse a trois volets : **Banque** (relevés analysés par Claude), **⚡ Électricité** et **💧 Eau**. Les contrats d'électricité et d'eau de l'onglet Factures y mènent aussi (« Voir ma consommation »).

### Eau (Finance → Analyse → 💧 Eau)

- **Relevés du compteur** : « Ajouter un relevé » (date, index en m³ : les chiffres noirs, les rouges après la virgule ; « Nouveau compteur » s'il a été changé). Claude ajoute aussi l'index de chaque facture d'eau qu'il range (🧾). L'appli refuse un index plus bas que le précédent, sauf nouveau compteur.
- **Consommation** : litres par jour, m³ et coût par an, à partir du premier et du dernier relevé ; rythme depuis l'avant-dernier relevé ; repère d'un foyer du même nombre de personnes (≈ 150 L par jour et par personne, réglé dans « Ton foyer » de l'électricité). **Fuite possible** quand le rythme récent dépasse le double de l'habitude.
- **Prochaine facture estimée**, ou **régularisation estimée** si le contrat est mensualisé : m³ depuis l'index de la dernière facture, prolongés jusqu'à la date de la prochaine facture (lue par Claude, sinon dernière facture + périodicité), au prix du m³ plus l'abonnement ; moins les mensualités déjà prélevées.
- **Tarif** : prix du m³, abonnement, mensualité et date de la prochaine facture viennent des factures (Claude les y lit) ; chacun se corrige à la main.
- L'appli publie `eau.json` dans « Tableau de bord » pour que Claude puisse répondre sur l'eau.

### Électricité (Finance → Analyse → ⚡ Électricité)

Import d'un export Linky (site Enedis, « Mes données » : le classeur Excel .xlsx tel quel, ou un CSV ; de préférence la courbe de charge horaire). Le calcul se fait sur le téléphone : consommation par jour Tempo (6h → 6h, heures creuses 22h-6h), couleurs passées récupérées sur api-couleur-tempo.fr, coût réel par couleur, comparaison avec l'option Base, conseils. Tarifs modifiables (par défaut : grille Tempo d'août 2026 et Base de janvier 2026, à vérifier sur la facture).

L'écran analyse aussi la consommation comme un comparateur d'énergie :
- **Où part ton électricité** : chauffage, eau chaude, talon et autres usages, sur une année type, en kWh, en euros et en pourcentage. Le chauffage est déduit du lien entre la consommation de chaque jour et sa température (archives Open-Meteo, pour la ville choisie dans la météo de l'appli). L'eau chaude vient des nuits sans chauffage, le talon de l'heure la plus calme des jours doux.
- **Ta journée type** : consommation moyenne heure par heure, en semaine et le week-end, heures creuses et pleines distinguées ; touche une barre pour sa valeur. Il faut un export horaire ; les jours importés avant cette version n'ont pas ce détail : réimporte le fichier.
- **Repères** : talon en W et en €/an, pointe, kWh par degré de froid, tendances (30 derniers jours contre les 30 d'avant et contre l'an dernier, corrigées du froid), comparaison avec un foyer semblable (ordre de grandeur).
- **Pistes d'économie** : conseils chiffrés en €/an (talon, jours rouges, chauffage, eau chaude, puissance souscrite, option Base…).
- **Ton foyer** : surface, personnes, logement, chauffage, eau chaude, puissance souscrite. Sert à la comparaison et à l'eau chaude ; réglable aussi par Claude (`reglages.json`, section `foyer`).
- **Conseils de Claude** : l'appli publie `energie.json` dans le dossier Drive « Tableau de bord » (agrégats, jamais la courbe brute). « Demander l'avis de Claude » ou une question précise passe par le relais : Claude lit ce fichier et tes factures d'électricité, puis écrit son avis (résumé, 3 à 6 conseils chiffrés, réponses) dans sa synthèse ; il s'affiche ici en quelques minutes. Menu d'un conseil : « C'est fait » ou « Pas pour moi ». Une tâche planifiée « Conseils énergie » peut le refaire chaque semaine.

Ces chiffres sont des estimations : une année type de 2 300 degrés-jours, des repères nationaux arrondis, une pointe mesurée en moyenne sur 30 ou 60 minutes.

## Météo (page Aujourd'hui)

Touche « Ajouter la météo » sur la page Aujourd'hui et cherche ta ville (ou son code postal). La carte montre le temps actuel, les minimales et maximales, la pluie, les prochaines heures, les points à retenir (pluie à partir de telle heure, gel, vent fort, chaleur) et demain. Touche la carte pour changer de ville ou retirer la météo. Les prévisions viennent d'Open-Meteo (gratuit, sans compte, mises en cache 30 minutes) : seules les coordonnées de la ville sont envoyées. La météo du jour est aussi dans le résumé du matin et dans le réveil.

## Réveil parlant (page Plus → Réveil)

Heure, jours de la semaine, vitesse de la voix, durée de répétition, et des cases à cocher pour choisir ce que le réveil dit : bonjour, heure et date ; météo ; Tempo ; rendez-vous ; point de Claude ; tâches ; alertes finance ; à anticiper ; bulletin de salaire ; conseil du jour. À l'heure dite, l'appli fait sonner la sonnerie d'alarme du téléphone (volume progressif, vibration) et affiche un écran par-dessus le verrouillage : « Écouter le récap », « Répéter dans 10 min », « Arrêter ». Avec « Parler tout seul », la voix prend le relais après 30 secondes de sonnerie.

Pendant la sonnerie, l'appli se synchronise (Drive, agenda, Tempo), puis lit le récap avec la synthèse vocale d'Android, sur le volume « Alarme » : date et heure, météo (ciel, températures, pluie avec l'heure, gel, vent fort, chaleur), couleur Tempo du jour et du lendemain, rendez-vous du jour, puis le paragraphe écrit par Claude au tri (`recap-AAAA-MM-JJ.json`, étape 8 ter) s'il existe pour aujourd'hui. Sinon, l'appli dit elle-même les tâches en retard, du jour et du lendemain, les alertes finance, les choses à anticiper, le nouveau bulletin de salaire et le conseil du jour. Le texte n'est pas affiché sur l'écran verrouillé. Si le tri passe après l'heure du réveil, c'est la version de l'appli qui est lue. Le bouton « Écouter le récap maintenant » sert à tester.

## Archivage hebdomadaire (Documents → Archives par thème)

- **Classement :** une tâche planifiée Claude, chaque dimanche matin, classe les pièces jointes rangées par mois dans
  `Tableau de bord/Archives/<Thème>/<Sous-thème>/`. Elle les renomme `AAAA-MM-JJ_Émetteur_Objet.ext`. L'appli
  l'envoie au relais selon le programme « Archivage des documents » (page Plus → Tâches planifiées).
- **Thèmes :** ils sont dans `Archives/themes.json`, qu'on peut modifier à la main. Claude crée un nouveau thème si
  besoin.
- **Documents incertains :** ils vont dans `Archives/À classer` et sont signalés sur la page Aujourd'hui.
- **Journal :** `Archives/archives_journal.json` garde les déplacements.
- **Dans l'appli :** Documents → *Archives par thème* montre l'arborescence et les derniers classements.
  - *Annuler* remet un fichier à sa place ; il ne sera plus classé automatiquement.
  - *Reclasser* choisit un autre dossier.
  - Ces corrections partent dans `archives_corrections.json` et sont appliquées au prochain archivage.

## Couple : ce qui est commun aux deux applis (page Plus → Couple)

Les deux applis (« Tableau de bord » et « Tableau de bord 2 ») peuvent partager des tâches, des rendez-vous, des listes et des sujets suivis. **La finance n'est jamais partagée.**

1. Dans Google Drive, l'un de vous crée un dossier nommé exactement **« Tableau de bord - Couple »** et le partage **en modification** avec l'autre. L'appli le trouve toute seule par son nom (elle ne le crée jamais).
2. Facultatif : dans Google Agenda (sur le site, l'appli mobile ne sait pas le faire), créer un agenda « Couple » et le partager avec l'autre, puis demander à Claude de le brancher (« branche l'agenda Couple sur l'appli ») : il écrit son ID dans `commun-reglages.json` du dossier commun, et les deux téléphones le prennent. Ses événements s'affichent chez les deux avec 👫 ; on les modifie dans Google Agenda.
3. Ce qui est commun porte 👫 : tâches, cartes de suivi, listes (Courses…), notes, rendez-vous. Cocher une ligne d'une liste commune la coche chez l'autre à sa prochaine synchronisation ; la toucher de nouveau la décoche chez les deux.

Fichiers du dossier commun :
- `commun-romain-AAAA-MM-JJ.json` et `commun-deux-AAAA-MM-JJ.json` : écrits par le Claude de chacun (même format que `synthese-claude`, ids commençant par `cm-`) ;
- `commun-etats-romain.json` et `commun-etats-deux.json` : écrits par chaque appli (ce qui a été coché ou décoché) ; pour un même élément, le plus récent l'emporte.

Claude écrit dans le commun quand on lui parle au pluriel (« ajoute du lait à nos courses », « rappelle-nous… », « suis les travaux pour nous deux ») ; le tri du matin y range ce qui concerne clairement le foyer (logement, travaux, vacances, invitations). La page Plus → Couple permet de masquer le commun sur un téléphone ; Claude peut aussi le régler (section `commun` de `reglages-claude`).

## Deuxième appli : « Tableau de bord 2 »

Le même code compile deux applis (variantes Gradle `romain` et `deux`) : `app-romain-release.apk`
(`fr.rbb.tableaudebord`) et `app-deux-release.apk` (`fr.rbb.tableaudebord.deux`, nommée « Tableau de bord 2 »).
Elles sont signées avec la même clé. La seconde utilise le compte Google et le compte Claude de la personne
qui l'installe, et seulement Gmail.

- **Google Cloud** (projet existant) : ajouter son adresse Gmail comme utilisateur test (page Audience), puis créer
  un ID client OAuth **Android** pour le paquet `fr.rbb.tableaudebord.deux`, avec la même empreinte SHA-1 que la
  première appli.
- **Drive** : au premier lancement, l'appli trouve ou crée « Tableau de bord » et « Pièces jointes Gmail » à la
  racine de son Drive.
- **Claude** : page Plus → *Consignes pour Claude* affiche la consigne du tri du matin, remplie avec ses dossiers
  (bouton Copier). Sur claude.ai/code/routines, avec les connecteurs Gmail, Google Drive et Google Calendar, créer
  une tâche **sans horaire** et coller le texte « Relais à coller ». Puis, dans Déclencheur → + → API, générer un jeton.
  Dans l'appli, page Plus → *Tris de Claude* : coller l'adresse de lancement (…/routines/trig_…/fire) et le jeton.
  Les horaires se règlent ensuite page Plus → *Tâches planifiées*.
- Finance, Tempo, dépôt de documents et notifications fonctionnent pareil. Les entrées La Poste et Expéditeurs
  sont masquées.

## Limites de cette version

- Les tâches de Claude ne tournent que si le téléphone lance le relais : téléphone éteint ou sans réseau à l'heure dite, le programme est rattrapé s'il a moins de 20 minutes de retard, sinon il attend le suivant (ou Actualiser).
- La boîte laposte.net est relevée par le téléphone : sans réseau le matin, ses nouveaux mails attendent la relève suivante (ou Actualiser).
- Les documents s'ouvrent en lecture : pas de modification dans Drive depuis l'appli (seuls les fichiers déposés dans « À trier » sont mis à la corbeille une fois traités).
