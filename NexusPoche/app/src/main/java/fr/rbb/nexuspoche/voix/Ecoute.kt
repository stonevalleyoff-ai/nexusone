package fr.rbb.nexuspoche.voix

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.io.File

/** Ce qui transforme le son en texte, au fur et à mesure. Le son : 16 000 échantillons par seconde, de -1 à 1. */
interface Transcripteur : Closeable {
    /** Oublie ce qui a été entendu, pour une nouvelle question. */
    fun recommencer()
    fun entendre(son: FloatArray)
    val texte: String

    /** Plus rien ne viendra : rend le texte définitif. */
    fun finir(): String
}

/** Kroko, par sherpa-onnx : 70 Mo, le français seulement, et assez rapide pour écrire pendant que la personne parle. */
class Kroko(private val dossier: File, fils: Int = 2) : Transcripteur {
    private fun d(nom: String) = File(dossier, "oreille/$nom").absolutePath
    private val moteur = OnlineRecognizer(null, OnlineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = HZ, featureDim = 80),
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(d("encoder.onnx"), d("decoder.onnx"), d("joiner.onnx")),
            tokens = d("tokens.txt"), numThreads = fils),
        enableEndpoint = false,
    ))
    private var flux: OnlineStream = moteur.createStream()

    override fun recommencer() {
        flux.release()
        flux = moteur.createStream()
    }

    override fun entendre(son: FloatArray) {
        flux.acceptWaveform(son, HZ)
        while (moteur.isReady(flux)) moteur.decode(flux)
    }

    override val texte get() = moteur.getResult(flux).text.trim()

    override fun finir(): String {
        entendre(FloatArray(HZ * 6 / 10))          // le dernier mot n'est écrit qu'avec un peu de silence derrière
        flux.inputFinished()
        while (moteur.isReady(flux)) moteur.decode(flux)
        return texte
    }

    override fun close() {
        flux.release()
        moteur.release()
    }

    companion object { const val HZ = 16_000 }
}

/** Dit s'il y a une voix dans une fenêtre de [FENETRE] échantillons. */
interface Presence : Closeable {
    fun recommencer()
    fun voix(fenetre: FloatArray): Boolean

    companion object { const val FENETRE = 512 }
}

/** Silero, par sherpa-onnx : 2 Mo, distingue une voix d'un bruit de fond. */
class Silero(dossier: File) : Presence {
    private val moteur = Vad(null, VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(model = File(dossier, "oreille/silence.onnx").absolutePath, windowSize = Presence.FENETRE),
        sampleRate = Kroko.HZ, numThreads = 1))

    override fun recommencer() = moteur.reset()
    override fun voix(fenetre: FloatArray) = moteur.compute(fenetre) > 0.5f
    override fun close() = moteur.release()
}

/**
 * Décide quand la question est finie : la personne s'est tue. Kroko n'écrit que toutes les 1,3 s : son texte ne dit pas
 * si elle parle encore, c'est le silence lui-même qu'on écoute. Le temps se compte en son reçu, pas à la montre : les
 * modèles peuvent s'ouvrir pendant que la personne parle, ils rattrapent ensuite sans rien couper.
 */
class Ecoute(private val oreille: Transcripteur, private val presence: Presence) {
    enum class Suite { CONTINUE, FINIE, RIEN }

    private var recu = 0L
    private var parole = 0L
    private var derniereVoix = 0L
    private var reste = FloatArray(0)
    val texte get() = oreille.texte

    fun entendre(son: FloatArray): Suite {
        oreille.entendre(son)
        reste += son
        while (reste.size >= Presence.FENETRE) {
            recu += Presence.FENETRE
            if (presence.voix(reste.copyOf(Presence.FENETRE))) { parole += Presence.FENETRE; derniereVoix = recu }
            reste = reste.copyOfRange(Presence.FENETRE, reste.size)
        }
        val silence = enMs(recu - derniereVoix)
        return when {
            enMs(parole) < CLIQUETIS_MS -> if (enMs(recu) >= PATIENCE_MS) Suite.RIEN else Suite.CONTINUE
            enMs(recu) >= PLUS_LONGUE_MS -> Suite.FINIE
            silence >= if (enMs(parole) < BREF_MS) HESITATION_MS else SILENCE_MS -> Suite.FINIE
            else -> Suite.CONTINUE
        }
    }

    fun finir() = oreille.finir()

    private fun enMs(echantillons: Long) = echantillons * 1000 / Kroko.HZ

    companion object {
        const val SILENCE_MS = 1_200L           // sur 85 vraies voix, aucune pause au milieu d'une phrase n'atteint 1 s
        const val HESITATION_MS = 2_000L        // un mot (« Euh… ») : la suite arrive sans doute
        const val BREF_MS = 500L
        const val CLIQUETIS_MS = 100L           // moins que ça n'est pas une voix
        const val PATIENCE_MS = 8_000L
        const val PLUS_LONGUE_MS = 45_000L
    }
}
