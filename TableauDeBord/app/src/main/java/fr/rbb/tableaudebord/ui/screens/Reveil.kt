package fr.rbb.tableaudebord.ui.screens

import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.notif.Notifs
import fr.rbb.tableaudebord.reveil.ConfigReveil
import fr.rbb.tableaudebord.reveil.PlanReveil
import fr.rbb.tableaudebord.reveil.ReglagesReveil
import fr.rbb.tableaudebord.reveil.SectionRecap
import fr.rbb.tableaudebord.reveil.ServiceReveil
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val JOURS = listOf(1 to "L", 2 to "M", 3 to "M", 4 to "J", 5 to "V", 6 to "S", 7 to "D")
private val VITESSES = listOf(0.85f to "Lente", 1.0f to "Normale", 1.15f to "Rapide")

/** Page Plus → Réveil : heure, jours, voix. Le réveil sonne puis lit le récap du jour à voix haute. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogueReveil(fermer: () -> Unit) {
    val contexte = LocalContext.current
    val reglages = remember { ReglagesReveil(contexte) }
    var c by remember { mutableStateOf(reglages.config) }
    fun changer(n: ConfigReveil) {
        c = n
        reglages.config = n
        PlanReveil.armer(contexte)
    }
    val prochain = PlanReveil.prochain(c)
    val villeMeteo = remember { (contexte.applicationContext as fr.rbb.tableaudebord.TdbApp).meteo.etat.value.ville?.nom }
    val pleinEcranOk = Build.VERSION.SDK_INT < 34 ||
        contexte.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Réveil parlant") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Le réveil sonne, puis lit à voix haute le récap du jour. Coche ce qu'il doit dire.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activé", modifier = Modifier.weight(1f))
                    Switch(checked = c.actif, onCheckedChange = { changer(c.copy(actif = it)) })
                }
                FilledTonalButton(
                    onClick = {
                        TimePickerDialog(contexte, { _, h, m -> changer(c.copy(heure = LocalTime.of(h, m))) }, c.heure.hour, c.heure.minute, true).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Heure : %d:%02d".format(c.heure.hour, c.heure.minute)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    JOURS.forEach { (n, l) ->
                        FilterChip(
                            selected = n in c.jours,
                            onClick = { changer(c.copy(jours = if (n in c.jours) c.jours - n else c.jours + n)) },
                            label = { Text(l) },
                        )
                    }
                }
                Text(
                    when {
                        !c.actif -> "Réveil coupé."
                        prochain == null -> "Choisis au moins un jour."
                        else -> "Prochain réveil : " + (
                            if (prochain.toLocalDate() == LocalDate.now()) "aujourd'hui"
                            else if (prochain.toLocalDate() == LocalDate.now().plusDays(1)) "demain"
                            else prochain.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH))
                            ) + " à %d:%02d".format(prochain.hour, prochain.minute)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Parler tout seul")
                        Text(
                            "Après 30 secondes de sonnerie, la voix prend le relais. Sinon, touche « Écouter ».",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(checked = c.parlerSeul, onCheckedChange = { changer(c.copy(parlerSeul = it)) })
                }
                Text("Ce que le réveil dit", style = MaterialTheme.typography.titleSmall)
                SectionRecap.entries.forEach { sec ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            changer(c.copy(sections = if (sec in c.sections) c.sections - sec else c.sections + sec))
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = sec in c.sections,
                            onCheckedChange = { changer(c.copy(sections = if (it) c.sections + sec else c.sections - sec)) },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(sec.libelle, style = MaterialTheme.typography.bodyMedium)
                            sec.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                if (SectionRecap.METEO in c.sections && villeMeteo == null) {
                    Text(
                        "Pas encore de ville pour la météo : touche « Ajouter la météo » sur la page Aujourd'hui.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (villeMeteo != null) {
                    Text("Météo de $villeMeteo.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Voix", style = MaterialTheme.typography.titleSmall)
                VITESSES.forEach { (v, nom) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = c.vitesse == v, onClick = { changer(c.copy(vitesse = v)) })
                        Text(nom)
                    }
                }
                Text("Répéter dans", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(5, 10, 15).forEach { m ->
                        FilterChip(selected = c.repetitionMinutes == m, onClick = { changer(c.copy(repetitionMinutes = m)) }, label = { Text("$m min") })
                    }
                }
                FilledTonalButton(onClick = { ServiceReveil.lancer(contexte, ServiceReveil.TESTER) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Écouter le récap maintenant")
                }
                Text(
                    "Le son passe par le volume « Alarme » du téléphone. La voix est celle de la synthèse vocale d'Android " +
                        "(Paramètres → Accessibilité → Synthèse vocale pour en changer). Sur l'écran verrouillé, le texte n'est pas affiché.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!Notifs.autorisees(contexte)) {
                    Text("Les notifications de l'appli sont bloquées : le réveil ne pourra pas s'afficher.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (!pleinEcranOk) {
                    Text("Android n'autorise pas l'appli à s'afficher en plein écran au réveil.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        runCatching {
                            contexte.startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + contexte.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) { Text("Autoriser l'affichage plein écran") }
                }
                if (!PlanReveil.exactesAutorisees(contexte)) {
                    Text("Android n'autorise pas les alarmes à l'heure exacte : le réveil peut sonner en retard.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        runCatching {
                            contexte.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + contexte.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) { Text("Autoriser les alarmes exactes") }
                }
            }
        },
        confirmButton = { TextButton(onClick = fermer) { Text("Fermer") } },
    )
}
