package fr.rbb.tableaudebord.reveil

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import fr.rbb.tableaudebord.ui.MainActivity
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Ce que le réveil peut dire, dans cet ordre ; chacun se coche dans page Plus → Réveil. */
enum class SectionRecap(val libelle: String, val detail: String? = null) {
    HEURE("Bonjour, heure et date"),
    METEO("Météo du jour", "Ville à choisir sur la carte Météo de la page Aujourd'hui."),
    TEMPO("Couleur Tempo"),
    AGENDA("Rendez-vous du jour"),
    CLAUDE(
        "Le point de Claude",
        "Paragraphe écrit au tri du matin. Quand il existe, il remplace les tâches, la finance, le suivi, le bulletin et le conseil.",
    ),
    TACHES("Tâches en retard, du jour et de demain"),
    FINANCE("Alertes finance"),
    SUIVI("À anticiper (contrats, papiers, santé, colis)"),
    SALAIRE("Nouveau bulletin de salaire"),
    CONSEIL("Conseil du jour"),
    ;

    companion object {
        fun lire(texte: String?): Set<SectionRecap> =
            texte?.split(',')?.mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }?.toSet() ?: entries.toSet()
    }
}

/** Réglages du réveil parlant (page Plus → Réveil). */
data class ConfigReveil(
    val actif: Boolean = false,
    val heure: LocalTime = LocalTime.of(7, 0),
    /** 1 = lundi … 7 = dimanche. */
    val jours: Set<Int> = setOf(1, 2, 3, 4, 5),
    /** Après 30 s de sonnerie, la sonnerie s'arrête et le récap est lu tout seul. */
    val parlerSeul: Boolean = true,
    /** Vitesse de la voix : 1.0 = normale. */
    val vitesse: Float = 1.0f,
    val repetitionMinutes: Int = 10,
    val sections: Set<SectionRecap> = SectionRecap.entries.toSet(),
)

class ReglagesReveil(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_reveil", Context.MODE_PRIVATE)

    var config: ConfigReveil
        get() = ConfigReveil(
            actif = prefs.getBoolean("actif", false),
            heure = runCatching { LocalTime.parse(prefs.getString("heure", "07:00")) }.getOrDefault(LocalTime.of(7, 0)),
            jours = prefs.getString("jours", "1,2,3,4,5")!!.split(',').mapNotNull { it.toIntOrNull() }.filter { it in 1..7 }.toSet(),
            parlerSeul = prefs.getBoolean("parler_seul", true),
            vitesse = prefs.getFloat("vitesse", 1.0f),
            repetitionMinutes = prefs.getInt("repetition", 10),
            sections = SectionRecap.lire(prefs.getString("sections", null)),
        )
        set(c) = prefs.edit()
            .putBoolean("actif", c.actif)
            .putString("heure", "%02d:%02d".format(c.heure.hour, c.heure.minute))
            .putString("jours", c.jours.sorted().joinToString(","))
            .putBoolean("parler_seul", c.parlerSeul)
            .putFloat("vitesse", c.vitesse)
            .putInt("repetition", c.repetitionMinutes)
            .putString("sections", SectionRecap.entries.filter { it in c.sections }.joinToString(",") { it.name })
            .apply()
}

object PlanReveil {
    const val SONNER = "fr.rbb.tableaudebord.REVEIL_PARLANT"
    const val REPETITION = "fr.rbb.tableaudebord.REVEIL_PARLANT_REPETITION"

    /** Prochaine sonnerie strictement après [maintenant], ou null si le réveil est coupé ou sans jour. */
    fun prochain(c: ConfigReveil, maintenant: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        if (!c.actif || c.jours.isEmpty()) return null
        for (i in 0..7) {
            val d = maintenant.toLocalDate().plusDays(i.toLong())
            val t = d.atTime(c.heure)
            if (d.dayOfWeek.value in c.jours && t.isAfter(maintenant)) return t
        }
        return null
    }

    private fun intention(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        action.hashCode(),
        Intent(context, SonnerieReveil::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Ouvre l'appli quand on touche l'icône de réveil de la barre d'état. */
    private fun montrer(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 41, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun programmer(context: Context, action: String, quand: LocalDateTime) {
        val am = context.getSystemService(AlarmManager::class.java)
        val ms = quand.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = intention(context, action)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) {
            // Vraie alarme de réveil : heure exacte, même en économie d'énergie, icône dans la barre d'état.
            am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, montrer(context)), pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        }
    }

    /** (Re)programme la prochaine sonnerie selon les réglages ; l'annule si le réveil est coupé. */
    fun armer(context: Context) {
        val quand = prochain(ReglagesReveil(context).config)
        if (quand == null) {
            // Réveil coupé : ni prochaine sonnerie, ni répétition encore en attente.
            context.getSystemService(AlarmManager::class.java).cancel(intention(context, SONNER))
            annulerRepetition(context)
        } else {
            programmer(context, SONNER, quand)
        }
    }

    fun repeter(context: Context, minutes: Int) =
        programmer(context, REPETITION, LocalDateTime.now().plusMinutes(minutes.toLong()))

    fun annulerRepetition(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(intention(context, REPETITION))

    fun exactesAutorisees(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
}

/** L'heure du réveil : on programme la suivante, puis le service sonne et parle. */
class SonnerieReveil : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PlanReveil.SONNER) PlanReveil.armer(context)
        if (intent.action == PlanReveil.SONNER || intent.action == PlanReveil.REPETITION) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ServiceReveil::class.java).setAction(ServiceReveil.SONNER))
            } catch (e: Exception) {
                // Démarrage refusé par Android : notification plein écran, l'écran du réveil lancera la sonnerie.
                ServiceReveil.notificationSecours(context)
            }
        }
    }
}
