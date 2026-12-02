package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.meteo.EtatMeteo
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.meteo.PhraseMeteo
import fr.rbb.tableaudebord.meteo.Ville
import fr.rbb.tableaudebord.meteo.Wmo
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private fun deg(t: Double) = "${t.roundToInt()}°"

/** Carte météo de la page Aujourd'hui : maintenant, la journée, les prochaines heures, demain. */
@Composable
fun CarteMeteo(etat: EtatMeteo, rafraichir: () -> Unit, choisirVille: () -> Unit) {
    LaunchedEffect(etat.ville) { rafraichir() }
    val ville = etat.ville
    if (ville == null) {
        Carte(Modifier.fillMaxWidth().padding(top = 10.dp), onClick = choisirVille) {
            LigneRepere(
                titre = "Ajouter la météo",
                detail = "Choisis ta ville : prévisions du jour ici et dans le réveil",
                repere = { PastilleIcone(Icons.Outlined.WbSunny, MaterialTheme.colorScheme.secondary) },
                chevron = true,
            )
        }
        return
    }
    val p = etat.prevision
    val auj = LocalDate.now()
    Carte(Modifier.fillMaxWidth().padding(top = 10.dp), onClick = choisirVille) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (etat.chargement && p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (p == null) {
                Text(etat.erreur ?: "Météo de ${ville.nom} en cours de chargement…", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val j = p.jour(auj)
            val a = p.actuel
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Wmo.emoji(a?.code ?: j?.code ?: 0, a?.jour ?: true), fontSize = 38.sp)
                Spacer(Modifier.width(12.dp))
                a?.let {
                    Text(deg(it.temp), style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        Wmo.libelle(a?.code ?: j?.code ?: 0, a?.jour ?: true).replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        listOfNotNull(
                            j?.let { "${deg(it.min)} à ${deg(it.max)}" },
                            j?.pluie?.takeIf { it > 0 }?.let { "pluie $it %" },
                            a?.ressenti?.let { "ressenti ${deg(it)}" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Prochaines heures, toutes les 3 heures.
            val maintenant = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
            val prochaines = p.heures.filter { !it.heure.isBefore(maintenant) }.filterIndexed { i, _ -> i % 3 == 0 }.take(6)
            if (prochaines.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    prochaines.forEach { h ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${h.heure.hour}h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Wmo.emoji(h.code, h.heure.hour in 7..19), fontSize = 18.sp)
                            Text(deg(h.temp), style = MaterialTheme.typography.labelLarge)
                            Text(h.pluie?.takeIf { it >= 20 }?.let { "$it %" } ?: " ", style = MaterialTheme.typography.labelSmall, color = Sens.info)
                        }
                    }
                }
            }
            val points = PhraseMeteo.points(p, auj, LocalTime.now())
            if (points.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    points.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
            p.jour(auj.plusDays(1))?.let { d ->
                Text(
                    "Demain : ${Wmo.emoji(d.code)} ${Wmo.libelle(d.code)}, ${deg(d.min)} à ${deg(d.max)}" + (d.pluie?.takeIf { it >= 20 }?.let { ", pluie $it %" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                ville.nom + " · mis à jour à " + java.time.Instant.ofEpochMilli(p.majLe).atZone(java.time.ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("HH:mm")) + (etat.erreur?.let { " · hors ligne" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Choix de la ville de la météo (recherche Open-Meteo). */
@Composable
fun DialogueVille(
    actuelle: Ville?,
    chercher: suspend (String) -> List<Ville>,
    choisir: (Ville?) -> Unit,
    fermer: () -> Unit,
) {
    var texte by remember { mutableStateOf("") }
    var resultats by remember { mutableStateOf<List<Ville>?>(null) }
    var erreur by remember { mutableStateOf<String?>(null) }
    var cherche by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun lancer() {
        if (texte.isBlank()) return
        cherche = true
        erreur = null
        scope.launch {
            runCatching { chercher(texte) }
                .onSuccess { resultats = it }
                .onFailure { erreur = "Recherche impossible : ${it.message ?: "hors ligne"}" }
            cherche = false
        }
    }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Ville de la météo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                actuelle?.let { Text("Actuelle : ${it.nom}" + (it.detail?.let { d -> " ($d)" } ?: ""), style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = texte,
                    onValueChange = { texte = it },
                    label = { Text("Ville ou code postal") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { lancer() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (cherche) LinearProgressIndicator(Modifier.fillMaxWidth())
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                resultats?.let { r ->
                    if (r.isEmpty()) Text("Aucune ville trouvée.", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        items(r) { v ->
                            Column(Modifier.fillMaxWidth().clickable { choisir(v); fermer() }.padding(vertical = 8.dp)) {
                                Text(v.nom, style = MaterialTheme.typography.bodyLarge)
                                v.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
                Text(
                    "Prévisions Open-Meteo (gratuit, sans compte) : seules les coordonnées de la ville sont envoyées.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { lancer() }, enabled = texte.isNotBlank() && !cherche) { Text("Chercher") } },
        dismissButton = {
            Row {
                if (actuelle != null) TextButton(onClick = { choisir(null); fermer() }) { Text("Retirer la météo") }
                TextButton(onClick = fermer) { Text("Annuler") }
            }
        },
    )
}
