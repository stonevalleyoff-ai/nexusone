package fr.rbb.tableaudebord.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Centres d'intérêt du journal : ceux que tu ajoutes, plus ceux proposés par Claude
 * dans la synthèse (que tu peux masquer).
 */
class Interets(context: Context) {

    data class Etat(val perso: List<String> = emptyList(), val masques: Set<String> = emptySet())

    private val prefs = context.getSharedPreferences("tdb_interets", Context.MODE_PRIVATE)
    private val _etat = MutableStateFlow(lire())
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    private fun lire() = Etat(
        perso = prefs.getString(CLE_PERSO, null)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
        masques = prefs.getString(CLE_MASQUES, null)?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
    )

    private fun ecrire(e: Etat) {
        prefs.edit()
            .putString(CLE_PERSO, e.perso.joinToString("\n"))
            .putString(CLE_MASQUES, e.masques.joinToString("\n"))
            .apply()
        _etat.value = e
    }

    fun ajouter(theme: String) {
        val t = theme.trim().replace('\n', ' ')
        if (t.isEmpty()) return
        val e = _etat.value
        if (e.perso.any { it.equals(t, ignoreCase = true) }) return
        ecrire(e.copy(perso = e.perso + t, masques = e.masques.filterNot { it.equals(t, ignoreCase = true) }.toSet()))
    }

    fun retirer(theme: String) {
        val e = _etat.value
        ecrire(e.copy(perso = e.perso.filterNot { it.equals(theme, ignoreCase = true) }, masques = e.masques + theme.lowercase()))
    }

    /** Liste finale : tes sujets d'abord, puis ceux de Claude que tu n'as pas masqués. */
    fun combiner(e: Etat, deClaude: List<String>): List<Pair<String, Boolean>> {
        val perso = e.perso.map { it to false }
        val claude = deClaude
            .filterNot { c -> e.perso.any { it.equals(c, ignoreCase = true) } || c.lowercase() in e.masques }
            .map { it to true }
        return (perso + claude).take(MAX)
    }

    companion object {
        private const val CLE_PERSO = "perso"
        private const val CLE_MASQUES = "masques"
        const val MAX = 10
    }
}
