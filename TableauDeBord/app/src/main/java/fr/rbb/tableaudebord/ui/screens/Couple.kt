package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.Commun
import fr.rbb.tableaudebord.data.ReglagesCommun

/** Résumé d'une ligne pour la page Plus. */
fun resumeCouple(r: ReglagesCommun, dossier: String?): String = when {
    !r.actif -> "Dossier commun désactivé"
    dossier == null -> "Dossier « ${Commun.NOM_DOSSIER} » pas encore partagé"
    r.agenda == null -> "Tâches, listes et sujets communs · sans agenda commun"
    else -> "Tâches, listes, sujets et agenda communs"
}

/**
 * Dossier du couple : ce qui est commun (id « cm-… ») apparaît chez les deux, avec 👫. Le dossier et l'agenda se
 * partagent dans Google Drive et Google Agenda ; Claude les branche (section « commun » de reglages.json).
 */
@Composable
fun DialogueCouple(reglages: ReglagesCommun, dossier: String?, fermer: () -> Unit, valider: (ReglagesCommun) -> Unit) {
    var actif by remember { mutableStateOf(reglages.actif) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("👫 Dossier du couple") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Afficher ce qui est commun", Modifier.weight(1f))
                    Switch(checked = actif, onCheckedChange = { actif = it })
                }
                Text(
                    "Ce que vous mettez en commun (tâches, listes de courses, sujets suivis, rendez-vous) apparaît chez vous deux avec 👫. " +
                        "Quand l'un coche, c'est coché chez l'autre. La finance n'est jamais partagée.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Dossier : " + if (dossier != null) "trouvé ✓" else "pas encore trouvé. L'un de vous partage le dossier Drive « ${Commun.NOM_DOSSIER} » " +
                        "avec l'autre (en modification) ; l'appli le trouve d'elle-même dans l'heure.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Agenda du couple : " + if (reglages.agenda != null) "branché ✓" else "aucun. Crée un agenda « Couple » dans Google Agenda, " +
                        "partage-le avec l'autre, puis demande à Claude de le brancher.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Pour mettre quelque chose en commun, dis-le à Claude : « ajoute du lait à nos courses », « rappelle-nous… », « suis les travaux pour nous deux ».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { valider(reglages.copy(actif = actif)) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Fermer") } },
    )
}
