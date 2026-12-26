package fr.rbb.nexuspoche.moteur

import java.io.Closeable
import java.io.File
import java.io.IOException

/** Ce qu'un fil de discussion demande au modèle. Une interface, pour essayer le fil sans modèle. */
interface Moteur : Closeable {
    val contexte: Int
    val occupe: Int

    /** Part du texte déjà lue (0 à 100) : peut être demandée depuis un autre fil d'exécution. */
    val avancement: Int

    fun compter(texte: String): Int

    /** Fait lire [texte] à la suite ; renvoie le nombre de jetons lus. */
    @Throws(IOException::class, LectureArretee::class)
    fun lire(texte: String): Int

    /** Les octets du jeton suivant (parfois aucun), ou null quand le modèle a fini sa réponse. */
    @Throws(IOException::class)
    fun suivant(): ByteArray?

    fun vider()

    /** Retient ce qui vient d'être lu, pour y [revenir] sans le relire ; [fichier] le garde d'une ouverture à l'autre. */
    fun garder(fichier: File?): Boolean

    /** Remet le modèle juste après ce que [garder] a retenu (ou enregistré dans [fichier]) ; false si c'est impossible. */
    fun revenir(fichier: File?): Boolean

    fun reglerFils(fils: Int)

    /** Interrompt une lecture en cours, depuis un autre fil d'exécution. */
    fun demanderArret()
}

class LectureArretee : Exception("Lecture arrêtée")

/** Un modèle chargé en mémoire. À n'utiliser que depuis un seul fil d'exécution, sauf [avancement] et [demanderArret]. */
class MoteurLlama private constructor(private var p: Long) : Moteur {
    private val etat = IntArray(1)

    override val contexte get() = MoteurNatif.contexte(p)
    override val occupe get() = MoteurNatif.occupe(p)
    override val avancement get() = if (p == 0L) 0 else MoteurNatif.avancement(p)
    val description get() = MoteurNatif.description(p).decodeToString()

    override fun compter(texte: String) = MoteurNatif.compter(p, texte.encodeToByteArray())

    override fun lire(texte: String): Int = when (val n = MoteurNatif.lire(p, texte.encodeToByteArray())) {
        ARRETE -> throw LectureArretee()
        PLEIN -> throw IOException("La mémoire de la discussion est pleine.")
        in Int.MIN_VALUE..-1 -> throw IOException("Le modèle n'a pas pu lire le texte (erreur $n).")
        else -> n
    }

    override fun suivant(): ByteArray? {
        val octets = MoteurNatif.suivant(p, etat)
        if (octets == null && etat[0] < 0) {
            throw IOException(if (etat[0] == PLEIN) "La mémoire de la discussion est pleine." else "Le modèle s'est arrêté (erreur ${etat[0]}).")
        }
        return octets
    }

    override fun vider() = MoteurNatif.vider(p)
    override fun garder(fichier: File?) = MoteurNatif.garder(p, chemin(fichier))
    override fun revenir(fichier: File?) = MoteurNatif.revenir(p, chemin(fichier))
    private fun chemin(f: File?) = (f?.absolutePath ?: "").encodeToByteArray()
    override fun reglerFils(fils: Int) = MoteurNatif.reglerFils(p, fils)
    override fun demanderArret() { if (p != 0L) MoteurNatif.demanderArret(p) }
    override fun close() { val q = p; p = 0L; if (q != 0L) MoteurNatif.fermer(q) }

    companion object {
        private const val ARRETE = -1
        private const val PLEIN = -2

        /** Mémoire de la discussion, en jetons (environ 2 500 mots français). */
        const val CONTEXTE = 4096

        /** [econome] : cinq à huit fois moins de mémoire réservée, mais une lecture à peu près deux fois plus lente. */
        fun ouvrir(fichier: File, fils: Int, econome: Boolean = false, contexte: Int = if (econome) CONTEXTE / 2 else CONTEXTE): MoteurLlama {
            val p = MoteurNatif.ouvrir(fichier.absolutePath.encodeToByteArray(), contexte, fils, econome)
            if (p == 0L) throw IOException("Le modèle n'a pas pu être chargé : mémoire insuffisante ou fichier abîmé.")
            return MoteurLlama(p)
        }
    }
}
