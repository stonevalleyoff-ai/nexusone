package fr.rbb.tableaudebord.notif

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.os.Build
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import fr.rbb.tableaudebord.R
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.data.RappelVue
import fr.rbb.tableaudebord.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * « Rappelle-moi de… » : Claude écrit le rappel dans Drive ; l'appli le voit (au premier plan, ou par sa veille
 * en arrière-plan toutes les 15 minutes) et programme une alarme Android à l'heure dite. La notification
 * sonne même téléphone verrouillé ; « C'est fait » la range, et Claude la retire de son fichier ensuite.
 */
object Rappels {
    const val CANAL = "rappels"
    private const val ACTION = "fr.rbb.tableaudebord.RAPPEL"
    private const val ACTION_FAIT = "fr.rbb.tableaudebord.RAPPEL_FAIT"
    private const val EXTRA_ID = "id"
    private const val EXTRA_TEXTE = "texte"
    private const val PREFS = "tdb_rappels"
    private const val CLE_ARMES = "armes"
    private const val CLE_SONNES = "sonnes"
    /** Un rappel découvert en retard (téléphone éteint, hors réseau) sonne encore s'il date de moins de ça. */
    private const val RETARD_TOLERE_HEURES = 12L
    /** On n'arme pas d'alarme à plus de 60 jours : la veille la réarmera bien avant. */
    private const val HORIZON_JOURS = 60L

    fun creerCanal(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CANAL, "Rappels", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Ce que tu as demandé à Claude de te rappeler, à l'heure dite."
            },
        )
    }

    private fun intention(context: Context, id: String, texte: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        ("rappel:$id").hashCode(),
        Intent(context, RappelSonne::class.java).setAction(ACTION).putExtra(EXTRA_ID, id).putExtra(EXTRA_TEXTE, texte),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Ce qui doit être fait maintenant pour une liste de rappels : armer, sonner tout de suite, ou annuler. */
    data class Plan(val aArmer: List<RappelVue>, val aSonnerTout: List<RappelVue>, val aAnnuler: Set<String>)

    /** Décide sans rien toucher (testable) : [armes] déjà programmés, [sonnes] déjà notifiés. */
    fun plan(rappels: List<RappelVue>, armes: Set<String>, sonnes: Set<String>, maintenant: LocalDateTime): Plan {
        val avenir = rappels.filter { it.quand.isAfter(maintenant) && it.quand.isBefore(maintenant.plusDays(HORIZON_JOURS)) }
        val enRetard = rappels.filter {
            !it.quand.isAfter(maintenant) && it.quand.isAfter(maintenant.minusHours(RETARD_TOLERE_HEURES)) && it.rappel.id !in sonnes
        }
        val gardes = avenir.map { it.rappel.id }.toSet()
        return Plan(avenir, enRetard, armes - gardes)
    }

    /** À chaque synchronisation : les alarmes suivent exactement les rappels encore ouverts. */
    suspend fun reprogrammer(app: TdbApp) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val armes = prefs.getStringSet(CLE_ARMES, emptySet()).orEmpty()
        val sonnes = prefs.getStringSet(CLE_SONNES, emptySet()).orEmpty()
        val rappels = app.depot.vueMaintenant().contenus.rappels
        val p = plan(rappels, armes, sonnes, LocalDateTime.now())
        val alarmes = app.getSystemService(AlarmManager::class.java)
        p.aAnnuler.forEach { id -> alarmes.cancel(intention(app, id, "")) }
        p.aArmer.forEach { r ->
            val quand = r.quand.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val pi = intention(app, r.rappel.id, r.rappel.texte)
            if (Build.VERSION.SDK_INT < 31 || alarmes.canScheduleExactAlarms()) {
                alarmes.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quand, pi)
            } else {
                alarmes.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quand, pi)
            }
        }
        p.aSonnerTout.forEach { notifier(app, it.rappel.id, it.rappel.texte, enRetard = true) }
        prefs.edit()
            .putStringSet(CLE_ARMES, p.aArmer.map { it.rappel.id }.toSet())
            // On ne garde que les rappels encore listés : la liste ne grossit pas indéfiniment.
            .putStringSet(CLE_SONNES, (sonnes + p.aSonnerTout.map { it.rappel.id }).intersect(rappels.map { it.rappel.id }.toSet()))
            .apply()
    }

    @android.annotation.SuppressLint("MissingPermission") // vérifiée par Notifs.autorisees
    fun notifier(context: Context, id: String, texte: String, enRetard: Boolean = false) {
        val ouvrir = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val fait = PendingIntent.getBroadcast(
            context, ("fait:$id").hashCode(),
            Intent(context, RappelSonne::class.java).setAction(ACTION_FAIT).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(if (enRetard) "⏰ Rappel (en retard)" else "⏰ Rappel")
            .setContentText(texte)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(ouvrir)
            .addAction(0, "C'est fait", fait)
            .setAutoCancel(true)
            .build()
        if (Notifs.autorisees(context)) {
            runCatching { NotificationManagerCompat.from(context).notify(("rappel:$id").hashCode(), n) }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).let { p ->
            p.edit().putStringSet(CLE_SONNES, p.getStringSet(CLE_SONNES, emptySet()).orEmpty() + id).apply()
        }
    }

    /** Veille en arrière-plan : toutes les 15 minutes (le minimum d'Android), si le réseau est là. */
    fun planifierVeille(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "veille_rappels",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<VeilleRappels>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    internal fun estFait(intent: Intent) = intent.action == ACTION_FAIT
    internal fun idDe(intent: Intent) = intent.getStringExtra(EXTRA_ID)
    internal fun texteDe(intent: Intent) = intent.getStringExtra(EXTRA_TEXTE)
}

/** L'alarme d'un rappel a sonné, ou « C'est fait » a été touché. */
class RappelSonne : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TdbApp
        val id = Rappels.idDe(intent) ?: return
        if (!Rappels.estFait(intent)) {
            Rappels.notifier(app, id, Rappels.texteDe(intent) ?: "Rappel")
            return
        }
        NotificationManagerCompat.from(app).cancel(("rappel:$id").hashCode())
        val fin = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.depot.marquer(id, "fait")       // part dans retours.json : Claude le retire de son fichier
            } finally {
                fin.finish()
            }
        }
    }
}

/** Toutes les 15 minutes : relit les synthèses (dont celle des conversations) et réarme les rappels. */
class VeilleRappels(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        if (app.auth.autoriser(app) is GoogleAuth.Resultat.Ok) {
            runCatching { app.depot.synchroniser(app.api) }
            runCatching { app.skills.envoyer(app.api) }
            runCatching { app.reglages.synchroniser(app.api) }
            runCatching { app.expediteur.traiter(app.depot.vue.first().contenus.envois, app.api, app.auth) }
            // Tout ce que Claude écrit, même appli fermée : pour dire ce qu'il a fait sans attendre l'ouverture.
            runCatching { app.analyse.synchroniser(app.api) }
            runCatching { app.archives.synchroniser(app.api) }
            runCatching { app.suivi.synchroniser(app.api) }
            runCatching { app.salaires.synchroniser(app.api) }
            runCatching { app.factures.synchroniser(app.api) }
            runCatching { app.planning.synchroniser(app.api) }
            runCatching { app.nouveautes.verifier() }
            // Nouveaux éléments à anticiper : aussitôt, plus seulement au résumé du matin.
            runCatching {
                val nouveaux = app.suivi.nonNotifies()
                if (nouveaux.isNotEmpty() && app.reglagesNotifs.suivi) {
                    Notifs.envoyerRappelsSuivi(app, nouveaux)
                    app.suivi.marquerNotifies(nouveaux)
                }
            }
        }
        Rappels.reprogrammer(app)
        return Result.success()
    }
}
