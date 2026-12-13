package fr.rbb.tableaudebord.reveil

import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.tempo.EtatTempo
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Rassemble ce que le réveil va dire : synchronise d'abord (Drive, agenda, Tempo), puis construit le texte à l'heure de la lecture. */
object PreparationRecap {

    suspend fun preparer(app: TdbApp): (LocalTime) -> String {
        val jour = LocalDate.now()
        // null = agenda non lu (pas de réseau, connexion Google à refaire) : le réveil ne dira pas « aucun rendez-vous ».
        var agenda: List<EvenementAgenda>? = null
        var claude: RecapClaude? = null
        withTimeoutOrNull(25_000) {
            if (app.auth.autoriser(app) is GoogleAuth.Resultat.Ok) {
                runCatching { app.depot.synchroniser(app.api) }
                runCatching { app.analyse.synchroniser(app.api) }
                runCatching { app.suivi.synchroniser(app.api) }
                runCatching { app.salaires.synchroniser(app.api) }
                agenda = runCatching {
                    val debut = jour.atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime()
                    val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                    app.api.evenementsAvecCommun(f.format(debut), f.format(debut.plusDays(1)), app.commun.agendaActuel)
                }.getOrNull()
                claude = runCatching { recapClaude(app, jour) }.getOrNull()
            }
        }
        val tempo: EtatTempo? = withTimeoutOrNull(10_000) { runCatching { app.tempo.rafraichir() }.getOrNull() } ?: app.tempo.etat.value
        withTimeoutOrNull(10_000) { runCatching { app.meteo.rafraichir() } }
        return construire(app, jour, agenda, tempo, claude)
    }

    /** Sans réseau (ou s'il tarde trop) : seulement ce que l'appli a déjà. */
    suspend fun horsLigne(app: TdbApp): (LocalTime) -> String =
        construire(app, LocalDate.now(), null, app.tempo.etat.value, null)

    private suspend fun construire(
        app: TdbApp,
        jour: LocalDate,
        agenda: List<EvenementAgenda>?,
        tempo: EtatTempo?,
        claude: RecapClaude?,
    ): (LocalTime) -> String {
        val vue = runCatching { app.depot.vueMaintenant() }.getOrNull()
        val alertes = app.analyse.etat.value.nonLues
        val rappels = app.suivi.etat.value.rappels
        val bulletin = app.salaires.etat.value.nouveau
        val meteo = app.meteo.etat.value.prevision
        // Les cases à cocher sont relues au moment de parler (réglage changé pendant la sonnerie).
        return { heure ->
            RecapParle.texte(
                jour, heure, vue, agenda, tempo, alertes, rappels, bulletin, claude, meteo,
                ReglagesReveil(app).config.sections,
            )
        }
    }

    /** « recap-AAAA-MM-JJ.json » écrit par Claude au tri, s'il existe pour ce jour. */
    private suspend fun recapClaude(app: TdbApp, jour: LocalDate): RecapClaude? {
        val dossier = Config.DOSSIER_TABLEAU_DE_BORD.ifEmpty { return null }
        val f = app.api.listerDrive("'$dossier' in parents and name = 'recap-$jour.json' and trashed = false", "modifiedTime desc")
            .firstOrNull() ?: return null
        return JsonTdb.decodeFromString(RecapClaude.serializer(), app.api.telechargerTexte(f.id)).takeIf { it.date == jour.toString() }
    }
}
