package fr.rbb.nexuspoche.voix

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Le haut-parleur du téléphone (ou le casque branché). */
class Enceinte(private val hz: Int) : HautParleur {
    private val piste = AudioTrack.Builder()
        .setAudioAttributes(ATTRIBUTS)
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(hz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), hz / 2 * 2))
        .setTransferMode(AudioTrack.MODE_STREAM).build().also { check(it.state == AudioTrack.STATE_INITIALIZED) { "Le haut-parleur n'est pas disponible." } }
    private var ecrits = 0
    @Volatile private var coupe = false

    override fun jouer(son: FloatArray) {
        ecrire(ShortArray(son.size) { (son[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() })
    }

    private fun ecrire(pcm: ShortArray) {
        piste.play()
        var fait = 0
        while (fait < pcm.size && !coupe) {
            // Par petits bouts : une coupure ne doit pas attendre la fin d'une longue phrase.
            val n = piste.write(pcm, fait, minOf(BOUT, pcm.size - fait))
            if (n < 0) throw IllegalStateException("Le haut-parleur a refusé le son ($n).")
            fait += n
            ecrits += n
        }
    }

    override fun attendreLaFin() {
        val fin = ecrits
        // Du silence derrière : un son plus court que la réserve de la piste ne démarrerait pas. Et on ne l'arrête pas
        // avant la fin : une piste arrêtée annonce la position 0, on ne saurait plus où elle en est.
        ecrire(ShortArray(piste.bufferSizeInFrames))
        val limite = System.nanoTime() + (fin - piste.playbackHeadPosition).coerceAtLeast(0) * 1_000_000_000L / hz + 1_500_000_000
        while (!coupe && piste.playbackHeadPosition < fin && System.nanoTime() < limite) Thread.sleep(20)
    }

    override fun couper() {
        coupe = true
        runCatching { piste.pause(); piste.flush() }
    }

    override fun close() {
        runCatching { piste.pause(); piste.flush() }
        piste.release()
    }

    companion object {
        private const val BOUT = 2048
        val ATTRIBUTS: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}

/** Le micro, ouvert le temps d'une question. Rien n'est enregistré dans un fichier. */
@SuppressLint("MissingPermission")          // l'autorisation est demandée avant, dans MainActivity
class Micro : Source {
    private val prise = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Kroko.HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(AudioRecord.getMinBufferSize(Kroko.HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), Kroko.HZ))
    private val blocs = LinkedBlockingQueue<FloatArray>()
    @Volatile private var ouvert = true
    @Volatile private var panne = false
    private val prend: Thread

    init {
        if (prise.state != AudioRecord.STATE_INITIALIZED) { prise.release(); throw IllegalStateException(OCCUPE) }
        prise.startRecording()
        if (prise.recordingState != AudioRecord.RECORDSTATE_RECORDING) { prise.release(); throw IllegalStateException(OCCUPE) }
        // Dans son propre fil : le son s'accumule pendant que le modèle d'écoute s'ouvre, rien n'est perdu.
        prend = thread(name = "micro") {
            val tampon = ShortArray(BLOC)
            while (ouvert) {
                val n = prise.read(tampon, 0, BLOC)
                if (n < 0) { panne = true; break }
                if (n > 0) blocs.put(FloatArray(n) { tampon[it] / 32768f })
            }
        }
    }

    /** Le bloc suivant, ou null si rien n'arrive pendant une demi-seconde. */
    override fun suivant(): FloatArray? = blocs.poll(500, TimeUnit.MILLISECONDS) ?: if (panne) throw IllegalStateException(OCCUPE) else null

    override fun close() {
        ouvert = false
        runCatching { prise.stop() }
        prend.join(1_000)
        prise.release()
    }

    private companion object {
        const val BLOC = Kroko.HZ / 10
        const val OCCUPE = "Le micro ne répond pas. Une autre appli s'en sert peut-être."
    }
}

/** Met la musique en pause pendant la conversation, et prévient si une autre appli (un appel) prend le son. */
class PriseDeParole(app: Context, surPerte: () -> Unit) {
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val demande = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(Enceinte.ATTRIBUTS)
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) surPerte() }.build()
    private var prise = false

    fun prendre() { if (!prise) prise = audio.requestAudioFocus(demande) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
    fun rendre() { if (prise) { audio.abandonAudioFocusRequest(demande); prise = false } }
}
