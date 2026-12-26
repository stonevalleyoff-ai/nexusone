package fr.rbb.nexuspoche.voix

import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Ce qui donne le son du micro, bloc par bloc ; null si rien n'arrive pour l'instant. */
interface Source : Closeable {
    fun suivant(): FloatArray?
}

class Oreille(val transcripteur: Transcripteur, val presence: Presence) : Closeable {
    override fun close() { transcripteur.close(); presence.close() }
}

/**
 * Écouter une question, dire une réponse. L'oreille et la voix s'ouvrent au premier besoin et restent en mémoire
 * jusqu'à [fermer]. [ecouter], [finirDeDire] et [fermer] s'appellent depuis un seul et même fil ; [conclure], [annuler]
 * et [taire] depuis n'importe où.
 */
class Conversation(
    private val ouvrirOreille: () -> Oreille,
    private val ouvrirVoix: () -> Synthese,
    private val ouvrirMicro: () -> Source,
    private val ouvrirSortie: (Int) -> HautParleur,
) {
    constructor(dossier: File) : this({ Oreille(Kroko(dossier), Silero(dossier)) }, { Piper(dossier) }, { Micro() }, { Enceinte(it) })

    private enum class Ordre { ECOUTER, CONCLURE, ANNULER }

    private var oreille: Oreille? = null
    private var voix: Synthese? = null
    @Volatile private var ordre = Ordre.ANNULER
    @Volatile private var bouche: Bouche? = null

    /** À appeler avant [ecouter], pour qu'un [annuler] venu entre les deux ne soit pas oublié. */
    fun autoriser() { ordre = Ordre.ECOUTER }

    /** Ouvre l'oreille d'avance, pour que les mots s'affichent dès la première question. */
    fun preparer() { if (oreille == null) oreille = ouvrirOreille() }

    /** Le texte entendu, vide si personne n'a parlé, null si l'écoute a été annulée. */
    fun ecouter(signal: Boolean, surPret: () -> Unit, surTexte: (String) -> Unit): String? {
        if (signal) biper()
        if (ordre == Ordre.ANNULER) return null
        // Le micro d'abord : ce qui est dit pendant que l'oreille s'ouvre n'est pas perdu.
        val ecoute = ouvrirMicro().use { micro ->
            preparer()
            val o = oreille!!
            o.transcripteur.recommencer()
            o.presence.recommencer()
            surPret()
            val e = Ecoute(o.transcripteur, o.presence)
            var affiche = ""
            while (ordre == Ordre.ECOUTER) {
                val suite = e.entendre(micro.suivant() ?: continue)
                e.texte.let { if (it != affiche) { affiche = it; surTexte(it) } }
                if (suite == Ecoute.Suite.RIEN) return ""
                if (suite == Ecoute.Suite.FINIE) break
            }
            e
        }
        return if (ordre == Ordre.ANNULER) null else ecoute.finir()
    }

    /** La question est finie : inutile d'attendre le silence. */
    fun conclure() { if (ordre == Ordre.ECOUTER) ordre = Ordre.CONCLURE }

    fun annuler() { ordre = Ordre.ANNULER }

    fun parler(surPremierSon: () -> Unit): Bouche =
        Bouche({ synchronized(this) { voix ?: ouvrirVoix().also { voix = it } } }, ouvrirSortie, surPremierSon).also { bouche = it }

    /** Attend la dernière phrase. Rend ce qui a mal marché, ou null. */
    fun finirDeDire(): Throwable? {
        val b = bouche ?: return null
        b.finir()
        bouche = null
        return b.echec
    }

    fun taire() { bouche?.couper() }

    fun fermer() {
        taire()
        finirDeDire()
        oreille?.close(); oreille = null
        voix?.close(); voix = null
    }

    /** « À toi » : en mains libres, on ne regarde pas forcément l'écran. */
    private fun biper() {
        val hz = 22_050
        val n = hz / 9
        ouvrirSortie(hz).use { s ->
            s.jouer(FloatArray(n) { (0.18 * sin(2 * PI * 660 * it / hz) * minOf(1.0, it / 400.0, (n - it) / 400.0)).toFloat() })
            s.attendreLaFin()
        }
    }

    companion object {
        /** Mémoire prise par l'oreille et la voix ensemble, mesurée sur un PC. */
        const val MEMOIRE = 300_000_000L
    }
}
