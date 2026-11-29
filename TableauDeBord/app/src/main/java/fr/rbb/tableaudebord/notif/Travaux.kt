package fr.rbb.tableaudebord.notif

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.tempo.Couleur
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Planification des notifications : résumé vers 7h20 (après le tri de 6h42), Tempo vers 11h30. */
object Travaux {
    private const val RESUME = "notif_resume"
    private const val TEMPO = "notif_tempo"

    private fun delaiJusqua(h: Int, m: Int): Long {
        val maintenant = LocalDateTime.now()
        var cible = maintenant.toLocalDate().atTime(LocalTime.of(h, m))
        if (!cible.isAfter(maintenant)) cible = cible.plusDays(1)
        return Duration.between(maintenant, cible).toMinutes()
    }

    fun planifier(context: Context) {
        val reseau = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            RESUME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ResumeDuMatin>(24, TimeUnit.HOURS, 30, TimeUnit.MINUTES)
                .setInitialDelay(delaiJusqua(7, 20), TimeUnit.MINUTES)
                .build(),
        )
        wm.enqueueUniquePeriodicWork(
            TEMPO,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<TempoDuJour>(24, TimeUnit.HOURS, 30, TimeUnit.MINUTES)
                .setInitialDelay(delaiJusqua(11, 30), TimeUnit.MINUTES)
                .setConstraints(reseau)
                // Couleur pas encore publiée : on réessaie toutes les 30 min.
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build(),
        )
    }
}

/** Le résumé du matin : dernière synthèse, rendez-vous du jour, Tempo. */
class ResumeDuMatin(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        if (!app.reglagesNotifs.resume) return Result.success()
        var agenda = emptyList<EvenementAgenda>()
        if (app.auth.autoriser(app) is GoogleAuth.Resultat.Ok) {
            runCatching { app.depot.synchroniser(app.api) }
            agenda = runCatching {
                val zone = ZoneId.systemDefault()
                val debut = LocalDate.now().atStartOfDay(zone).toOffsetDateTime()
                val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                app.api.evenements(f.format(debut), f.format(debut.plusDays(2)))
            }.getOrDefault(emptyList())
        }
        val tempo = app.tempo.rafraichir()
        Notifs.envoyerResume(app, app.depot.vueMaintenant(), agenda, tempo)
        return Result.success()
    }
}

/** La couleur Tempo de demain, dès qu'elle est publiée (vers 11h), puis une alerte selon le réglage. */
class TempoDuJour(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TdbApp
        val etat = app.tempo.rafraichir() ?: return Result.retry()
        val (_, demain) = etat.pourAujourdhui()
        if (demain == Couleur.INCONNUE) {
            // Pas encore publiée : on réessaie jusqu'à 20h.
            return if (LocalTime.now().isBefore(LocalTime.of(20, 0))) Result.retry() else Result.success()
        }
        if (!app.tempo.dejaNotifie(etat.demain) && Notifs.tempoANotifier(app.reglagesNotifs.tempo, demain)) {
            Notifs.envoyerTempo(app, demain, etat)
            app.tempo.marquerNotifie(etat.demain)
        }
        return Result.success()
    }
}
