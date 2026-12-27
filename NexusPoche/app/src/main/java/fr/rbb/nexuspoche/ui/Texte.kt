package fr.rbb.nexuspoche.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import fr.rbb.nexuspoche.savoir.Extrait

private val TITRE = Regex("^#{1,6}\\s+")
private val PUCE = Regex("^(\\s*)[*-]\\s+")
private val MARQUE = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`")

/** La mise en forme que les modèles emploient le plus (gras, titres, puces, code), sans signes parasites. */
fun misEnForme(texte: String): AnnotatedString = buildAnnotatedString {
    texte.lines().forEachIndexed { i, brute ->
        if (i > 0) append('\n')
        val titre = TITRE.containsMatchIn(brute)
        val ligne = PUCE.replace(TITRE.replace(brute, ""), "$1•  ")
        if (titre) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(ligne.replace("**", "")) }
            return@forEachIndexed
        }
        var fin = 0
        for (m in MARQUE.findAll(ligne)) {
            append(ligne.substring(fin, m.range.first))
            val gras = m.groupValues[1]
            if (gras.isNotEmpty()) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(gras) }
            else withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(m.groupValues[2]) }
            fin = m.range.last + 1
        }
        append(ligne.substring(fin))
    }
}

/** Un passage cité, avec la phrase qui répond en gras. */
internal fun passage(e: Extrait): AnnotatedString = buildAnnotatedString {
    append(e.texte)
    val i = if (e.cle.isEmpty() || e.cle == e.texte) -1 else e.texte.indexOf(e.cle)
    if (i >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), i, i + e.cle.length)
}
