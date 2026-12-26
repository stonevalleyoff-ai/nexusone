package fr.rbb.nexuspoche.moteur

/** Le pont vers `cpp/jni.cpp`. Les textes passent en octets UTF-8 : un jeton peut s'arrêter au milieu d'une lettre. */
internal object MoteurNatif {
    init {
        // Sur un PC, les essais donnent le chemin de la bibliothèque compilée pour lui.
        val essai = System.getProperty("nexus.moteur")
        if (essai != null) System.load(essai) else System.loadLibrary("nexuspoche")
    }

    external fun ouvrir(fichier: ByteArray, contexte: Int, fils: Int, econome: Boolean): Long
    external fun fermer(p: Long)
    external fun lire(p: Long, texte: ByteArray): Int
    external fun suivant(p: Long, etat: IntArray): ByteArray?
    external fun compter(p: Long, texte: ByteArray): Int
    external fun occupe(p: Long): Int
    external fun contexte(p: Long): Int
    external fun avancement(p: Long): Int
    external fun vider(p: Long)
    external fun garder(p: Long, fichier: ByteArray): Boolean
    external fun revenir(p: Long, fichier: ByteArray): Boolean
    external fun reglerFils(p: Long, fils: Int)
    external fun demanderArret(p: Long)
    external fun description(p: Long): ByteArray
}
