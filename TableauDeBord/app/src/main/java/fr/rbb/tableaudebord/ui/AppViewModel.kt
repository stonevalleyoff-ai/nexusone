package fr.rbb.tableaudebord.ui

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.data.Dossiers
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.courrier.Boites
import fr.rbb.tableaudebord.data.QuestionEntite
import android.net.Uri
import android.provider.OpenableColumns
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.JsonTdb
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
import kotlinx.coroutines.flow.first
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
) {
    /** Documents classés par thème (archivage hebdomadaire) plutôt que par mois. */
    val enArchives: Boolean get() = pile.first().second == RACINE_ARCHIVES

    companion object {
        const val RACINE_ARCHIVES = "Archives"
    }
}

data class ReglagesNotifsVue(
    val resume: Boolean,
    /** "rouge_blanc", "rouge", "toujours" ou "aucune". */
    val tempo: String,
    val releve: Boolean,
    val suivi: Boolean,
    /** « Ce que fait Claude ». */
    val claude: Boolean,
    /** Android autorise-t-il l'appli à afficher des notifications ? */
    val autorisees: Boolean,
)

data class InfoBoite(
    val adresse: String?,
    val derniereReleve: String?,
    val rattrapageFini: Boolean,
    val indexes: Int,
    /** Dernières étapes de la relève, avec l'heure (pour comprendre un blocage). */
    val journal: List<String> = emptyList(),
)

private const val EN_COURS = "Envoi en cours…"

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

    // ---------- Planning (onglet Agenda, heure par heure) ----------

    /** Événements chargés pour le planning (semaines autour d'aujourd'hui, plus celles consultées). */
    private val _planning = MutableStateFlow<List<EvenementAgenda>?>(null)
    val planning: StateFlow<List<EvenementAgenda>?> = _planning.asStateFlow()
    private var planningCharge: Pair<LocalDate, LocalDate>? = null
    val reglagesPlanning = app.planning.reglages
    val planningClaude = app.planning.claude
    val touchesPlanning = app.planning.touches
    private val _messagePlanning = MutableStateFlow<String?>(null)
    val messagePlanning: StateFlow<String?> = _messagePlanning.asStateFlow()
    private val _ecriturePlanning = MutableStateFlow(false)
    /** Une modification du planning part vers Google Agenda. */
    val ecriturePlanning: StateFlow<Boolean> = _ecriturePlanning.asStateFlow()
    private var planningApresAutorisation: (suspend () -> Unit)? = null

    fun messagePlanningLu() { _messagePlanning.value = null }

    /** Semaine affichée : la charger si elle sort de ce qui est déjà là. */
    fun voirSemaine(lundi: LocalDate) {
        val c = planningCharge ?: return
        if (!lundi.isBefore(c.first) && !lundi.plusDays(7).isAfter(c.second)) return
        viewModelScope.launch {
            runCatching {
                val evs = lireAgenda(lundi, lundi.plusDays(7))
                _planning.value = (_planning.value.orEmpty().filterNot { it.id in evs.map { e -> e.id }.toSet() } + evs)
                planningCharge = minOf(c.first, lundi) to maxOf(c.second, lundi.plusDays(7))
            }.onFailure { _messagePlanning.value = "Semaine non chargée : " + (it.message ?: "pas de connexion") }
        }
    }

    fun changerReglagesPlanning(r: fr.rbb.tableaudebord.data.ReglagesPlanning) {
        fr.rbb.tableaudebord.data.Semainier.valider(r, LocalDate.now()).fold(
            { propre ->
                app.planning.changer(propre)
                viewModelScope.launch { runCatching { app.reglages.publier(api) } }
            },
            { _messagePlanning.value = it.message },
        )
    }

    /** Crée (ev == null) ou modifie un événement depuis l'appli ; Claude n'y touchera plus. */
    fun enregistrerPlanning(ev: EvenementAgenda?, titre: String, debut: java.time.LocalDateTime, fin: java.time.LocalDateTime, lieu: String?) {
        if (titre.isBlank()) { _messagePlanning.value = "Donne un titre."; return }
        if (!fin.isAfter(debut)) { _messagePlanning.value = "La fin doit être après le début."; return }
        ecrirePlanning {
            val zone = ZoneId.systemDefault()
            val corps = fr.rbb.tableaudebord.data.Semainier.corps(titre.trim(), debut, fin, lieu?.trim()?.ifEmpty { null }, zone)
            val r = if (ev == null) api.creerEvenement(corps) else api.modifierEvenement(ev.id, corps)
            app.planning.retenir(
                fr.rbb.tableaudebord.data.TouchePlanning(
                    r.id, if (ev == null) "cree" else "modifie", titre.trim(), debut.toString(), fin.toString(),
                    ev?.let { fr.rbb.tableaudebord.data.Semainier.tache(it) }, java.time.OffsetDateTime.now().toString(),
                ),
            )
            _planning.value = _planning.value.orEmpty().filterNot { it.id == r.id } + r
            if (ev == null) "Ajouté au planning" else "Modifié : Claude n'y touchera plus"
        }
    }

    fun supprimerPlanning(ev: EvenementAgenda) {
        ecrirePlanning {
            api.supprimerEvenement(ev.id)
            app.planning.retenir(
                fr.rbb.tableaudebord.data.TouchePlanning(
                    ev.id, "supprime", ev.summary, ev.start?.dateHeure ?: ev.start?.date, ev.end?.dateHeure ?: ev.end?.date,
                    fr.rbb.tableaudebord.data.Semainier.tache(ev), java.time.OffsetDateTime.now().toString(),
                ),
            )
            _planning.value = _planning.value.orEmpty().filterNot { it.id == ev.id }
            "Supprimé : Claude ne le remettra pas"
        }
    }

    private fun ecrirePlanning(action: suspend () -> String) {
        if (_ecriturePlanning.value) return
        _ecriturePlanning.value = true
        viewModelScope.launch {
            try {
                when (val r = auth.autoriserAgenda(getApplication<Application>())) {
                    is GoogleAuth.Resultat.Ok -> faireEcriturePlanning(action)
                    is GoogleAuth.Resultat.ConsentementRequis -> {
                        planningApresAutorisation = { faireEcriturePlanning(action) }
                        _consentement.value = r.pendingIntent
                    }
                    is GoogleAuth.Resultat.Erreur -> _messagePlanning.value = "Google : " + r.message
                }
            } finally {
                _ecriturePlanning.value = false
            }
        }
    }

    private suspend fun faireEcriturePlanning(action: suspend () -> String) {
        app.planning.ecritureAutorisee = true
        auth.ecritureAgenda = true
        _messagePlanning.value = try {
            action().also {
                majAgendaDepuisPlanning()
                // Un chevauchement que tu viens de créer toi-même ne mérite pas de notification.
                val zone = ZoneId.systemDefault()
                app.planning.conflitsANotifier(_planning.value.orEmpty(), zone, java.time.LocalDateTime.now())
                viewModelScope.launch { runCatching { app.planning.synchroniser(api) } }
            }
        } catch (e: ErreurApi) {
            if (e.code == 403) "Google refuse : autorise l'appli à modifier ton agenda (reconnecte-toi)." else "Google Agenda : erreur ${e.code}"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            "Modification impossible (" + (if (e is IOException) "pas de connexion" else e.message ?: "erreur") + ")"
        }
    }

    private suspend fun lireAgenda(du: LocalDate, au: LocalDate): List<EvenementAgenda> {
        val zone = ZoneId.systemDefault()
        val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        return api.evenementsAvecCommun(
            f.format(du.atStartOfDay(zone).toOffsetDateTime()), f.format(au.atStartOfDay(zone).toOffsetDateTime()), app.commun.agendaActuel,
        )
    }

    /** L'agenda des 30 prochains jours (Aujourd'hui, résumé) est tiré du planning chargé. */
    private fun majAgendaDepuisPlanning() {
        val auj = LocalDate.now().toString()
        val limite = LocalDate.now().plusDays(30).toString()
        _agenda.value = _planning.value?.filter { e ->
            val d = (e.start?.dateHeure ?: e.start?.date)?.take(10) ?: return@filter false
            val f = (e.end?.dateHeure ?: e.end?.date)?.take(10) ?: d
            e.status != "cancelled" && f >= auj && d < limite
        }?.sortedBy { it.start?.dateHeure ?: it.start?.date }
    }

    private val _docs = MutableStateFlow(EtatDocuments())
    val docs: StateFlow<EtatDocuments> = _docs.asStateFlow()

    /** PDF ouvert dans la visionneuse intégrée. */
    private val _pdf = MutableStateFlow<Pair<File, String>?>(null)
    val pdf: StateFlow<Pair<File, String>?> = _pdf.asStateFlow()

    // ---------- Tris de Claude lancés par le bouton Actualiser ----------

    private val lanceur = app.lanceur

    /** Tris dont le jeton est enregistré. */
    val jetons: StateFlow<Set<String>> = lanceur.jetons

    /** Ligne d'état sous la barre du haut : tris lancés, en attente, terminés ou en erreur. */
    val tris: StateFlow<String?> = lanceur.message

    init {
        // Tri lancé (par l'écran ou par la relève en arrière-plan) : on guette sa synthèse.
        viewModelScope.launch { lanceur.lances.collect { suivre(it) } }
    }

    private var suivi: Job? = null
    private var boitesSuivies: Set<String> = emptySet()
    private var avantSuivi: Map<String, String> = emptyMap()

    fun enregistrerJeton(boite: String, jeton: String?) = lanceur.enregistrerJeton(boite, jeton)

    /** Adresse de lancement collée (…/routines/trig_…/fire) : false si elle ne contient pas d'id. */
    fun enregistrerAdresseTri(boite: String, adresse: String): Boolean = lanceur.enregistrerAdresse(boite, adresse)

    fun idTri(boite: String): String = lanceur.idTache(boite)

    /**
     * Consignes à coller dans les tâches planifiées Claude : (tri quotidien, archivage hebdomadaire).
     * null tant que les dossiers Drive ne sont pas prêts.
     */
    suspend fun consignes(): Pair<String, String>? {
        runCatching { Dossiers.assurer(api) }
        if (!Dossiers.prets) return null
        return fr.rbb.tableaudebord.data.Consignes.relais() to
            fr.rbb.tableaudebord.data.Consignes.triGmail(Dossiers.tdb, Dossiers.pj, relais = app.boites.laposte != null)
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

    // ---------- Notifications et Tempo ----------

    /** Dernières couleurs Tempo connues (aujourd'hui, demain, jours restants). */
    val tempo = app.tempo.etat

    /** Météo de la ville choisie (carte d'Aujourd'hui, résumé du matin, réveil). */
    val meteo = app.meteo.etat

    fun rafraichirMeteo(force: Boolean = false) {
        viewModelScope.launch { runCatching { app.meteo.rafraichir(force) } }
    }

    suspend fun chercherVilles(nom: String) = app.meteo.chercher(nom)

    fun choisirVille(v: fr.rbb.tableaudebord.meteo.Ville?) {
        app.meteo.choisir(v)
        rafraichirMeteo(force = true)
    }

    private val _notifs = MutableStateFlow(lireReglagesNotifs())
    val notifs: StateFlow<ReglagesNotifsVue> = _notifs.asStateFlow()

    private fun lireReglagesNotifs() = app.reglagesNotifs.let {
        ReglagesNotifsVue(it.resume, it.tempo, it.releve, it.suivi, it.claude, fr.rbb.tableaudebord.notif.Notifs.autorisees(app))
    }

    fun rafraichirReglagesNotifs() {
        _notifs.value = lireReglagesNotifs()
    }

    fun changerNotifClaude(actif: Boolean) {
        app.reglagesNotifs.claude = actif
        _notifs.value = lireReglagesNotifs()
    }

    fun changerNotifSuivi(actif: Boolean) {
        app.reglagesNotifs.suivi = actif
        _notifs.value = lireReglagesNotifs()
    }

    fun changerNotifs(resume: Boolean? = null, tempoMode: String? = null, releve: Boolean? = null) {
        resume?.let { app.reglagesNotifs.resume = it }
        tempoMode?.let { app.reglagesNotifs.tempo = it }
        releve?.let { app.reglagesNotifs.releve = it }
        _notifs.value = lireReglagesNotifs()
    }

    /** Envoie tout de suite le résumé (et l'alerte Tempo de demain si elle est connue) pour voir le rendu. */
    fun notificationTest() {
        viewModelScope.launch {
            val etat = app.tempo.rafraichir()
            fr.rbb.tableaudebord.notif.Notifs.envoyerResume(app, depot.vueMaintenant(), _agenda.value.orEmpty(), etat)
            etat?.pourAujourdhui()?.second?.takeIf { it != fr.rbb.tableaudebord.tempo.Couleur.INCONNUE }?.let {
                fr.rbb.tableaudebord.notif.Notifs.envoyerTempo(app, it, etat)
            }
            if (!fr.rbb.tableaudebord.notif.Notifs.autorisees(app)) {
                _synchro.value = _synchro.value.copy(message = "Les notifications sont bloquées : autorise-les dans les paramètres Android de l'appli.")
            }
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
        Boites.lancerReleve(getApplication(), tris = false)
        _synchro.value = _synchro.value.copy(message = "Relève lancée en arrière-plan.")
    }

    private val prefsExpediteurs = application.getSharedPreferences("tdb_expediteurs", android.content.Context.MODE_PRIVATE)
    private val _expediteursFaits = MutableStateFlow(prefsExpediteurs.getStringSet("faits", emptySet()).orEmpty())
    /** Organismes dont tu as déjà changé l'adresse (cochés dans la liste). */
    val expediteursFaits: StateFlow<Set<String>> = _expediteursFaits.asStateFlow()

    fun cocherExpediteur(organisme: String, fait: Boolean) {
        val e = if (fait) _expediteursFaits.value + organisme
        else _expediteursFaits.value.filterNot { it.equals(organisme, ignoreCase = true) }.toSet()
        prefsExpediteurs.edit().putStringSet("faits", e).apply()
        _expediteursFaits.value = e
    }

    private fun lancerTris() {
        viewModelScope.launch { lanceur.lancer(::nomBoite) }
    }

    /** Revérifie Drive toutes les 2 minutes jusqu'à l'arrivée des nouvelles synthèses (20 min au plus). */
    private fun suivre(boites: List<String>) {
        // Un suivi déjà en route garde ses boîtes et son point de départ : un second lancement ne les fait pas oublier.
        val anciennes = if (suivi?.isActive == true) boitesSuivies - boites.toSet() else emptySet()
        val avantAnciennes = avantSuivi.filterKeys { it in anciennes }
        suivi?.cancel()
        suivi = viewModelScope.launch {
            val actuelles = depot.fichiersSyntheses()
            // « Déjà lancé il y a moins de 10 min » : si la synthèse est arrivée depuis ce lancement, rien à attendre.
            val recues = depot.synthesesRecuesLe()
            val nouvelles = boites.filter { b -> lanceur.lanceLe(b).let { it == 0L || (recues[b] ?: 0L) <= it } }
            val avant = avantAnciennes + actuelles.filterKeys { it in nouvelles }
            val toutes = (anciennes + nouvelles).toList()
            val restantes = toutes.toMutableSet()
            avantSuivi = avant
            boitesSuivies = restantes.toSet()
            if (restantes.isEmpty()) return@launch
            repeat(10) {
                delay(2 * 60_000L)
                if (auth.jeton == null) {
                    lanceur.definirMessage("Tri en cours : touche Actualiser dans quelques minutes pour voir le résultat.")
                    return@launch
                }
                var illisibles = emptyMap<String, String>()
                if (!_synchro.value.enCours) {
                    runCatching { depot.synchroniser(api) }
                        .onSuccess { illisibles = it.illisibles }
                        .onFailure { if (it is JetonInvalide) auth.oublierJeton() }
                }
                val apres = depot.fichiersSyntheses()
                restantes.removeAll { apres[it] != null && apres[it] != avant[it] }
                val abimees = restantes.filter { it in illisibles }
                restantes.removeAll(abimees.toSet())
                boitesSuivies = restantes.toSet()
                if (restantes.isEmpty()) {
                    majWidget()
                    lanceur.definirMessage(null)
                    val arrivees = toutes - abimees.toSet()
                    _synchro.value = _synchro.value.copy(
                        message = listOfNotNull(
                            arrivees.takeIf { it.isNotEmpty() }?.let { l -> "Nouvelle synthèse : " + l.joinToString(" et ") { nomBoite(it) } },
                            abimees.takeIf { it.isNotEmpty() }?.let { l ->
                                "Synthèse " + l.joinToString(" et ") { nomBoite(it) } + " illisible, l'ancienne est gardée (" + illisibles[l.first()] + ")"
                            },
                        ).joinToString(" · "),
                    )
                    return@launch
                }
                lanceur.definirMessage("En attente du tri ${restantes.joinToString(" et ") { nomBoite(it) }}…")
            }
            lanceur.definirMessage("Le tri ${restantes.joinToString(" et ") { nomBoite(it) }} n'a pas encore écrit sa synthèse : touche Actualiser plus tard.")
        }
    }

    fun oublierEtatTris() {
        if (suivi?.isActive != true) lanceur.definirMessage(null)
    }

    // ---------- Synchronisation ----------

    fun synchroniser(activity: Activity) {
        if (_synchro.value.enCours) return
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
                planningApresAutorisation?.let { a ->
                    planningApresAutorisation = null
                    viewModelScope.launch { a() }
                }
                envoiApresAutorisation?.let { e ->
                    envoiApresAutorisation = null
                    _etatsEnvoi.value = _etatsEnvoi.value - e.id
                    envoyerMail(e)
                }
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

    /** Après un changement du dossier du couple : relit tout de suite, sans relancer de tri. */
    fun synchroniserCouple() {
        viewModelScope.launch { runCatching { faireSynchro() } }
    }

    private suspend fun faireSynchro() {
        try {
            viewModelScope.launch { runCatching { app.tempo.rafraichir() } }
            viewModelScope.launch { runCatching { app.meteo.rafraichir() } }
            val bilan = depot.synchroniser(api)
            // Analyse des relevés et journal des archives (écrits par Claude) : jamais bloquants.
            runCatching { app.analyse.synchroniser(api) }
            runCatching { app.archives.synchroniser(api) }
            runCatching { app.suivi.synchroniser(api) }
            runCatching { app.salaires.synchroniser(api) }
            runCatching { app.factures.synchroniser(api) }
            // Skills de Claude : réglages envoyés dans Drive, rappels réarmés sur ce qui vient d'arriver.
            runCatching { app.skills.envoyer(api) }
            // Réglages demandés par Claude (reglages-claude-*.json), puis reglages.json à jour.
            runCatching { app.reglages.synchroniser(api) }.onSuccess { if (it.isNotEmpty()) rafraichirReglagesNotifs() }
            // Conso électrique pour Claude (seulement si elle a changé depuis la dernière publication).
            runCatching { app.energie.publier(api) }
            // Mails préparés par Claude : notification des nouveaux, envoi de ceux confirmés de vive voix.
            runCatching { app.expediteur.traiter(app.depot.vue.first().contenus.envois, api, auth) }
            runCatching { fr.rbb.tableaudebord.notif.Rappels.reprogrammer(app) }
            // Nouvelle version de l'appli ? (au plus une vérification par heure à l'ouverture)
            if (System.currentTimeMillis() - app.maj.etat.value.verifieeLe > 3_600_000L) {
                viewModelScope.launch {
                    val m = app.maj.verifier()
                    if (m != null && app.maj.automatique && app.maj.installationAutorisee() && app.maj.aTenter(m.numero)) app.maj.installer(m)
                }
            }
            // Relève des boîtes sans redirection : applique les consignes de Claude, envoie les nouveaux mails.
            // Boîte La Poste : toute la relève (et le lancement des tris) se fait en arrière-plan.
            if (app.boites.laposte != null) {
                Boites.lancerReleve(getApplication(), tris = trisApresSynchro)
                trisApresSynchro = false
            }
            // L'agenda ne doit pas faire échouer le reste : en cas d'erreur, l'ancien est gardé et on le dit.
            val agendaKo = try {
                chargerAgenda()
                null
            } catch (e: JetonInvalide) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ErreurApi && e.code == 403) "Agenda non mis à jour : Google refuse l'accès à l'agenda."
                else "Agenda non mis à jour (${if (e is IOException) "pas de connexion" else e.message ?: "erreur"})."
            }
            // Ce que Claude a ajouté ou modifié depuis la dernière fois : une notification.
            runCatching { app.nouveautes.verifier() }
            if (_docs.value.contenu.isEmpty()) chargerDossierCourant()
            chargerATrier()
            majWidget()
            val msg = when {
                bilan.illisibles.isNotEmpty() -> "Synthèse " + bilan.illisibles.keys.joinToString(" et ") { nomBoite(it) } +
                    " du jour illisible, l'ancienne est gardée (" + bilan.illisibles.values.first() + ")"
                bilan.nouvelles.isNotEmpty() -> "Nouvelle synthèse : " + bilan.nouvelles.joinToString(" et ") { nomBoite(it) }
                else -> agendaKo
            }
            _synchro.value = EtatSynchro(enCours = false, message = msg, connecte = true)
        } catch (e: Exception) {
            _synchro.value = EtatSynchro(enCours = false, message = messageErreur(e))
        }
        finSynchro()
    }

    private suspend fun chargerAgenda() {
        runCatching { app.planning.synchroniser(api) }
        // Planning : de la semaine dernière à six semaines ; l'agenda des 30 jours en est tiré.
        val lundi = LocalDate.now().with(java.time.DayOfWeek.MONDAY)
        val du = lundi.minusDays(7)
        val au = lundi.plusDays(42)
        _planning.value = lireAgenda(du, au)
        planningCharge = du to au
        majAgendaDepuisPlanning()
        val textes = app.planning.conflitsANotifier(_planning.value.orEmpty(), ZoneId.systemDefault(), java.time.LocalDateTime.now())
        fr.rbb.tableaudebord.notif.Notifs.envoyerConflits(getApplication(), textes)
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

    // --- Skills de Claude (réglées ici, lues par la skill du compte Claude dans skills.json) ---
    val skills = app.skills.etat

    fun sauverSkill(s: fr.rbb.tableaudebord.data.Skill) { app.skills.sauver(s); envoyerSkills() }
    fun supprimerSkill(id: String) { app.skills.supprimer(id); envoyerSkills() }
    fun reglerCartes(c: fr.rbb.tableaudebord.data.ReglagesCartes) { app.skills.reglerCartes(c); envoyerSkills() }

    private fun envoyerSkills() {
        viewModelScope.launch {
            if (auth.jeton == null && auth.autoriser(getApplication<Application>()) !is GoogleAuth.Resultat.Ok) return@launch
            runCatching { app.skills.envoyer(api) }
        }
    }

    val journalReglages = app.reglages.journal

    // --- Mails préparés par Claude ---
    private val _etatsEnvoi = MutableStateFlow<Map<String, String>>(emptyMap())
    /** id du mail → « Envoi en cours… » ou la raison d'un refus. */
    val etatsEnvoi: StateFlow<Map<String, String>> = _etatsEnvoi.asStateFlow()
    private var envoiApresAutorisation: fr.rbb.tableaudebord.model.EnvoiMail? = null

    var confirmationParClaude: Boolean
        get() = app.expediteur.confirmationParClaude
        set(v) { app.expediteur.confirmationParClaude = v }

    fun envoyerMail(e: fr.rbb.tableaudebord.model.EnvoiMail) {
        if (_etatsEnvoi.value[e.id] == EN_COURS) return
        _etatsEnvoi.value = _etatsEnvoi.value + (e.id to EN_COURS)
        viewModelScope.launch {
            if (auth.jeton == null) auth.autoriser(getApplication<Application>())
            val issue = app.expediteur.envoyer(e, api, auth)
            _etatsEnvoi.value = when (issue) {
                is fr.rbb.tableaudebord.data.Expediteur.Issue.Envoye -> _etatsEnvoi.value - e.id
                is fr.rbb.tableaudebord.data.Expediteur.Issue.Refuse -> _etatsEnvoi.value + (e.id to issue.raison)
                is fr.rbb.tableaudebord.data.Expediteur.Issue.Autoriser -> {
                    envoiApresAutorisation = e
                    _consentement.value = issue.pendingIntent
                    _etatsEnvoi.value + (e.id to "Autorise l'envoi Gmail dans l'écran Google, puis le mail part.")
                }
            }
            if (issue is fr.rbb.tableaudebord.data.Expediteur.Issue.Envoye) {
                majWidget()
                envoyerSiConnecte()
            }
        }
    }

    /** Tes modifications des mails préparés par Claude. */
    val mailsModifies = app.expediteur.modifs

    fun modifierMail(e: fr.rbb.tableaudebord.model.EnvoiMail) {
        app.expediteur.modifier(e)
        _etatsEnvoi.value = _etatsEnvoi.value - e.id
        publierMails()
    }

    fun retablirMail(id: String) {
        app.expediteur.retablir(id)
        publierMails()
    }

    private fun publierMails() {
        if (auth.jeton == null) return
        viewModelScope.launch { runCatching { app.expediteur.publier(api, app.depot.vue.first().contenus.envois) } }
    }

    fun annulerMail(id: String) {
        _etatsEnvoi.value = _etatsEnvoi.value - id
        terminer(id, "ignore")
    }

    fun retablirReglages(index: Int) {
        viewModelScope.launch {
            runCatching { app.reglages.retablir(index) }
            rafraichirReglagesNotifs()
            if (auth.jeton != null) runCatching { app.reglages.publier(api) }
        }
    }

    /** Endroit à ouvrir, demandé par une notification touchée (voir notif.Cible). */
    val cibleDemandee = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Dossier, tâche ou liste à montrer dans l'onglet Tâches (« dossier:<id> »…). */
    val focusTaches = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Petite tâche ajoutée avec le « + » de l'onglet Tâches (dans un dossier si [dossier] est donné). */
    fun ajouterTache(titre: String, echeance: String?, commun: Boolean, dossier: String? = null) {
        if (titre.isBlank()) return
        viewModelScope.launch {
            depot.ajouterTache(titre, echeance, commun, dossier)
            majWidget()
            runCatching { faireSynchro() }
        }
    }

    /** Dossier à suivre créé avec le « + » de l'onglet Tâches ; Claude pourra le compléter. */
    fun ajouterDossier(titre: String, texte: String?, commun: Boolean) {
        if (titre.isBlank()) return
        viewModelScope.launch {
            depot.ajouterDossier(titre, texte, commun)
            runCatching { faireSynchro() }
        }
    }

    // --- Dossiers qui bougent (page Aujourd'hui) -------------------------------------------------------------------
    // Pour chaque dossier, la signature vue la dernière fois (id → signature). Absente au premier lancement : tous les
    // dossiers présents sont alors pris comme déjà vus, pour ne pas tout annoncer d'un coup.
    private val prefsVus = application.getSharedPreferences("tdb_dossiers_vus", android.content.Context.MODE_PRIVATE)
    private val _vus = MutableStateFlow(lireVus())

    private fun lireVus(): Map<String, String>? =
        if (!prefsVus.getBoolean(CLE_VUS_INIT, false)) null
        else prefsVus.all.filterKeys { it != CLE_VUS_INIT }.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    private fun ecrireVus(m: Map<String, String>, cartes: List<fr.rbb.tableaudebord.model.Carte>) {
        val ids = cartes.map { it.id }.toSet()
        val garde = m.filterKeys { it.substringBefore("#") in ids }
        prefsVus.edit().clear().putBoolean(CLE_VUS_INIT, true).apply { garde.forEach { (k, v) -> putString(k, v) } }.apply()
        _vus.value = garde
    }

    val alertesDossiers: StateFlow<List<fr.rbb.tableaudebord.data.AlerteDossier>> =
        combine(vue, _vus) { v, vus ->
            val cartes = v.contenus.cartes
            if (vus == null && cartes.isNotEmpty()) {
                ecrireVus(cartes.associate { it.id to fr.rbb.tableaudebord.data.Organisation.signature(it) }, cartes)
                emptyList()
            } else fr.rbb.tableaudebord.data.Organisation.alertes(cartes, vus)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** L'alerte a été lue (touchée ou fermée) : elle ne revient que si le dossier change encore. */
    fun alerteVue(a: fr.rbb.tableaudebord.data.AlerteDossier) {
        ecrireVus((_vus.value.orEmpty()) + (a.cle to a.signature) + a.aussi, vue.value.contenus.cartes)
    }

    /** Un dossier ouvert dans l'onglet Tâches compte comme vu, relances comprises. */
    fun dossierVu(id: String) {
        val cartes = vue.value.contenus.cartes
        val m = _vus.value.orEmpty().toMutableMap()
        fr.rbb.tableaudebord.data.Organisation.alertes(cartes, m).filter { it.carte.id == id }.forEach { m[it.cle] = it.signature; m.putAll(it.aussi) }
        if (m != _vus.value) ecrireVus(m, cartes)
    }

    /** Reporter une tâche à demain (balayage vers la gauche). */
    fun reporterADemain(id: String) = marquer(id, "reporte", java.time.LocalDate.now().plusDays(1).toString(), null)

    /** Le couple est-il branché (dossier commun trouvé) ? Sert au choix « pour nous deux ». */
    val coupleActif: Boolean get() = app.commun.dossierActuel != null

    /** Rappel fait, note supprimée, élément coché, carte masquée : même retour qu'une tâche, puis réarmer les alarmes. */
    fun terminer(id: String, statut: String = "fait") {
        viewModelScope.launch {
            depot.marquer(id, statut, null, null)
            runCatching { fr.rbb.tableaudebord.notif.Rappels.reprogrammer(app) }
            envoyerSiConnecte()
        }
    }

    fun poserQuestion(boite: String?, texte: String) {
        if (texte.isBlank()) return
        // Relais Claude prêt : la question part tout de suite (réponse en quelques minutes) ;
        // sinon elle attend le prochain tri dans retours.json.
        if (app.lanceur.relaisPret && auth.jeton != null) {
            viewModelScope.launch {
                runCatching { Dossiers.assurer(api) }
                val msg = if (!Dossiers.prets) {
                    "Dossiers Drive introuvables : question gardée pour le prochain tri."
                        .also { depot.poserQuestion(boite, texte); envoyerSiConnecte() }
                } else {
                    val quand = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                    val r = app.lanceur.envoyer(
                        "question-" + texte.hashCode(),
                        fr.rbb.tableaudebord.data.Consignes.enveloppe("Question", "posée depuis l'appli", quand, fr.rbb.tableaudebord.data.Consignes.question(texte, Dossiers.tdb)),
                        listOf("claude"),
                    )
                    when {
                        r == "Envoyé à Claude" -> "Question envoyée : réponse dans quelques minutes (notification de Claude, puis dans Aujourd'hui)."
                        r.startsWith("Déjà envoyé") -> r
                        else -> {
                            // Envoi raté (réseau, refus) : la question n'est pas perdue, elle attend le prochain tri.
                            depot.poserQuestion(boite, texte)
                            envoyerSiConnecte()
                            "$r : question gardée pour le prochain tri."
                        }
                    }
                }
                _synchro.value = _synchro.value.copy(message = msg)
            }
            return
        }
        viewModelScope.launch {
            depot.poserQuestion(boite, texte)
            envoyerSiConnecte()
        }
    }

    /** Envoie retours.json tout de suite si le jeton est encore valable, sinon à la prochaine ouverture. */
    private suspend fun envoyerSiConnecte() {
        // Jeton expiré (appli ouverte depuis plus d'une heure) : un renouvellement sans écran, puis un seul essai de plus.
        if (auth.jeton == null && auth.autoriser(getApplication<Application>()) !is GoogleAuth.Resultat.Ok) return
        try {
            depot.synchroniser(api)
        } catch (e: JetonInvalide) {
            auth.oublierJeton()
            if (auth.autoriser(getApplication<Application>()) is GoogleAuth.Resultat.Ok) runCatching { depot.synchroniser(api) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Pas de réseau : les retours restent marqués « à envoyer » et partent à la prochaine synchronisation.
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

    /** Un seul chargement de documents à la fois : le précédent est annulé, sinon la réponse la plus lente gagnerait. */
    private var chargementDocs: Job? = null

    fun chargerDossierCourant() {
        _docs.value = _docs.value.copy(chargement = true, erreur = null, recherche = "")
        chargementDocs?.cancel()
        chargementDocs = viewModelScope.launch {
            try {
                // Premier lancement d'une autre personne : la racine n'est connue qu'après la création des dossiers.
                if (_docs.value.pile.first().first.isEmpty()) {
                    Dossiers.assurer(api)
                    _docs.value = _docs.value.copy(pile = listOf(Config.DOSSIER_PIECES_JOINTES to "Pièces jointes"))
                }
                val (id, _) = _docs.value.pile.last()
                val contenu = api.enfants(id)
                _docs.value = _docs.value.copy(contenu = contenu, chargement = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _docs.value = _docs.value.copy(chargement = false, erreur = messageErreur(e))
            }
        }
    }

    // ---------- Tâches planifiées de l'appli (envoyées au relais Claude) ----------

    val programmes: StateFlow<fr.rbb.tableaudebord.data.EtatProgrammes> = app.programmes.etat
    val relaisPret: Boolean get() = app.lanceur.relaisPret

    fun prochainProgramme(): String? = fr.rbb.tableaudebord.notif.Programmation.prochainTexte(app)

    fun sauverProgramme(p: fr.rbb.tableaudebord.data.Programme) {
        app.programmes.sauver(p)
        fr.rbb.tableaudebord.notif.Programmation.armer(app)
    }

    fun supprimerProgramme(id: String) {
        app.programmes.supprimer(id)
        fr.rbb.tableaudebord.notif.Programmation.armer(app)
    }

    fun nouveauProgramme(m: fr.rbb.tableaudebord.data.Modele) = app.programmes.nouveau(m)

    fun lancerProgramme(p: fr.rbb.tableaudebord.data.Programme) {
        viewModelScope.launch {
            val r = fr.rbb.tableaudebord.notif.Programmation.lancer(app, p, manuel = true)
            _synchro.value = _synchro.value.copy(message = "${p.nom} : $r")
        }
    }

    // ---------- Mises à jour (versions publiées par GitHub) ----------

    val maj: StateFlow<fr.rbb.tableaudebord.maj.EtatMaj> = app.maj.etat
    val versionActuelle: Int get() = app.maj.versionActuelle
    val majAutomatique: Boolean get() = app.maj.automatique

    fun majAutorisee(): Boolean = app.maj.installationAutorisee()

    fun verifierMaj() {
        viewModelScope.launch { app.maj.verifier() }
    }

    fun installerMaj() {
        val m = app.maj.etat.value.disponible ?: return
        viewModelScope.launch { app.maj.installer(m) }
    }

    fun changerMajAuto(auto: Boolean) {
        app.maj.automatique = auto
    }

    // ---------- Suivi administratif (contrats, papiers, santé, colis, résiliations) ----------

    val suiviAdmin: StateFlow<fr.rbb.tableaudebord.data.EtatSuiviVue> = app.suivi.etat

    fun marquerSuivi(id: String, statut: String?) {
        app.suivi.marquer(id, statut)
        envoyerSuivi()
    }

    fun demanderResiliation(cible: String, organisme: String, motif: String?) {
        app.suivi.demanderResiliation(cible, organisme, motif)
        _synchro.value = _synchro.value.copy(message = "Demande enregistrée : Claude préparera la lettre en brouillon Gmail au prochain tri.")
        envoyerSuivi()
    }

    fun annulerDemande(d: fr.rbb.tableaudebord.data.DemandeResiliation) {
        app.suivi.annulerResiliation(d)
        envoyerSuivi()
    }

    private fun envoyerSuivi() {
        if (auth.jeton == null) return
        viewModelScope.launch { runCatching { app.suivi.synchroniser(api) } }
    }

    // ---------- Archives (classement hebdomadaire par thème) ----------

    val archives: StateFlow<fr.rbb.tableaudebord.data.EtatArchives> = app.archives.etat

    private val _themes = MutableStateFlow<List<String>>(emptyList())
    val themes: StateFlow<List<String>> = _themes.asStateFlow()

    /** Documents : par mois (pièces jointes) ou par thème (archives), éventuellement dans un sous-dossier. */
    fun afficherArchives(oui: Boolean, sousDossier: String? = null) {
        if (!oui) {
            _docs.value = _docs.value.copy(pile = listOf(Config.DOSSIER_PIECES_JOINTES to "Pièces jointes"), recherche = "")
            chargerDossierCourant()
            return
        }
        viewModelScope.launch {
            try {
                val id = app.archives.dossier(api)
                if (id == null) {
                    _docs.value = _docs.value.copy(
                        erreur = "Pas encore d'archives : Claude les crée au premier archivage de la semaine.",
                    )
                    return@launch
                }
                var pile = listOf(id to EtatDocuments.RACINE_ARCHIVES)
                if (sousDossier != null) {
                    api.enfants(id).firstOrNull { it.estDossier && it.name == sousDossier }?.let { pile = pile + (it.id to it.name) }
                }
                _docs.value = _docs.value.copy(pile = pile, recherche = "")
                chargerDossierCourant()
            } catch (e: Exception) {
                _docs.value = _docs.value.copy(erreur = messageErreur(e))
            }
        }
    }

    fun chargerThemes() {
        viewModelScope.launch { _themes.value = runCatching { app.archives.themes(api) }.getOrDefault(emptyList()) }
    }

    fun reclasser(f: DriveFichier, vers: String) {
        app.archives.reclasser(f.id, f.name, vers)
        envoyerArchives()
    }

    fun annulerClassement(d: fr.rbb.tableaudebord.data.Deplacement) {
        app.archives.annuler(d)
        envoyerArchives()
    }

    fun retirerCorrection(c: fr.rbb.tableaudebord.data.Correction) {
        app.archives.retirer(c)
        envoyerArchives()
    }

    /** Envoie tout de suite les corrections si on est connecté (sinon à la prochaine synchro). */
    private fun envoyerArchives() {
        if (auth.jeton == null) return
        viewModelScope.launch { runCatching { app.archives.synchroniser(api) } }
    }

    fun ouvrirDossier(f: DriveFichier) {
        _docs.value = _docs.value.copy(pile = _docs.value.pile + (f.id to f.name))
        chargerDossierCourant()
    }

    fun remonter(): Boolean {
        val pile = _docs.value.pile
        // Retour depuis une recherche : on revient au dossier où l'on était, sans remonter d'un cran de plus.
        if (_docs.value.recherche.isNotEmpty()) {
            chargerDossierCourant()
            return true
        }
        if (pile.size <= 1) return false
        _docs.value = _docs.value.copy(pile = pile.dropLast(1))
        chargerDossierCourant()
        return true
    }

    fun chercher(texte: String) {
        if (texte.isBlank()) {
            chargerDossierCourant()
            return
        }
        _docs.value = _docs.value.copy(chargement = true, erreur = null, recherche = texte)
        chargementDocs?.cancel()
        chargementDocs = viewModelScope.launch {
            try {
                _docs.value = _docs.value.copy(contenu = api.chercher(texte.trim()), chargement = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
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
        private const val CLE_VUS_INIT = "__init"

        fun nomBoite(b: String) = when (b) {
            "gmail" -> "Gmail"
            "laposte" -> "La Poste"
            Config.BOITE_CLAUDE -> "Claude"
            fr.rbb.tableaudebord.data.Ajouts.BOITE -> "Ajoutée par toi"
            else -> if (fr.rbb.tableaudebord.data.Commun.estBoiteCommune(b)) "👫 Commun" else b
        }
    }
}
