package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Impression
import fr.rbb.tableaudebord.model.Lettre

/**
 * Mise en page A4 des documents à imprimer préparés par Claude. Tout le texte vient d'un fichier écrit par
 * Claude : il est échappé, puis seule une petite partie du Markdown est reconnue (titres, gras, italique,
 * listes, tableaux, filets). Aucun script, aucune image distante : la page s'affiche sans réseau.
 */
object Impressions {

    /** Une impression montrable : un fichier Drive, un courrier ou un contenu. */
    fun utilisable(i: Impression): Boolean =
        i.titre.isNotBlank() && (!i.driveId.isNullOrBlank() || !i.contenu.isNullOrBlank() || (i.lettre?.corps?.isNotBlank() == true))

    fun estCourrier(i: Impression): Boolean = i.lettre != null || i.modele == "lettre" || i.modele == "recommande"

    fun estRecommande(i: Impression): Boolean = i.modele == "recommande" || i.lettre?.recommande == true

    /**
     * Où envoyer ce courrier sans l'imprimer : La Poste importe un PDF, l'imprime, le met sous pli et le distribue.
     * L'appli ne fait qu'ouvrir la page : l'import, l'adresse et le paiement restent entre les mains de l'utilisateur.
     */
    fun lienLaPoste(i: Impression): String =
        if (estRecommande(i)) "https://www.laposte.fr/lettre-recommandee-en-ligne" else "https://www.laposte.fr/envoi-courrier-en-ligne"

    /** Les autres PDF préparés pour la même démarche (même « lie_a ») : les pièces jointes à envoyer avec le courrier. */
    fun piecesAvec(i: Impression, liste: List<Impression>): List<Impression> =
        if (i.lieA.isNullOrBlank()) emptyList()
        else liste.filter { it.id != i.id && it.lieA == i.lieA && !it.driveId.isNullOrBlank() && !estCourrier(it) }

    /** La page complète, prête pour la WebView puis l'impression. */
    fun html(i: Impression): String {
        val corps = buildString {
            val l = i.lettre
            // Le titre en haut de page, sauf si le contenu commence déjà par le sien.
            if (l != null) append(lettre(l, estRecommande(i)))
            else if (i.contenu?.trimStart()?.startsWith("# ") != true) append("<h1>").append(echapper(i.titre)).append("</h1>")
            if (!i.contenu.isNullOrBlank()) append(markdown(i.contenu))
        }
        return """<!doctype html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${echapper(i.titre)}</title><style>${style(i.paysage)}</style></head>
<body${if (i.lettre != null) " class=\"lettre\"" else ""}>$corps</body></html>"""
    }

    private fun style(paysage: Boolean) = """
@page { size: A4${if (paysage) " landscape" else ""}; margin: 18mm 18mm 20mm 20mm; }
* { box-sizing: border-box; }
html { background: #fff; }
body { font-family: "Noto Serif", Georgia, serif; font-size: 11.5pt; line-height: 1.45; color: #111; margin: 0; padding: 12px; }
@media print { body { padding: 0; } }
h1 { font-size: 17pt; margin: 0 0 10pt; }
h2 { font-size: 13.5pt; margin: 14pt 0 6pt; }
h3 { font-size: 12pt; margin: 12pt 0 4pt; }
p { margin: 0 0 8pt; }
ul, ol { margin: 0 0 8pt 18pt; padding: 0; }
li { margin: 0 0 3pt; }
hr { border: 0; border-top: 1px solid #999; margin: 12pt 0; }
table { border-collapse: collapse; width: 100%; margin: 4pt 0 10pt; page-break-inside: auto; }
tr { page-break-inside: avoid; }
th, td { border: 1px solid #777; padding: 5pt 6pt; vertical-align: top; text-align: left; }
th { background: #eee; }
ul.cases { list-style: none; margin-left: 2pt; }
.case { display: inline-block; width: 10pt; height: 10pt; border: 1px solid #333; margin-right: 6pt; vertical-align: -1pt;
  font-size: 8pt; line-height: 9pt; text-align: center; }
.exp { white-space: pre-line; min-height: 30mm; }
.dest { white-space: pre-line; margin: 6mm 0 10mm 85mm; min-height: 28mm; }
.date { text-align: right; margin-bottom: 8mm; }
.mention { font-weight: bold; text-transform: uppercase; letter-spacing: .3pt; margin-bottom: 4pt; }
.refs { margin-bottom: 4pt; }
.objet { font-weight: bold; margin-bottom: 8mm; }
.signature { margin: 10mm 0 0 85mm; min-height: 25mm; }
.pj { margin-top: 10mm; font-size: 10pt; }
"""

    private fun lettre(l: Lettre, recommande: Boolean): String = buildString {
        append("<div class=\"exp\">").append(l.expediteur.joinToString("\n") { echapper(it) }).append("</div>")
        append("<div class=\"dest\">")
        if (recommande) append("<div class=\"mention\">Lettre recommandée").append(if (l.accuseReception) " avec accusé de réception" else "").append("</div>")
        append(l.destinataire.joinToString("\n") { echapper(it) }).append("</div>")
        if (!l.lieuDate.isNullOrBlank()) append("<div class=\"date\">").append(echapper(l.lieuDate)).append("</div>")
        l.references.filter { it.isNotBlank() }.forEach { append("<div class=\"refs\">").append(enLigne(it)).append("</div>") }
        if (!l.objet.isNullOrBlank()) append("<div class=\"objet\">Objet : ").append(enLigne(l.objet)).append("</div>")
        if (!l.formule.isNullOrBlank()) append("<p>").append(echapper(l.formule)).append("</p>")
        append(markdown(l.corps))
        append("<div class=\"signature\">").append(echapper(l.signature ?: l.expediteur.firstOrNull().orEmpty())).append("</div>")
        val pj = l.piecesJointes.filter { it.isNotBlank() }
        if (pj.isNotEmpty()) {
            append("<div class=\"pj\"><b>Pièce").append(if (pj.size > 1) "s jointes" else " jointe").append(" :</b><ul>")
            pj.forEach { append("<li>").append(enLigne(it)).append("</li>") }
            append("</ul></div>")
        }
    }

    /** Markdown simple → HTML sûr. */
    fun markdown(texte: String): String {
        val sortie = StringBuilder()
        val lignes = texte.replace("\r\n", "\n").split('\n')
        var i = 0
        val paragraphe = mutableListOf<String>()
        fun finirParagraphe() {
            if (paragraphe.isNotEmpty()) {
                sortie.append("<p>").append(paragraphe.joinToString("<br>") { enLigne(it) }).append("</p>")
                paragraphe.clear()
            }
        }
        while (i < lignes.size) {
            val brute = lignes[i]
            val l = brute.trim()
            when {
                l.isEmpty() -> { finirParagraphe(); i++ }
                l.startsWith("#") -> {
                    finirParagraphe()
                    val niveau = l.takeWhile { it == '#' }.length.coerceIn(1, 3)
                    sortie.append("<h$niveau>").append(enLigne(l.trimStart('#').trim())).append("</h$niveau>")
                    i++
                }
                l == "---" || l == "***" || l == "___" -> { finirParagraphe(); sortie.append("<hr>"); i++ }
                l.startsWith("|") -> {
                    finirParagraphe()
                    val bloc = mutableListOf<String>()
                    while (i < lignes.size && lignes[i].trim().startsWith("|")) { bloc += lignes[i].trim(); i++ }
                    sortie.append(tableau(bloc))
                }
                PUCE.matches(l) || NUMERO.matches(l) -> {
                    finirParagraphe()
                    val ordonnee = NUMERO.matches(l)
                    val cases = !ordonnee && CASE.matches(PUCE.matchEntire(l)!!.groupValues[1])
                    sortie.append(if (ordonnee) "<ol>" else if (cases) "<ul class=\"cases\">" else "<ul>")
                    while (i < lignes.size) {
                        val x = lignes[i].trim()
                        val m = (if (ordonnee) NUMERO else PUCE).matchEntire(x) ?: break
                        sortie.append("<li>").append(element(m.groupValues[1])).append("</li>")
                        i++
                    }
                    sortie.append(if (ordonnee) "</ol>" else "</ul>")
                }
                else -> { paragraphe += l; i++ }
            }
        }
        finirParagraphe()
        return sortie.toString()
    }

    private val PUCE = Regex("[-*•]\\s+(.*)")
    private val NUMERO = Regex("\\d{1,2}[.)]\\s+(.*)")
    private val CASE = Regex("\\[( |x|X)]\\s+(.*)")
    private val SEPARATEUR = Regex("\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?")

    /** « [ ] lait » : une case à cocher sur papier. */
    private fun element(t: String): String {
        val m = CASE.matchEntire(t) ?: return enLigne(t)
        return "<span class=\"case\">${if (m.groupValues[1].isBlank()) "" else "✓"}</span>" + enLigne(m.groupValues[2])
    }

    private fun cellules(ligne: String): List<String> = ligne.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private fun tableau(bloc: List<String>): String {
        val entete = bloc.size >= 2 && SEPARATEUR.matches(bloc[1])
        val lignes = bloc.filterIndexed { n, _ -> !(entete && n == 1) }
        val largeur = lignes.maxOf { cellules(it).size }
        return buildString {
            append("<table>")
            lignes.forEachIndexed { n, l ->
                val balise = if (entete && n == 0) "th" else "td"
                append("<tr>")
                val c = cellules(l)
                for (k in 0 until largeur) append("<$balise>").append(enLigne(c.getOrElse(k) { "" })).append("</$balise>")
                append("</tr>")
            }
            append("</table>")
        }
    }

    /** Gras et italique dans une ligne, après échappement. */
    fun enLigne(t: String): String = echapper(t)
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
        .replace(Regex("(?<![\\w*])_(.+?)_(?![\\w*])"), "<i>$1</i>")
        .replace(Regex("(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])"), "<i>$1</i>")

    fun echapper(t: String): String = buildString(t.length) {
        t.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /** Nom de fichier propre pour « Enregistrer au format PDF ». */
    fun nomFichier(i: Impression): String = java.text.Normalizer.normalize(i.titre.trim(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 _-]+"), " ").trim().replace(Regex("\\s+"), " ")
        .take(60).ifEmpty { "Document" }
}
