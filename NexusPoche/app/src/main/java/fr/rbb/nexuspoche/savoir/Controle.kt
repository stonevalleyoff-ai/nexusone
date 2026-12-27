package fr.rbb.nexuspoche.savoir

/** Compare ce que le modèle a écrit aux extraits qu'il devait expliquer. */
object Controle {
    /** « 4 807 », « 1,52 », « 2026 » ; « 16, 2026 » en fait deux. */
    private val NOMBRE = Regex("(?<!\\d)\\d{1,3}(?:[ \\u00a0\\u202f]\\d{3})+(?!\\d)(?:[.,]\\d{1,2}(?!\\d))?|\\d+(?:[.,]\\d+)*")
    private val DECIMALE = Regex("[.,](\\d{1,2})$")
    private val ESPACE = Regex("(?<=[.!?:])\\s+|\\n+")
    private val MOT = Regex("\\p{L}+")

    /** « 8,50 » et « 8,5 » sont le même nombre, « 1,52 » et « 152 » non. */
    private fun valeur(nombre: String): String {
        val fin = DECIMALE.find(nombre)
        val entier = (if (fin == null) nombre else nombre.substring(0, fin.range.first)).filter(Char::isDigit)
        val reste = fin?.groupValues?.get(1).orEmpty().trimEnd('0')
        return if (reste.isEmpty()) entier else "$entier,$reste"
    }

    private fun chiffres(texte: String) = NOMBRE.findAll(texte).map { valeur(it.value) }.toSet()

    /** Les nombres et les noms propres de [reponse] que ni les extraits ni la question n'écrivent. */
    fun inconnus(reponse: String, extraits: String, question: String): List<String> {
        val source = "$extraits $question"
        val nombres = chiffres(source)
        val mots = Demandes.simple(source).split(' ').map(Passages::racine).toSet()
        val trouves = linkedSetOf<String>()
        for (m in NOMBRE.findAll(reponse)) if (valeur(m.value) !in nombres) trouves += m.value.trim()
        for (phrase in reponse.split(ESPACE)) {
            val liste = MOT.findAll(phrase).map { it.value }.toList()
            liste.forEachIndexed { i, mot ->
                // En tête de phrase, la majuscule ne dit rien.
                if (mot.length > 3 && mot[0].isUpperCase() && i > 0 && Passages.racine(Demandes.simple(mot)) !in mots) trouves += mot
            }
        }
        return trouves.toList()
    }

    fun mise(inconnus: List<String>): String? = if (inconnus.isEmpty()) null
        else "À vérifier\u00a0: " + inconnus.take(4).joinToString(", ") { "«\u00a0$it\u00a0»" } + (if (inconnus.size == 1) " n'est pas" else " ne sont pas") + " dans l'extrait."
}
