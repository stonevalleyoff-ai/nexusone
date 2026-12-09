package fr.rbb.tableaudebord.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.maj.EtatMaj
import java.text.DateFormat
import java.util.Date

/** Page Plus → Mises à jour : version installée, version disponible sur GitHub, installation. */
@Composable
fun DialogueMaj(
    etat: EtatMaj,
    versionActuelle: Int,
    automatique: Boolean,
    autorisee: Boolean,
    verifier: () -> Unit,
    installer: () -> Unit,
    changerAuto: (Boolean) -> Unit,
    fermer: () -> Unit,
) {
    val contexte = LocalContext.current
    var auto by remember { mutableStateOf(automatique) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Mises à jour") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Version installée : n°$versionActuelle", fontWeight = FontWeight.SemiBold)
                if (etat.verifieeLe > 0) {
                    Text(
                        "Dernière vérification : " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(etat.verifieeLe)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                etat.disponible?.let { d ->
                    Text("Nouvelle version : n°${d.numero}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    d.notes?.takeIf { it.isNotBlank() }?.let {
                        Text(it.lineSequence().filter { l -> l.isNotBlank() && !l.startsWith("Co-Authored") && !l.startsWith("Claude-Session") }.take(12).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = installer, enabled = etat.enCours == null && autorisee, modifier = Modifier.fillMaxWidth()) {
                        Text("Installer la version n°${d.numero}")
                    }
                }
                etat.enCours?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                etat.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!autorisee) {
                    Text(
                        "Pour s'installer, l'appli a besoin d'une autorisation d'Android (« Installer des applis inconnues »), à donner une seule fois.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = {
                        runCatching {
                            contexte.startActivity(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + contexte.packageName))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) { Text("Autoriser") }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { auto = !auto; changerAuto(auto) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Installer automatiquement", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Vérifie toutes les 6 heures et à l'ouverture. La première installation demande une confirmation d'Android, les suivantes se font seules.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = auto, onCheckedChange = { auto = it; changerAuto(it) })
                }
            }
        },
        confirmButton = { TextButton(onClick = fermer) { Text("Fermer") } },
        dismissButton = { TextButton(onClick = verifier, enabled = etat.enCours == null) { Text("Vérifier") } },
    )
}
