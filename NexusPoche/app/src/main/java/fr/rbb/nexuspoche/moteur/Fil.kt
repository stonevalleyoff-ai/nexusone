package fr.rbb.nexuspoche.moteur

import java.io.File
import java.security.MessageDigest

/** Une question et sa réponse. */
data class Echange(val question: String, val reponse: String)

/** Ce que le modèle a mis comme temps, pour l'afficher sous chaque réponse. */
data class Chrono(val jetonsLus: Int, val lectureMs: Long, val jetonsEcrits: Int, val ecritureMs: Long, val mots: Int) {
    /** Attente avant le premier mot. */
    val attenteS get() = lectureMs / 1000.0
    val motsParSeconde get() = if (ecritureMs > 0) mots * 1000.0 / ecritureMs else 0.0
    val jetonsParSeconde get() = if (ecritureMs > 0) jetonsEcrits * 1000.0 / ecritureMs else 0.0
}

enum class Fin { TERMINEE, ARRETEE, COUPEE, REPETEE }

data class Reponse(val texte: String, val fin: Fin, val chrono: Chrono)

class QuestionTropLongue : Exception("Ton message est trop long pour ce petit modèle : coupe-le en plusieurs parties.")

/** Les marques par lesquelles chaque famille de modèles sépare les tours de parole. */
enum class Dialogue(val debut: String, val fin: String, val modele: String, val amorce: String) {
    GEMMA("<|turn>", "<turn|>", "model", ""),

    /** Qwen réfléchit par écrit avant de répondre ; sur un téléphone, l'attente serait trop longue : on saute cette étape. */
    QWEN("<|im_start|>", "<|im_end|>", "assistant", "<think>\n\n</think>\n\n"),

    LFM("<|im_start|>", "<|im_end|>", "assistant", "");

    /** Une question telle que le modèle l'attend, prête à recevoir sa réponse. */
    fun question(texte: String) = "${debut}user\n$texte$fin\n$debut$modele\n$amorce"
}

/**
 * Le fil de la discussion. Le modèle garde en mémoire ce qu'il a déjà lu : à chaque question, il ne lit que la
 * question, pas toute la discussion (sur un téléphone, relire coûte plus cher qu'écrire). Quand la mémoire est
 * pleine, ou quand on [reprendre] une ancienne discussion, le fil repart avec les derniers échanges seulement.
 *
 * La consigne est la même à chaque fois : le modèle la lit une fois, d'avance si on appelle [preparer], et la retient
 * dans [reserve] pour les ouvertures suivantes.
 */
class Fil(
    private val moteur: Moteur,
    private val dialogue: Dialogue,
    private val consigne: () -> String,
    private val reponseMax: Int = 700,
    private val reserve: File? = null,
    /** Ce dont dépend la consigne lue, en plus de son texte : le modèle, le mode, la version de l'appli. */
    private val cle: String = "",
    /** Jetons d'échanges passés que le modèle relit au plus : à 7 jetons par seconde, 450 prennent déjà une minute. */
    private val relecture: Int = 450,
    private val horloge: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val echanges = mutableListOf<Echange>()
    private var aRelire = true      // la mémoire du modèle ne correspond plus au fil (nouveau, arrêté, plein)
    private var jointure = ""       // ce qui sépare la mémoire du modèle de la prochaine question
    private var ajout = false       // la jointure contient des échanges que le modèle n'a pas encore lus
    private var teteLue: String? = null

    val historique: List<Echange> get() = echanges
    val aPreparer get() = aRelire || ajout

    fun recommencer() = reprendre(emptyList())

    /** Repart d'une discussion déjà eue. */
    fun reprendre(passes: List<Echange>) {
        echanges.clear()
        echanges += passes
        aRelire = true
    }

    /** Ajoute au fil un échange que le modèle n'a pas écrit : une réponse du code, ou un ancien échange. Il le lira avec la suite. */
    fun ajouter(e: Echange) {
        echanges += e
        if (aRelire) return
        jointure += bloc(e)
        ajout = true
    }

    /** Remet un ancien échange dans la discussion, s'il n'y est pas déjà. */
    fun rappeler(e: Echange) { if (e !in echanges) ajouter(e) }

    /** À appeler quand autre chose s'est servi du modèle : le fil relira ce dont il a besoin à la prochaine question. */
    fun relire() { aRelire = true }

    /** Lit d'avance tout ce qui précède la prochaine question, pour que la réponse n'ait plus à l'attendre. */
    fun preparer() {
        if (!aPreparer) return
        val suite = if (aRelire) recents(0) else jointure
        val tout = aRelire
        aRelire = true                  // interrompu, le modèle n'aurait lu qu'un morceau
        if (tout) lireTete()
        if (suite.isNotEmpty()) moteur.lire(suite)
        lu()
    }

    private fun lu() { jointure = ""; ajout = false; aRelire = false }

    /**
     * Pose [question] et rend la réponse complète. [surTexte] reçoit la réponse au fur et à mesure et renvoie false
     * pour l'arrêter. Une question dont la lecture est arrêtée ([LectureArretee]) est oubliée.
     * [rappel] : quelques mots donnés au modèle après cette question, et qu'il n'aura pas à relire plus tard.
     * [debut] : l'instant où la personne a envoyé sa question, si elle a dû attendre avant d'arriver ici.
     */
    fun repondre(question: String, debut: Long = horloge(), rappel: String? = null, surTexte: (String) -> Boolean): Reponse {
        val tour = tour(if (rappel == null) question else "$question\n($rappel)")
        val besoin = moteur.compter(tour) + reponseMax
        if (!aRelire && moteur.occupe + besoin + (if (ajout) moteur.compter(jointure) else 0) >= moteur.contexte) aRelire = true
        val lus: Int
        try {
            lus = if (aRelire) {
                val suite = recents(besoin) + tour
                lireTete() + moteur.lire(suite)
            } else {
                moteur.lire(jointure + tour)
            }
        } catch (e: Exception) {
            aRelire = true
            throw e
        }
        lu()
        val lu = horloge()

        val flux = Utf8()
        val texte = StringBuilder()
        var ecrits = 0
        var fin = Fin.COUPEE
        try {
            while (ecrits < reponseMax) {
                val octets = moteur.suivant()
                if (octets == null) { fin = Fin.TERMINEE; break }
                ecrits++
                val morceau = flux.ajouter(octets)
                if (morceau.isEmpty()) continue
                texte.append(morceau)
                if (!surTexte(texte.toString().trimStart())) { fin = Fin.ARRETEE; break }
                if (morceau.contains('\n') && tourneEnRond(texte)) { fin = Fin.REPETEE; break }
            }
        } catch (e: Exception) {
            aRelire = true
            throw e
        }
        jointure = if (fin == Fin.TERMINEE) "\n" else "${dialogue.fin}\n"
        val propre = texte.toString().trim()
        echanges += Echange(question, propre)
        return Reponse(propre, fin, Chrono(lus, lu - debut, ecrits, horloge() - lu, compterMots(propre)))
    }

    private fun tete() = "${dialogue.debut}system\n${consigne()}${dialogue.fin}\n"

    /** Met la consigne, et elle seule, dans la mémoire du modèle. Renvoie le nombre de jetons qu'il a fallu lire. */
    private fun lireTete(): Int {
        val tete = tete()
        val fichier = reserve?.let { File(it, "consigne-" + empreinte(cle + "\n" + tete) + ".etat") }
        val dejaLue = if (tete == teteLue) moteur.revenir(null) else fichier?.isFile == true && moteur.revenir(fichier)
        teteLue = null
        var lus = 0
        if (!dejaLue) {
            reserve?.listFiles()?.forEach { it.delete() }         // celles d'hier, ou d'une autre version
            reserve?.mkdirs()
            moteur.vider()
            lus = moteur.lire(tete)
            if (!moteur.garder(fichier)) return lus
        }
        teteLue = tete
        return lus
    }

    /** Les derniers échanges, une fois la consigne lue : le tout dernier s'il tient dans la moitié de la mémoire, et ceux d'avant sans dépasser [relecture]. */
    private fun recents(besoin: Int): String {
        var libre = moteur.contexte - moteur.compter(tete()) - besoin - 8
        if (libre < 0) throw QuestionTropLongue()
        libre = minOf(libre, moteur.contexte / 2)
        val gardes = ArrayDeque<String>()
        var pris = 0
        for (e in echanges.asReversed()) {
            val bloc = bloc(e)
            pris += moteur.compter(bloc)
            if (pris > if (gardes.isEmpty()) libre else minOf(libre, relecture)) break
            gardes.addFirst(bloc)
        }
        return gardes.joinToString("")
    }

    private fun bloc(e: Echange) = "${tour(e.question)}${neutre(e.reponse)}${dialogue.fin}\n"

    private fun tour(question: String) = dialogue.question(neutre(question))

    companion object {
        private fun empreinte(texte: String) = MessageDigest.getInstance("SHA-256").digest(texte.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)

        private val MARQUE = Regex("<(?=[^\\s<>]{1,40}>)")

        /** Un message ne peut pas se faire passer pour la consigne : les marques du modèle perdent leur sens. */
        internal fun neutre(texte: String) = texte.replace(MARQUE, "< ")

        internal fun compterMots(texte: String) = texte.split(Regex("\\s+")).count { m -> m.any { it.isLetterOrDigit() } }

        /** Vrai si la dernière ligne complète, assez longue pour compter, est écrite pour la troisième fois. */
        internal fun tourneEnRond(texte: CharSequence): Boolean {
            val lignes = texte.lines().map { it.trim() }.dropLast(1).filter { it.isNotEmpty() }
            val derniere = lignes.lastOrNull() ?: return false
            return derniere.length >= 25 && lignes.count { it == derniere } >= 3
        }
    }
}

/** Recolle les lettres coupées entre deux jetons. */
class Utf8 {
    private var reste = ByteArray(0)

    fun ajouter(octets: ByteArray): String {
        val tout = reste + octets
        val complet = tout.size - incomplets(tout)
        reste = tout.copyOfRange(complet, tout.size)
        return tout.decodeToString(0, complet)
    }

    /** Nombre d'octets, à la fin, qui commencent une lettre sans la terminer. */
    private fun incomplets(t: ByteArray): Int {
        for (recul in 1..minOf(3, t.size)) {
            val o = t[t.size - recul].toInt() and 0xFF
            if (o and 0xC0 == 0x80) continue                 // octet de suite : le début est plus tôt
            val longueur = when { o >= 0xF0 -> 4; o >= 0xE0 -> 3; o >= 0xC0 -> 2; else -> 1 }
            return if (longueur > recul) recul else 0
        }
        return 0
    }
}
