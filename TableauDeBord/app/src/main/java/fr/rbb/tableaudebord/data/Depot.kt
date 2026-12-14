package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.Conseil
import fr.rbb.tableaudebord.model.DocumentLie
import fr.rbb.tableaudebord.model.Echeance
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Question
import fr.rbb.tableaudebord.model.RetourTache
import fr.rbb.tableaudebord.model.Retours
import fr.rbb.tableaudebord.model.Synthese
import fr.rbb.tableaudebord.model.Tache
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.net.ErreurApi
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

/** Une tâche telle qu'affichée : la tâche de Claude + ce que tu en as fait localement. */
data class TacheVue(
    val tache: Tache,
    val boite: String,
    val etat: EtatTacheEntite?,
) {
    val echeanceEffective: String? get() = etat?.nouvelleEcheance ?: tache.echeance
    val terminee: Boolean get() = etat?.statut == "fait" || etat?.statut == "ignore"
    val rangPriorite: Int get() = when (tache.priorite) {
        "haute" -> 0
        "moyenne" -> 1
        else -> 2
    }
}

data class PassageClaude(val boite: String, val genereLe: OffsetDateTime?, val bilan: String?) {
    val perime: Boolean
        get() = estUnTri &&
            (genereLe == null || genereLe.plusHours(Config.SYNTHESE_PERIMEE_HEURES).isBefore(OffsetDateTime.now()))

    /** Un tri du matin (Gmail, La Poste), par opposition aux tâches ajoutées en conversation. */
    val estUnTri: Boolean get() = boite != Config.BOITE_CLAUDE && !Commun.estBoiteCommune(boite) && !Ajouts.estAjout(boite)
}

data class VueTableau(
    val taches: List<TacheVue> = emptyList(),
    val echeances: List<Pair<Echeance, String>> = emptyList(),
    val documents: List<Pair<DocumentLie, String>> = emptyList(),
    val conseils: List<Pair<Conseil, String>> = emptyList(),
    val passages: List<PassageClaude> = emptyList(),
    /** Organismes qui écrivent encore aux anciennes adresses (rattrapage La Poste). */
    val expediteurs: List<Pair<fr.rbb.tableaudebord.model.Expediteur, String>> = emptyList(),
    /** Rappels, notes, listes et cartes écrits par les skills de Claude. */
    val contenus: ContenusClaude = ContenusClaude(),
    /** Points marquants des newsletters et sujets suivis, choisis par Claude. */
    val actualites: List<fr.rbb.tableaudebord.model.ArticleClaude> = emptyList(),
) {
    val aTraiter: List<TacheVue> get() = taches.filterNot { it.terminee }
}

class Depot(private val context: Context, private val dao: TdbDao, private val commun: DepotCommun) {

    private val prefs = context.getSharedPreferences("tdb_prefs", Context.MODE_PRIVATE)

    /** Le jour courant : la vue est refaite au passage de minuit (échéances passées, « aujourd'hui »). */
    private val jour: Flow<LocalDate> = flow {
        while (true) {
            emit(LocalDate.now())
            delay(60_000)
        }
    }.distinctUntilChanged()

    val vue: Flow<VueTableau> = combine(dao.syntheses(), dao.etats(), jour) { syntheses, etats, _ ->
        construireVue(syntheses, etats)
    }

    val questions: Flow<List<QuestionEntite>> = dao.questions()

    suspend fun vueMaintenant(): VueTableau = construireVue(dao.synthesesMaintenant(), dao.etatsMaintenant())

    private fun construireVue(syntheses: List<SyntheseEntite>, etats: List<EtatTacheEntite>): VueTableau {
        val parId = etats.associateBy { it.id }
        val lues = syntheses.mapNotNull { e ->
            runCatching { JsonTdb.decodeFromString(Synthese.serializer(), e.json) }.getOrNull()
                ?.let { e.boite to it }
        }
        val aujourdHui = LocalDate.now().toString()
        val taches = lues.sortedBy { (boite, _) -> Ajouts.estAjout(boite) }.flatMap { (boite, s) ->
            s.taches.map { t -> TacheVue(t, boite, parId[t.id]?.takeUnless { etatDepasse(t, it) }) }
        }
            .distinctBy { it.tache.id }
            .sortedWith(
                compareBy<TacheVue> { it.terminee }
                    .thenBy { it.echeanceEffective ?: "9999" }
                    .thenBy { it.rangPriorite },
            )
        val echeances = lues.flatMap { (boite, s) -> s.echeances.map { it to boite } }
            .filter { (it.first.jour ?: "9999") >= aujourdHui }
            .sortedBy { it.first.debut ?: it.first.jour ?: "9999" }
        val documents = lues.flatMap { (boite, s) -> s.documents.map { it to boite } }
            .sortedByDescending { it.first.date ?: "" }
        val conseils = lues.flatMap { (boite, s) -> s.conseils.map { it to boite } }
        val passages = lues.map { (boite, s) ->
            PassageClaude(
                boite = boite,
                genereLe = s.genereLe?.let(::lireDateHeure),
                bilan = s.bilan?.toString(),
            )
        }.sortedBy { it.boite }
        val expediteurs = lues.flatMap { (boite, s) -> s.expediteurs.map { it to boite } }
        val termines = etats.filter { it.statut == "fait" || it.statut == "ignore" }.map { it.id }.toSet()
        val actualites = lues.flatMap { (_, s) -> s.actualites }.distinctBy { it.titre.trim().lowercase() }.take(6)
        return VueTableau(taches, echeances, documents, conseils, passages, expediteurs, Contenus.extraire(lues, termines), actualites)
    }

    // ---------- Synchronisation avec Drive ----------

    data class BilanSynchro(
        val nouvelles: List<String>,
        val retoursEnvoyes: Boolean,
        /** Boîte → raison : fichier du jour illisible, l'ancienne synthèse est gardée. */
        val illisibles: Map<String, String> = emptyMap(),
    )

    /** Appelé quand une synchronisation a enregistré une nouvelle synthèse (mise à jour du widget). */
    var apresNouvelleSynthese: (suspend () -> Unit)? = null

    suspend fun synchroniser(api: GoogleApi): BilanSynchro {
        Dossiers.assurer(api) // autre personne : ses dossiers sont trouvés ou créés au premier passage
        val nouvelles = mutableListOf<String>()
        val illisibles = linkedMapOf<String, String>()
        val actuelles = dao.synthesesMaintenant().associateBy { it.boite }
        // Une boîte en erreur ne doit bloquer ni les autres boîtes ni l'envoi de tes coches : l'erreur est
        // gardée et relancée à la fin.
        var erreur: Exception? = null
        for (boite in Config.BOITES) {
            try {
                val prefixe = Config.prefixeSynthese(boite)
                val dernier: DriveFichier = api.listerDrive(
                    "'${Config.DOSSIER_TABLEAU_DE_BORD}' in parents and name contains '$prefixe' and trashed = false",
                    "name desc",
                ).filter { it.name.startsWith(prefixe) && it.name.endsWith(".json") }
                    // Deux fichiers du même nom (l'ancien pas encore à la corbeille) : le plus récent.
                    .maxWithOrNull(compareBy<DriveFichier> { it.name }.thenBy { it.modifiedTime.orEmpty() }) ?: continue
                // Nom + id + date de modification : un tri relancé le même jour garde le même nom mais crée un
                // nouveau fichier, ou réécrit le même.
                val cle = dernier.name + "#" + dernier.id + "#" + dernier.modifiedTime.orEmpty()
                if (actuelles[boite]?.nomFichier == cle) continue
                val json = api.telechargerTexte(dernier.id)
                // On vérifie que le fichier se lit avant de remplacer l'ancien ; sinon on garde l'ancien
                // et on continue avec les autres boîtes.
                val lecture = runCatching { JsonTdb.decodeFromString(Synthese.serializer(), json) }
                if (lecture.isFailure) {
                    illisibles[boite] = (lecture.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(160)
                    continue
                }
                dao.enregistrerSynthese(SyntheseEntite(boite, cle, json, System.currentTimeMillis()))
                nouvelles += boite
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (erreur == null) erreur = e
            }
        }
        if (nouvelles.isNotEmpty()) {
            oublierEtatsDepasses()
            runCatching { apresNouvelleSynthese?.invoke() }
        }
        // Dossier du couple : jamais bloquant pour le reste.
        try {
            nouvelles += synchroniserCommun(api, illisibles)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ErreurApi && e.code == 404) commun.oublierTrouve() else if (erreur == null && e !is ErreurApi) erreur = e
        }
        runCatching { publierAjouts(api) } // jamais bloquant pour la synchro
        runCatching { nettoyerDepots(api) } // jamais bloquant pour la synchro
        val envoyes = if (prefs.getBoolean(CLE_RETOURS_SALES, false)) {
            envoyerRetours(api)
            true
        } else {
            false
        }
        erreur?.let { throw it }
        prefs.edit().putLong(CLE_DERNIERE_SYNCHRO, System.currentTimeMillis()).apply()
        return BilanSynchro(nouvelles, envoyes, illisibles)
    }

    /**
     * Dossier du couple : lit les fichiers des deux Claude (commun-<profil>-*.json), reprend les coches de l'autre
     * (commun-etats-<profil>.json) et publie les miennes. Renvoie les boîtes communes mises à jour.
     */
    private suspend fun synchroniserCommun(api: GoogleApi, illisibles: MutableMap<String, String>): List<String> {
        val dossier = commun.dossier(api)
        if (dossier == null) {
            // Dossier désactivé ou pas encore partagé : rien de commun à montrer.
            Commun.PROFILS.forEach { p -> if (dao.synthesesMaintenant().any { it.boite == Commun.boite(p) }) dao.effacerSynthese(Commun.boite(p)) }
            return emptyList()
        }
        val actuelles = dao.synthesesMaintenant().associateBy { it.boite }
        val nouvelles = mutableListOf<String>()
        val fichiers = api.listerDrive("'$dossier' in parents and name contains 'commun-' and trashed = false", "name desc")
        for (p in Commun.PROFILS) {
            val boite = Commun.boite(p)
            val prefixe = Commun.prefixeFichier(p)
            val dernier = fichiers.filter { it.name.startsWith(prefixe) && it.name.endsWith(".json") && !it.name.startsWith("commun-etats-") }
                .maxWithOrNull(compareBy<DriveFichier> { it.name }.thenBy { it.modifiedTime.orEmpty() }) ?: continue
            val cle = dernier.name + "#" + dernier.id + "#" + dernier.modifiedTime.orEmpty()
            if (actuelles[boite]?.nomFichier == cle) continue
            val json = api.telechargerTexte(dernier.id)
            val lecture = runCatching { JsonTdb.decodeFromString(Synthese.serializer(), json) }
            if (lecture.isFailure) {
                illisibles[boite] = (lecture.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(160)
                continue
            }
            dao.enregistrerSynthese(SyntheseEntite(boite, cle, json, System.currentTimeMillis()))
            nouvelles += boite
        }
        // Réglages communs (agenda du couple), déposés une fois pour les deux téléphones.
        val partages = fichiers.firstOrNull { it.name == Commun.FICHIER_REGLAGES }
        val clePartages = partages?.let { it.id + "#" + it.modifiedTime.orEmpty() }
        if (clePartages != commun.reglagesPartagesLus) {
            val agenda = partages?.let { runCatching { Commun.agendaPartage(api.telechargerTexte(it.id)) }.getOrNull() }
            commun.noterAgendaPartage(clePartages.orEmpty(), agenda)
        }
        // Les coches de l'autre.
        for (p in Commun.PROFILS - Config.PROFIL) {
            val f = fichiers.firstOrNull { it.name == Commun.fichierEtats(p) } ?: continue
            val cle = f.id + "#" + f.modifiedTime.orEmpty()
            if (commun.etatsLus(p) == cle) continue
            val retours = runCatching { JsonTdb.decodeFromString(Retours.serializer(), api.telechargerTexte(f.id)) }.getOrNull()
            if (retours != null) {
                val importes = Commun.aImporter(dao.etatsMaintenant(), retours.taches)
                importes.forEach { dao.enregistrerEtat(it) }
                // Mon Claude doit aussi les voir (retours.json).
                if (importes.isNotEmpty()) marquerSale()
            }
            commun.noterEtatsLus(p, cle)
        }
        // Ce que l'autre a ajouté lui-même (petites tâches, dossiers communs).
        for (p in Commun.PROFILS - Config.PROFIL) {
            val boite = Ajouts.boiteCommune(p)
            val f = fichiers.firstOrNull { it.name == Ajouts.fichierCommun(p) } ?: continue
            val cle = f.name + "#" + f.id + "#" + f.modifiedTime.orEmpty()
            if (actuelles[boite]?.nomFichier == cle) continue
            val json = api.telechargerTexte(f.id)
            if (runCatching { JsonTdb.decodeFromString(Synthese.serializer(), json) }.isFailure) continue
            dao.enregistrerSynthese(SyntheseEntite(boite, cle, json, System.currentTimeMillis()))
            nouvelles += boite
        }
        // Mes ajouts communs.
        if (prefs.getBoolean(CLE_AJOUTS_SALES + Ajouts.boiteCommune(), false)) {
            prefs.edit().putBoolean(CLE_AJOUTS_SALES + Ajouts.boiteCommune(), false).apply()
            try {
                val json = dao.synthesesMaintenant().firstOrNull { it.boite == Ajouts.boiteCommune() }?.json
                    ?: JsonTdb.encodeToString(Synthese.serializer(), Synthese(boite = Ajouts.boiteCommune()))
                prefs.edit().putString(CLE_AJOUTS_ID + Ajouts.boiteCommune(),
                    ecrireJsonAppli(api, dossier, Ajouts.fichierCommun(), prefs.getString(CLE_AJOUTS_ID + Ajouts.boiteCommune(), null), json)).apply()
            } catch (e: Throwable) {
                prefs.edit().putBoolean(CLE_AJOUTS_SALES + Ajouts.boiteCommune(), true).apply()
                throw e
            }
        }
        // Mes coches.
        if (commun.etatsSales) {
            commun.etatsSales = false
            try {
                val contenu = JsonTdb.encodeToString(Retours.serializer(), Commun.etatsAPublier(dao.etatsMaintenant(), ::iso))
                commun.idEtats = ecrireJsonAppli(api, dossier, Commun.fichierEtats(Config.PROFIL), commun.idEtats, contenu)
            } catch (e: Throwable) {
                commun.etatsSales = true
                throw e
            }
        }
        return nouvelles
    }

    /** Ids des rappels, notes, éléments de liste et cartes encore écrits par Claude : leur coche reste à envoyer. */
    private suspend fun idsContenus(): Set<String> = dao.synthesesMaintenant().flatMap { e ->
        runCatching { JsonTdb.decodeFromString(Synthese.serializer(), e.json) }.getOrNull()?.let { s ->
            s.rappels.map { it.id } + s.notes.map { it.id } + s.listes.flatMap { l -> l.elements.map { it.id } } + s.cartes.map { it.id }
        }.orEmpty()
    }.toSet()

    private suspend fun tachesListees(): List<Tache> = dao.synthesesMaintenant().flatMap { e ->
        runCatching { JsonTdb.decodeFromString(Synthese.serializer(), e.json).taches }.getOrDefault(emptyList())
    }

    /**
     * Une tâche revenue après avoir été cochée (nouveau mail dans le même fil, donc même id) : l'ancienne coche
     * est oubliée, sinon la tâche resterait masquée ici et Claude la retirerait de nouveau au tri suivant.
     */
    private suspend fun oublierEtatsDepasses() {
        val etats = dao.etatsMaintenant().associateBy { it.id }
        val depasses = tachesListees().filter { t -> etats[t.id]?.let { etatDepasse(t, it) } == true }
        if (depasses.isEmpty()) return
        depasses.forEach { dao.effacerEtat(it.id) }
        marquerSale()
    }

    /** Dernière synthèse lue pour une boîte. */
    suspend fun syntheseDe(boite: String): Synthese? = dao.synthesesMaintenant().firstOrNull { it.boite == boite }
        ?.let { runCatching { JsonTdb.decodeFromString(Synthese.serializer(), it.json) }.getOrNull() }

    /** Quand la synthèse de chaque boîte a été reçue par l'appli. */
    suspend fun synthesesRecuesLe(): Map<String, Long> = dao.synthesesMaintenant().associate { it.boite to it.recueLe }

    /** Fichier de synthèse actuellement chargé pour chaque boîte. */
    suspend fun fichiersSyntheses(): Map<String, String> = dao.synthesesMaintenant().associate { it.boite to it.nomFichier }

    val derniereSynchro: Long get() = prefs.getLong(CLE_DERNIERE_SYNCHRO, 0L)
    val retoursEnAttente: Boolean get() = prefs.getBoolean(CLE_RETOURS_SALES, false)

    private val verrouRetours = Mutex()

    private suspend fun envoyerRetours(api: GoogleApi) = verrouRetours.withLock {
        // Le drapeau est baissé AVANT de lire la base : une coche faite pendant l'envoi le relève, et part
        // à la synchronisation suivante au lieu d'être oubliée.
        prefs.edit().putBoolean(CLE_RETOURS_SALES, false).commit()
        try {
            val limite = System.currentTimeMillis() - TRENTE_JOURS_MS
            // Une coche de plus de 30 jours n'est oubliée que si Claude a retiré la tâche : tant qu'elle est
            // listée, l'oublier la ferait réapparaître « à faire ».
            val listees = tachesListees().map { it.id }.toSet() + idsContenus()
            dao.etatsMaintenant().filter { it.le < limite && it.id !in listees }.forEach { dao.effacerEtat(it.id) }
            dao.purgerQuestions(limite)
            val retours = Retours(
                majLe = OffsetDateTime.now().toString(),
                taches = dao.etatsMaintenant().map {
                    RetourTache(it.id, it.statut, it.nouvelleEcheance, it.note, iso(it.le))
                },
                questions = dao.questionsDepuis(limite).map { Question(it.id, it.boite, it.texte, iso(it.le)) },
            )
            val contenu = JsonTdb.encodeToString(Retours.serializer(), retours)

            val id = ecrireJsonAppli(
                api, Config.DOSSIER_TABLEAU_DE_BORD, Config.FICHIER_RETOURS, prefs.getString(CLE_RETOURS_ID, null), contenu,
            )
            prefs.edit().putString(CLE_RETOURS_ID, id).apply()
        } catch (e: Throwable) {
            marquerSale()
            throw e
        }
    }


    // ---------- Dépôts « À trier » ----------

    /** Fichier choisi sur le téléphone, copié dans le cache avant l'envoi. */
    data class FichierADeposer(val fichier: File, val nom: String, val mime: String)

    /** Id du dossier « À trier » (créé par l'appli au premier dépôt). */
    suspend fun dossierATrier(api: GoogleApi, creer: Boolean): String? {
        prefs.getString(CLE_A_TRIER_ID, null)?.let { return it }
        val trouve = api.listerDrive(
            "'${Config.DOSSIER_TABLEAU_DE_BORD}' in parents and name = '${Config.DOSSIER_A_TRIER}' " +
                "and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id
        val id = trouve ?: if (creer) api.creerDossier(Config.DOSSIER_TABLEAU_DE_BORD, Config.DOSSIER_A_TRIER) else null
        if (id != null) prefs.edit().putString(CLE_A_TRIER_ID, id).apply()
        return id
    }

    suspend fun listerATrier(api: GoogleApi): List<DriveFichier> {
        val id = dossierATrier(api, creer = false) ?: return emptyList()
        return try {
            api.listerDrive("'$id' in parents and trashed = false", "modifiedTime desc")
        } catch (e: ErreurApi) {
            // Dossier supprimé à la main : on l'oublie, il sera recréé au prochain dépôt.
            if (e.code == 404) prefs.edit().remove(CLE_A_TRIER_ID).apply() else throw e
            emptyList()
        }
    }

    suspend fun deposer(api: GoogleApi, fichiers: List<FichierADeposer>, note: String?): Int {
        val dossier = dossierATrier(api, creer = true) ?: return 0
        var n = 0
        for (f in fichiers) {
            api.deposer(dossier, f.nom, f.mime, f.fichier, note?.trim()?.ifEmpty { null })
            f.fichier.delete()
            n++
        }
        return n
    }

    /** Met à la corbeille les originaux que Claude a déjà rangés (seulement ceux du dossier « À trier »). */
    private suspend fun nettoyerDepots(api: GoogleApi) {
        val traites = dao.synthesesMaintenant().flatMap { e ->
            runCatching { JsonTdb.decodeFromString(Synthese.serializer(), e.json).depotsTraites }.getOrDefault(emptyList())
        }.map { it.origine }.toSet()
        if (traites.isEmpty()) return
        listerATrier(api).filter { it.id in traites }.forEach { runCatching { api.corbeille(it.id) } }
    }

    // ---------- Actions locales ----------

    suspend fun marquer(id: String, statut: String, nouvelleEcheance: String? = null, note: String? = null) {
        val ancien = dao.etatsMaintenant().firstOrNull { it.id == id }
        dao.enregistrerEtat(
            EtatTacheEntite(
                id = id,
                statut = statut,
                nouvelleEcheance = nouvelleEcheance ?: ancien?.nouvelleEcheance,
                note = note ?: ancien?.note,
                le = System.currentTimeMillis(),
            ),
        )
        marquerSale()
        if (Commun.estCommun(id)) commun.etatsSales = true
    }

    suspend fun annuler(id: String) {
        if (Commun.estCommun(id)) {
            // Élément commun : « rouvert » est noté (et non effacé) pour que l'autre le voie rouvert aussi.
            dao.enregistrerEtat(EtatTacheEntite(id, STATUT_ROUVERT, null, null, System.currentTimeMillis()))
            commun.etatsSales = true
        } else {
            dao.effacerEtat(id)
        }
        marquerSale()
    }

    suspend fun poserQuestion(boite: String?, texte: String) {
        dao.enregistrerQuestion(QuestionEntite(UUID.randomUUID().toString(), boite, texte.trim(), System.currentTimeMillis()))
        marquerSale()
    }

    private fun marquerSale() {
        prefs.edit().putBoolean(CLE_RETOURS_SALES, true).apply()
    }

    // ---------- Documents ----------

    fun fichierCache(f: DriveFichier): File = File(File(context.cacheDir, "docs"), "${f.id}_${nomCourt(f.name)}")

    suspend fun ouvrirDocument(api: GoogleApi, f: DriveFichier): File {
        val cible = fichierCache(f)
        if (!cible.exists() || cible.length() == 0L) api.telechargerVers(f.id, cible)
        return cible
    }

    // ---------- Ce que j'ajoute moi-même (bouton « + » de l'onglet Tâches) ----------

    /** Ajoute une petite tâche ; renvoie son id. */
    suspend fun ajouterTache(titre: String, echeance: String?, commun: Boolean, dossier: String? = null): String {
        val id = Ajouts.id(commun, dossier = false)
        modifierAjouts(commun) { s, iso -> Ajouts.ajouterTache(s, id, titre, echeance, dossier, iso) }
        return id
    }

    /** Crée un dossier à suivre ; renvoie son id. */
    suspend fun ajouterDossier(titre: String, texte: String?, commun: Boolean): String {
        val id = Ajouts.id(commun, dossier = true)
        modifierAjouts(commun) { s, iso -> Ajouts.ajouterDossier(s, id, titre, texte, iso) }
        return id
    }

    private suspend fun modifierAjouts(commun: Boolean, faire: (Synthese, String) -> Synthese) {
        val boite = if (commun) Ajouts.boiteCommune() else Ajouts.BOITE
        val actuelle = dao.synthesesMaintenant().firstOrNull { it.boite == boite }
            ?.let { runCatching { JsonTdb.decodeFromString(Synthese.serializer(), it.json) }.getOrNull() }
            ?: Synthese(boite = boite)
        val maintenant = System.currentTimeMillis()
        val nouvelle = faire(Ajouts.nettoyer(actuelle, dao.etatsMaintenant().associateBy { it.id }, maintenant), iso(maintenant))
        dao.enregistrerSynthese(SyntheseEntite(boite, "local", JsonTdb.encodeToString(Synthese.serializer(), nouvelle), maintenant))
        prefs.edit().putBoolean(CLE_AJOUTS_SALES + boite, true).apply()
    }

    /** Publie « ajouts-moi.json » dans « Tableau de bord » quand j'ai ajouté quelque chose. */
    private suspend fun publierAjouts(api: GoogleApi) {
        val boite = Ajouts.BOITE
        if (!prefs.getBoolean(CLE_AJOUTS_SALES + boite, false)) return
        prefs.edit().putBoolean(CLE_AJOUTS_SALES + boite, false).apply()
        try {
            val json = dao.synthesesMaintenant().firstOrNull { it.boite == boite }?.json ?: return
            prefs.edit().putString(CLE_AJOUTS_ID + boite,
                ecrireJsonAppli(api, Config.DOSSIER_TABLEAU_DE_BORD, Ajouts.FICHIER, prefs.getString(CLE_AJOUTS_ID + boite, null), json)).apply()
        } catch (e: Throwable) {
            prefs.edit().putBoolean(CLE_AJOUTS_SALES + boite, true).apply()
            throw e
        }
    }

    private fun iso(ms: Long): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).toString()

    companion object {
        private const val CLE_AJOUTS_SALES = "ajouts_sales_"
        private const val CLE_AJOUTS_ID = "ajouts_id_"
        /**
         * Coche « fait » ou « ignoré » posée avant le mail qui a fait revenir la tâche : elle ne vaut plus.
         * (Claude garde le même id pour un même fil de mails.)
         */
        internal fun etatDepasse(t: Tache, e: EtatTacheEntite, zone: ZoneId = ZoneId.systemDefault()): Boolean {
            if (e.statut != "fait" && e.statut != "ignore") return false
            val date = t.source?.date ?: return false
            runCatching { OffsetDateTime.parse(date).toInstant() }.getOrNull()?.let { return it.toEpochMilli() > e.le }
            val jourMail = runCatching { LocalDate.parse(date.take(10)) }.getOrNull() ?: return false
            return jourMail.isAfter(Instant.ofEpochMilli(e.le).atZone(zone).toLocalDate())
        }

        /**
         * Nom de fichier sûr et court pour le cache, extension gardée : sans elle, « Partager » et « Ouvrir avec »
         * ne savent plus de quel type de fichier il s'agit.
         */
        internal fun nomCourt(nom: String, max: Int = 80): String {
            val propre = nom.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            if (propre.length <= max) return propre
            val ext = propre.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 8 && '.' in propre }
            return if (ext == null) propre.take(max) else propre.dropLast(ext.length + 1).take(max - ext.length - 1) + "." + ext
        }

        /** « genere_le » avec ou sans fuseau (sans fuseau : heure du téléphone). */
        internal fun lireDateHeure(texte: String, zone: ZoneId = ZoneId.systemDefault()): OffsetDateTime? =
            runCatching { OffsetDateTime.parse(texte) }.getOrNull()
                ?: runCatching { LocalDateTime.parse(texte).atZone(zone).toOffsetDateTime() }.getOrNull()
                ?: runCatching { Instant.parse(texte).atZone(zone).toOffsetDateTime() }.getOrNull()

        /** Élément commun décoché : il revient chez les deux. */
        const val STATUT_ROUVERT = "a_faire"
        private const val CLE_RETOURS_ID = "retours_id"
        private const val CLE_RETOURS_SALES = "retours_sales"
        private const val CLE_DERNIERE_SYNCHRO = "derniere_synchro"
        private const val CLE_A_TRIER_ID = "a_trier_id"
        private const val TRENTE_JOURS_MS = 30L * 24 * 3600 * 1000
    }
}
