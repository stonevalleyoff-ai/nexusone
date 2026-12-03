package fr.rbb.tableaudebord.tempo

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Couleur d'un jour Tempo EDF (0 = pas encore publiée). */
enum class Couleur(val code: Int, val nom: String, val pastille: String) {
    INCONNUE(0, "pas encore connue", "⚪"),
    BLEU(1, "Bleu", "🔵"),
    BLANC(2, "Blanc", "⚪"),
    ROUGE(3, "Rouge", "🔴");

    companion object {
        fun de(code: Int) = entries.firstOrNull { it.code == code } ?: INCONNUE
    }
}

@Serializable
private data class JourApi(val dateJour: String = "", val codeJour: Int = 0)

@Serializable
private data class StatsApi(
    val joursBleusRestants: Int? = null,
    val joursBlancsRestants: Int? = null,
    val joursRougesRestants: Int? = null,
)

/** Dernier état Tempo connu (gardé hors connexion). */
@Serializable
data class EtatTempo(
    val aujourdhui: String = "",
    val couleurAujourdhui: Int = 0,
    val demain: String = "",
    val couleurDemain: Int = 0,
    val bleusRestants: Int? = null,
    val blancsRestants: Int? = null,
    val rougesRestants: Int? = null,
    val majLe: Long = 0L,
) {
    /** Couleurs recalées sur la date du jour (si l'état date d'hier, « demain » devient « aujourd'hui »). */
    fun pourAujourdhui(): Pair<Couleur, Couleur> {
        val auj = LocalDate.now().toString()
        val dem = LocalDate.now().plusDays(1).toString()
        val cAuj = when (auj) {
            aujourdhui -> couleurAujourdhui
            demain -> couleurDemain
            else -> 0
        }
        val cDem = if (demain == dem) couleurDemain else 0
        return Couleur.de(cAuj) to Couleur.de(cDem)
    }

    fun restants(c: Couleur): Int? = when (c) {
        Couleur.BLEU -> bleusRestants
        Couleur.BLANC -> blancsRestants
        Couleur.ROUGE -> rougesRestants
        Couleur.INCONNUE -> null
    }
}

/**
 * Jours Tempo d'EDF (aujourd'hui, demain, jours restants dans la saison), via le service public
 * api-couleur-tempo.fr qui reprend les publications officielles (couleur du lendemain vers 11h).
 */
class Tempo(context: Context) {

    private val prefs = context.getSharedPreferences("tdb_tempo", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private val _etat = MutableStateFlow(
        prefs.getString("etat", null)?.let { runCatching { JsonTdb.decodeFromString(EtatTempo.serializer(), it) }.getOrNull() },
    )
    val etat: StateFlow<EtatTempo?> = _etat.asStateFlow()

    private fun lire(url: String): String {
        val req = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", "TableauDeBord-Android").build()
        http.newCall(req).execute().use { rep ->
            if (!rep.isSuccessful) throw IOException("Tempo indisponible (${rep.code})")
            return rep.body?.string().orEmpty()
        }
    }

    /** Recharge aujourd'hui, demain et les jours restants. Renvoie le nouvel état (ou l'ancien si hors ligne). */
    suspend fun rafraichir(): EtatTempo? = withContext(Dispatchers.IO) {
        runCatching {
            val auj = JsonTdb.decodeFromString(JourApi.serializer(), lire("$BASE/jourTempo/today"))
            val dem = JsonTdb.decodeFromString(JourApi.serializer(), lire("$BASE/jourTempo/tomorrow"))
            val stats = runCatching { JsonTdb.decodeFromString(StatsApi.serializer(), lire("$BASE/stats")) }.getOrNull()
            EtatTempo(
                aujourdhui = auj.dateJour, couleurAujourdhui = auj.codeJour,
                demain = dem.dateJour, couleurDemain = dem.codeJour,
                bleusRestants = stats?.joursBleusRestants, blancsRestants = stats?.joursBlancsRestants,
                rougesRestants = stats?.joursRougesRestants,
                majLe = System.currentTimeMillis(),
            )
        }.onSuccess {
            _etat.value = it
            prefs.edit().putString("etat", JsonTdb.encodeToString(EtatTempo.serializer(), it)).apply()
        }.getOrNull() ?: _etat.value
    }

    /**
     * Couleurs passées des saisons demandées (« 2025-2026 »…), date → couleur. Les saisons terminées sont gardées
     * en cache ; la saison en cours est relue à chaque fois.
     */
    suspend fun historique(saisons: List<String>): Map<String, Couleur> = withContext(Dispatchers.IO) {
        val enCours = fr.rbb.tableaudebord.data.Linky.saison(java.time.LocalDate.now())
        val resultat = mutableMapOf<String, Couleur>()
        val format = kotlinx.serialization.builtins.ListSerializer(JourApi.serializer())
        for (s in saisons.distinct()) {
            // Une saison en échec n'empêche pas les autres (celles en cache, notamment).
            runCatching {
                val cache = prefs.getString("saison_$s", null).takeIf { s != enCours }
                    ?.let { c -> runCatching { JsonTdb.decodeFromString(format, c) }.getOrNull() }
                val jours = cache ?: lire("$BASE/joursTempo?periode%5B%5D=$s").let { json ->
                    val lus = JsonTdb.decodeFromString(format, json)
                    // Mis en cache seulement une fois relu, et non vide : une réponse abîmée ne doit pas rester.
                    if (s != enCours && lus.isNotEmpty()) prefs.edit().putString("saison_$s", json).apply()
                    lus
                }
                jours.forEach { resultat[it.dateJour] = Couleur.de(it.codeJour) }
            }
        }
        resultat
    }

    /** Pour ne notifier qu'une fois par jour Tempo. */
    fun dejaNotifie(jour: String): Boolean = prefs.getString("notifie", null) == jour
    fun marquerNotifie(jour: String) = prefs.edit().putString("notifie", jour).apply()

    companion object {
        private const val BASE = "https://www.api-couleur-tempo.fr/api"
    }
}
