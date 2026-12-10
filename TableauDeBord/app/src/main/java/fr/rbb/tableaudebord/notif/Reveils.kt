package fr.rbb.tableaudebord.notif

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.courrier.Boites
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Rendez-vous quotidiens à heure fixe, par alarme Android (sonne aussi téléphone en veille).
 * Les tâches périodiques WorkManager dérivaient : chaque ouverture de l'appli avançait l'heure.
 */
object Reveils {
    const val RELEVE = "fr.rbb.tableaudebord.REVEIL_RELEVE"
    const val RESUME = "fr.rbb.tableaudebord.REVEIL_RESUME"
    const val TEMPO = "fr.rbb.tableaudebord.REVEIL_TEMPO"

    /** Relève La Poste avant le tri de 6h42, résumé après, Tempo dès la publication de la couleur. */
    private val heures = mapOf(
        RELEVE to LocalTime.of(6, 5),
        RESUME to LocalTime.of(7, 20),
        TEMPO to LocalTime.of(11, 30),
    )

    /** Prochain passage à cette heure (demain si elle est déjà passée). */
    fun prochain(heure: LocalTime, maintenant: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        val cible = maintenant.toLocalDate().atTime(heure)
        return if (cible.isAfter(maintenant)) cible else cible.plusDays(1)
    }

    private fun intention(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        action.hashCode(),
        Intent(context, Reveil::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** (Re)programme l'alarme : la même intention remplace l'ancienne, on peut l'appeler à chaque lancement. */
    fun armer(context: Context, action: String) {
        val heure = heures.getValue(action)
        val quand = prochain(heure).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quand, intention(context, action))
    }

    fun annuler(context: Context, action: String) {
        context.getSystemService(AlarmManager::class.java).cancel(intention(context, action))
    }
}

/** L'alarme a sonné : on reprogramme le lendemain, puis on fait le travail. */
class Reveil : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TdbApp
        val action = intent.action ?: return
        when (action) {
            Reveils.RESUME -> {
                Reveils.armer(app, action)
                // Le téléphone n'est réveillé que quelques secondes : on envoie tout de suite si possible,
                // sinon WorkManager prend le relais dès qu'il le peut.
                val fin = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                    try {
                        val fait = try {
                            withTimeout(40_000) { Travaux.resume(app) }
                        } catch (e: Exception) {
                            false
                        }
                        // Pas le temps, ou pas de réseau : le travail de secours attend la connexion et réessaie.
                        if (!fait) Travaux.planifierSecours(app)
                    } finally {
                        fin.finish()
                    }
                }
            }
            Reveils.TEMPO -> {
                Reveils.armer(app, action)
                WorkManager.getInstance(app).enqueueUniqueWork(
                    "tempo_du_jour",
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<TempoDuJour>()
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        // Couleur pas encore publiée : on réessaie toutes les 30 min (jusqu'à 20h).
                        .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                        .build(),
                )
            }
            Reveils.RELEVE -> {
                if (app.boites.laposte != null) {
                    Reveils.armer(app, action)
                    Boites.lancerReleve(app, tris = false)
                }
            }
        }
    }
}

/**
 * Redémarrage du téléphone ou mise à jour de l'appli : les alarmes sont perdues, et le simple démarrage
 * de l'appli (TdbApp.onCreate) les reprogramme. Changement d'heure ou de fuseau alors que l'appli tourne
 * déjà : onCreate ne repasse pas, on les recale ici sur la nouvelle heure locale.
 */
class Demarrage : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? TdbApp ?: return
        app.programmes.journal(
            when (intent.action) {
                Intent.ACTION_BOOT_COMPLETED -> "Téléphone redémarré : alarmes reprogrammées"
                Intent.ACTION_MY_PACKAGE_REPLACED -> "Appli mise à jour : alarmes reprogrammées"
                else -> "Heure ou fuseau changé : alarmes reprogrammées"
            },
        )
        // onCreate vient normalement de le faire ; on le refait explicitement, c'est sans effet de bord.
        app.reprogrammer()
    }
}
