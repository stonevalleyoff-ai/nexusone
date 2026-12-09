package fr.rbb.tableaudebord.meteo

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Ville choisie pour la météo (recherche Open-Meteo). Seules ses coordonnées partent vers le service météo. */
@Serializable
data class Ville(val nom: String, val detail: String? = null, val lat: Double, val lon: Double)

data class MeteoActuelle(val temp: Double, val ressenti: Double?, val code: Int, val vent: Double?, val jour: Boolean)
data class MeteoHeure(val heure: LocalDateTime, val temp: Double, val code: Int, val pluie: Int?)
data class MeteoJour(
    val date: LocalDate,
    val code: Int,
    val min: Double,
    val max: Double,
    val pluie: Int?,
    val pluieMm: Double?,
    val rafales: Double?,
)

data class PrevisionMeteo(
    val ville: Ville,
    val majLe: Long,
    val actuel: MeteoActuelle?,
    val heures: List<MeteoHeure>,
    val jours: List<MeteoJour>,
) {
    fun jour(d: LocalDate): MeteoJour? = jours.firstOrNull { it.date == d }
}

/** Codes météo WMO (ceux d'Open-Meteo) → mots et pictogrammes. */
object Wmo {
    fun libelle(code: Int, jour: Boolean = true): String = when (code) {
        0 -> if (jour) "ciel dégagé" else "nuit claire"
        1 -> if (jour) "plutôt ensoleillé" else "peu nuageux"
        2 -> "partiellement nuageux"
        3 -> "couvert"
        45, 48 -> "brouillard"
        51, 53, 55 -> "bruine"
        56, 57 -> "bruine verglaçante"
        61 -> "pluie faible"
        63 -> "pluie"
        65 -> "forte pluie"
        66, 67 -> "pluie verglaçante"
        71 -> "neige faible"
        73 -> "neige"
        75 -> "forte neige"
        77 -> "grains de neige"
        80, 81 -> "averses"
        82 -> "fortes averses"
        85, 86 -> "averses de neige"
        95 -> "orages"
        96, 99 -> "orages avec grêle"
        else -> "temps variable"
    }

    fun emoji(code: Int, jour: Boolean = true): String = when (code) {
        0 -> if (jour) "☀️" else "🌙"
        1 -> if (jour) "🌤️" else "🌙"
        2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57, 80, 81 -> "🌦️"
        61, 63, 65, 66, 67, 82 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "🌨️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }

    fun pluie(code: Int) = code in 51..67 || code in 80..82 || code >= 95
    fun neige(code: Int) = code in 71..77 || code in 85..86
    fun orage(code: Int) = code >= 95
}

/** Appels et lecture de l'API gratuite Open-Meteo (sans clé). */
object OpenMeteo {
    fun urlPrevision(v: Ville): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${"%.4f".format(Locale.US, v.lat)}&longitude=${"%.4f".format(Locale.US, v.lon)}" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,is_day" +
            "&hourly=temperature_2m,weather_code,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,wind_gusts_10m_max" +
            "&timezone=auto&forecast_days=3"

    private fun coords(v: Ville) = "latitude=${"%.4f".format(Locale.US, v.lat)}&longitude=${"%.4f".format(Locale.US, v.lon)}"

    /** Températures moyennes journalières passées (archives, quelques jours de retard). */
    fun urlArchive(v: Ville, de: LocalDate, a: LocalDate): String =
        "https://archive-api.open-meteo.com/v1/archive?${coords(v)}&start_date=$de&end_date=$a&daily=temperature_2m_mean&timezone=Europe%2FParis"

    /** Les 92 derniers jours (comble le retard des archives). */
    fun urlRecentes(v: Ville): String =
        "https://api.open-meteo.com/v1/forecast?${coords(v)}&daily=temperature_2m_mean&past_days=92&forecast_days=1&timezone=Europe%2FParis"

    /** « AAAA-MM-JJ » → température moyenne du jour ; les jours sans valeur sont omis. */
    fun lireTemperatures(json: String): Map<String, Double> {
        val daily = JsonTdb.parseToJsonElement(json).jsonObject["daily"]?.jsonObject ?: return emptyMap()
        val dates = daily.tab("time") ?: return emptyMap()
        val temps = daily.tab("temperature_2m_mean")
        return buildMap { for (i in 0 until dates.size) { val d = dates.s(i) ?: continue; temps.d(i)?.let { put(d, it) } } }
    }

    fun urlRecherche(nom: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(nom.trim(), "UTF-8")}&count=8&language=fr&format=json"

    private fun JsonObject.tab(nom: String): JsonArray? = (this[nom] as? JsonArray)
    private fun JsonArray?.d(i: Int): Double? = (this?.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
    private fun JsonArray?.n(i: Int): Int? = (this?.getOrNull(i) as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.roundToInt() }
    private fun JsonArray?.s(i: Int): String? = (this?.getOrNull(i) as? JsonPrimitive)?.contentOrNull

    fun lirePrevision(json: String, ville: Ville, majLe: Long): PrevisionMeteo {
        val o = JsonTdb.parseToJsonElement(json).jsonObject
        val c = o["current"] as? JsonObject
        val actuel = c?.let {
            val t = it["temperature_2m"]?.jsonPrimitive?.doubleOrNull ?: return@let null
            MeteoActuelle(
                temp = t,
                ressenti = it["apparent_temperature"]?.jsonPrimitive?.doubleOrNull,
                code = it["weather_code"]?.jsonPrimitive?.intOrNull ?: 0,
                vent = it["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull,
                jour = (it["is_day"]?.jsonPrimitive?.intOrNull ?: 1) == 1,
            )
        }
        val h = o["hourly"] as? JsonObject ?: JsonObject(emptyMap())
        val hT = h.tab("time")
        val hTemp = h.tab("temperature_2m")
        val hCode = h.tab("weather_code")
        val hPluie = h.tab("precipitation_probability")
        val heures = (0 until (hT?.size ?: 0)).mapNotNull { i ->
            val moment = runCatching { LocalDateTime.parse(hT.s(i)) }.getOrNull() ?: return@mapNotNull null
            val t = hTemp.d(i) ?: return@mapNotNull null
            MeteoHeure(moment, t, hCode.n(i) ?: 0, hPluie.n(i))
        }
        val d = o["daily"] as? JsonObject ?: JsonObject(emptyMap())
        val dT = d.tab("time")
        val jours = (0 until (dT?.size ?: 0)).mapNotNull { i ->
            val date = runCatching { LocalDate.parse(dT.s(i)) }.getOrNull() ?: return@mapNotNull null
            MeteoJour(
                date = date,
                code = d.tab("weather_code").n(i) ?: 0,
                min = d.tab("temperature_2m_min").d(i) ?: return@mapNotNull null,
                max = d.tab("temperature_2m_max").d(i) ?: return@mapNotNull null,
                pluie = d.tab("precipitation_probability_max").n(i),
                pluieMm = d.tab("precipitation_sum").d(i),
                rafales = d.tab("wind_gusts_10m_max").d(i),
            )
        }
        require(jours.isNotEmpty()) { "prévisions vides" }
        return PrevisionMeteo(ville, majLe, actuel, heures, jours)
    }

    fun lireVilles(json: String): List<Ville> {
        val r = (JsonTdb.parseToJsonElement(json).jsonObject["results"] as? JsonArray) ?: return emptyList()
        return r.mapNotNull { e ->
            val o = e.jsonObject
            val nom = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val lat = o["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lon = o["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val cp = (o["postcodes"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull?.takeWhile { it.isDigit() }?.ifEmpty { null }
            val detail = listOfNotNull(cp, o["admin2"]?.jsonPrimitive?.contentOrNull, o["admin1"]?.jsonPrimitive?.contentOrNull, o["country"]?.jsonPrimitive?.contentOrNull)
                .distinct().joinToString(", ").ifEmpty { null }
            Ville(nom, detail, lat, lon)
        }
    }
}

/** Phrases tirées des prévisions : pour la carte d'Aujourd'hui, le résumé du matin et le réveil. */
object PhraseMeteo {
    fun degres(t: Double): String {
        val r = t.roundToInt()
        return if (r < 0) "moins ${-r}" else "$r"
    }

    /** « Couvert, de 3 à 9 degrés. » pour le jour demandé. */
    fun resume(p: PrevisionMeteo, jour: LocalDate): String? {
        val j = p.jour(jour) ?: return null
        return Wmo.libelle(j.code).replaceFirstChar { it.uppercase() } + ", de ${degres(j.min)} à ${degres(j.max)} degrés."
    }

    /** Points à retenir dans la journée, à partir de l'heure [depuis] : pluie, neige, orage, gel, vent, chaleur. */
    fun points(p: PrevisionMeteo, jour: LocalDate, depuis: LocalTime): List<String> {
        val j = p.jour(jour) ?: return emptyList()
        val res = mutableListOf<String>()
        val journee = p.heures.filter { it.heure.toLocalDate() == jour && it.heure.hour in maxOf(depuis.hour, 6)..21 }
        val orage = journee.firstOrNull { Wmo.orage(it.code) }
        val neige = journee.firstOrNull { Wmo.neige(it.code) || (Wmo.neige(j.code) && (it.pluie ?: 0) >= 50) }
        val pluie = journee.firstOrNull { (it.pluie ?: 0) >= 50 || Wmo.pluie(it.code) }
        fun quand(h: MeteoHeure) = if (h.heure.hour <= depuis.hour) "dès maintenant" else "à partir de ${h.heure.hour} heures"
        when {
            orage != null -> res += "Orages possibles ${quand(orage)}."
            neige != null -> res += "Neige attendue ${quand(neige)}, prudence sur la route."
            pluie != null -> res += "Pluie probable ${quand(pluie)}, prends un parapluie."
            (j.pluie ?: 0) >= 40 -> res += "Risque d'averses dans la journée (${j.pluie} pour cent)."
        }
        if (j.min <= 0.5) res += "Gel possible, attention au pare-brise et aux routes glissantes."
        j.rafales?.takeIf { it >= 60 }?.let { res += "Vent fort, rafales jusqu'à ${it.roundToInt()} kilomètres heure." }
        if (j.max >= 30) res += "Forte chaleur, pense à boire et à fermer les volets."
        return res
    }

    /** Paragraphe parlé du réveil. */
    fun parlee(p: PrevisionMeteo, jour: LocalDate, depuis: LocalTime): String? {
        val r = resume(p, jour) ?: return null
        val maintenant = p.actuel?.takeIf { System.currentTimeMillis() - p.majLe < 3 * 3600_000L }
            ?.let { " Il fait ${degres(it.temp)} degrés en ce moment." }.orEmpty()
        return ("Météo à ${p.ville.nom} : " + r.replaceFirstChar { it.lowercase() } + maintenant + " " + points(p, jour, depuis).joinToString(" ")).trim()
    }
}

data class EtatMeteo(
    val ville: Ville? = null,
    val prevision: PrevisionMeteo? = null,
    val chargement: Boolean = false,
    val erreur: String? = null,
)

/** Météo de la ville choisie (Open-Meteo), gardée en cache 30 minutes. */
class Meteo(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_meteo", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private val _etat = MutableStateFlow(chargerCache())
    val etat: StateFlow<EtatMeteo> = _etat.asStateFlow()

    private fun chargerCache(): EtatMeteo {
        val ville = prefs.getString("ville", null)?.let { runCatching { JsonTdb.decodeFromString(Ville.serializer(), it) }.getOrNull() }
        val prev = if (ville == null) null else prefs.getString("prevision", null)?.let {
            runCatching { OpenMeteo.lirePrevision(it, ville, prefs.getLong("maj", 0)) }.getOrNull()
        }
        return EtatMeteo(ville, prev)
    }

    private fun lire(url: String): String {
        val req = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", "TableauDeBord-Android").build()
        http.newCall(req).execute().use { rep ->
            if (!rep.isSuccessful) throw IOException("météo indisponible (${rep.code})")
            return rep.body?.string().orEmpty()
        }
    }

    /** Recharge les prévisions si elles ont plus de 30 minutes (ou [force]). Renvoie les plus récentes connues. */
    suspend fun rafraichir(force: Boolean = false): PrevisionMeteo? {
        val e = _etat.value
        val ville = e.ville ?: return null
        val p = e.prevision
        if (!force && p != null && p.ville == ville && System.currentTimeMillis() - p.majLe < 30 * 60_000L) return p
        _etat.value = e.copy(chargement = true)
        return withContext(Dispatchers.IO) {
            runCatching {
                val json = lire(OpenMeteo.urlPrevision(ville))
                val maj = System.currentTimeMillis()
                OpenMeteo.lirePrevision(json, ville, maj).also {
                    prefs.edit().putString("prevision", json).putLong("maj", maj).apply()
                }
            }.fold(
                { n -> _etat.value = EtatMeteo(ville, n); n },
                { err -> _etat.value = _etat.value.copy(chargement = false, erreur = "Météo : ${err.message ?: "hors ligne"}"); p },
            )
        }
    }

    /** Températures moyennes de [de] à [a] (archives, puis les jours récents), pour la ville choisie. */
    suspend fun temperatures(ville: Ville, de: LocalDate, a: LocalDate): Map<String, Double> = withContext(Dispatchers.IO) {
        val res = runCatching { OpenMeteo.lireTemperatures(lire(OpenMeteo.urlArchive(ville, de, a))) }.getOrDefault(emptyMap()).toMutableMap()
        if (a.isAfter(LocalDate.now().minusDays(92)) && (generateSequence(maxOf(de, LocalDate.now().minusDays(91))) { it.plusDays(1) }.takeWhile { !it.isAfter(a) }.any { it.toString() !in res })) {
            runCatching { OpenMeteo.lireTemperatures(lire(OpenMeteo.urlRecentes(ville))) }.getOrNull()?.forEach { (d, t) ->
                if (d !in res && !LocalDate.parse(d).isAfter(a)) res[d] = t
            }
        }
        res
    }

    suspend fun chercher(nom: String): List<Ville> = withContext(Dispatchers.IO) {
        if (nom.isBlank()) emptyList() else OpenMeteo.lireVilles(lire(OpenMeteo.urlRecherche(nom)))
    }

    /** Nouvelle ville (ou null pour retirer la météo). */
    fun choisir(v: Ville?) {
        prefs.edit().apply {
            if (v == null) remove("ville") else putString("ville", JsonTdb.encodeToString(Ville.serializer(), v))
            remove("prevision")
            remove("maj")
        }.apply()
        _etat.value = EtatMeteo(v)
    }
}
