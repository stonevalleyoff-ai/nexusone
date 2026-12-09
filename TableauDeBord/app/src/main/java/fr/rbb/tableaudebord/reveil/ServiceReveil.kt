package fr.rbb.tableaudebord.reveil

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import fr.rbb.tableaudebord.R
import fr.rbb.tableaudebord.TdbApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.util.Locale

/**
 * Le réveil parlant : fait sonner la sonnerie d'alarme (volume progressif, vibration), puis lit le récap du jour
 * à voix haute (synthèse vocale du téléphone, sur le volume « Alarme »). Le récap se prépare pendant la sonnerie.
 */
class ServiceReveil : Service() {

    enum class Phase { AUCUNE, SONNE, PREPARE, PARLE }

    companion object {
        const val SONNER = "sonner"
        const val ECOUTER = "ecouter"
        const val TESTER = "tester"
        const val REPETER = "repeter"
        const val ARRETER = "arreter"

        const val CANAL = "reveil"
        private const val ID = 7
        private const val SONNERIE_AVANT_VOIX_MS = 30_000L
        private const val SONNERIE_MAX_MS = 10 * 60_000L

        private val _phase = MutableStateFlow(Phase.AUCUNE)
        val phase: StateFlow<Phase> = _phase.asStateFlow()
        private val _texte = MutableStateFlow<String?>(null)
        /** Texte en cours de lecture (affiché seulement si le téléphone est déverrouillé). */
        val texte: StateFlow<String?> = _texte.asStateFlow()

        fun creerCanal(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CANAL, "Réveil parlant", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Sonnerie du réveil et lecture du récap du jour."
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
            )
        }

        fun lancer(context: Context, action: String) {
            val i = Intent(context, ServiceReveil::class.java).setAction(action)
            androidx.core.content.ContextCompat.startForegroundService(context, i)
        }

        fun action(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getForegroundService(
            context, code, Intent(context, ServiceReveil::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun ecran(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 40,
            Intent(context, ActiviteReveil::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /**
         * Android a refusé de démarrer le service (téléphone très restrictif) : simple notification plein écran,
         * l'écran du réveil démarre le service lui-même.
         */
        @android.annotation.SuppressLint("MissingPermission")
        fun notificationSecours(context: Context) {
            creerCanal(context)
            val n = NotificationCompat.Builder(context, CANAL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Réveil")
                .setContentText("Touche pour écouter le récap du jour")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setFullScreenIntent(ecran(context), true)
                .setContentIntent(ecran(context))
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(ID, n) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as TdbApp
    private val config get() = ReglagesReveil(this).config

    private var lecteur: MediaPlayer? = null
    private var vibreur: Vibrator? = null
    private var tts: TextToSpeech? = null
    private var ttsPret = CompletableDeferred<Boolean>()
    private var preparation: Deferred<(LocalTime) -> String>? = null
    private var verrou: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private var minuterie: Job? = null
    private var lecture: Job? = null

    private val attributsAlarme = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ARRETER
        // Android exige l'affichage de la notification au démarrage, même pour arrêter.
        premierPlan(if (action == SONNER) Phase.SONNE else if (action == ARRETER || action == REPETER) _phase.value else Phase.PREPARE)
        when (action) {
            SONNER -> sonner()
            ECOUTER, TESTER -> parler()
            REPETER -> {
                PlanReveil.repeter(this, config.repetitionMinutes)
                terminer()
            }
            else -> {
                PlanReveil.annulerRepetition(this)
                terminer()
            }
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------------------
    // Notification
    // ---------------------------------------------------------------------------

    private fun notification(p: Phase): android.app.Notification {
        val heure = LocalTime.now().let { "%d:%02d".format(it.hour, it.minute) }
        val b = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Réveil · $heure")
            .setContentText(
                when (p) {
                    Phase.SONNE -> "Touche « Écouter » pour le récap du jour"
                    Phase.PREPARE -> "Préparation du récap…"
                    Phase.PARLE -> "Lecture du récap du jour…"
                    Phase.AUCUNE -> "Réveil"
                },
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(ecran(this))
        if (p == Phase.SONNE) {
            b.setFullScreenIntent(ecran(this), true)
            b.addAction(0, "Écouter", action(this, ECOUTER, 51))
            b.addAction(0, "Répéter ${config.repetitionMinutes} min", action(this, REPETER, 52))
        }
        b.addAction(0, "Arrêter", action(this, ARRETER, 53))
        return b.build()
    }

    private fun premierPlan(p: Phase) {
        creerCanal(this)
        ServiceCompat.startForeground(
            this, ID, notification(p),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
        )
    }

    private fun passer(p: Phase) {
        _phase.value = p
        if (p != Phase.AUCUNE) runCatching {
            getSystemService(NotificationManager::class.java).notify(ID, notification(p))
        }
    }

    // ---------------------------------------------------------------------------
    // Sonnerie
    // ---------------------------------------------------------------------------

    private fun sonner() {
        if (_phase.value == Phase.SONNE && lecteur != null) return
        // Le récap est déjà en cours de lecture (« Écouter » ou « Tester ») : pas de sonnerie par-dessus la voix.
        if (lecture?.isActive == true) {
            passer(_phase.value)
            return
        }
        tenirEveille()
        passer(Phase.SONNE)
        // Le récap se prépare (synchronisation Drive, agenda, Tempo) pendant que ça sonne.
        if (preparation == null) preparation = scope.async(Dispatchers.Default) { PreparationRecap.preparer(app) }
        initialiserVoix()
        demarrerSonnerie()
        vibrer()
        minuterie?.cancel()
        minuterie = scope.launch {
            if (config.parlerSeul) {
                // Aucune sonnerie lisible sur ce téléphone : la voix prend le relais tout de suite.
                delay(if (lecteur == null) 3_000L else SONNERIE_AVANT_VOIX_MS)
                parler()
            } else {
                delay(SONNERIE_MAX_MS)
                terminer()
            }
        }
    }

    private fun demarrerSonnerie() {
        // D'abord l'adresse « sonnerie d'alarme par défaut » du système : Android la lit lui-même, même quand la
        // sonnerie choisie est un fichier personnel que l'appli n'a pas le droit d'ouvrir. Puis des replis,
        // pour ne jamais rester muet.
        val candidats = listOfNotNull(
            Settings.System.DEFAULT_ALARM_ALERT_URI,
            runCatching { RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM) }.getOrNull(),
            Settings.System.DEFAULT_RINGTONE_URI,
            Settings.System.DEFAULT_NOTIFICATION_URI,
        ).distinct()
        lecteur = candidats.firstNotNullOfOrNull { uri ->
            val mp = MediaPlayer()
            runCatching {
                mp.setAudioAttributes(attributsAlarme)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.setVolume(0.15f, 0.15f)
                mp.prepare()
                mp.start()
                mp
            }.getOrElse {
                runCatching { mp.release() }
                null
            }
        }
        // Volume progressif sur 20 secondes.
        scope.launch {
            var v = 0.15f
            while (v < 1f && lecteur != null) {
                delay(2_000)
                v = (v + 0.1f).coerceAtMost(1f)
                runCatching { lecteur?.setVolume(v, v) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrer() {
        vibreur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        runCatching { vibreur?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0), attributsAlarme) }
    }

    private fun arreterSonnerie() {
        minuterie?.cancel()
        runCatching { lecteur?.stop() }
        runCatching { lecteur?.release() }
        lecteur = null
        runCatching { vibreur?.cancel() }
    }

    // ---------------------------------------------------------------------------
    // Voix
    // ---------------------------------------------------------------------------

    private fun initialiserVoix() {
        if (tts != null) return
        ttsPret = CompletableDeferred()
        tts = TextToSpeech(this) { statut ->
            val t = tts
            if (statut == TextToSpeech.SUCCESS && t != null) {
                // Voix française de France absente : n'importe quelle voix française plutôt qu'une voix étrangère.
                val langue = t.setLanguage(Locale.FRANCE)
                if (langue == TextToSpeech.LANG_MISSING_DATA || langue == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.FRENCH)
                t.setAudioAttributes(attributsAlarme)
                ttsPret.complete(true)
            } else {
                ttsPret.complete(false)
            }
        }
    }

    private fun parler() {
        if (lecture?.isActive == true) return
        arreterSonnerie()
        tenirEveille()
        passer(Phase.PREPARE)
        initialiserVoix()
        val prep = preparation ?: scope.async(Dispatchers.Default) { PreparationRecap.preparer(app) }.also { preparation = it }
        lecture = scope.launch {
            val construire = withTimeoutOrNull(30_000) { prep.await() } ?: PreparationRecap.horsLigne(app)
            val texte = construire(LocalTime.now())
            _texte.value = texte
            val voix = tts
            if (withTimeoutOrNull(10_000) { ttsPret.await() } != true || voix == null) {
                // Pas de synthèse vocale sur ce téléphone : on laisse le texte affiché une minute.
                passer(Phase.PARLE)
                delay(60_000)
                terminer()
                return@launch
            }
            passer(Phase.PARLE)
            prendreFocus()
            voix.setSpeechRate(config.vitesse)
            val morceaux = RecapParle.morceaux(texte, (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtMost(3500))
            val fini = CompletableDeferred<Unit>()
            // Dernier morceau accepté par le moteur vocal : c'est sa fin qu'on attend.
            val dernier = java.util.concurrent.atomic.AtomicInteger(morceaux.lastIndex)
            voix.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { if (id == "recap-${dernier.get()}") fini.complete(Unit) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { fini.complete(Unit) }
            })
            val acceptes = morceaux.mapIndexed { i, m ->
                voix.speak(m, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), "recap-$i") != TextToSpeech.ERROR
            }
            if (acceptes.none { it }) {
                // Le moteur vocal ne répond plus : comme sans synthèse, le texte reste affiché une minute.
                delay(60_000)
                terminer()
                return@launch
            }
            dernier.set(acceptes.lastIndexOf(true))
            withTimeoutOrNull(10 * 60_000L) { fini.await() }
            delay(1_500)
            terminer()
        }
    }

    private fun prendreFocus() {
        val am = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributsAlarme)
            .build()
            .also { am.requestAudioFocus(it) }
    }

    // ---------------------------------------------------------------------------

    private fun tenirEveille() {
        if (verrou?.isHeld == true) return
        verrou = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tableaudebord:reveil")
            .apply { acquire(SONNERIE_MAX_MS + 10 * 60_000L) }
    }

    private fun nettoyer() {
        arreterSonnerie()
        lecture?.cancel()
        lecture = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        focus?.let { f -> runCatching { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(f) } }
        focus = null
        preparation?.cancel()
        preparation = null
        runCatching { if (verrou?.isHeld == true) verrou?.release() }
        verrou = null
        _texte.value = null
        _phase.value = Phase.AUCUNE
    }

    private fun terminer() {
        nettoyer()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        nettoyer()
        scope.cancel()
        super.onDestroy()
    }
}
