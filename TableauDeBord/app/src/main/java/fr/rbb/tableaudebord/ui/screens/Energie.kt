package fr.rbb.tableaudebord.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.EtatEnergie
import fr.rbb.tableaudebord.data.Tarifs
import fr.rbb.tableaudebord.tempo.Couleur
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val euro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val VertGain = androidx.compose.ui.graphics.Color(0xFF2E7D32)

/** Consommation Linky × couleurs Tempo : coût réel, comparaison avec l'option Base, conseils. */
@Composable
fun VueEnergie(
    etat: EtatEnergie,
    importer: (android.net.Uri) -> Unit,
    recalculer: () -> Unit,
    changerTarifs: (Tarifs) -> Unit,
    effacer: () -> Unit,
) {
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(importer) }
    var tarifs by remember { mutableStateOf(false) }
    if (tarifs) DialogueTarifs(etat.tarifs, fermer = { tarifs = false }, valider = { changerTarifs(it); tarifs = false })
    LaunchedEffect(etat.jours.size) { if (etat.jours.isNotEmpty() && etat.bilan == null) recalculer() }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FilledTonalButton(onClick = { choisir.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/*", "application/octet-stream", "application/vnd.ms-excel")) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Importer un export Linky (Excel ou CSV)")
            }
            Text(
                "Sur le site d'Enedis (compte particulier) : Mes données → Télécharger : le fichier Excel (.xlsx) convient tel quel. " +
                    "Prends de préférence la consommation horaire (courbe de charge, à activer une fois) : elle permet de séparer heures pleines et creuses. " +
                    "Le calcul se fait sur le téléphone, rien n'est envoyé.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row {
                TextButton(onClick = { tarifs = true }) { Text("Tarifs…") }
                if (etat.jours.isNotEmpty()) TextButton(onClick = effacer) { Text("Effacer les données") }
            }
            if (etat.chargement) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        etat.message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
        val b = etat.bilan
        if (b == null) {
            if (!etat.chargement) item { CarteVide("Pas encore de consommation importée.") }
            return@LazyColumn
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Du ${b.debut} au ${b.fin} · ${"%.0f".format(b.totalKwh)} kWh", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (b.economie >= 0) "Tempo t'a fait économiser ${euro.format(b.economie)}" else "Tempo t'a coûté ${euro.format(-b.economie)} de plus",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (b.economie >= 0) VertGain else RougeUrgent,
                    )
                    Text("Tempo : ${euro.format(b.coutTempo)} · option Base : ${euro.format(b.coutBase)}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Heures pleines des jours rouges : ${"%.1f".format(b.partRougeHp * 100)} % de ta consommation",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (etat.tarifs.aboTempo == 0.0 && etat.tarifs.aboBase == 0.0) {
                        Text("Abonnements non comptés (renseigne-les dans Tarifs pour un calcul complet).", style = MaterialTheme.typography.labelSmall)
                    }
                    if (b.joursSansCouleur > 0) Text("${b.joursSansCouleur} jour(s) sans couleur connue, comptés en bleu.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item { Text("Par couleur", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
        items(listOf(Couleur.BLEU, Couleur.BLANC, Couleur.ROUGE), key = { it.name }) { c ->
            val x = b.parCouleur[c]
            if (x != null) {
                Row(Modifier.fillMaxWidth()) {
                    Text("${c.pastille} ${c.nom} · ${x.jours} j", modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                        Text(euro.format(x.cout), fontWeight = FontWeight.SemiBold)
                        Text("HP ${"%.0f".format(x.hpKwh)} kWh · HC ${"%.0f".format(x.hcKwh)} kWh", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (b.conseils.isNotEmpty()) {
            item { Text("Conseils", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(b.conseils) { Text("💡 $it", style = MaterialTheme.typography.bodyMedium) }
        }
        item { Text("Par mois", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
        items(b.mois.reversed(), key = { "m" + it.mois }) { m ->
            Row(Modifier.fillMaxWidth()) {
                Text(
                    YearMonth.parse(m.mois).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)).replaceFirstChar { it.uppercase() },
                    modifier = Modifier.weight(1f),
                )
                Text("${"%.0f".format(m.kwh)} kWh · ${euro.format(m.coutTempo)}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "  (" + (if (m.coutBase >= m.coutTempo) "−" else "+") + euro.format(kotlin.math.abs(m.coutBase - m.coutTempo)) + ")",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (m.coutBase >= m.coutTempo) VertGain else RougeUrgent,
                )
            }
        }
    }
}

@Composable
private fun DialogueTarifs(t: Tarifs, fermer: () -> Unit, valider: (Tarifs) -> Unit) {
    val champs = remember {
        linkedMapOf(
            "Bleu heures creuses" to t.bleuHc, "Bleu heures pleines" to t.bleuHp,
            "Blanc heures creuses" to t.blancHc, "Blanc heures pleines" to t.blancHp,
            "Rouge heures creuses" to t.rougeHc, "Rouge heures pleines" to t.rougeHp,
            "Option Base" to t.base,
            "Abonnement Tempo (€/mois)" to t.aboTempo, "Abonnement Base (€/mois)" to t.aboBase,
        ).mapValues { mutableStateOf(it.value.toString().replace('.', ',')) }
    }
    fun v(nom: String) = champs.getValue(nom).value.replace(',', '.').toDoubleOrNull()
    val valides = champs.keys.all { v(it) != null }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Tarifs (TTC)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Prix du kWh en euros. Valeurs par défaut : grille Tempo d'août 2026 et option Base de janvier 2026, à vérifier sur ta facture.",
                    style = MaterialTheme.typography.bodySmall,
                )
                champs.forEach { (nom, etat) ->
                    OutlinedTextField(
                        value = etat.value,
                        onValueChange = { etat.value = it },
                        label = { Text(nom) },
                        singleLine = true,
                        isError = etat.value.replace(',', '.').toDoubleOrNull() == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valides,
                onClick = {
                    valider(
                        Tarifs(
                            v("Bleu heures creuses")!!, v("Bleu heures pleines")!!, v("Blanc heures creuses")!!, v("Blanc heures pleines")!!,
                            v("Rouge heures creuses")!!, v("Rouge heures pleines")!!, v("Option Base")!!,
                            v("Abonnement Tempo (€/mois)")!!, v("Abonnement Base (€/mois)")!!,
                        ),
                    )
                },
            ) { Text("Enregistrer") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { valider(Tarifs()) }) { Text("Par défaut") }
                TextButton(onClick = fermer) { Text("Annuler") }
            }
        },
    )
}
