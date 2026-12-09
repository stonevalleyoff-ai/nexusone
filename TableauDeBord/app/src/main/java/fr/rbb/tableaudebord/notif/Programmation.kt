package fr.rbb.tableaudebord.notif

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.courrier.Boites
import fr.rbb.tableaudebord.data.Consignes
import fr.rbb.tableaudebord.data.Dossiers
import fr.rbb.tableaudebord.data.Modele
import fr.rbb.tableaudebord.data.Planning
import fr.rbb.tableaudebord.data.Programme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Les tâches planifiées vivent dans l'appli : une alarme Android à l'heure du prochain programme, qui envoie
 * la consigne complète au relais Claude (la seule tâche à garder sur claude.ai, sans horaire).
 */
object Programmation {
    private const val ACTION = "fr.rbb.tableaudebord.PROGRAMMES"
    private val format = DateTimeFormatter.ofPattern("EEEE d MMMM 'à' HH:mm", java.util.Locale.FRENCH)

    private fun intention(context: Context) = PendingIntent.getBroadcast(
        context, 42, Intent(context, PassageProgrammes::class.java).setAction(ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Programme l'alarme du prochain passage (ou l'annule s'il n'y a rien d'actif). */
    fun armer(context: Context) {
        val app = context.applicationContext as TdbApp
        val am = context.getSystemService(AlarmManager::class.java)
        val prochain = Planning.prochainPassage(app.programmes.programmes, LocalDateTime.now())
        if (prochain == null) {
            am.cancel(intention(context))
            return
        }
        val quand = prochain.first.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quand, intention(context))
    }

    fun prochainTexte(context: Context): String? {
        val app = context.applicationContext as TdbApp
        val (quand, ps) = Planning.prochainPassage(app.programmes.programmes, LocalDateTime.now()) ?: return null
        return format.format(quand) + " : " + ps.joinToString(", ") { it.nom }
    }

    /** Consigne complète d'un programme, avec ses dossiers Drive (null si les dossiers sont introuvables). */
    suspend fun consigne(app: TdbApp, p: Programme, manuel: Boolean): String? {
        if (!Dossiers.prets) runCatching { Dossiers.assurer(app.api) }
        if (!Dossiers.prets) return null
        val tdb = Dossiers.tdb
        val pj = Dossiers.pj
        val texte = when (Modele.de(p.modele)) {
            Modele.TRI -> Consignes.triGmail(tdb, pj, relais = app.boites.laposte != null)
            Modele.ARCHIVAGE -> Consignes.archivage(tdb, pj)
            Modele.RELEVES -> Consignes.releves(tdb)
            Modele.SUIVI -> Consignes.suivi(tdb, pj)
            Modele.ENERGIE -> {
                // Claude lit energie.json : le publier d'abord (Drive), sinon il travaillerait sur une version ancienne.
                runCatching { app.energie.recalculer(); app.energie.publier(app.api) }
                Consignes.energie(null, tdb, pj)
            }
            Modele.PERSO -> p.consigne?.takeIf { it.isNotBlank() }?.let { Consignes.perso(it, tdb) } ?: return null
        }
        val quand = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        return Consignes.enveloppe(p.nom, if (manuel) "lancé à la main" else "programmé", quand, texte)
    }

    /**
     * Lance un programme. Tri avec une boîte relayée : relève d'abord (en arrière-plan), le tri part ensuite
     * avec la consigne. Renvoie le message à afficher et à garder dans l'historique.
     */
    suspend fun lancer(app: TdbApp, p: Programme, manuel: Boolean): String = lancerAvecEtat(app, p, manuel).first

    /**
     * Comme [lancer], et dit en plus si l'échec vient du réseau (ou de l'accès Google, indisponible sans réseau) :
     * un passage automatique sera alors relancé par le travail de secours.
     */
    private suspend fun lancerAvecEtat(app: TdbApp, p: Programme, manuel: Boolean): Pair<String, Boolean> {
        app.programmes.debut(p.id)
        var aReessayer = false
        val resultat = try {
            if (app.auth.autoriser(app) !is fr.rbb.tableaudebord.auth.GoogleAuth.Resultat.Ok) {
                aReessayer = true
                "Connexion Google à refaire : ouvre l'appli"
            } else if (Modele.de(p.modele) == Modele.TRI && app.boites.laposte != null) {
                Boites.lancerReleve(app, tris = true)
                "Relève de la boîte relayée, puis tri envoyé à Claude"
            } else {
                val texte = consigne(app, p, manuel)
                if (texte == null) {
                    if (Modele.de(p.modele) == Modele.PERSO) {
                        "Consigne vide"
                    } else {
                        aReessayer = true
                        "Dossiers Drive introuvables"
                    }
                } else {
                    val attendus = when (Modele.de(p.modele)) {
                        Modele.TRI -> listOf("gmail")
                        Modele.PERSO, Modele.ENERGIE -> listOf("claude")
                        else -> emptyList()
                    }
                    app.lanceur.envoyer(p.id, texte, attendus)
                        .also { if (it == fr.rbb.tableaudebord.data.LanceurTris.PAS_DE_CONNEXION) aReessayer = true }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Délai du passage dépassé : on le note et on laisse l'annulation remonter, le secours reprendra.
            app.programmes.noter(p, manuel, "Interrompu (réseau trop lent)" + if (manuel) "" else " : nouvel essai dès que possible")
            throw e
        } catch (e: Exception) {
            aReessayer = true
            "Erreur : ${e.message}"
        }
        app.programmes.noter(p, manuel, if (aReessayer && !manuel) "$resultat · nouvel essai dès que possible" else resultat)
        return resultat to aReessayer
    }

    /** Lance les programmes dont l'heure est passée depuis le dernier passage (20 min au plus de rattrapage). */
    suspend fun passage(app: TdbApp) {
        val maintenant = LocalDateTime.now()
        val dernier = app.programmes.dernierPassage
        val depuis = maxOf(
            maintenant.minusMinutes(20),
            if (dernier > 0) LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(dernier), ZoneId.systemDefault()) else maintenant.minusMinutes(20),
        )
        val echus = Planning.echus(app.programmes.programmes, depuis, maintenant.plusMinutes(1))
        // Tant qu'un programme n'est pas parti pour de bon, il reste « à relancer » : même si le passage est
        // interrompu en route (délai dépassé), ni lui ni les suivants ne sont oubliés.
        val restants = echus.map { it.id }.toMutableList()
        try {
            for (p in echus) {
                if (!lancerAvecEtat(app, p, manuel = false).second) restants -= p.id
            }
        } finally {
            if (restants.isNotEmpty()) {
                val quand = System.currentTimeMillis()
                app.programmes.aRelancer = app.programmes.aRelancer + restants.associateWith { quand }
                planifierSecours(app)
            }
            app.programmes.dernierPassage = System.currentTimeMillis()
            armer(app)
        }
    }

    /** Relance, dès que le réseau est là, les programmes qui n'ont pas pu partir à leur heure. */
    fun planifierSecours(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "programmes_secours",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PassageSecours>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 10, java.util.concurrent.TimeUnit.MINUTES)
                .build(),
        )
    }

    /** Le secours : renvoie true quand plus rien n'attend. Un programme vieux de plus de douze heures est abandonné. */
    suspend fun relancer(app: TdbApp): Boolean {
        val limite = System.currentTimeMillis() - 12 * 3_600_000L
        val encore = mutableMapOf<String, Long>()
        for ((id, quand) in app.programmes.aRelancer) {
            val p = app.programmes.programmes.firstOrNull { it.id == id && it.actif } ?: continue
            if (quand < limite) continue
            if (lancerAvecEtat(app, p, manuel = false).second) encore[id] = quand
        }
        app.programmes.aRelancer = encore
        return encore.isEmpty()
    }
}

/** L'alarme a sonné : on lance tout de suite (le téléphone est réveillé quelques secondes), sinon WorkManager. */
class PassageProgrammes : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TdbApp
        val fin = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                // Délai dépassé ou erreur : passage() a déjà noté ce qui reste à relancer et prévu le secours.
                withTimeout(45_000) { Programmation.passage(app) }
            } catch (e: Exception) {
                Programmation.armer(app)
            } finally {
                fin.finish()
            }
        }
    }
}

class PassageSecours(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        val fini = Programmation.relancer(app)
        if (fini) return Result.success()
        // Six essais à dix minutes d'écart au plus ; ensuite on abandonne (l'historique garde la trace).
        if (runAttemptCount >= 5) {
            app.programmes.aRelancer = emptyMap()
            return Result.success()
        }
        return Result.retry()
    }
}
