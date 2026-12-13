package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.RetourTache
import fr.rbb.tableaudebord.model.Retours
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime

// Dossier du couple : un dossier Drive « Tableau de bord - Couple », créé par l'un et partagé en modification avec
// l'autre. Les deux applis le lisent en plus de leur dossier perso.
//
// Chacun n'écrit que ses propres fichiers, jamais celui de l'autre (pas d'écrasement possible) :
// - commun-<profil>-AAAA-MM-JJ.json : écrit par le Claude de chacun (même format que synthese-claude) ;
// - commun-etats-<profil>.json : écrit par l'appli de chacun, les coches des éléments communs.
// Un élément commun a un id qui commence par « cm- ». Quand l'un coche, l'autre le voit coché.
// La finance n'y va jamais.

/** Réglages du dossier du couple (section « commun » de reglages.json). */
@Serializable
data class ReglagesCommun(
    val actif: Boolean = true,
    /** Id du dossier partagé ; null = cherché par son nom dans le Drive (le sien ou partagé avec soi). */
    val dossier: String? = null,
    /** Id de l'agenda Google partagé du couple ; null = pas d'agenda commun. */
    val agenda: String? = null,
)

object Commun {
    const val NOM_DOSSIER = "Tableau de bord - Couple"
    const val PREFIXE_ID = "cm-"
    val PROFILS = listOf("romain", "deux")

    fun boite(profil: String) = "commun-$profil"
    fun prefixeFichier(profil: String) = "commun-$profil-"
    fun fichierEtats(profil: String) = "commun-etats-$profil.json"
    fun estCommun(id: String?) = id?.startsWith(PREFIXE_ID) == true
    fun estBoiteCommune(boite: String) = boite.startsWith("commun-")

    /** Les états de l'autre plus récents que les miens, pour les seuls éléments communs. */
    fun aImporter(locaux: List<EtatTacheEntite>, autres: List<RetourTache>): List<EtatTacheEntite> {
        val parId = locaux.associateBy { it.id }
        return autres.filter { estCommun(it.id) }.mapNotNull { r ->
            val le = runCatching { OffsetDateTime.parse(r.le).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
            val local = parId[r.id]
            if (local != null && local.le >= le) return@mapNotNull null
            EtatTacheEntite(r.id, r.statut, r.nouvelleEcheance, r.note, le)
        }
    }

    /** Mes états des éléments communs, à publier pour l'autre. */
    /** Réglages communs déposés dans le dossier partagé, pour que les deux téléphones les prennent sans rien régler. */
    const val FICHIER_REGLAGES = "commun-reglages.json"
    private val ID_AGENDA = Regex("[A-Za-z0-9_.@-]{3,200}")

    /** L'id d'agenda de « commun-reglages.json » s'il est lisible et valide, sinon null. */
    fun agendaPartage(json: String): String? = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(json).let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("agenda")?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.takeIf { it.isString }?.content
    }.getOrNull()?.trim()?.takeIf { ID_AGENDA.matches(it) }

    fun etatsAPublier(locaux: List<EtatTacheEntite>, iso: (Long) -> String): Retours = Retours(
        majLe = OffsetDateTime.now().toString(),
        taches = locaux.filter { estCommun(it.id) }.map { RetourTache(it.id, it.statut, it.nouvelleEcheance, it.note, iso(it.le)) },
    )
}

/** Réglages gardés sur le téléphone, et dossier trouvé. */
class DepotCommun(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_commun", Context.MODE_PRIVATE)

    var reglages: ReglagesCommun
        get() = ReglagesCommun(
            actif = prefs.getBoolean("actif", true),
            dossier = prefs.getString("dossier", null),
            agenda = prefs.getString("agenda", null),
        )
        set(v) {
            val change = v.dossier != prefs.getString("dossier", null)
            prefs.edit().putBoolean("actif", v.actif).putString("dossier", v.dossier).putString("agenda", v.agenda)
                .remove("essai").apply { if (change) remove("trouve") }.apply()
        }

    /** L'agenda partagé du couple : celui réglé sur ce téléphone, sinon celui annoncé dans le dossier commun. */
    val agendaActuel: String? get() = reglages.takeIf { it.actif }?.let { r ->
        r.agenda?.takeIf { it.isNotBlank() } ?: prefs.getString("agenda_partage", null)
    }

    /** Agenda annoncé dans « commun-reglages.json » du dossier commun (null = aucun). */
    fun noterAgendaPartage(cle: String, agenda: String?) =
        prefs.edit().putString("reglages_partages_lus", cle).putString("agenda_partage", agenda).apply()
    val reglagesPartagesLus: String? get() = prefs.getString("reglages_partages_lus", null)

    /** Le dossier utilisé en ce moment (réglé, sinon trouvé par son nom), ou null. */
    val dossierActuel: String? get() = reglages.takeIf { it.actif }?.let { it.dossier ?: prefs.getString("trouve", null) }

    /** Cherche le dossier par son nom s'il n'est pas réglé. Ne le crée jamais : c'est l'un des deux qui le crée et le partage. */
    suspend fun dossier(api: GoogleApi): String? {
        val r = reglages
        if (!r.actif) return null
        r.dossier?.let { return it }
        prefs.getString("trouve", null)?.let { return it }
        val dernierEssai = prefs.getLong("essai", 0L)
        if (System.currentTimeMillis() - dernierEssai < UNE_HEURE) return null
        prefs.edit().putLong("essai", System.currentTimeMillis()).apply()
        val trouve = api.listerDrive(
            "name = '${Commun.NOM_DOSSIER}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id ?: return null
        prefs.edit().putString("trouve", trouve).apply()
        return trouve
    }

    /** Le dossier trouvé n'existe plus ou n'est plus partagé : il sera recherché de nouveau. */
    fun oublierTrouve() = prefs.edit().remove("trouve").remove("essai").apply()

    /** Clé du dernier fichier d'états de l'autre déjà lu. */
    fun etatsLus(profil: String): String? = prefs.getString("etats_lus_$profil", null)
    fun noterEtatsLus(profil: String, cle: String) = prefs.edit().putString("etats_lus_$profil", cle).apply()

    var idEtats: String?
        get() = prefs.getString("id_etats_" + Config.PROFIL, null)
        set(v) = prefs.edit().putString("id_etats_" + Config.PROFIL, v).apply()

    var etatsSales: Boolean
        get() = prefs.getBoolean("etats_sales", false)
        set(v) { prefs.edit().putBoolean("etats_sales", v).commit() }

    companion object {
        private const val UNE_HEURE = 3600_000L
    }
}
