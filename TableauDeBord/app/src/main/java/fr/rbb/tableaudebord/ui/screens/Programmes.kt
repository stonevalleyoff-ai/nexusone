package fr.rbb.tableaudebord.ui.screens

import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Schedule
import fr.rbb.tableaudebord.ui.Carte
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.EtatProgrammes
import fr.rbb.tableaudebord.data.Modele
import fr.rbb.tableaudebord.data.Planning
import fr.rbb.tableaudebord.data.Programme
import fr.rbb.tableaudebord.ui.CarteVide
import java.text.DateFormat
import java.util.Date

private val LETTRES = listOf("L", "M", "M", "J", "V", "S", "D")

/** Page Plus → Tâches planifiées : ce que Claude fait, et quand, réglé dans l'appli. */
@Composable
fun EcranProgrammes(
    etat: EtatProgrammes,
    relaisPret: Boolean,
    prochain: String?,
    nouveau: (Modele) -> Programme,
    sauver: (Programme) -> Unit,
    supprimer: (String) -> Unit,
    lancer: (Programme) -> Unit,
    configurerRelais: () -> Unit,
) {
    var edite by remember { mutableStateOf<Programme?>(null) }
    var ajout by remember { mutableStateOf(false) }
    edite?.let { p ->
        DialogueProgramme(p, existe = etat.programmes.any { it.id == p.id }, fermer = { edite = null }, sauver = { sauver(it); edite = null }, supprimer = { supprimer(p.id); edite = null })
    }
    if (ajout) {
        AlertDialog(
            onDismissRequest = { ajout = false },
            title = { Text("Ajouter une tâche") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Modele.entries.forEach { m ->
                        Carte(Modifier.fillMaxWidth(), onClick = { ajout = false; edite = nouveau(m) }) {
                            Column(Modifier.padding(10.dp)) {
                                Text(m.nom, fontWeight = FontWeight.Medium)
                                Text(m.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ajout = false }) { Text("Annuler") } },
        )
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (!relaisPret) {
                Carte(couleur = MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Relais Claude pas encore réglé", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Les tâches tournent grâce à une seule tâche Claude « relais », sans horaire. Page Plus → Consignes pour Claude pour la créer, puis colle son adresse et son jeton.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = configurerRelais) { Text("Régler l'adresse et le jeton") }
                    }
                }
            } else {
                Text(
                    prochain?.let { "Prochain lancement : $it" } ?: "Aucune tâche active.",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (etat.programmes.isEmpty()) item { CarteVide("Aucune tâche. Ajoute le tri de la boîte mail pour commencer.") }
        items(etat.programmes, key = { it.id }) { p ->
            Carte(Modifier.fillMaxWidth(), onClick = { edite = p }) {
                Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        fr.rbb.tableaudebord.ui.PastilleIcone(
                            androidx.compose.material.icons.Icons.Outlined.Schedule,
                            if (p.actif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.nom, style = MaterialTheme.typography.titleMedium)
                            Text(Planning.texte(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (Modele.de(p.modele) == Modele.PERSO) {
                                Text(p.consigne.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Switch(checked = p.actif, onCheckedChange = { sauver(p.copy(actif = it)) })
                    }
                    if (p.id in etat.enCours) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val dernier = etat.historique.firstOrNull { it.programme == p.id }
                        Text(
                            dernier?.let { "Dernier : " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.le)) + " · " + it.resultat } ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { lancer(p) }, enabled = relaisPret && p.id !in etat.enCours) { Text("Lancer") }
                    }
                }
            }
        }
        item {
            FilledTonalButton(onClick = { ajout = true }, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Add, contentDescription = null)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp))
                Text("Ajouter une tâche")
            }
        }
        if (etat.historique.isNotEmpty()) {
            item { fr.rbb.tableaudebord.ui.TitreSection("Derniers lancements", Modifier.padding(top = 4.dp)) }
            items(etat.historique.take(15), key = { "h" + it.le + it.programme }) { l ->
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(l.le)) + " · " + l.nom +
                        (if (l.manuel) " (à la main)" else "") + " · " + l.resultat,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        item {
            Text(
                "Le téléphone lance chaque tâche à l'heure dite, même verrouillé, et envoie la consigne à Claude. Le résultat arrive quelques minutes plus tard (notification de Claude, puis dans l'appli après synchronisation).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DialogueProgramme(p: Programme, existe: Boolean, fermer: () -> Unit, sauver: (Programme) -> Unit, supprimer: () -> Unit) {
    val modele = Modele.de(p.modele)
    var nom by rememberSaveable { mutableStateOf(p.nom) }
    var consigne by rememberSaveable { mutableStateOf(p.consigne.orEmpty()) }
    val jours = remember { mutableStateListOf<Int>().apply { addAll(p.jours) } }
    val heures = remember { mutableStateListOf<String>().apply { addAll(p.heures) } }
    var nouvelleHeure by rememberSaveable { mutableStateOf("") }
    val heureValide = Planning.heure(nouvelleHeure) != null
    val valide = nom.isNotBlank() && jours.isNotEmpty() && heures.isNotEmpty() && (modele != Modele.PERSO || consigne.isNotBlank())

    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(if (existe) "Modifier la tâche" else modele.nom) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(modele.description, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = nom, onValueChange = { nom = it }, label = { Text("Nom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (modele == Modele.PERSO) {
                    OutlinedTextField(
                        value = consigne,
                        onValueChange = { consigne = it },
                        label = { Text("Ce que Claude doit faire") },
                        placeholder = { Text("Ex. : chaque lundi, liste les factures non payées et ajoute une tâche pour chacune") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Limité à ce que l'appli affiche : tâches, rendez-vous, conseils, documents rangés, brouillons Gmail. Jamais d'envoi de mail, de suppression ni de paiement.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text("Jours", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..7).forEach { j ->
                        FilterChip(
                            selected = j in jours,
                            onClick = { if (j in jours) jours.remove(j) else jours.add(j) },
                            label = { Text(LETTRES[j - 1]) },
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(onClick = { jours.clear(); jours.addAll(Planning.TOUS) }, label = { Text("Tous les jours") })
                    AssistChip(onClick = { jours.clear(); jours.addAll(Planning.JOURS_OUVRES) }, label = { Text("Jours ouvrés") })
                    AssistChip(onClick = { jours.clear(); jours.addAll(Planning.WEEK_END) }, label = { Text("Week-end") })
                }
                Text("Heures", fontWeight = FontWeight.SemiBold)
                heures.sorted().forEach { h ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h, modifier = Modifier.weight(1f))
                        IconButton(onClick = { heures.remove(h) }) { Icon(Icons.Filled.Close, contentDescription = "Retirer $h") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = nouvelleHeure,
                        onValueChange = { nouvelleHeure = it.take(6) },
                        label = { Text("HH:MM") },
                        singleLine = true,
                        isError = nouvelleHeure.isNotEmpty() && !heureValide,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = heureValide,
                        onClick = {
                            val h = Planning.heure(nouvelleHeure)!!.toString()
                            if (h !in heures) heures.add(h)
                            nouvelleHeure = ""
                        },
                    ) { Text("Ajouter") }
                }
                if (existe) TextButton(onClick = supprimer) { Text("Supprimer cette tâche", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valide,
                onClick = {
                    sauver(
                        p.copy(
                            nom = nom.trim(), jours = jours.toList(), heures = heures.toList(),
                            consigne = if (modele == Modele.PERSO) consigne.trim() else null,
                            actif = if (existe) p.actif else true,
                        ),
                    )
                },
            ) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
