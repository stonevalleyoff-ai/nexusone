package fr.rbb.tableaudebord.notif

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.tempo.Couleur
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Planification des notifications : résumé vers 7h20 (après le tri de 6h42), Tempo vers 11h30. */
object Travaux {
    fun planifier(context: Context) {
        // Anciennes tâches périodiques (elles dérivaient à chaque ouverture de l'appli).
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork("notif_resume")
        wm.cancelUniqueWork("notif_tempo")
        Reveils.armer(context, Reveils.RESUME)
        Reveils.armer(context, Reveils.TEMPO)
    }

    /**
     * Le passage du matin, une seule fois par jour : le résumé (dernière synthèse, rendez-vous du jour, Tempo)
     * et les nouveaux éléments à anticiper, chacun selon son réglage.
     *
     * Renvoie false quand rien n'a été envoyé parce que la synchronisation a échoué (pas de réseau, connexion
     * Google à refaire) : annoncer « rien d'urgent » avec les données de la veille serait faux, l'appelant
     * réessaie plus tard. Avec [dernierEssai], on envoie quand même, en le disant dans la notification.
     */
    suspend fun resume(app: TdbApp, dernierEssai: Boolean = false): Boolean {
        val reglages = app.reglagesNotifs
        val aujourdhui = LocalDate.now().toString()
        if (reglages.resumeEnvoyeLe == aujourdhui || (!reglages.resume && !reglages.suivi)) return true
        var agenda = emptyList<EvenementAgenda>()
        var aJour = false
        if (app.auth.autoriser(app) is GoogleAuth.Resultat.Ok) {
            aJour = runCatching { app.depot.synchroniser(app.api) }.isSuccess
            runCatching { app.analyse.synchroniser(app.api) }
            runCatching { app.suivi.synchroniser(app.api) }
            runCatching { app.salaires.synchroniser(app.api) }
            agenda = runCatching {
                val zone = ZoneId.systemDefault()
                val debut = LocalDate.now().atStartOfDay(zone).toOffsetDateTime()
                val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                // Une semaine : le résumé n'en prend que le jour, les conflits du planning la semaine entière.
                app.api.evenementsAvecCommun(f.format(debut), f.format(debut.plusDays(8)), app.commun.agendaActuel)
            }.getOrDefault(emptyList())
            runCatching { app.planning.synchroniser(app.api) }
            runCatching { app.nouveautes.verifier() }
            Notifs.envoyerConflits(app, app.planning.conflitsANotifier(agenda, ZoneId.systemDefault(), java.time.LocalDateTime.now()))
        }
        if (!aJour && !dernierEssai) return false
        if (reglages.resume) {
            val tempo = app.tempo.rafraichir()
            val meteo = runCatching { app.meteo.rafraichir() }.getOrNull()
            Notifs.envoyerResume(
                app, app.depot.vueMaintenant(), agenda, tempo, app.analyse.etat.value.nonLues, app.suivi.etat.value.rappels, meteo,
                aJour = aJour,
            )
        }
        reglages.resumeEnvoyeLe = aujourdhui
        // Nouveaux éléments à anticiper (contrat à résilier, papier, ordonnance, retour…) : une notification, une seule
        // fois chacun, même quand le résumé du matin est coupé.
        val nouveaux = app.suivi.nonNotifies()
        if (nouveaux.isNotEmpty() && reglages.suivi) {
            Notifs.envoyerRappelsSuivi(app, nouveaux)
            app.suivi.marquerNotifies(nouveaux)
        }
        runCatching { fr.rbb.tableaudebord.widget.TdbWidget().updateAll(app) }
        return true
    }

    /** Travail de secours du résumé : attend le réseau, réessaie, et finit par envoyer avec ce que l'appli a. */
    fun planifierSecours(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "resume_secours",
            androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<ResumeDuMatin>()
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 10, java.util.concurrent.TimeUnit.MINUTES)
                .build(),
        )
    }
}

/**
 * Secours quand l'alarme n'a pas laissé le temps d'envoyer le résumé, ou que la synchronisation a échoué :
 * dès que le réseau est là, puis toutes les dix minutes ; au quatrième essai ou passé 10 h, le résumé part
 * avec les données que l'appli a déjà.
 */
class ResumeDuMatin(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val dernierEssai = runAttemptCount >= 3 || !LocalTime.now().isBefore(LocalTime.of(10, 0))
        val fait = runCatching { Travaux.resume(applicationContext as TdbApp, dernierEssai) }.getOrDefault(false)
        return if (fait || dernierEssai) Result.success() else Result.retry()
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
