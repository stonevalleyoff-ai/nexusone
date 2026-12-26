package fr.rbb.nexuspoche.voix

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.Closeable
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Ce qui fabrique la voix. */
interface Synthese : Closeable {
    val hz: Int
    fun dire(phrase: String): FloatArray
}

/** Piper, par sherpa-onnx, avec la voix de NEXUS sur PC (« siwis »). */
class Piper(private val dossier: File, fils: Int = 2) : Synthese {
    private fun d(nom: String) = File(dossier, "piper/$nom").absolutePath
    private val moteur = OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(
        vits = OfflineTtsVitsModelConfig(model = d("voix.onnx"), tokens = d("tokens.txt"), dataDir = d("espeak-ng-data")),
        numThreads = fils)))
    override val hz = moteur.sampleRate()
    override fun dire(phrase: String) = moteur.generate(phrase, 0, 1f).samples
    override fun close() = moteur.release()
}

/** Ce qui joue le son. */
interface HautParleur : Closeable {
    /** Attend tant qu'il y a déjà assez de son en réserve. */
    fun jouer(son: FloatArray)
    fun attendreLaFin()
    /** Coupe tout de suite, depuis n'importe quel fil. */
    fun couper()
}

/**
 * Dit des phrases à la suite. Une phrase se fabrique pendant que la précédente se joue : le silence entre les deux ne
 * dépend plus de la vitesse du téléphone, tant qu'il fabrique plus vite qu'il ne parle.
 */
class Bouche(private val synthese: () -> Synthese, private val ouvrir: (Int) -> HautParleur, private val surPremierSon: () -> Unit = {}) {
    private val phrases = LinkedBlockingQueue<String>()
    private val sons = LinkedBlockingQueue<FloatArray>(3)
    @Volatile private var hz = 0
    @Volatile private var coupee = false
    @Volatile private var sortie: HautParleur? = null
    @Volatile var echec: Throwable? = null
        private set

    private val fabrique = thread(name = "piper") {
        try {
            val s = synthese()                 // tout de suite : la voix s'ouvre pendant que la réponse se prépare
            hz = s.hz
            while (true) {
                val p = phrases.take()
                if (p === FIN || coupee) break
                sons.put(s.dire(p) + FloatArray(s.hz * PAUSE_MS / 1000))
            }
        } catch (e: InterruptedException) {
            // coupée
        } catch (e: Throwable) {
            echec = e
        }
        if (!coupee) runCatching { sons.put(RIEN) }
    }
    private val lecture = thread(name = "haut-parleur") {
        try {
            while (true) {
                val s = sons.take()
                if (s === RIEN || coupee) break
                val h = sortie ?: ouvrir(hz).also { sortie = it; surPremierSon() }
                if (coupee) break
                h.jouer(s)
            }
            if (!coupee) sortie?.attendreLaFin()
        } catch (e: InterruptedException) {
            // coupée
        } catch (e: Throwable) {
            echec = e
            fabrique.interrupt()
        } finally {
            sortie?.close()
        }
    }

    fun dire(phrase: String) { if (!coupee) phrases.put(phrase) }

    /** Plus rien à dire : rend la main quand la dernière phrase a été entendue, ou que tout a été coupé. */
    fun finir() {
        phrases.put(FIN)
        fabrique.join()
        lecture.join()
    }

    fun couper() {
        coupee = true
        sortie?.couper()
        fabrique.interrupt()
        lecture.interrupt()
    }

    private companion object {
        val FIN = String(charArrayOf('.'))          // reconnus par leur identité, pas par leur contenu
        val RIEN = FloatArray(0)
        const val PAUSE_MS = 160
    }
}
