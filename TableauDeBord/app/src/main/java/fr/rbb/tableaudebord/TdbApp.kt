package fr.rbb.tableaudebord

import kotlinx.coroutines.launch

import androidx.glance.appwidget.updateAll
import android.app.Application
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.data.Coffre
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.net.TachesClaude
import fr.rbb.tableaudebord.data.DepotFinance
import fr.rbb.tableaudebord.data.FinanceBase
import fr.rbb.tableaudebord.data.TdbBase
import fr.rbb.tableaudebord.net.GoogleApi
import fr.rbb.tableaudebord.courrier.Boites

/** Point d'entrée : crée une seule fois la base chiffrée, l'accès Google et le dépôt. */
class TdbApp : Application() {

    val auth: GoogleAuth by lazy { GoogleAuth().also { it.ecritureAgenda = planning.ecritureAutorisee } }
    val api: GoogleApi by lazy { GoogleApi { auth.jeton } }
    private val base: TdbBase by lazy { TdbBase.ouvrir(this) }
    val commun: fr.rbb.tableaudebord.data.DepotCommun by lazy { fr.rbb.tableaudebord.data.DepotCommun(this) }
    val depot: Depot by lazy {
        Depot(this, base.dao(), commun).also {
            // Une synthèse arrivée en arrière-plan (résumé du matin, relève, réveil) redessine aussi le widget.
            it.apresNouvelleSynthese = { fr.rbb.tableaudebord.widget.TdbWidget().updateAll(this) }
        }
    }
    private val baseFinance: FinanceBase by lazy { FinanceBase.ouvrir(this) }
    val finance: DepotFinance by lazy { DepotFinance(baseFinance.dao()) }
    val coffre: Coffre by lazy { Coffre(this) }
    val taches: TachesClaude by lazy { TachesClaude() }
    val boites: Boites by lazy { Boites(this, coffre) }
    val tempo: fr.rbb.tableaudebord.tempo.Tempo by lazy { fr.rbb.tableaudebord.tempo.Tempo(this) }
    val reglagesNotifs: fr.rbb.tableaudebord.notif.ReglagesNotifs by lazy { fr.rbb.tableaudebord.notif.ReglagesNotifs(this) }
    val analyse: fr.rbb.tableaudebord.data.DepotAnalyse by lazy { fr.rbb.tableaudebord.data.DepotAnalyse(this, coffre) }
    val suivi: fr.rbb.tableaudebord.data.DepotSuivi by lazy { fr.rbb.tableaudebord.data.DepotSuivi(this, coffre) }
    val salaires: fr.rbb.tableaudebord.data.DepotSalaires by lazy { fr.rbb.tableaudebord.data.DepotSalaires(this, coffre, analyse) }
    val factures: fr.rbb.tableaudebord.data.DepotFactures by lazy { fr.rbb.tableaudebord.data.DepotFactures(this, coffre, analyse) }
    val planning: fr.rbb.tableaudebord.data.DepotPlanning by lazy { fr.rbb.tableaudebord.data.DepotPlanning(this) }
    val eau: fr.rbb.tableaudebord.data.DepotEau by lazy { fr.rbb.tableaudebord.data.DepotEau(this) }
    val nouveautes: fr.rbb.tableaudebord.data.DepotNouveautes by lazy { fr.rbb.tableaudebord.data.DepotNouveautes(this) }
    val energie: fr.rbb.tableaudebord.data.DepotEnergie by lazy { fr.rbb.tableaudebord.data.DepotEnergie(this, tempo, meteo) }
    val meteo: fr.rbb.tableaudebord.meteo.Meteo by lazy { fr.rbb.tableaudebord.meteo.Meteo(this) }
    val maj: fr.rbb.tableaudebord.maj.MiseAJour by lazy { fr.rbb.tableaudebord.maj.MiseAJour(this) }

    /** Une activité de l'appli est-elle à l'écran ? (pour ouvrir la confirmation d'installation). */
    @Volatile
    var auPremierPlan = false

    val programmes: fr.rbb.tableaudebord.data.DepotProgrammes by lazy { fr.rbb.tableaudebord.data.DepotProgrammes(this) }
    val archives: fr.rbb.tableaudebord.data.DepotArchives by lazy { fr.rbb.tableaudebord.data.DepotArchives(this) }
    val lanceur: fr.rbb.tableaudebord.data.LanceurTris by lazy { fr.rbb.tableaudebord.data.LanceurTris(this, coffre, taches) }
    /** NEXUS, le PC de la maison (Home Assistant, propositions) : sur le réseau de la maison, sans cloud. */
    val nexus: fr.rbb.tableaudebord.nexus.ClientNexus by lazy { fr.rbb.tableaudebord.nexus.ClientNexus(this, coffre) }
    /** Skills de Claude réglées dans l'appli (skills.json dans Drive). */
    val skills: fr.rbb.tableaudebord.data.DepotSkills by lazy { fr.rbb.tableaudebord.data.DepotSkills(this) }
    /** Réglages de l'appli pilotables par Claude depuis Drive (reglages.json, reglages-claude-*.json). */
    val reglages: fr.rbb.tableaudebord.data.DepotReglages by lazy { fr.rbb.tableaudebord.data.DepotReglages(this) }
    /** Mails préparés par Claude, envoyés par l'appli (Gmail ou La Poste) quand tu confirmes. */
    val expediteur: fr.rbb.tableaudebord.data.Expediteur by lazy { fr.rbb.tableaudebord.data.Expediteur(this) }

    override fun onCreate() {
        super.onCreate()
        fr.rbb.tableaudebord.data.Dossiers.init(this)
        // Notifications : catégories Android.
        fr.rbb.tableaudebord.notif.Notifs.creerCanaux(this)
        fr.rbb.tableaudebord.notif.Rappels.creerCanal(this)
        // Mises à jour publiées par GitHub (vérification toutes les 6 heures).
        fr.rbb.tableaudebord.maj.MiseAJour.planifier(this)
        // Tâches planifiées de l'appli : le relais Claude reçoit la consigne complète à chaque lancement.
        lanceur.consigneTri = {
            if (!fr.rbb.tableaudebord.data.Dossiers.prets) null
            else fr.rbb.tableaudebord.data.Consignes.enveloppe(
                fr.rbb.tableaudebord.data.Modele.TRI.nom, "lancé depuis l'appli",
                java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")),
                fr.rbb.tableaudebord.data.Consignes.triGmail(
                    fr.rbb.tableaudebord.data.Dossiers.tdb, fr.rbb.tableaudebord.data.Dossiers.pj, relais = boites.laposte != null,
                ),
            )
        }
        // Réveil parlant (page Plus → Réveil).
        fr.rbb.tableaudebord.reveil.ServiceReveil.creerCanal(this)
        reprogrammer()
        maj.versionInstallee()?.let { fr.rbb.tableaudebord.notif.Notifs.envoyerMajInstallee(this, it) }
    }

    /**
     * (Re)programme toutes les alarmes de l'appli à leur heure locale : au démarrage, et quand l'heure ou le
     * fuseau du téléphone change alors que l'appli tourne déjà (sinon elles garderaient l'ancien fuseau).
     */
    fun reprogrammer() {
        // Relève du matin des boîtes sans redirection (laposte.net), si une boîte est configurée.
        if (boites.laposte != null) Boites.planifier(this)
        // Résumé du matin et alerte Tempo.
        fr.rbb.tableaudebord.notif.Travaux.planifier(this)
        // Tâches planifiées de l'appli.
        fr.rbb.tableaudebord.notif.Programmation.armer(this)
        fr.rbb.tableaudebord.notif.Programmation.planifierGardien(this)
        fr.rbb.tableaudebord.reveil.PlanReveil.armer(this)
        // Rappels demandés à Claude : veille en arrière-plan, et alarmes réarmées depuis ce que l'appli a déjà.
        fr.rbb.tableaudebord.notif.Rappels.planifierVeille(this)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { fr.rbb.tableaudebord.notif.Rappels.reprogrammer(this@TdbApp) }
        }
    }
}
