package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.ui.AppViewModel
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import java.time.Instant
import java.time.ZoneOffset

@Composable
fun EcranTaches(
    taches: List<TacheVue>,
    marquer: (id: String, statut: String, nouvelleEcheance: String?, note: String?) -> Unit,
    annuler: (id: String) -> Unit,
) {
    var aReporter by remember { mutableStateOf<TacheVue?>(null) }
    var aNoter by remember { mutableStateOf<TacheVue?>(null) }

    val ouvertes = taches.filterNot { it.terminee }
    val fermees = taches.filter { it.terminee }

    LazyColumn(
        contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ouvertes.isEmpty()) {
            item {
                EtatVide(
                    Icons.Outlined.TaskAlt,
                    "Tout est fait",
                    "Les choses à faire que Claude repère dans tes mails apparaîtront ici.",
                )
            }
        } else {
            item { TitreSection(if (ouvertes.size > 1) "${ouvertes.size} tâches à faire" else "1 tâche à faire") }
        }
        items(ouvertes) { t ->
            CarteTache(
                t = t,
                cocher = { marquer(t.tache.id, "fait", null, null) },
                reporter = { aReporter = t },
                ignorer = { marquer(t.tache.id, "ignore", null, null) },
                noter = { aNoter = t },
                annuler = { annuler(t.tache.id) },
            )
        }
        if (fermees.isNotEmpty()) {
            item {
                Column(Modifier.padding(top = 10.dp)) {
                    TitreSection("Faites ou ignorées")
                    Text(
                        "Claude les retire au prochain tri.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
            items(fermees) { t ->
                // Décocher remet la tâche à faire sans perdre son report ni sa note pour Claude.
                val rouvrir = {
                    when {
                        t.etat?.nouvelleEcheance != null -> marquer(t.tache.id, "reporte", null, null)
                        t.etat?.note != null -> marquer(t.tache.id, "note", null, null)
                        else -> annuler(t.tache.id)
                    }
                }
                CarteTache(t, cocher = rouvrir, reporter = {}, ignorer = {}, noter = {}, annuler = rouvrir)
            }
        }
    }

    aReporter?.let { t ->
        DialogueReport(
            fermer = { aReporter = null },
            valider = { jour ->
                marquer(t.tache.id, "reporte", jour, null)
                aReporter = null
            },
        )
    }
    aNoter?.let { t ->
        DialogueNote(
            initiale = t.etat?.note ?: "",
            fermer = { aNoter = null },
            valider = { note ->
                marquer(t.tache.id, t.etat?.statut ?: "note", t.etat?.nouvelleEcheance, note)
                aNoter = null
            },
        )
    }
}

@Composable
private fun CarteTache(
    t: TacheVue,
    cocher: () -> Unit,
    reporter: () -> Unit,
    ignorer: () -> Unit,
    noter: () -> Unit,
    annuler: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val restants = joursRestants(t.echeanceEffective)
    val retard = !t.terminee && restants != null && restants < 0
    val proche = !t.terminee && restants != null && restants in 0..3
    Carte(Modifier.fillMaxWidth(), couleur = if (t.terminee) MaterialTheme.colorScheme.surfaceContainer else Color.Unspecified) {
        Row(Modifier.padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = t.terminee, onCheckedChange = { cocher() })
            Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    t.tache.titre,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (t.terminee) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    textDecoration = if (t.terminee) TextDecoration.LineThrough else null,
                )
                t.tache.action?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (!t.terminee && (t.echeanceEffective != null || t.tache.priorite == "haute")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        t.echeanceEffective?.let { e ->
                            val reporte = t.etat?.statut == "reporte"
                            val texte = when {
                                retard -> "En retard · " + jourLisible(e)
                                reporte -> "Reportée au " + jourLisible(e)
                                else -> "Avant " + jourLisible(e)
                            }
                            when {
                                retard -> Pilule(texte, couleur = Sens.urgent, fond = Sens.fondUrgent)
                                proche -> Pilule(texte, couleur = Sens.attention, fond = Sens.fondAttention)
                                else -> Pilule(
                                    texte,
                                    couleur = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fond = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            }
                        }
                        if (t.tache.priorite == "haute" && !retard) Pilule("Prioritaire", couleur = Sens.urgent, fond = Sens.fondUrgent)
                    }
                }
                t.tache.source?.let { s ->
                    Text(
                        listOfNotNull(AppViewModel.nomBoite(t.boite), s.expediteur, s.objet, jourLisible(s.date).ifBlank { null })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                t.etat?.note?.let {
                    Text("Ta note : $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Actions", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (t.terminee) {
                        DropdownMenuItem(text = { Text("Remettre à faire") }, onClick = { menu = false; annuler() })
                    } else {
                        DropdownMenuItem(text = { Text("Reporter…") }, onClick = { menu = false; reporter() })
                        DropdownMenuItem(text = { Text("Note pour Claude…") }, onClick = { menu = false; noter() })
                        DropdownMenuItem(text = { Text("Ignorer") }, onClick = { menu = false; ignorer() })
                        if (t.etat != null) {
                            DropdownMenuItem(text = { Text("Annuler mes changements") }, onClick = { menu = false; annuler() })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueReport(fermer: () -> Unit, valider: (String) -> Unit) {
    val etat = rememberDatePickerState()
    DatePickerDialog(
        onDismissRequest = fermer,
        confirmButton = {
            TextButton(
                enabled = etat.selectedDateMillis != null,
                onClick = {
                    etat.selectedDateMillis?.let { ms ->
                        valider(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
                    }
                },
            ) { Text("Reporter") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    ) {
        DatePicker(state = etat)
    }
}

@Composable
private fun DialogueNote(initiale: String, fermer: () -> Unit, valider: (String) -> Unit) {
    var texte by rememberSaveable { mutableStateOf(initiale) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Note pour Claude") },
        text = {
            OutlinedTextField(
                value = texte,
                onValueChange = { texte = it },
                placeholder = { Text("Ex. : déjà payé par virement le 25/11") },
                minLines = 3,
            )
        },
        confirmButton = { TextButton(onClick = { valider(texte.trim()) }, enabled = texte.isNotBlank()) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
