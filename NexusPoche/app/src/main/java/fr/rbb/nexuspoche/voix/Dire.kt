package fr.rbb.nexuspoche.voix

import java.time.DateTimeException
import java.time.LocalDate

/** Du texte écrit au texte dit. Les mêmes règles que NEXUS sur PC (nexus/parole.py). */
object Dire {
    private val MOIS = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")
    private val UNITES = linkedMapOf(
        "Go/s" to "gigaoctets par seconde", "Mo/s" to "mégaoctets par seconde", "km/h" to "kilomètres heure", "kWh" to "kilowattheures",
        "GHz" to "gigahertz", "MHz" to "mégahertz", "Go" to "gigaoctets", "Mo" to "mégaoctets", "Ko" to "kilooctets", "ko" to "kilooctets",
        "To" to "téraoctets", "°C" to "degrés", "°F" to "degrés Fahrenheit", "min" to "minutes", "ms" to "millisecondes", "km" to "kilomètres",
        "cm" to "centimètres", "mm" to "millimètres", "kg" to "kilos", "kW" to "kilowatts", "W" to "watts", "V" to "volts", "s" to "secondes",
    )
    private val UNITE = Regex("(\\d)\\s?(" + UNITES.keys.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}\\p{N}_/])")
    private val SIGNES = Regex("[\\x{1F000}-\\x{1FAFF}\\u2600-\\u27BF\\u2B00-\\u2BFF\\uFE0F\\u200D•●▲▼⚠✓✔✗]")
    private const val LETTRE = "[\\p{L}\\p{N}_]"

    /** Un passage de réponse tel qu'il se dit : sans mise en forme ni adresses, dates et unités en toutes lettres. */
    fun tel(ecrit: String): String {
        var t = ecrit.replace('\u202f', ' ').replace('\u00a0', ' ').replace('’', '\'')
        t = t.replace(Regex("!?\\[([^\\]\\n]*)\\]\\([^)\\n]*\\)"), "$1")
        t = t.replace(Regex("https?://\\S+"), "le lien affiché")
        t = t.replace(Regex("^\\s*(?:#{1,6}\\s+|>\\s*|[-*•–]\\s+|\\d{1,2}[.)]\\s+)"), "")
        t = t.replace(Regex("\\*\\*|__|`|~~|(?<!$LETTRE)[*_](?=$LETTRE)|(?<=$LETTRE)[*_](?!$LETTRE)"), "")
        t = SIGNES.replace(t, " ")
        t = t.replace(Regex("\\s*(?:→|=>|->)\\s*"), ", ")
        t = t.replace(Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")) { m -> date(m.value, m.groupValues[1], m.groupValues[2], m.groupValues[3]) }
        t = t.replace(Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b")) { m -> date(m.value, m.groupValues[3], m.groupValues[2], m.groupValues[1]) }
        t = t.replace(Regex("(?<=\\d) (?=\\d{3}\\b)"), "")                     // 12 500 → 12500
        t = t.replace(Regex("(?<=\\d)\\.(?=\\d)"), ",")                        // 3.5 → 3,5
        t = t.replace(Regex("(?<=\\d),0+(?=\\s|$)"), "")
        t = t.replace(Regex("\\b(\\d{1,2})\\s?[hH]\\s?(\\d{2})\\b")) { m -> heures(m.groupValues[1]) + (m.groupValues[2].toInt().takeIf { it > 0 }?.let { " $it" } ?: "") }
        t = t.replace(Regex("\\b(\\d{1,2})\\s?h\\b")) { m -> heures(m.groupValues[1]) }
        t = UNITE.replace(t) { m -> "${m.groupValues[1]} ${UNITES[m.groupValues[2]]}" }
        t = t.replace(Regex("\\bn°\\s?", RegexOption.IGNORE_CASE), "numéro ")
        t = t.replace(Regex("\\bnexus\\b", RegexOption.IGNORE_CASE), "Nexusse")       // Piper lit « Nexus » comme « nexu »
        t = t.replace(Regex("[«»\"“”|\\\\\\{\\}<>\\[\\]]"), " ").replace(" / ", ", ")
        t = t.trim().replace(Regex("\\s+"), " ").replace(Regex("\\s+([,.;:!?…])"), "$1")
        return if (t.any { it.isLetterOrDigit() }) t else ""
    }

    private fun heures(h: String) = "${h.toInt()} heure${if (h.toInt() > 1) "s" else ""}"

    private fun date(tel: String, annee: String, mois: String, jour: String): String {
        try { LocalDate.of(annee.toInt(), mois.toInt(), jour.toInt()) } catch (e: DateTimeException) { return tel }
        return "${if (jour.toInt() == 1) "premier" else jour.toInt()} ${MOIS[mois.toInt() - 1]} $annee"
    }

    /** « Merci, c'est tout », « stop » : fin de la conversation. Toute la phrase doit dire cela, pas un bout. */
    fun adieu(texte: String): Boolean {
        val t = texte.replace('’', '\'').trim()
        return ADIEU.matches(t) && COEUR.containsMatchIn(t) || PRESQUE.matches(t)
    }

    private val ADIEU = Regex("(?:(?:ok|bon|non|merci|nexus|beaucoup|c'est|tout|ça ira|stop|arrête|arrêtez|d'écouter|au revoir|à plus tard|bonne nuit|bonne journée)[\\s,.!]*)+", RegexOption.IGNORE_CASE)
    /** Un premier mot mal entendu (« RC, c'est tout ») ne doit pas relancer la conversation. */
    private val PRESQUE = Regex("[\\p{L}]{1,8}[\\s,.]+c'est tout[\\s.!]*", RegexOption.IGNORE_CASE)
    private val COEUR = Regex("c'est (?:tout|bon)|\\bstop\\b|arrêtez?\\b|au revoir|à plus tard|bonne (?:nuit|journée)|ça ira|^merci\\b", RegexOption.IGNORE_CASE)
}

/** Découpe une réponse qui arrive par morceaux en phrases à dire, dès qu'elles sont complètes. */
class Phrases(private val limite: Int = 900) {
    private var reste = ""
    private var dites = 0
    private var dansCode = false
    private var pleine = false
    private var codeSignale = false

    fun ajouter(morceau: String): List<String> {
        reste += morceau
        val sorties = mutableListOf<String>()
        var depuis = 0
        while (true) {
            val m = FIN.find(reste, depuis) ?: break
            val tete = reste.substring(0, m.range.last + 1)
            if (m.value != "\n") {
                val suite = dansCode || tete.trimStart().startsWith("```") ||                                 // dans du code, seule la fin de ligne compte
                    m.value == "." && (ABREGE.containsMatchIn(tete) || NUMERO.matches(tete))                   // « M. », « 1. » : la phrase continue
                if (suite) { depuis = m.range.last + 1; continue }
            }
            garder(tete, sorties)
            reste = reste.substring(tete.length)
            depuis = 0
        }
        if (dites == 0 && !dansCode && "```" !in reste) {
            // La toute première phrase est longue : on dit déjà son début, pour ne pas laisser un silence.
            DEBUT.find(reste)?.takeIf { it.range.first == 0 }?.let { garder(it.value, sorties); reste = reste.substring(it.value.length) }
        }
        return sorties
    }

    fun finir(): List<String> {
        val sorties = mutableListOf<String>()
        val r = reste
        reste = ""
        if (r.isNotBlank()) garder(r, sorties)
        return sorties
    }

    private fun garder(brut: String, sorties: MutableList<String>) {
        val ligne = brut.trim()
        if (ligne.startsWith("```")) {
            dansCode = !dansCode
            if (dansCode && !codeSignale) { codeSignale = true; sorties += "Le code est à l'écran." }
            return
        }
        if (dansCode || ligne.startsWith("|") || TRAIT.matches(ligne)) return
        val dit = Dire.tel(ligne)
        if (dit.isEmpty() || pleine) return
        if (dites > 0 && dites + dit.length > limite) { pleine = true; sorties += "La suite est à l'écran."; return }
        dites += dit.length
        sorties += dit.take(limite)
    }

    private companion object {
        val FIN = Regex("[.!?…]+[»\")\\]*_]*(?=\\s)|\\n")
        val ABREGE = Regex("(?:(?<![\\p{L}\\p{N}])(?:M|MM|Mme|Dr|St|art|av|bd|cf|env|etc|ex|p|réf|tél|vol)|(?<![\\p{L}\\p{N}])[A-ZÀ-Ý])\\.$")
        val NUMERO = Regex("\\s*\\d{1,2}\\.")
        val DEBUT = Regex("^[^\\n]{45,}?[,;:](?=\\s)")
        val TRAIT = Regex("[-=*_ ]{3,}")
    }
}
