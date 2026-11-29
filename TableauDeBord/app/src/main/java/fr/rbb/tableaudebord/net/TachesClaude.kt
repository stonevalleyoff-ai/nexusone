package fr.rbb.tableaudebord.net

import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class ErreurTache(message: String) : Exception(message)

@Serializable
private data class ReponseLancement(
    @SerialName("claude_code_session_url") val url: String? = null,
)

/**
 * Lance une tâche planifiée de Claude à la demande (déclencheur « API » de la tâche).
 * Le jeton est propre à une tâche : il ne permet que de la lancer, pas de lire quoi que ce soit.
 */
class TachesClaude {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    /** Renvoie l'adresse de la session lancée (si Claude la donne). */
    suspend fun lancer(tacheId: String, jeton: String, texte: String): String? = withContext(Dispatchers.IO) {
        val corps = buildJsonObject { put("text", texte) }.toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/claude_code/routines/$tacheId/fire")
            .header("Authorization", "Bearer ${jeton.trim()}")
            .header("anthropic-version", "2023-06-01")
            .header("anthropic-beta", "experimental-cc-routine-2026-04-01")
            .post(corps)
            .build()
        http.newCall(req).execute().use { rep ->
            val texteRep = rep.body?.string().orEmpty()
            when {
                rep.isSuccessful -> runCatching { JsonTdb.decodeFromString(ReponseLancement.serializer(), texteRep).url }.getOrNull()
                rep.code == 401 || rep.code == 403 -> throw ErreurTache("jeton refusé (à régénérer sur claude.ai)")
                rep.code == 404 -> throw ErreurTache("tâche introuvable")
                rep.code == 429 -> throw ErreurTache("trop de lancements cette heure-ci, réessaie plus tard")
                rep.code == 400 -> throw ErreurTache("tâche en pause ou requête refusée")
                else -> throw ErreurTache("erreur ${rep.code}")
            }
        }
    }
}
