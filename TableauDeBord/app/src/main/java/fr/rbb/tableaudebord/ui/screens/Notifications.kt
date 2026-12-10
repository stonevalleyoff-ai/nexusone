package fr.rbb.tableaudebord.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.ui.ReglagesNotifsVue

private val MODES_TEMPO = listOf(
    "rouge_blanc" to "Jours rouges et blancs",
    "rouge" to "Jours rouges seulement",
    "toujours" to "Tous les jours (bleus compris)",
    "aucune" to "Aucune",
)

/** Réglage des notifications (page Plus → Notifications). */
@Composable
fun DialogueNotifications(
    r: ReglagesNotifsVue,
    changer: (resume: Boolean?, tempo: String?, releve: Boolean?) -> Unit,
    tester: () -> Unit,
    fermer: () -> Unit,
    changerSuivi: (Boolean) -> Unit = {},
    changerClaude: (Boolean) -> Unit = {},
) {
    val contexte = LocalContext.current
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Notifications") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!r.autorisees) {
                    Text(
                        "Android bloque les notifications de l'appli.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = {
                        contexte.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, contexte.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }) { Text("Ouvrir les réglages Android") }
                    HorizontalDivider()
                }
                Interrupteur(
                    "Résumé du matin (vers 7h20)",
                    "Tâches en retard et du jour, rendez-vous, échéances de demain, Tempo et conseil de Claude, après le tri du matin.",
                    r.resume,
                ) { changer(it, null, null) }
                HorizontalDivider()
                Interrupteur(
                    "Ce que fait Claude",
                    "Dès que Claude ajoute ou modifie quelque chose : tâche, rendez-vous, carte de suivi, document rangé, conseil, contrat ou facture, alerte bancaire, bulletin de salaire, créneau du planning, archivage. Vérifié toutes les 15 minutes environ.",
                    r.claude,
                ) { changerClaude(it) }
                HorizontalDivider()
                Text("Jours Tempo EDF (vers 11h30)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Dès que la couleur de demain est publiée : heures pleines 6h–22h, conseils pour décaler les gros appareils, jours restants.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MODES_TEMPO.forEach { (cle, nom) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { changer(null, cle, null) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = r.tempo == cle, onClick = { changer(null, cle, null) })
                        Text(nom, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                HorizontalDivider()
                Interrupteur(
                    "À anticiper",
                    "Contrat à résilier avant sa reconduction (1 mois avant), papier à renouveler, ordonnance, dernier jour de retour d'un colis, remboursement en retard.",
                    r.suivi,
                ) { changerSuivi(it) }
                HorizontalDivider()
                Interrupteur(
                    "Problème de relève La Poste",
                    "Si la boîte refuse le mot de passe ou l'accès IMAP (une alerte par jour au plus).",
                    r.releve,
                ) { changer(null, null, it) }
                HorizontalDivider()
                Text(
                    "Toujours envoyées : mails préparés par Claude, réglages changés par Claude, conflits du planning, rappels, réveil parlant, mises à jour de l'appli.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = tester) { Text("Envoyer une notification de test") }
                Text(
                    "Les catégories sont aussi réglables (son, vibration) dans les paramètres Android de l'appli.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = fermer) { Text("Fermer") } },
    )
}

@Composable
private fun Interrupteur(titre: String, detail: String, actif: Boolean, changer: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { changer(!actif) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(titre, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = actif, onCheckedChange = changer)
    }
}
