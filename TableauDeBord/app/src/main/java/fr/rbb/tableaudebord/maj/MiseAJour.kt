package fr.rbb.tableaudebord.maj

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.rbb.tableaudebord.BuildConfig
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.notif.Notifs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

// ---------------------------------------------------------------------------
// Versions publiées par GitHub Actions (Releases « tdb-<n° de build> », dépôt public)
// ---------------------------------------------------------------------------

@Serializable
data class VersionGithub(
    @SerialName("tag_name") val tag: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    @SerialName("published_at") val publieeLe: String? = null,
    val assets: List<FichierGithub> = emptyList(),
) {
    /** N° de build (= versionCode de l'appli), ou null si ce n'est pas une version de l'appli. */
    val numero: Int? get() = tag.removePrefix(PREFIXE_TAG).takeIf { tag.startsWith(PREFIXE_TAG) }?.toIntOrNull()

    companion object {
        const val PREFIXE_TAG = "tdb-"
    }
}

@Serializable
data class FichierGithub(
    val name: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val url: String = "",
)

data class MajDisponible(val numero: Int, val apk: FichierGithub, val sha256: FichierGithub?, val notes: String?, val publieeLe: String?)

object Versions {
    /** Nom de l'APK de cette variante dans la version publiée. */
    fun nomApk(profil: String) = "app-$profil-release.apk"

    /** La version la plus récente, plus récente que [actuelle], qui contient l'APK de cette variante. */
    fun choisir(versions: List<VersionGithub>, actuelle: Int, profil: String): MajDisponible? =
        versions.asSequence()
            .filter { !it.draft && (it.numero ?: 0) > actuelle }
            .sortedByDescending { it.numero }
            .mapNotNull { v ->
                val apk = v.assets.firstOrNull { it.name == nomApk(profil) } ?: return@mapNotNull null
                MajDisponible(v.numero!!, apk, v.assets.firstOrNull { it.name == nomApk(profil) + ".sha256" }, v.body, v.publieeLe)
            }
            .firstOrNull()

    /** « 3f2a…  app-romain-release.apk » → l'empreinte seule. */
    fun lireSha256(texte: String): String? = Regex("[0-9a-fA-F]{64}").find(texte)?.value?.lowercase()
}

// ---------------------------------------------------------------------------
// Vérification, téléchargement, installation
// ---------------------------------------------------------------------------

data class EtatMaj(
    val disponible: MajDisponible? = null,
    val enCours: String? = null,
    val message: String? = null,
    val verifieeLe: Long = 0L,
    /** Vérifiée pendant cette ouverture de l'appli, sans version plus récente. */
    val aJour: Boolean = false,
)

class MiseAJour(private val context: Context) {

    private val prefs = context.getSharedPreferences("tdb_maj", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private val _etat = MutableStateFlow(EtatMaj(verifieeLe = prefs.getLong("verifiee_le", 0L)))
    val etat: StateFlow<EtatMaj> = _etat.asStateFlow()

    /** Installer sans demander dès qu'une version sort (sinon : notification seulement). */
    var automatique: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) = prefs.edit().putBoolean("auto", v).apply()

    val versionActuelle: Int get() = BuildConfig.VERSION_CODE

    /** Android autorise-t-il l'appli à installer des APK ? (réglage « Installer des applis inconnues »). */
    fun installationAutorisee(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    private fun get(url: String): String {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "TableauDeBord-Android")
            .build()
        http.newCall(req).execute().use { rep ->
            if (!rep.isSuccessful) throw IOException("GitHub a répondu ${rep.code}")
            return rep.body?.string().orEmpty()
        }
    }

    suspend fun verifier(): MajDisponible? = withContext(Dispatchers.IO) {
        try {
            val json = get("$API/releases?per_page=10")
            val versions = JsonTdb.decodeFromString(ListSerializer(VersionGithub.serializer()), json)
            val maj = Versions.choisir(versions, versionActuelle, BuildConfig.PROFIL)
            val maintenant = System.currentTimeMillis()
            prefs.edit().putLong("verifiee_le", maintenant).apply()
            _etat.value = _etat.value.copy(
                disponible = maj,
                verifieeLe = maintenant,
                aJour = maj == null,
                message = if (maj == null) "L'appli est à jour (n°$versionActuelle)." else null,
            )
            maj
        } catch (e: Exception) {
            _etat.value = _etat.value.copy(aJour = false, message = "Vérification impossible : ${e.message ?: "pas de réseau"}")
            null
        }
    }

    private val verrou = Mutex()

    /**
     * Installation automatique : une même version n'est tentée qu'une fois par jour. Sans cela, une installation
     * qui attend une confirmation (ou qu'Android refuse) serait retéléchargée à chaque vérification.
     */
    fun aTenter(n: Int): Boolean =
        prefs.getInt("tentee", 0) != n || System.currentTimeMillis() - prefs.getLong("tentee_le", 0L) > 24 * 3_600_000L

    /** Télécharge l'APK, vérifie son empreinte et lance l'installation. */
    suspend fun installer(maj: MajDisponible): Boolean = withContext(Dispatchers.IO) {
        if (!installationAutorisee()) {
            _etat.value = _etat.value.copy(message = "Autorise d'abord l'installation depuis l'appli (Mises à jour… → Autoriser).")
            return@withContext false
        }
        // Une seule installation à la fois (ouverture de l'appli et vérification de fond peuvent tomber ensemble).
        if (!verrou.tryLock()) return@withContext false
        try {
            prefs.edit().putInt("tentee", maj.numero).putLong("tentee_le", System.currentTimeMillis()).apply()
            _etat.value = _etat.value.copy(enCours = "Téléchargement de la version n°${maj.numero}…", message = null)
            val dossier = File(context.cacheDir, "maj").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val apk = File(dossier, maj.apk.name)
            val req = Request.Builder().url(maj.apk.url).header("User-Agent", "TableauDeBord-Android").build()
            http.newCall(req).execute().use { rep ->
                if (!rep.isSuccessful) throw IOException("téléchargement refusé (${rep.code})")
                rep.body!!.byteStream().use { e -> apk.outputStream().use { e.copyTo(it) } }
            }
            maj.sha256?.let { f ->
                val attendu = Versions.lireSha256(get(f.url)) ?: throw IOException("empreinte illisible")
                val obtenu = sha256(apk)
                if (obtenu != attendu) {
                    apk.delete()
                    throw IOException("fichier abîmé (empreinte différente)")
                }
            }
            _etat.value = _etat.value.copy(enCours = "Installation de la version n°${maj.numero}…")
            installerApk(apk)
            true
        } catch (e: Exception) {
            _etat.value = _etat.value.copy(enCours = null, message = "Mise à jour impossible : ${e.message}")
            false
        } finally {
            verrou.unlock()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { e ->
            val b = ByteArray(64 * 1024)
            while (true) {
                val n = e.read(b)
                if (n < 0) break
                md.update(b, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Installation par PackageInstaller. Android demande une confirmation la première fois ; ensuite, l'appli
     * étant devenue son propre « installateur », il peut mettre à jour sans rien demander (Android 12+).
     */
    private fun installerApk(apk: File) {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        // Les essais précédents restés sans suite (confirmation jamais donnée) encombrent le téléphone : on les retire.
        pi.mySessions.forEach { ancienne -> runCatching { pi.abandonSession(ancienne.sessionId) } }
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            apk.inputStream().use { e -> session.openWrite("base.apk", 0, apk.length()).use { s -> e.copyTo(s); session.fsync(s) } }
            val retour = PendingIntent.getBroadcast(
                context,
                id,
                Intent(context, ResultatInstallation::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(retour.intentSender)
        }
    }

    fun fin(message: String?) {
        _etat.value = _etat.value.copy(enCours = null, message = message)
    }

    /** Pour ne prévenir qu'une fois par version (mode non automatique). */
    fun dejaSignalee(n: Int): Boolean = prefs.getInt("signalee", 0) >= n

    fun marquerSignalee(n: Int) = prefs.edit().putInt("signalee", n).apply()

    fun messageLu() {
        _etat.value = _etat.value.copy(message = null)
    }

    /** Appelé après le redémarrage sur la nouvelle version. */
    fun versionInstallee(): Int? {
        val avant = prefs.getInt("version_vue", 0)
        prefs.edit().putInt("version_vue", versionActuelle).apply()
        return versionActuelle.takeIf { avant in 1 until it }
    }

    companion object {
        const val API = "https://api.github.com/repos/stonevalleyoff-ai/nexusone"
        private const val TRAVAIL = "verif_maj"

        /** Vérification toutes les 6 heures (réseau requis). */
        fun planifier(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                TRAVAIL,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<VerifMaj>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }
}

/** Vérification en arrière-plan : installe tout seul si c'est réglé ainsi, sinon prévient. */
class VerifMaj(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        val maj = app.maj.verifier() ?: return Result.success()
        if (app.maj.automatique && app.maj.installationAutorisee()) {
            if (app.maj.aTenter(maj.numero)) app.maj.installer(maj)
        } else if (!app.maj.dejaSignalee(maj.numero)) {
            Notifs.envoyerMaj(app, maj.numero, maj.notes, null)
            app.maj.marquerSignalee(maj.numero)
        }
        return Result.success()
    }
}

/** Résultat de PackageInstaller : confirmation à demander, succès ou échec. */
class ResultatInstallation : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TdbApp
        when (val statut = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmer = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: run {
                    app.maj.fin("Installation impossible : Android n'a pas fourni la fenêtre de confirmation.")
                    return
                }
                confirmer.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Appli à l'écran : on ouvre la confirmation ; sinon, une notification à toucher.
                val ouverte = app.auPremierPlan && runCatching { context.startActivity(confirmer) }.isSuccess
                if (!ouverte) Notifs.envoyerMaj(app, null, null, confirmer)
                app.maj.fin("Confirme l'installation dans la fenêtre d'Android.")
            }
            PackageInstaller.STATUS_SUCCESS -> app.maj.fin("Mise à jour installée.")
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                app.maj.fin(
                    when (statut) {
                        PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation annulée."
                        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                            "Installation refusée par Android (signature ou version) : ${detail.orEmpty()}"
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Pas assez de place sur le téléphone."
                        else -> "Installation impossible : ${detail.orEmpty()}"
                    },
                )
            }
        }
    }
}
