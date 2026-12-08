# Tableau de bord

Appli Android personnelle qui affiche ce que Claude tire chaque matin de tes boîtes mail : tâches, échéances, documents et conseils.

- Les données viennent du dossier Google Drive « Tableau de bord », écrit par les tris planifiés de Claude (Gmail à 6h42, laposte.net à 6h40).
- L'appli ne lit jamais tes mails. Elle demande seulement : lecture de Drive, écriture de ses propres fichiers dans Drive (retours.json), lecture de l'agenda.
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
2. **API et services → Bibliothèque** : active **Google Drive API** et **Google Calendar API**.
3. **Écran de consentement OAuth** : type **Externe**, nom « Tableau de bord », ton adresse en contact. Dans **Utilisateurs test**, ajoute ton adresse Gmail. Laisse l'appli en mode **Test**.
4. **Identifiants → Créer des identifiants → ID client OAuth** : type **Android**, nom de package `fr.rbb.tableaudebord`, empreinte SHA-1 de l'étape 1.

En mode Test, Google peut redemander ton accord environ une fois par semaine : l'appli affiche alors l'écran de connexion Google, il suffit de valider.

### 3. Dépôt GitHub privé

1. Crée un dépôt **privé** `tableau-de-bord` sur GitHub.
2. Envoie-y ce dossier (avec GitHub Desktop, ou en ligne de commande) :

```powershell
cd <dossier TableauDeBord>
git init
git add .
git commit -m "Première version"
git branch -M main
git remote add origin https://github.com/<ton-compte>/tableau-de-bord.git
git push -u origin main
```

Le fichier `tdb.jks` n'est jamais envoyé (il est dans `.gitignore`).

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

- Onglet **Actions** du dépôt → **Build APK** → **Run workflow** (ou tout simplement un nouveau `git push`).
- Quand c'est vert, ouvre le run, télécharge l'artefact `TableauDeBord-N`, décompresse-le et envoie l'APK sur ton téléphone.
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

## Maison : NEXUS et Home Assistant (onglet Maison)

L'appli est aussi l'appli téléphone de **NEXUS**, l'assistant qui tourne sur le PC de la maison (dossier `nexus/` de ce dépôt). Rien ne change pour Drive et les tris de Claude : l'onglet **Maison** s'ajoute, et ne parle qu'à NEXUS, sur le réseau de la maison ou par son tunnel privé. Aucun cloud.

**Appairer, une fois :**

1. Sur le PC : `nexus serveur lancer --reseau` (ou le service), puis `nexus serveur appairer`. Il affiche un code (valable 10 minutes) et l'**empreinte de l'autorité de la maison**.
2. Dans l'appli, onglet Maison : l'adresse du PC (ex. `192.168.1.20` ; le port 8765 est pris par défaut), **Continuer**.
3. L'appli affiche l'empreinte qu'elle a reçue : elle doit être **exactement** celle du PC. Si elle diffère, quelqu'un s'interpose : annuler.
4. Le code du PC, puis **appairer**.

Ensuite l'appli ne fait confiance qu'à cette autorité pour parler à NEXUS (pas aux autorités publiques), et sa clé d'appareil est chiffrée dans le coffre du téléphone. **Oublier NEXUS** en bas de l'onglet efface tout ; côté PC, `nexus serveur appareils` puis `nexus serveur revoquer N`.

**Dans l'onglet :**

- en haut, les **propositions de NEXUS** : quand tu lui demandes dans la discussion « éteins la lumière du salon », il propose, et attend ton **Oui, fais-le** (ou **Non**). L'onglet porte un badge tant qu'une proposition attend ;
- le résumé de la maison : températures, ce qui est resté allumé ou ouvert, piles à changer, appareils injoignables ;
- les appareils par type : une bascule pour allumer ou éteindre, ouvrir ou fermer ; **−** et **+** pour la consigne d'un chauffage (de 7 à 25 °C, par demi-degré). Un appui est ta décision : NEXUS l'exécute tout de suite ;
- un cadenas sur les serrures, alarmes, portails et portes de garage : jamais commandés depuis NEXUS ;
- **Choisir ce que NEXUS peut commander…** : une case par appareil. Cochée, NEXUS peut le commander quand tu le lui demandes dans la discussion (après ton accord, par défaut).

L'onglet se rafraîchit toutes les 20 secondes tant qu'il est affiché, et plus du tout ensuite.

Code : `nexus/Nexus.kt` (réponses de NEXUS, adresse, empreinte), `nexus/ClientNexus.kt` (appairage, appels, confiance limitée à l'autorité de la maison), `ui/MaisonViewModel.kt`, `ui/screens/Maison.kt`. Tests : `nexus/NexusTest.kt` (`./gradlew testRomainDebugUnitTest`).

Pas encore essayé sur un vrai téléphone : l'appli a été compilée et ses tests passent, et chacune de ses requêtes a été rejouée contre un vrai NEXUS branché à un vrai Home Assistant.

## Échanges avec Claude

| Fichier dans Drive « Tableau de bord » | Écrit par | Lu par |
| --- | --- | --- |
| `synthese-gmail-AAAA-MM-JJ.json` | tri Gmail de Claude | l'appli (le plus récent) |
| `synthese-laposte-AAAA-MM-JJ.json` | tri laposte.net de Claude | l'appli (le plus récent) |
| `retours.json` | l'appli | Claude, au tri suivant |

Dans `retours.json`, chaque tâche a un statut : `fait`, `ignore`, `reporte` (avec `nouvelle_echeance`) ou `note`. Les questions posées dans l'onglet Conseils y sont aussi ; Claude y répond dans les conseils du lendemain.

## Aujourd'hui (page d'accueil)

Un seul fil, trié par importance et groupé en Aujourd'hui, Demain, Dans la semaine et Plus tard : tâches urgentes ou en retard, rendez-vous de l'agenda et échéances de Claude, nouveaux documents, argent de poche du mois (onglet Finance) et conseils de Claude (toucher pour lire). En bas : « Demander à Claude ».

## Notifications et jours Tempo

Menu **⋮ → Notifications…** (l'autorisation Android est demandée au premier lancement) :

- **Résumé du matin**, vers 7h20, après le tri de 6h42 : tâches en retard et du jour, rendez-vous du jour, échéances de demain, couleur Tempo d'aujourd'hui et de demain, conseil de Claude (notification dépliable).
- **Jours Tempo EDF**, vers 11h30, dès que la couleur du lendemain est publiée (réessai toutes les 30 min jusqu'à 20h) : jours rouges et blancs par défaut (réglable : rouges seulement, tous les jours, aucune), avec les heures pleines 6h–22h, des conseils pour décaler les gros appareils et les jours restants dans la saison.
- **Problème de relève La Poste** (mot de passe refusé, accès IMAP coupé), une alerte par jour au plus.
- Bouton « Envoyer une notification de test ». Chaque catégorie est aussi réglable dans les paramètres Android de l'appli.

Le fil « Aujourd'hui » affiche la couleur Tempo du jour et du lendemain, les jours restants, et une ligne quand aujourd'hui ou demain est rouge ou blanc. Source : api-couleur-tempo.fr (reprend les publications officielles RTE/EDF, sans compte ni clé).

## Le bouton Actualiser lance les tris de Claude

Le bouton Actualiser synchronise, puis lance à la demande les tâches planifiées « Tri quotidien Gmail » et « Tri quotidien La Poste » (pas l'ouverture de l'appli, pour ne pas consommer le forfait à chaque fois). L'appli revérifie Drive toutes les 2 minutes et affiche la nouvelle synthèse dès qu'elle arrive.

Une fois par tâche : sur https://claude.ai/code/routines, ouvrir la tâche → menu → **Modifier** → ligne **Déclencheur** → **+** → **API** → **Générer un jeton**, copier le jeton (`sk-ant-oat01-…`, affiché une seule fois), puis dans l'appli menu **⋮ → Tris de Claude…** et le coller. Le jeton est chiffré dans le coffre du téléphone, jamais dans le code.

- Pas de relance d'une même tâche moins de 10 minutes après la précédente (Claude limite à 30 lancements par heure).
- Chaque lancement consomme le forfait Claude comme un tri normal.
- Le tri La Poste tourne sur le PC : il faut qu'il soit allumé avec Claude ouvert.

## Boîte laposte.net relayée par l'appli (IMAP)

laposte.net n'a pas de redirection et le cloud de Claude ne peut pas se connecter en IMAP : c'est donc le téléphone qui relève la boîte.

1. Menu **⋮ → Boîte La Poste…** : adresse et mot de passe (chiffré dans le coffre du téléphone), **Tester**, **Enregistrer**. L'accès IMAP doit être autorisé dans les paramètres de laposte.net.
2. Chaque matin vers 6h05 (WorkManager, Android peut décaler un peu) et à chaque **Actualiser**, l'appli :
   - applique les consignes de la dernière `synthese-laposte-*.json` : supprime définitivement les lots traités (`relais_traites`), envoie les pièces demandées (`pieces_demandees`), range les mails (`rangements`) ;
   - relève les nouveaux mails de la boîte de réception (texte + pièces utiles) et les dépose dans Drive « Tableau de bord / Relais mails » (`laposte-mails-*.json`, `laposte-pj-*`) ;
   - au premier passage, indexe toute la boîte (`laposte-index-*.json` : expéditeur, objet, date, dossier, noms des pièces ; sans texte), une seule fois.
3. Le tri Gmail de 6h42 traite le relais (étape 4 ter de sa consigne) et écrit `synthese-laposte-AAAA-MM-JJ.json` (tâches, échéances, documents, `expediteurs` à prévenir, consignes pour l'appli).

Rien n'est jamais marqué comme lu ni supprimé dans la boîte. Les relais sont supprimés de Drive après traitement : seules les pièces jointes rangées restent. Menu **⋮ → Expéditeurs à prévenir** : la liste des organismes qui écrivent encore à l'adresse laposte.net, à cocher au fur et à mesure du changement d'adresse.

Code : `courrier/Imap.kt` (lecture IMAP), `courrier/Relais.kt` (cycle), `courrier/Boites.kt` (réglages, Drive, relève du matin). Tests avec un faux serveur IMAP : `./gradlew testReleaseUnitTest`.

## Claude et l'appli

Claude travaille pour l'appli par des tâches planifiées dont la consigne complète est dans la tâche elle-même (menu ⋮ → *Consignes pour Claude…* pour une autre personne : la consigne est remplie avec ses dossiers). En conversation, la skill « tableau-de-bord » téléversée dans le compte Claude permet d'ajouter une tâche, un rendez-vous ou un conseil : Claude écrit alors `synthese-claude-AAAA-MM-JJ.json` dans le dossier « Tableau de bord ».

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
- **Prélèvements** : chaque prélèvement suivi dans le temps (même catégorie + même organisme), avec le prix moyen par année, la hausse en %, la courbe mois par mois et la liste des changements de prix.

Les données sont dans une base chiffrée à part (`finance.db`, même clé que la base principale). L'import initial lit `finance-import.json` dans le dossier Drive « Tableau de bord » (bouton « Importer les données de l'Excel » ; « Réimporter » en bas de l'onglet Prélèvements remplace tout). Ce fichier n'est jamais mis dans le dépôt.

Pour les mois archivés venus de l'Excel, les totaux affichés sont ceux de l'onglet annuel de l'Excel ; ils sont recalculés à partir des lignes dès que le mois est modifié dans l'appli.

## Analyse des relevés bancaires (Finance → Analyse)

- **Import :** bouton *Importer un relevé* (onglet Finance → Analyse), ou depuis n'importe quelle appli : Partager →
  *Importer un relevé*. Formats acceptés : CSV, PDF, Excel, OFX ou QIF, de n'importe quelle banque, plusieurs à la
  fois, 20 Mo au plus.
- **Dépôt dans Drive :** l'appli devine la banque et le mois d'après le nom du fichier, et on peut les corriger avant
  l'envoi. Le relevé part tel quel dans `Tableau de bord/Finance/Relevés/banque_AAAA-MM.ext`, avec un fichier
  `….meta.json` (banque, compte, mois, format). L'appli ne lit pas les relevés : elle les transporte.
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

## Archivage hebdomadaire (Documents → Archives par thème)

- **Classement :** une tâche planifiée Claude, chaque dimanche matin, classe les pièces jointes rangées par mois dans
  `Tableau de bord/Archives/<Thème>/<Sous-thème>/`. Elle les renomme `AAAA-MM-JJ_Émetteur_Objet.ext`. Sa consigne est
  dans *Consignes pour Claude… → Archivage*.
- **Thèmes :** ils sont dans `Archives/themes.json`, qu'on peut modifier à la main. Claude crée un nouveau thème si
  besoin.
- **Documents incertains :** ils vont dans `Archives/À classer` et sont signalés sur la page Aujourd'hui.
- **Journal :** `Archives/archives_journal.json` garde les déplacements.
- **Dans l'appli :** Documents → *Archives par thème* montre l'arborescence et les derniers classements.
  - *Annuler* remet un fichier à sa place ; il ne sera plus classé automatiquement.
  - *Reclasser* choisit un autre dossier.
  - Ces corrections partent dans `archives_corrections.json` et sont appliquées au prochain archivage.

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
- **Claude** : menu ⋮ → *Consignes pour Claude…* affiche la consigne du tri du matin, remplie avec ses dossiers
  (bouton Copier). Sur claude.ai/code/routines, il faut les connecteurs Gmail, Google Drive et Google Calendar.
  Créer une tâche quotidienne vers 6h42 et coller la consigne. Puis, dans Déclencheur → + → API, générer un jeton.
  Dans l'appli, menu ⋮ → *Tris de Claude…* : coller l'adresse de lancement (…/routines/trig_…/fire) et le jeton.
- Finance, Tempo, dépôt de documents et notifications fonctionnent pareil. Les menus La Poste et Expéditeurs
  sont masqués.

## Limites de cette version

- La synchronisation se fait à l'ouverture et avec le bouton Actualiser : pas de notification en arrière-plan.
- La boîte laposte.net est relevée par le téléphone : sans réseau le matin, ses nouveaux mails attendent la relève suivante (ou Actualiser).
- Les documents s'ouvrent en lecture : pas de modification ni de suppression dans Drive depuis l'appli.
