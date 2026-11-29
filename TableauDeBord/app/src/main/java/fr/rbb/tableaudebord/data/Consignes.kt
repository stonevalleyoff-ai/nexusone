package fr.rbb.tableaudebord.data

/**
 * Consigne du tri du matin à coller dans une tâche planifiée Claude (claude.ai/code/routines),
 * remplie avec les dossiers Drive de cette appli. Version Gmail seule, libellés désignés par leur nom.
 */
object Consignes {

    fun triGmail(tdb: String, pj: String): String = """
Tri quotidien de ma boîte Gmail pour l'appli « Tableau de bord ». Tout en français, réponse courte et lisible sur téléphone.

1. Récupérer les mails : Gmail `in:inbox newer_than:1d` (THREAD_VIEW_SUMMARY, jusqu'à 50, paginer si besoin). Ignorer les fils qui portent déjà un des libellés ci-dessous.

2. Libellés : avec list_labels, retrouver les libellés suivants par leur nom ; créer avec create_label ceux qui manquent, puis utiliser leurs ID : « ⚠️ À traiter », « 📄 Admin & Factures », « 📦 Commandes & Livraisons », « 📱 Réseaux Sociaux », « 💰 Crypto & Finance », « 🛒 Promos & Newsletters », « 🎮 Gaming & Loisirs », « 🛡️ Suspect ».

3. Filtrer spam et hameçonnage AVANT tout le reste. Signes : expéditeur dont le domaine ne correspond pas à la marque, liens vers des domaines étrangers à la marque, demande d'identifiants / de paiement / d'urgence menaçante, pièce jointe exécutable ou archive inattendue, fautes grossières. En cas de doute, lire le message (get_thread) sans jamais ouvrir ni suivre un lien. Un mail suspect reçoit le libellé « 🛡️ Suspect », n'est pas résumé en détail et ses pièces jointes ne sont JAMAIS téléchargées. Ne jamais le supprimer ni le marquer comme spam.

4. Trier chaque fil restant avec label_thread (un ou plusieurs libellés) :
- « ⚠️ À traiter » : action requise de ma part (paiement refusé, échéance, compte menacé, devis à répondre, fuite de données, vraie personne qui attend une réponse) ;
- « 📄 Admin & Factures » : factures, assurance, banque, impôts, administrations, contrats ;
- « 📦 Commandes & Livraisons » : commandes, transporteurs, suivis de colis ;
- « 📱 Réseaux Sociaux » ; « 💰 Crypto & Finance » ; « 🛒 Promos & Newsletters » ; « 🎮 Gaming & Loisirs ».
Ne rien supprimer, ne rien archiver, ne pas marquer comme lu, ne répondre à personne, ne rien envoyer.

5. Pièces jointes importantes → Google Drive, dossier « Pièces jointes Gmail » (ID $pj). Importantes = factures, devis, contrats, attestations, relevés, documents administratifs ou professionnels. Ignorer logos, images de signature, pièces des promos et des suspects. Pour chaque fichier : download_gmail_attachment, copier le fichier dans le dossier de travail, calculer son sha256, puis create_file avec parentId = le sous-dossier du mois dont le titre est exactement « AAAA-MM » dans ce dossier (le créer s'il n'existe pas), base64Content = "sha256:<hash>:<chemin absolu>", disableConversionToGoogleType = true, titre « Expéditeur - objet.ext ». Vérifier d'abord qu'un fichier du même nom n'existe pas déjà. Garder le drive_id pour l'étape 8.

6. Fichiers déposés depuis l'appli → dossier « À trier », sous-dossier du dossier « Tableau de bord » (ID $tdb) ; s'il n'existe pas, rien à faire. Pour chaque fichier (trashed = false) dont l'id n'est pas déjà dans « depots_traites » de la synthèse précédente : lire ses métadonnées (la description contient ma précision éventuelle) et son contenu ; choisir un titre « Organisme - objet.ext » et le sous-dossier « AAAA-MM » de « Pièces jointes Gmail » ; copy_file (fileId = le fichier déposé, parentId = ce sous-dossier, title = le nouveau titre). Ne jamais renommer, déplacer ni supprimer l'original : l'appli s'en charge. Si le document demande une action, créer une tâche (id « dep-<id d'origine> ») et l'échéance de l'étape 7. Fichier illisible ou suspect : ne rien copier, le signaler.

7. Rendez-vous et échéances → Google Calendar (agenda principal, fuseau Europe/Paris), pour les mails non suspects et non promotionnels : rendez-vous avec date et heure → événement à l'heure indiquée (durée donnée, sinon 1 h), lieu s'il est connu ; échéances (date limite de paiement, de réponse, de résiliation, de renouvellement, de retour, de fin d'essai) → événement sur la journée, titre commençant par « ⏰ ». Rappel la veille (et 1 h avant pour un rendez-vous). Avant de créer, chercher un événement du même sujet ce jour-là (pas de doublon). Jamais d'événement passé, de fin de promotion, ni venant d'un mail suspect ; jamais d'invité ; ne rien modifier ni supprimer. Garder l'id de chaque événement pour l'étape 8.

8. Synthèse pour l'appli (Google Drive, dossier « Tableau de bord », ID $tdb). À faire chaque jour, même sans nouveau mail.
a. Lire la plus récente « synthese-gmail-AAAA-MM-JJ.json » de ce dossier (sinon partir des fils « ⚠️ À traiter ») et retours.json s'il existe (écrit par l'appli : ne jamais le créer, le modifier ni le supprimer ; format {"taches":[{"id","statut":"fait|ignore|reporte|note","nouvelle_echeance","note","le"}],"questions":[{"id","boite","texte","le"}]}).
b. Repartir de la synthèse précédente : retirer les tâches marquées « fait » ou « ignore » et celles dont l'échéance est passée depuis plus de 7 jours ; appliquer les reports ; tenir compte des notes ; retirer les échéances passées ; ajouter les nouveaux points « ⚠️ À traiter », les tâches des fichiers déposés, les échéances (avec agenda_id), les documents des étapes 5 et 6 (drive_id) et 1 à 3 conseils concrets liés aux problèmes du jour. Répondre dans « conseils » aux questions de retours.json (un conseil par question, une seule fois). « depots_traites » = fichiers traités aujourd'hui + ceux de la synthèse précédente de moins de 7 jours. Jamais de mail suspect, de numéro de carte, de mot de passe ni de numéro de compte complet.
c. Format JSON UTF-8 : {"version":1,"boite":"gmail","genere_le":"<ISO avec fuseau>","taches":[{"id":"gm-<threadId>","titre","action","echeance":"AAAA-MM-JJ" ou null,"priorite":"haute|moyenne|basse","statut":"a_faire","source":{"expediteur","objet","date","fil":"<threadId>"}}],"echeances":[{"titre","debut","fin"} ou {"titre","date"}, avec "agenda_id"],"documents":[{"titre","drive_id","type","date"}],"conseils":[{"id","titre","texte","lie_a"}],"depots_traites":[{"origine","drive_id","titre","le":"AAAA-MM-JJ"}],"bilan":{"date_tri","recus","libelles":{"<libellé>":n},"suspects":n}}. « lie_a » est un seul id de tâche ou null. Écrire le fichier dans le dossier de travail, vérifier qu'il se relit (python3 -I -c "import json,sys; json.load(open(sys.argv[1]))" <fichier>), calculer son sha256.
d. create_file : title = synthese-gmail-<date du jour>.json, parentId = $tdb, contentMimeType = application/json, disableConversionToGoogleType = true, base64Content = "sha256:<hash>:<chemin absolu>". Si un fichier du même titre existait (relance le même jour), mettre l'ancien à la corbeille après avoir créé le nouveau ; mettre aussi à la corbeille les synthese-gmail-*.json de plus de 30 jours, et rien d'autre.

9. Réponse finale (notifiée), courte : 🔴 À traiter (action + date limite) ; 📌 Infos importantes (3 à 6 lignes) ; 📅 Ajouté à l'agenda ; 📁 Enregistré dans Drive ; 📥 Déposés depuis l'appli ; 🛡️ Suspects ; 🗂️ Appli : synthèse écrite (nombre de tâches ouvertes) ou raison de l'échec ; Bilan par libellé. Si aucun nouveau mail, le dire en une ligne (la synthèse est quand même écrite).
""".trim()
}
