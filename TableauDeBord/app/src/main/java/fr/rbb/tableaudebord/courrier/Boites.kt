package fr.rbb.tableaudebord.courrier

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.data.Coffre
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/** Dépôt Drive du relais : dossier « Tableau de bord / Relais mails », créé par l'appli. */
class RelaisDrive(private val context: Context, private val api: GoogleApi) : StockageRelais {

    private val prefs = context.getSharedPreferences("tdb_relais_drive", Context.MODE_PRIVATE)

    private suspend fun dossier(): String {
        prefs.getString("dossier", null)?.let { return it }
        val id = api.listerDrive(
            "'${Config.DOSSIER_TABLEAU_DE_BORD}' in parents and name = '${Config.DOSSIER_RELAIS}' " +
                "and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id ?: api.creerDossier(Config.DOSSIER_TABLEAU_DE_BORD, Config.DOSSIER_RELAIS)
        prefs.edit().putString("dossier", id).apply()
        return id
    }

    override suspend fun deposerJson(nom: String, contenu: String): String = api.creerJson(dossier(), nom, contenu)

    override suspend fun deposerFichier(nom: String, mime: String, octets: ByteArray): String {
        val tmp = File.createTempFile("relais", ".bin", context.cacheDir)
        return try {
            tmp.writeBytes(octets)
            api.deposer(dossier(), nom, mime, tmp, null)
        } finally {
            tmp.delete()
        }
    }

    override suspend fun supprimer(id: String) = api.supprimer(id)

    override suspend fun lister(prefixe: String): List<Pair<String, String>> =
        api.listerDrive("'${dossier()}' in parents and name contains '${prefixe.replace("'", "\\'")}' and trashed = false")
            .filter { it.name.startsWith(prefixe) }
            .map { it.id to it.name }
}

/** Mémoire du relais d'une boîte, dans les préférences de l'appli. */
class MemoirePrefs(context: Context, boite: String) : MemoireRelais {
    private val prefs = context.getSharedPreferences("tdb_relais_$boite", Context.MODE_PRIVATE)
    override fun lire(cle: String): String? = prefs.getString(cle, null)
    override fun ecrire(cle: String, valeur: String?) {
        prefs.edit().apply { if (valeur == null) remove(cle) else putString(cle, valeur) }.apply()
    }
    fun effacer() = prefs.edit().clear().apply()
}

/**
 * Boîtes mail relevées par l'appli (pour l'instant laposte.net). L'adresse est dans les préférences,
 * le mot de passe dans le coffre chiffré du téléphone.
 */
class Boites(private val context: Context, private val coffre: Coffre) {

    private val prefs = context.getSharedPreferences("tdb_boites", Context.MODE_PRIVATE)
    private val _etat = MutableStateFlow(EtatRelais())
    val etat: StateFlow<EtatRelais> = _etat.asStateFlow()
    private var relais: Relais? = null

    val laposte: CompteMail?
        get() = prefs.getString("laposte_adresse", null)?.let { CompteMail(BOITE, it, Config.SERVEUR_LAPOSTE) }

    /** Adresse et mot de passe de la boîte La Poste, pour envoyer un mail (null si pas configurée). */
    fun identifiantsEnvoi(): Pair<CompteMail, String>? {
        val c = laposte ?: return null
        val mdp = coffre.lire(CLE_MDP) ?: return null
        return c to mdp
    }

    fun relais(): Relais? {
        val c = laposte ?: return null
        relais?.let { return it }
        return Relais(c, { coffre.lire(CLE_MDP) }, MemoirePrefs(context, BOITE), _etat = _etat).also { relais = it }
    }

    fun enregistrer(adresse: String, motDePasse: String?) {
        val avant = prefs.getString("laposte_adresse", null)
        if (avant != null && !avant.equals(adresse.trim(), ignoreCase = true)) MemoirePrefs(context, BOITE).effacer()
        prefs.edit().putString("laposte_adresse", adresse.trim()).apply()
        if (!motDePasse.isNullOrBlank()) coffre.ecrire(CLE_MDP, motDePasse)
        relais = null
        planifier(context)
    }

    fun retirer() {
        prefs.edit().remove("laposte_adresse").apply()
        coffre.ecrire(CLE_MDP, null)
        MemoirePrefs(context, BOITE).effacer()
        relais = null
        WorkManager.getInstance(context).cancelUniqueWork(TRAVAIL)
        fr.rbb.tableaudebord.notif.Reveils.annuler(context, fr.rbb.tableaudebord.notif.Reveils.RELEVE)
    }

    /** Test avec le mot de passe saisi (ou celui enregistré). */
    suspend fun tester(adresse: String, motDePasse: String?): String {
        // Même mot de passe que celui qui sera enregistré (le coffre retire les espaces autour).
        val mdp = motDePasse?.trim()?.takeIf { it.isNotEmpty() } ?: coffre.lire(CLE_MDP) ?: return "Saisis le mot de passe."
        return Relais(CompteMail(BOITE, adresse.trim(), Config.SERVEUR_LAPOSTE), { mdp }, MemoireTemporaire()).tester(mdp)
    }

    /**
     * Un cycle du relais (null si aucune boîte n'est configurée). Depuis l'appli : sans le rattrapage
     * (lancé à part, en arrière-plan) et sans attendre si un rattrapage tourne déjà.
     */
    suspend fun cycle(context: Context, api: GoogleApi, depot: Depot, rattrapage: Boolean = true, attendre: Boolean = true): String? {
        val r = relais() ?: return null
        val msg = r.cycle(RelaisDrive(context, api), depot.syntheseDe(BOITE), rattrapage, attendre)
        if (!rattrapage && r.rattrapageAFaire) lancerRattrapage(context)
        return msg
    }

    private class MemoireTemporaire : MemoireRelais {
        private val m = mutableMapOf<String, String>()
        override fun lire(cle: String) = m[cle]
        override fun ecrire(cle: String, valeur: String?) {
            if (valeur == null) m.remove(cle) else m[cle] = valeur
        }
    }

    companion object {
        const val BOITE = "laposte"
        private const val CLE_MDP = "mdp_laposte"
        private const val TRAVAIL = "releve_du_matin"

        /** Rattrapage de toute la boîte en arrière-plan (continue appli fermée). */
        fun lancerRattrapage(context: Context) = lancerReleve(context, tris = false)

        /**
         * Relève complète en arrière-plan (appli fermée ou téléphone verrouillé) : consignes de Claude,
         * pièces demandées, nouveaux mails, rattrapage ; puis, si [tris], lancement des tris de Claude.
         * Une demande arrivée pendant une relève passe juste après.
         */
        fun lancerReleve(context: Context, tris: Boolean) {
            val req = OneTimeWorkRequestBuilder<ReleveDuMatin>()
                .setInputData(androidx.work.workDataOf(LANCER_TRIS to tris))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            // Avec les tris : remplace une relève de rattrapage en cours (elle reprendra après) au lieu
            // d'attendre derrière elle, sinon le tri du matin pouvait partir des heures plus tard, ou jamais.
            WorkManager.getInstance(context).enqueueUniqueWork(
                RELEVE,
                if (tris) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,
                req,
            )
        }

        private const val RELEVE = "releve"
        const val LANCER_TRIS = "lancer_tris"

        /** Relève chaque matin vers 6h05, avant le tri de 6h42 (Android peut décaler un peu). */
        /** Relève vers 6h05, avant le tri de Claude (alarme Android : l'heure ne dérive pas). */
        fun planifier(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(TRAVAIL) // ancienne tâche périodique
            fr.rbb.tableaudebord.notif.Reveils.armer(context, fr.rbb.tableaudebord.notif.Reveils.RELEVE)
        }
    }
}

/** La relève en arrière-plan (du matin, ou demandée par l'appli) : tout le relais, puis les tris si demandé. */
class ReleveDuMatin(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        val tris = inputData.getBoolean(Boites.LANCER_TRIS, false)
        val nom = { b: String -> fr.rbb.tableaudebord.ui.AppViewModel.nomBoite(b) }
        if (app.boites.laposte == null) {
            if (tris) app.lanceur.lancer(nom)
            return Result.success()
        }
        // Jeton Google sans écran : possible tant que l'accord a déjà été donné dans l'appli.
        if (app.auth.autoriser(app) !is GoogleAuth.Resultat.Ok) {
            // Réseau pas encore revenu au réveil du téléphone : on réessaie un peu plus tard avant d'abandonner.
            if (runAttemptCount < 3) return Result.retry()
            if (tris) app.lanceur.lancer(nom)
            return Result.success()
        }
        runCatching { app.depot.synchroniser(app.api) } // dernière synthèse = dernières consignes
        // Dossiers Drive retrouvés par leur nom (au premier passage) : sans eux, rien à relayer.
        if (!fr.rbb.tableaudebord.data.Dossiers.prets) return Result.retry()
        // Avant un tri, la relève a 4 minutes au plus : le tri part ensuite quoi qu'il arrive, le reste du
        // rattrapage continue après (relève suivante enchaînée plus bas).
        val bilan = runCatching {
            if (tris) kotlinx.coroutines.withTimeout(4 * 60_000) { app.boites.cycle(app, app.api, app.depot, rattrapage = true, attendre = true) }
            else app.boites.cycle(app, app.api, app.depot, rattrapage = true, attendre = true)
        }
        if (tris && bilan.exceptionOrNull() is kotlinx.coroutines.TimeoutCancellationException) app.programmes.journal("Relève avant le tri coupée à 4 min : le tri part, le rattrapage continue après")
        // Problème sérieux (mot de passe refusé, accès IMAP coupé) : on prévient, une fois par jour au plus.
        val msg = bilan.getOrNull().orEmpty()
        if (app.reglagesNotifs.releve && (msg.contains("refusé") || msg.contains("désactivé") || msg.contains("mot de passe"))) {
            val prefs = app.getSharedPreferences("tdb_relais_alerte", Context.MODE_PRIVATE)
            val jour = java.time.LocalDate.now().toString()
            if (prefs.getString("jour", null) != jour) {
                fr.rbb.tableaudebord.notif.Notifs.envoyerProblemeReleve(app, msg)
                prefs.edit().putString("jour", jour).apply()
            }
        }
        // Les tris partent une fois les nouveaux mails déposés (même si le rattrapage continue ensuite).
        if (tris) {
            app.lanceur.lancer(nom)
            app.programmes.journal("Tri envoyé à Claude après la relève : " + app.lanceur.message.value)
        }
        val suite = bilan.isFailure || app.boites.relais()?.resteAFaire == true
        // Enchaîne une nouvelle relève tant qu'il reste du travail (au plus 40 d'affilée, en cas d'erreur répétée).
        val prefs = app.getSharedPreferences("tdb_relais_chaine", Context.MODE_PRIVATE)
        val chaine = if (suite) prefs.getInt("n", 0) + 1 else 0
        prefs.edit().putInt("n", chaine).apply()
        if (suite && chaine <= 40) Boites.lancerReleve(app, tris = false)
        return Result.success()
    }
}
