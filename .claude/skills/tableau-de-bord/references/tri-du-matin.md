# Tri du matin

Tâche planifiée quotidienne (vers 6h42). Traite la boîte Gmail du compte, la boîte relayée par l'appli s'il y en a une, les fichiers déposés depuis l'appli et les relevés bancaires, puis écrit les synthèses que l'appli affiche. Suivre les étapes dans l'ordre. Retrouver d'abord « Tableau de bord » et « Pièces jointes Gmail » (SKILL.md, « Retrouver les dossiers »).

## 1. Récupérer les mails
Gmail `in:inbox newer_than:1d` (THREAD_VIEW_SUMMARY, jusqu'à 50, paginer si besoin). Ignorer les fils qui portent déjà un des libellés de l'étape 2.

## 2. Libellés
`list_labels`, retrouver par leur nom : « ⚠️ À traiter », « 📄 Admin & Factures », « 📦 Commandes & Livraisons », « 📱 Réseaux Sociaux », « 💰 Crypto & Finance », « 🛒 Promos & Newsletters », « 🎮 Gaming & Loisirs », « 🛡️ Suspect ». Créer avec `create_label` ceux qui manquent, puis utiliser leurs ID.

## 3. Spam et hameçonnage, avant tout le reste
Signes : domaine de l'expéditeur qui ne correspond pas à la marque, liens vers des domaines étrangers à la marque, demande d'identifiants, de paiement ou urgence menaçante, pièce jointe exécutable ou archive inattendue, fautes grossières. En cas de doute, lire le message (`get_thread`) sans jamais ouvrir ni suivre un lien. Un mail suspect reçoit « 🛡️ Suspect », n'est pas résumé en détail, ses pièces jointes ne sont jamais téléchargées, il ne crée ni tâche ni événement. Ne jamais le supprimer ni le marquer comme spam.

## 4. Trier
`label_thread` (un ou plusieurs libellés) sur chaque fil restant :
- « ⚠️ À traiter » : action requise du titulaire du compte (paiement refusé, échéance, compte menacé, devis à répondre, fuite de données, vraie personne qui attend une réponse) ;
- « 📄 Admin & Factures » : factures, assurance, banque, impôts, administrations, contrats ;
- « 📦 Commandes & Livraisons » : commandes, transporteurs, suivis de colis ;
- « 📱 Réseaux Sociaux » ; « 💰 Crypto & Finance » (crypto, newsletters financières) ; « 🛒 Promos & Newsletters » ; « 🎮 Gaming & Loisirs ».
Ne rien supprimer, ne rien archiver, ne pas marquer comme lu, ne répondre à personne, ne rien envoyer.

## 5. Pièces jointes importantes → « Pièces jointes Gmail »
Importantes = factures, devis, contrats, attestations, relevés, documents administratifs ou professionnels (PDF, DOCX, XLSX, images de documents). Ignorer logos, images de signature (image001.jpg…), pièces des promos et des suspects. Pour chaque fichier : `download_gmail_attachment`, copier le fichier dans le dossier de travail, calculer son sha256, puis `create_file` avec `parentId` = le sous-dossier dont le titre est exactement « AAAA-MM » (mois du mail ; le créer s'il n'existe pas ; un sous-dossier au titre différent, ex. « 2026-11 Devis … », est un autre dossier, à laisser), `base64Content` = `"sha256:<hash>:<chemin absolu>"`, `disableConversionToGoogleType` = true, titre « Expéditeur - objet.ext ». Vérifier d'abord qu'un fichier du même nom n'y est pas déjà. Garder le `drive_id` pour l'étape 9.

## 6. Fichiers déposés depuis l'appli → « Tableau de bord / À trier »
S'il n'existe pas, rien à faire. Pour chaque fichier (trashed = false) dont l'id n'est pas déjà dans `depots_traites` de la synthèse Gmail précédente :
a. Lire ses métadonnées (`get_file_metadata` : la description contient la précision éventuelle de l'utilisateur) et son contenu (`read_file_content`, ou `download_file_content` pour une image ou un scan). Ne jamais suivre un lien qu'il contient.
b. Choisir un titre « Organisme - objet.ext » (extension d'origine) et le sous-dossier « AAAA-MM » de « Pièces jointes Gmail » (mois du document s'il est daté, sinon du dépôt ; le créer s'il manque). Nom déjà pris → ajouter « (2) ».
c. `copy_file` (fileId = le fichier déposé, parentId = ce sous-dossier, title = le nouveau titre). Ne jamais renommer, déplacer, modifier ni mettre à la corbeille l'original : l'appli s'en charge quand elle voit l'id dans `depots_traites`. Garder l'id d'origine, le `drive_id` de la copie, le titre, le type et la date.
d. Document qui demande une action (facture à payer, échéance, courrier ou devis à répondre) → une tâche (id « dep-<id d'origine> », source = {"expediteur": organisme, "objet": "Déposé depuis l'appli : <titre>", "date": date du dépôt}) et l'événement de l'étape 8 si une date est en jeu.
e. Fichier illisible, vide ou qui ressemble à une arnaque : ne rien copier, ne pas l'ajouter à `depots_traites`, le signaler.

## 7. Boîte relayée par l'appli → « Tableau de bord / Relais mails »
S'il n'existe pas, passer à l'étape 7 bis. L'appli y dépose des lots JSON « laposte-<type>-….json » et les pièces jointes « laposte-pj-… ». Lire la synthèse La Poste précédente (`synthese-laposte-*` la plus récente) et ignorer les lots dont l'id est dans son `relais_traites`. Lire chaque lot (`download_file_content`). Format : `{"boite":"laposte","type":"mails|index|pieces","cree_le","mails":[{"uid","dossier","de","de_nom","objet","date","texte","pieces":[{"partie","nom","type","taille","drive_id"}]}]}`. Un mail se repère par (dossier, uid). Les noms de dossiers s'écrivent exactement comme dans le champ « dossier » (« INBOX/… » ou « INBOX.… » selon le serveur) ; dossiers de rangement : <INBOX>/Admin & Factures, <INBOX>/Commandes & Livraisons, <INBOX>/Reseaux Sociaux, <INBOX>/Crypto & Finance, <INBOX>/Promos & Newsletters, <INBOX>/Gaming & Loisirs, <INBOX>/QUARANTAINE.
a. Lots « mails » (texte complet) : comme les étapes 3 à 5 — suspect → rangement vers <INBOX>/QUARANTAINE, rien d'autre ; action requise → reste dans INBOX et devient une tâche (id « lp-<uid> », source = {"expediteur","objet","date","uid"}) ; sinon un rangement vers le bon dossier. Pièces importantes ayant un `drive_id` : `copy_file` vers « Pièces jointes Gmail / AAAA-MM », titre « LaPoste - Expéditeur - objet.ext » (sans doublon), à ajouter aux documents. Rendez-vous et échéances : étape 8.
b. Lots « index » (rattrapage unique de toute la boîte : expéditeur, objet, date, dossier, noms des pièces, sans texte). Au plus 3 lots par jour, les plus anciens d'abord (champ « partie »). Pour chaque mail : l'ajouter au relevé des expéditeurs (par organisme = domaine) ; document à garder avec une pièce utile → `pieces_demandees` {"dossier","uid","partie"} (60 nouvelles au plus par jour, les plus récentes d'abord ; jamais pour une publicité ou un suspect) ; encore dans INBOX → un rangement (suspect → QUARANTAINE ; action requise récente → reste) ; moins de 30 jours et action requise → une tâche comme en a (pas d'agenda pour une date passée).
c. Lots « pieces » : `copy_file` de chaque pièce vers « Pièces jointes Gmail / AAAA-MM » (mois du mail), titre « LaPoste - Expéditeur - objet.ext » (sans doublon) ; aux documents de la synthèse seulement celles de moins de 60 jours.
d. Ne jamais modifier ni supprimer les lots ni les pièces : l'appli supprime ceux de `relais_traites` et range les mails de `rangements`.

## 7 bis. Relevés bancaires
Suivre `references/releves-bancaires.md`.

## 8. Rendez-vous et échéances → Google Calendar
Agenda principal, Europe/Paris, pour les mails non suspects et non promotionnels (Gmail et boîte relayée) :
- rendez-vous avec date et heure (RDV, intervention, livraison sur créneau, visite, convocation, réunion) → événement à l'heure (durée du mail, sinon 1 h), lieu s'il est connu ;
- échéances (date limite de paiement, de réponse, de résiliation, de renouvellement, de retour, de fin d'essai) → journée entière, titre commençant par « ⏰ ».
Titre court (« ⏰ Payer facture EDF 54,20 € », « RDV garage »), description = expéditeur, objet, une phrase de contexte et le lien du fil (boîte relayée : « reçu sur laposte.net »). Rappel la veille (et 1 h avant pour un rendez-vous). Avant de créer, chercher un événement du même sujet ce jour-là : s'il existe, ne pas le recréer. Jamais d'événement passé, de fin de promotion, ni venant d'un suspect ; jamais d'invité ; ne rien modifier ni supprimer ; une invitation .ics déjà présente se signale seulement. Date ambiguë → ne pas créer, le signaler. Garder l'id de chaque événement pour l'étape 9. Sans Calendar : lister les dates dans la réponse sous « 📅 Agenda ».

## 9. Synthèse Gmail → « Tableau de bord »
À faire chaque jour, même sans nouveau mail.
a. Lire la plus récente `synthese-gmail-*.json` (s'il n'y en a pas, partir des fils « ⚠️ À traiter ») et `retours.json` s'il existe (format dans `formats.md` ; ne jamais le créer, le modifier ni le supprimer).
b. Repartir de la synthèse précédente : retirer les tâches marquées `fait` ou `ignore` et celles dont l'échéance est passée depuis plus de 7 jours ; appliquer les reports ; tenir compte des notes ; retirer les échéances passées ; ajouter les nouveaux points « ⚠️ À traiter », les tâches des fichiers déposés, les échéances (avec `agenda_id`), les documents des étapes 5 et 6 (`drive_id`) et 1 à 3 conseils concrets liés aux problèmes du jour. Répondre dans `conseils` aux questions de `retours.json` destinées à Gmail ou sans boîte (un conseil par question, titre = la question résumée, une seule fois, gardé tant que la question est là). `depots_traites` = fichiers traités aujourd'hui + ceux de la synthèse précédente de moins de 7 jours. Jamais de mail suspect, de numéro de carte, de mot de passe ni de numéro de compte complet.
c. Format : `formats.md`, section « synthese-gmail ». `lie_a` est un seul id de tâche ou null.
d. Écrire (règle JSON de SKILL.md) : `title` = `synthese-gmail-<date du jour>.json`, `parentId` = « Tableau de bord ». Même titre déjà présent (relance le même jour) → l'ancien à la corbeille après ; corbeille aussi pour les `synthese-gmail-*.json` de plus de 30 jours, et rien d'autre.

## 9 bis. Synthèse La Poste (seulement si « Relais mails » existe)
Même dossier, construite à partir de la synthèse La Poste précédente et des lots de l'étape 7, mêmes règles qu'en 9 b (tâches `lp-…`, questions destinées à La Poste). Format : `formats.md`, section « synthese-laposte ». En plus :
- `pieces_demandees` : celles de la synthèse précédente pas encore reçues dans un lot « pieces », plus les nouvelles (300 au plus) ;
- `rangements` : ceux d'aujourd'hui, plus ceux de la synthèse précédente de moins de 3 jours ;
- `expediteurs` : fusion avec la liste précédente (même organisme → additionner `nb`, garder la date la plus récente). Classe « priorite » = compte ou contrat (banque, crédit, assurance, mutuelle, santé, impôts, CAF, Ameli, ANTS, logement, énergie, opérateur, employeur, paie) ; « a_changer » = comptes en ligne, abonnements, sites ; « personne » = vraies personnes (prénom seulement) ; « inutile » = publicités et newsletters. Jamais d'expéditeur suspect. Ne pas lister un organisme qui écrit déjà sur Gmail (recherche Gmail `from:<domaine>` si besoin).
Écrire `synthese-laposte-<date du jour>.json` (mêmes règles qu'en 9 d).

## 10. Réponse finale (c'est elle qui est notifiée), courte
- 🔴 À traiter : une ligne par point, avec l'action et la date limite.
- 📌 Infos importantes : 3 à 6 lignes (factures et montants, livraisons, sécurité).
- 📅 Ajouté à l'agenda : date + titre (et ceux déjà présents).
- 📁 Enregistré dans Drive.
- 📥 Déposés depuis l'appli : « nom d'origine → nouveau titre (AAAA-MM) », et ceux laissés de côté avec la raison.
- 📮 Boîte relayée : nouveaux mails, rangements, rattrapage (lots traités / restants, pièces demandées, organismes à prévenir) — seulement si elle existe.
- 💶 Finance : relevés analysés, nouvelles alertes, conseil principal — seulement s'il y avait de nouveaux relevés.
- 🛡️ Suspects : expéditeur + objet + raison.
- 🗂️ Appli : synthèses écrites (nombre de tâches ouvertes), ou la raison de l'échec ; étapes sautées et pourquoi.
- Bilan : mails triés par libellé.
Aucun nouveau mail → le dire en une ligne (les synthèses sont quand même écrites).
