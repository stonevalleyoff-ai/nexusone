package fr.rbb.tableaudebord.data

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToLong

/**
 * Lecture minimale d'un classeur Excel (.xlsx) : première feuille, valeurs brutes des cellules.
 * Suffit pour l'export « Mes données » d'Enedis (dates + valeurs), sans bibliothèque lourde.
 */
object Xlsx {

    /** Un .xlsx est une archive zip : « PK » au début. */
    fun estXlsx(octets: ByteArray): Boolean = octets.size > 4 && octets[0] == 'P'.code.toByte() && octets[1] == 'K'.code.toByte()

    /** Lignes de la première feuille, cellules dans l'ordre des colonnes (vides comprises). */
    fun lignes(octets: ByteArray): List<List<String>> = feuilles(octets).first()

    /**
     * Export Enedis → texte pour [Linky.lire]. Le classeur peut avoir plusieurs onglets (« Page d'accueil » puis
     * « Puissance moyenne soutirée ») : on garde celui qui donne le plus de mesures.
     */
    fun texteLinky(octets: ByteArray): String =
        feuilles(octets).map { versLinky(it) }.maxByOrNull { Linky.lire(it).getOrNull()?.size ?: 0 } ?: error("classeur vide")

    /** Toutes les feuilles, dans l'ordre des fichiers (sheet1, sheet2…). */
    fun feuilles(octets: ByteArray): List<List<List<String>>> {
        val fichiers = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(octets)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == "xl/sharedStrings.xml" || e.name.startsWith("xl/worksheets/sheet") || e.name == "xl/workbook.xml") {
                    fichiers[e.name] = zip.readBytes()
                }
            }
        }
        val partages = fichiers["xl/sharedStrings.xml"]?.let { lireChaines(it) }.orEmpty()
        val noms = fichiers.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 99 }
        if (noms.isEmpty()) error("aucune feuille dans ce classeur")
        return noms.map { lireFeuille(fichiers.getValue(it), partages) }
    }

    private fun sax() = SAXParserFactory.newInstance().apply { isNamespaceAware = false }.newSAXParser()

    private fun lireChaines(xml: ByteArray): List<String> {
        val res = mutableListOf<String>()
        val texte = StringBuilder()
        var dansSi = false
        var dansT = false
        sax().parse(
            ByteArrayInputStream(xml),
            object : DefaultHandler() {
                override fun startElement(uri: String?, local: String?, nom: String, a: Attributes?) {
                    when (nom.substringAfter(':')) {
                        "si" -> { dansSi = true; texte.clear() }
                        "t" -> if (dansSi) dansT = true
                    }
                }
                override fun characters(ch: CharArray, debut: Int, longueur: Int) {
                    if (dansT) texte.append(ch, debut, longueur)
                }
                override fun endElement(uri: String?, local: String?, nom: String) {
                    when (nom.substringAfter(':')) {
                        "t" -> dansT = false
                        "si" -> { dansSi = false; res += texte.toString() }
                    }
                }
            },
        )
        return res
    }

    /** « C12 » → 2 (colonne C, à partir de 0). */
    private fun colonne(ref: String?): Int? {
        val lettres = ref?.takeWhile { it.isLetter() }?.uppercase() ?: return null
        if (lettres.isEmpty()) return null
        return lettres.fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) } - 1
    }

    private fun lireFeuille(xml: ByteArray, partages: List<String>): List<List<String>> {
        val lignes = mutableListOf<List<String>>()
        var ligne = mutableMapOf<Int, String>()
        var col = 0
        var type: String? = null
        val valeur = StringBuilder()
        var dansValeur = false
        sax().parse(
            ByteArrayInputStream(xml),
            object : DefaultHandler() {
                override fun startElement(uri: String?, local: String?, nom: String, a: Attributes?) {
                    when (nom.substringAfter(':')) {
                        "row" -> { ligne = mutableMapOf(); col = 0 }
                        "c" -> {
                            col = colonne(a?.getValue("r")) ?: (ligne.keys.maxOrNull()?.plus(1) ?: 0)
                            type = a?.getValue("t")
                            valeur.clear()
                        }
                        "v", "t" -> dansValeur = true
                    }
                }
                override fun characters(ch: CharArray, debut: Int, longueur: Int) {
                    if (dansValeur) valeur.append(ch, debut, longueur)
                }
                override fun endElement(uri: String?, local: String?, nom: String) {
                    when (nom.substringAfter(':')) {
                        "v", "t" -> dansValeur = false
                        "c" -> {
                            val brut = valeur.toString()
                            ligne[col] = if (type == "s") partages.getOrElse(brut.trim().toIntOrNull() ?: -1) { "" } else brut
                        }
                        "row" -> {
                            val n = (ligne.keys.maxOrNull() ?: -1) + 1
                            lignes += (0 until n).map { ligne[it].orEmpty() }
                        }
                    }
                }
            },
        )
        return lignes
    }

    /** Date Excel (nombre de jours depuis le 30/12/1899, fraction = heure) → date-heure. */
    fun dateExcel(n: Double): LocalDateTime {
        val jours = Math.floor(n).toLong()
        val secondes = ((n - jours) * 86_400).roundToLong()
        return LocalDate.of(1899, 12, 30).plusDays(jours).atStartOfDay().plusSeconds(secondes)
    }

    /**
     * Classeur Enedis → texte « date;valeur » que [Linky.lire] comprend. Les lignes de titre sont gardées
     * (elles disent l'unité : W, Wh, kWh) ; chaque ligne de mesure = première cellule qui est une date
     * (texte ou nombre Excel) + première cellule numérique qui suit.
     */
    fun versLinky(lignes: List<List<String>>): String {
        val sortie = StringBuilder()
        for (l in lignes) {
            var date: String? = null
            var valeur: String? = null
            val cellules = l.map { it.trim() }
            if (cellules.all { it.isEmpty() }) continue
            for ((i, c) in cellules.withIndex()) {
                val n = c.replace(',', '.').replace(" ", "").toDoubleOrNull()
                if (date == null) {
                    date = dateDeCellule(c)
                    if (date == null && c.isNotEmpty()) sortie.append(c).append(' ')
                } else if (valeur == null && finDeCellule(date, c, cellules.drop(i + 1)) != null) {
                    // Colonnes « Début » et « Fin » : l'horodate retenue est la fin, comme dans les CSV d'Enedis.
                    date = finDeCellule(date, c, cellules.drop(i + 1))
                } else if (valeur == null && date.endsWith("T00:00:00") && heureDeCellule(c, n, cellules.drop(i + 1)) != null) {
                    // Date et heure dans deux colonnes (heure en texte ou en fraction de jour Excel).
                    date = date.removeSuffix("00:00:00") + heureDeCellule(c, n, cellules.drop(i + 1))
                } else if (valeur == null && n != null) {
                    valeur = c.replace(" ", "")
                }
            }
            if (date != null && valeur != null) sortie.append('\n').append(date).append(';').append(valeur).append('\n')
            else sortie.append('\n')
        }
        return sortie.toString()
    }

    /**
     * Seconde date de la ligne (colonne « Fin ») : postérieure au début d'un jour au plus, et suivie d'une valeur.
     * Sans cette dernière condition, une consommation journalière de 46 000 Wh passerait pour une date Excel.
     */
    private fun finDeCellule(debut: String, c: String, suite: List<String>): String? {
        val fin = dateDeCellule(c) ?: return null
        if (suite.none { it.replace(',', '.').replace(" ", "").toDoubleOrNull() != null }) return null
        val d = runCatching { java.time.LocalDateTime.parse(debut.take(19)) }.getOrNull() ?: return null
        val f = runCatching { java.time.LocalDateTime.parse(fin.take(19)) }.getOrNull() ?: return null
        return fin.takeIf { f.isAfter(d) && !f.isAfter(d.plusDays(1)) }
    }

    /** « 6:30 » ou fraction Excel (0,27 = 6h30) suivie d'une valeur numérique → « 06:30:00 ». */
    private fun heureDeCellule(c: String, n: Double?, suite: List<String>): String? {
        if (heure.matches(c)) return c.padStart(5, '0').let { if (it.length == 5) "$it:00" else it.padStart(8, '0') }
        if (n == null || n <= 0.0 || n >= 1.0) return null
        if (suite.none { it.replace(',', '.').replace(" ", "").toDoubleOrNull() != null }) return null
        val s = (n * 86_400).roundToLong()
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
    }

    private val heure = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
    private val isoDate = Regex("""^\d{4}-\d{2}-\d{2}([T ]\d{2}:\d{2}(:\d{2})?.*)?$""")
    private val frDate = Regex("""^\d{2}/\d{2}/\d{4}( \d{2}:\d{2}(:\d{2})?)?$""")

    private fun dateDeCellule(c: String): String? {
        if (c.isEmpty()) return null
        if (isoDate.matches(c)) return c.replace(' ', 'T').let { if (it.length == 10) it + "T00:00:00" else it }
        if (frDate.matches(c)) {
            val h = c.drop(11).ifEmpty { "00:00:00" }.let { if (it.length == 5) "$it:00" else it }
            return "${c.substring(6, 10)}-${c.substring(3, 5)}-${c.substring(0, 2)}T$h"
        }
        // Nombre Excel plausible pour une date entre 1990 et 2100.
        val n = c.toDoubleOrNull() ?: return null
        if (n !in 32_874.0..73_051.0) return null
        return dateExcel(n).toString().let { if (it.length == 16) "$it:00" else it }
    }
}
