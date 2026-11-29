package fr.rbb.tableaudebord.ui

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.data.QuestionEntite
import android.net.Uri
import android.provider.OpenableColumns
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.Article
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.net.ErreurApi
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.net.JetonInvalide
import fr.rbb.tableaudebord.widget.TdbWidget
import androidx.glance.appwidget.updateAll
import fr.rbb.tableaudebord.net.ErreurTache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class EtatSynchro(
    val enCours: Boolean = false,
    val message: String? = null,
    val connecte: Boolean = false,
)

data class EtatDocuments(
    /** Pile des dossiers ouverts : (id, nom). Le premier est « Pièces jointes Gmail ». */
    val pile: List<Pair<String, String>> = listOf(Config.DOSSIER_PIECES_JOINTES to "Pièces jointes"),
    val contenu: List<DriveFichier> = emptyList(),
    val recherche: String = "",
    val chargement: Boolean = false,
    val erreur: String? = null,
    val telechargement: String? = null,
    /** Fichiers déposés qui attendent le tri de Claude. */
    val aTrier: List<DriveFichier> = emptyList(),
    /** Envoi en cours : « 2 / 3 ». */
    val envoi: String? = null,
)

/** Actualités du journal : « À la une » puis une rubrique par centre d'intérêt. */
@Serializable
data class EtatActus(
    val aLaUne: List<Article> = emptyList(),
    val parTheme: Map<String, List<Article>> = emptyMap(),
    val majLe: Long = 0L,
    val chargement: Boolean = false,
    val erreur: String? = null,
)

data class InfoBoite(
    val adresse: String?,
    val derniereReleve: String?,
    val rattrapageFini: Boolean,
    val indexes: Int,
    /** Dernières étapes de la relève, avec l'heure (pour comprendre un blocage). */
    val journal: List<String> = emptyList(),
)

/** Un centre d'intérêt et s'il vient de Claude. */
data class Theme(val nom: String, val deClaude: Boolean)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TdbApp
    private val depot = app.depot
    private val auth: GoogleAuth = app.auth
    private val api = app.api

    val vue: StateFlow<VueTableau> =
        depot.vue.stateIn(viewModelScope, SharingStarted.Eagerly, VueTableau())
    val questions: StateFlow<List<QuestionEntite>> =
        depot.questions.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _synchro = MutableStateFlow(EtatSynchro())
    val synchro: StateFlow<EtatSynchro> = _synchro.asStateFlow()

    /** Écran de consentement Google à afficher (première fois, ou autorisation expirée). */
    private val _consentement = MutableStateFlow<PendingIntent?>(null)
    val consentement: StateFlow<PendingIntent?> = _consentement.asStateFlow()

    private val _agenda = MutableStateFlow<List<EvenementAgenda>?>(null)
    val agenda: StateFlow<List<EvenementAgenda>?> = _agenda.asStateFlow()

    private val _docs = MutableStateFlow(EtatDocuments())
    val docs: StateFlow<EtatDocuments> = _docs.asStateFlow()

    /** PDF ouvert dans la visionneuse intégrée. */
    private val _pdf = MutableStateFlow<Pair<File, String>?>(null)
    val pdf: StateFlow<Pair<File, String>?> = _pdf.asStateFlow()

    // ---------- Journal : centres d'intérêt et actualités ----------

    private val interets = app.interets
    private val actualites = app.actualites
    private val fichierActus = File(application.noBackupFilesDir, "actus.json")

    val themes: StateFlow<List<Theme>> =
        combine(interets.etat, depot.vue) { e, v -> interets.combiner(e, v.centresInteret).map { Theme(it.first, it.second) } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _actus = MutableStateFlow(EtatActus())
    val actus: StateFlow<EtatActus> = _actus.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { JsonTdb.decodeFromString(EtatActus.serializer(), fichierActus.readText()) }.getOrNull()
            }?.let { _actus.value = it.copy(chargement = false, erreur = null) }
            // Nouveau sujet (ajouté par toi ou par Claude) : on ne charge que ce qui manque.
            themes.collect { chargerActus(forcer = false) }
        }
    }

    fun ajouterTheme(t: String) = interets.ajouter(t)
    fun retirerTheme(t: String) = interets.retirer(t)

    fun chargerActus(forcer: Boolean = true) {
        val avant = _actus.value
        if (avant.chargement) return
        val noms = themes.value.map { it.nom }
        val perime = System.currentTimeMillis() - avant.majLe > ACTUS_PERIMEES_MS
        val aCharger = if (forcer || perime) noms else noms.filter { it !in avant.parTheme }
        val uneACharger = forcer || perime || avant.aLaUne.isEmpty()
        if (aCharger.isEmpty() && !uneACharger) return
        _actus.value = avant.copy(chargement = true, erreur = null)
        viewModelScope.launch {
            var echecs = 0
            val une = if (uneACharger) {
                runCatching { actualites.aLaUne() }.onFailure { echecs++ }.getOrNull() ?: avant.aLaUne
            } else {
                avant.aLaUne
            }
            val nouveaux = aCharger.map { t ->
                async { t to runCatching { actualites.surLeTheme(t) }.onFailure { echecs++ }.getOrNull() }
            }.awaitAll()
            val parTheme = (avant.parTheme + nouveaux.mapNotNull { (t, l) -> l?.let { t to it } })
                .filterKeys { it in noms }
            val fini = EtatActus(
                aLaUne = une,
                parTheme = parTheme,
                majLe = if (echecs == 0) System.currentTimeMillis() else avant.majLe,
                erreur = if (echecs > 0) "Actualités en partie indisponibles (connexion ?)" else null,
            )
            _actus.value = fini
            withContext(Dispatchers.IO) {
                runCatching { fichierActus.writeText(JsonTdb.encodeToString(EtatActus.serializer(), fini)) }
            }
            // Un sujet a pu être ajouté pendant le chargement.
            if (echecs == 0) chargerActus(forcer = false)
        }
    }

    // ---------- Tris de Claude lancés par le bouton Actualiser ----------

    private val prefsTris = application.getSharedPreferences("tdb_tris", android.content.Context.MODE_PRIVATE)

    private fun cleJeton(boite: String) = "jeton_tri_$boite"

    private val _jetons = MutableStateFlow(Config.TRIS.keys.filter { app.coffre.lire(cleJeton(it)) != null }.toSet())
    /** Boîtes dont le tri a un jeton enregistré. */
    val jetons: StateFlow<Set<String>> = _jetons.asStateFlow()

    /** Ligne d'état sous la barre du haut : tris lancés, en attente, terminés ou en erreur. */
    private val _tris = MutableStateFlow<String?>(null)
    val tris: StateFlow<String?> = _tris.asStateFlow()

    private var suivi: Job? = null

    fun enregistrerJeton(boite: String, jeton: String?) {
        app.coffre.ecrire(cleJeton(boite), jeton)
        _jetons.value = Config.TRIS.keys.filter { app.coffre.lire(cleJeton(it)) != null }.toSet()
    }

    /** Bouton Actualiser : synchro habituelle, puis lancement des tris de Claude. */
    /** Lancer les tris de Claude une fois la synchro (et la relève des boîtes) terminée. */
    private var trisApresSynchro = false

    fun actualiser(activity: Activity) {
        trisApresSynchro = true
        synchroniser(activity)
    }

    private fun finSynchro() {
        if (trisApresSynchro) {
            trisApresSynchro = false
            lancerTris()
        }
    }

    // ---------- Boîtes relevées par l'appli (laposte.net) ----------

    val etatReleve = app.boites.etat

    private val _boite = MutableStateFlow(infoBoite())
    /** Adresse configurée, dernière relève, état du rattrapage (pour l'écran de réglage). */
    val boite: StateFlow<InfoBoite> = _boite.asStateFlow()

    init {
        // Journal et état du rattrapage à jour en direct pendant une relève.
        viewModelScope.launch { etatReleve.collect { _boite.value = infoBoite() } }
    }

    private val _testBoite = MutableStateFlow<String?>(null)
    val testBoite: StateFlow<String?> = _testBoite.asStateFlow()

    private fun infoBoite(): InfoBoite {
        val r = app.boites.relais()
        return InfoBoite(
            adresse = app.boites.laposte?.adresse,
            derniereReleve = r?.derniereReleve,
            rattrapageFini = r?.rattrapageFini ?: false,
            indexes = r?.nbIndexes ?: 0,
            journal = r?.journal.orEmpty(),
        )
    }

    fun testerBoite(adresse: String, mdp: String) {
        _testBoite.value = "Test en cours…"
        viewModelScope.launch { _testBoite.value = app.boites.tester(adresse, mdp) }
    }

    fun enregistrerBoite(adresse: String, mdp: String) {
        app.boites.enregistrer(adresse, mdp)
        _boite.value = infoBoite()
        _testBoite.value = null
    }

    fun retirerBoite() {
        app.boites.retirer()
        _boite.value = infoBoite()
        _testBoite.value = null
    }

    fun releverMaintenant() {
        if (auth.jeton == null) {
            _synchro.value = _synchro.value.copy(message = "Connecte-toi d'abord à Google : touche Actualiser.")
            return
        }
        viewModelScope.launch {
            val msg = runCatching { app.boites.cycle(getApplication(), api, depot, rattrapage = false, attendre = false) }
                .getOrElse { messageErreur(it as Exception) }
            _boite.value = infoBoite()
            msg?.let { _synchro.value = _synchro.value.copy(message = it) }
        }
    }

    private val prefsExpediteurs = application.getSharedPreferences("tdb_expediteurs", android.content.Context.MODE_PRIVATE)
    private val _expediteursFaits = MutableStateFlow(prefsExpediteurs.getStringSet("faits", emptySet()).orEmpty())
    /** Organismes dont tu as déjà changé l'adresse (cochés dans la liste). */
    val expediteursFaits: StateFlow<Set<String>> = _expediteursFaits.asStateFlow()

    fun cocherExpediteur(organisme: String, fait: Boolean) {
        val e = if (fait) _expediteursFaits.value + organisme else _expediteursFaits.value - organisme
        prefsExpediteurs.edit().putStringSet("faits", e).apply()
        _expediteursFaits.value = e
    }

    private fun lancerTris() {
        val aLancer = Config.TRIS.mapNotNull { (b, id) -> app.coffre.lire(cleJeton(b))?.let { Triple(b, id, it) } }
        if (aLancer.isEmpty()) return
        viewModelScope.launch {
            val maintenant = System.currentTimeMillis()
            val lances = mutableListOf<String>()
            val dejaEnCours = mutableListOf<String>()
            val erreurs = mutableListOf<String>()
            for ((b, id, jeton) in aLancer) {
                if (maintenant - prefsTris.getLong("lance_$b", 0L) < Config.TRI_RELANCE_MIN_MS) {
                    dejaEnCours += b
                    continue
                }
                try {
                    app.taches.lancer(id, jeton, "Lancé à la demande depuis l'appli Tableau de bord (bouton Actualiser).")
                    prefsTris.edit().putLong("lance_$b", maintenant).apply()
                    lances += b
                } catch (e: ErreurTache) {
                    erreurs += nomBoite(b) + " : " + e.message
                } catch (e: IOException) {
                    erreurs += nomBoite(b) + " : pas de connexion"
                }
            }
            val parties = mutableListOf<String>()
            if (lances.isNotEmpty()) parties += "Tri ${lances.joinToString(" et ") { nomBoite(it) }} lancé"
            if (dejaEnCours.isNotEmpty()) parties += "${dejaEnCours.joinToString(" et ") { nomBoite(it) }} déjà lancé il y a moins de 10 min"
            parties += erreurs
            _tris.value = parties.joinToString(" · ")
            val attendus = lances + dejaEnCours
            if (attendus.isNotEmpty()) suivre(attendus)
        }
    }

    /** Revérifie Drive toutes les 2 minutes jusqu'à l'arrivée des nouvelles synthèses (20 min au plus). */
    private fun suivre(boites: List<String>) {
        suivi?.cancel()
        suivi = viewModelScope.launch {
            val avant = depot.fichiersSyntheses()
            val restantes = boites.toMutableSet()
            repeat(10) {
                delay(2 * 60_000L)
                if (auth.jeton == null) {
                    _tris.value = "Tri en cours : touche Actualiser dans quelques minutes pour voir le résultat."
                    return@launch
                }
                if (!_synchro.value.enCours) {
                    runCatching { depot.synchroniser(api) }.onFailure { if (it is JetonInvalide) auth.oublierJeton() }
                }
                val apres = depot.fichiersSyntheses()
                restantes.removeAll { apres[it] != null && apres[it] != avant[it] }
                if (restantes.isEmpty()) {
                    majWidget()
                    _tris.value = null
                    _synchro.value = _synchro.value.copy(
                        message = "Nouvelle synthèse : " + boites.joinToString(" et ") { nomBoite(it) },
                    )
                    return@launch
                }
                _tris.value = "En attente du tri ${restantes.joinToString(" et ") { nomBoite(it) }}…"
            }
            _tris.value = "Le tri ${restantes.joinToString(" et ") { nomBoite(it) }} n'a pas encore écrit sa synthèse" +
                if ("laposte" in restantes) " (La Poste a besoin de ton PC allumé)." else "."
        }
    }

    fun oublierEtatTris() {
        if (suivi?.isActive != true) _tris.value = null
    }

    // ---------- Synchronisation ----------

    fun synchroniser(activity: Activity) {
        if (_synchro.value.enCours) return
        chargerActus() // les actualités ne dépendent pas de la connexion Google
        _synchro.value = _synchro.value.copy(enCours = true, message = null)
        viewModelScope.launch {
            when (val r = auth.autoriser(activity)) {
                is GoogleAuth.Resultat.Ok -> faireSynchro()
                is GoogleAuth.Resultat.ConsentementRequis -> {
                    _consentement.value = r.pendingIntent
                    _synchro.value = _synchro.value.copy(enCours = false)
                }
                is GoogleAuth.Resultat.Erreur -> {
                    _synchro.value = EtatSynchro(message = "Connexion Google impossible : ${r.message}")
                    finSynchro()
                }
            }
        }
    }

    fun consentementLance() {
        _consentement.value = null
    }

    fun apresConsentement(activity: Activity, data: Intent?) {
        when (val r = auth.depuisIntent(activity, data)) {
            is GoogleAuth.Resultat.Ok -> {
                _synchro.value = _synchro.value.copy(enCours = true, message = null)
                viewModelScope.launch { faireSynchro() }
            }
            is GoogleAuth.Resultat.Erreur -> {
                _synchro.value = EtatSynchro(message = r.message)
                finSynchro()
            }
            is GoogleAuth.Resultat.ConsentementRequis -> _consentement.value = r.pendingIntent
        }
    }

    private suspend fun faireSynchro() {
        try {
            val bilan = depot.synchroniser(api)
            // Relève des boîtes sans redirection : applique les consignes de Claude, envoie les nouveaux mails.
            val releve = runCatching { app.boites.cycle(getApplication(), api, depot, rattrapage = false, attendre = false) }.getOrNull()
            if (releve != null) _boite.value = infoBoite()
            chargerAgenda()
            if (_docs.value.contenu.isEmpty()) chargerDossierCourant()
            chargerATrier()
            majWidget()
            val msg = when {
                bilan.illisibles.isNotEmpty() -> "Synthèse " + bilan.illisibles.keys.joinToString(" et ") { nomBoite(it) } +
                    " du jour illisible, l'ancienne est gardée (" + bilan.illisibles.values.first() + ")"
                bilan.nouvelles.isNotEmpty() -> "Nouvelle synthèse : " + bilan.nouvelles.joinToString(" et ") { nomBoite(it) }
                releve != null && !releve.endsWith("rien de nouveau") && !releve.contains("rattrapage en cours") -> releve
                else -> null
            }
            _synchro.value = EtatSynchro(enCours = false, message = msg, connecte = true)
        } catch (e: Exception) {
            _synchro.value = EtatSynchro(enCours = false, message = messageErreur(e))
        }
        finSynchro()
    }

    private suspend fun chargerAgenda() {
        val zone = ZoneId.systemDefault()
        val debut = LocalDate.now().atStartOfDay(zone).toOffsetDateTime()
        val fin = debut.plusDays(30)
        val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        _agenda.value = api.evenements(f.format(debut), f.format(fin))
    }

    private suspend fun majWidget() {
        runCatching { TdbWidget().updateAll(getApplication<Application>()) }
    }

    // ---------- Tâches et questions ----------

    fun marquer(id: String, statut: String, nouvelleEcheance: String? = null, note: String? = null) {
        viewModelScope.launch {
            depot.marquer(id, statut, nouvelleEcheance, note)
            majWidget()
            envoyerSiConnecte()
        }
    }

    fun annuler(id: String) {
        viewModelScope.launch {
            depot.annuler(id)
            majWidget()
            envoyerSiConnecte()
        }
    }

    fun poserQuestion(boite: String?, texte: String) {
        if (texte.isBlank()) return
        viewModelScope.launch {
            depot.poserQuestion(boite, texte)
            envoyerSiConnecte()
        }
    }

    /** Envoie retours.json tout de suite si le jeton est encore valable, sinon à la prochaine ouverture. */
    private suspend fun envoyerSiConnecte() {
        if (auth.jeton == null) return
        try {
            depot.synchroniser(api)
        } catch (e: Exception) {
            if (e is JetonInvalide) auth.oublierJeton()
        }
    }

    // ---------- Dépôt de fichiers pour Claude ----------

    /** Fichiers choisis (ou partagés depuis une autre appli) qui attendent la confirmation. */
    private val _aDeposer = MutableStateFlow<List<Depot.FichierADeposer>>(emptyList())
    val aDeposer: StateFlow<List<Depot.FichierADeposer>> = _aDeposer.asStateFlow()

    /**
     * Copie tout de suite les fichiers reçus dans le cache : l'autorisation de lire un fichier
     * partagé par une autre appli ne dure pas.
     */
    fun preparerDepot(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val copies = withContext(Dispatchers.IO) {
                val cr = getApplication<Application>().contentResolver
                val dossier = File(getApplication<Application>().cacheDir, "depot").apply { mkdirs() }
                uris.mapNotNull { uri ->
                    runCatching {
                        val nom = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document"
                        val mime = cr.getType(uri) ?: "application/octet-stream"
                        val cible = File(dossier, System.nanoTime().toString() + "_" + nom.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80))
                        cr.openInputStream(uri)!!.use { e -> cible.outputStream().use { e.copyTo(it) } }
                        Depot.FichierADeposer(cible, nom, mime)
                    }.getOrNull()
                }
            }
            if (copies.isEmpty()) {
                _synchro.value = _synchro.value.copy(message = "Impossible de lire ces fichiers.")
            } else {
                _aDeposer.value = _aDeposer.value + copies
            }
        }
    }

    fun annulerDepot() {
        _aDeposer.value.forEach { it.fichier.delete() }
        _aDeposer.value = emptyList()
    }

    fun retirerDuDepot(f: Depot.FichierADeposer) {
        f.fichier.delete()
        _aDeposer.value = _aDeposer.value - f
    }

    fun deposer(note: String) {
        val fichiers = _aDeposer.value
        if (fichiers.isEmpty() || _docs.value.envoi != null) return
        if (auth.jeton == null) {
            _synchro.value = _synchro.value.copy(message = "Connecte-toi d'abord à Google : touche Actualiser, puis Déposer.")
            return
        }
        _aDeposer.value = emptyList()
        viewModelScope.launch {
            _docs.value = _docs.value.copy(envoi = "${fichiers.size} fichier(s)", erreur = null)
            val msg = try {
                val n = depot.deposer(api, fichiers, note)
                "$n fichier(s) déposé(s). Claude les renommera et les rangera au tri de demain matin."
            } catch (e: Exception) {
                // On garde les fichiers non envoyés pour réessayer.
                _aDeposer.value = fichiers.filter { it.fichier.exists() }
                "Dépôt interrompu : " + messageErreur(e)
            }
            _docs.value = _docs.value.copy(envoi = null)
            _synchro.value = _synchro.value.copy(message = msg)
            chargerATrier()
        }
    }

    private suspend fun chargerATrier() {
        runCatching { depot.listerATrier(api) }.onSuccess { _docs.value = _docs.value.copy(aTrier = it) }
    }

    // ---------- Documents ----------

    fun chargerDossierCourant() {
        val (id, _) = _docs.value.pile.last()
        _docs.value = _docs.value.copy(chargement = true, erreur = null, recherche = "")
        viewModelScope.launch {
            try {
                val contenu = api.enfants(id)
                _docs.value = _docs.value.copy(contenu = contenu, chargement = false)
            } catch (e: Exception) {
                _docs.value = _docs.value.copy(chargement = false, erreur = messageErreur(e))
            }
        }
    }

    fun ouvrirDossier(f: DriveFichier) {
        _docs.value = _docs.value.copy(pile = _docs.value.pile + (f.id to f.name))
        chargerDossierCourant()
    }

    fun remonter(): Boolean {
        val pile = _docs.value.pile
        if (pile.size <= 1 && _docs.value.recherche.isEmpty()) return false
        _docs.value = _docs.value.copy(pile = if (pile.size > 1) pile.dropLast(1) else pile)
        chargerDossierCourant()
        return true
    }

    fun chercher(texte: String) {
        if (texte.isBlank()) {
            chargerDossierCourant()
            return
        }
        _docs.value = _docs.value.copy(chargement = true, erreur = null, recherche = texte)
        viewModelScope.launch {
            try {
                _docs.value = _docs.value.copy(contenu = api.chercher(texte.trim()), chargement = false)
            } catch (e: Exception) {
                _docs.value = _docs.value.copy(chargement = false, erreur = messageErreur(e))
            }
        }
    }

    /** Télécharge un fichier Drive puis le passe à l'écran (aperçu PDF ou autre appli). */
    fun telecharger(f: DriveFichier, quandPret: (File) -> Unit) {
        _docs.value = _docs.value.copy(telechargement = f.name, erreur = null)
        viewModelScope.launch {
            try {
                val fichier = depot.ouvrirDocument(api, f)
                _docs.value = _docs.value.copy(telechargement = null)
                quandPret(fichier)
            } catch (e: Exception) {
                _docs.value = _docs.value.copy(telechargement = null, erreur = messageErreur(e))
            }
        }
    }

    fun ouvrirPdf(fichier: File, titre: String) {
        _pdf.value = fichier to titre
    }

    fun fermerPdf() {
        _pdf.value = null
    }

    // ---------- Divers ----------

    private fun messageErreur(e: Exception): String = when (e) {
        is JetonInvalide -> {
            auth.oublierJeton()
            "Connexion Google expirée : touche Actualiser."
        }
        is ErreurApi -> if (e.code == 403) "Google refuse l'accès (403). Vérifie les autorisations." else (e.message ?: "Erreur Google")
        is IOException -> "Pas de connexion internet. Affichage de la dernière synthèse."
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        private const val ACTUS_PERIMEES_MS = 30L * 60 * 1000

        fun nomBoite(b: String) = when (b) {
            "gmail" -> "Gmail"
            "laposte" -> "La Poste"
            Config.BOITE_CLAUDE -> "Claude"
            else -> b
        }
    }
}
