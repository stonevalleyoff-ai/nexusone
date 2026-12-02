package fr.rbb.tableaudebord.notif

import android.content.Context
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

    /** Le résumé du matin : dernière synthèse, rendez-vous du jour, Tempo. Une seule fois par jour. */
    suspend fun resume(app: TdbApp) {
        val reglages = app.reglagesNotifs
        val aujourdhui = LocalDate.now().toString()
        if (!reglages.resume || reglages.resumeEnvoyeLe == aujourdhui) return
        var agenda = emptyList<EvenementAgenda>()
        if (app.auth.autoriser(app) is GoogleAuth.Resultat.Ok) {
            runCatching { app.depot.synchroniser(app.api) }
            runCatching { app.analyse.synchroniser(app.api) }
            runCatching { app.suivi.synchroniser(app.api) }
            runCatching { app.salaires.synchroniser(app.api) }
            agenda = runCatching {
                val zone = ZoneId.systemDefault()
                val debut = LocalDate.now().atStartOfDay(zone).toOffsetDateTime()
                val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                app.api.evenements(f.format(debut), f.format(debut.plusDays(2)))
            }.getOrDefault(emptyList())
        }
        val tempo = app.tempo.rafraichir()
        val meteo = runCatching { app.meteo.rafraichir() }.getOrNull()
        Notifs.envoyerResume(app, app.depot.vueMaintenant(), agenda, tempo, app.analyse.etat.value.nonLues, app.suivi.etat.value.rappels, meteo)
        reglages.resumeEnvoyeLe = aujourdhui
        // Nouveaux éléments à anticiper (contrat à résilier, papier, ordonnance, retour…) : une notification, une seule fois chacun.
        val nouveaux = app.suivi.nonNotifies()
        if (nouveaux.isNotEmpty() && reglages.suivi) {
            Notifs.envoyerRappelsSuivi(app, nouveaux)
            app.suivi.marquerNotifies(nouveaux)
        }
    }
}

/** Secours quand l'alarme n'a pas laissé le temps d'envoyer le résumé. */
class ResumeDuMatin(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Travaux.resume(applicationContext as TdbApp)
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
