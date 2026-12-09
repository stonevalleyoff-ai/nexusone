package fr.rbb.tableaudebord.ui.screens

import androidx.compose.ui.graphics.Color
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.theme.Sens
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.EtatEnergie
import fr.rbb.tableaudebord.data.Tarifs
import fr.rbb.tableaudebord.tempo.Couleur
import fr.rbb.tableaudebord.data.jourEnClair
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.Point
import fr.rbb.tableaudebord.ui.TitreSection
import kotlin.math.abs
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val euro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val VertGain: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable get() = Sens.positif

/** Consommation Linky × couleurs Tempo : coût réel, comparaison avec l'option Base, conseils. */
@Composable
fun VueEnergie(
    etat: EtatEnergie,
    importer: (android.net.Uri) -> Unit,
    recalculer: () -> Unit,
    changerTarifs: (Tarifs) -> Unit,
    effacer: () -> Unit,
    changerFoyer: (fr.rbb.tableaudebord.data.Foyer) -> Unit = {},
    avis: fr.rbb.tableaudebord.model.AvisEnergie? = null,
    demandeEnCours: Boolean = false,
    demanderClaude: (String?) -> Unit = {},
    conseilClaude: (String, String) -> Unit = { _, _ -> },
) {
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(importer) }
    var tarifs by remember { mutableStateOf(false) }
    if (tarifs) DialogueTarifs(etat.tarifs, fermer = { tarifs = false }, valider = { changerTarifs(it); tarifs = false })
    // Calcul à l'ouverture, et nouvel essai tant que des couleurs Tempo manquaient (réseau absent la fois d'avant).
    LaunchedEffect(etat.jours.size) { if (etat.jours.isNotEmpty() && (etat.bilan == null || etat.message != null)) recalculer() }
    var foyer by remember { mutableStateOf(false) }
    if (foyer) DialogueFoyer(etat.foyer, fermer = { foyer = false }, valider = { changerFoyer(it); foyer = false })
    var confirmerEffacement by remember { mutableStateOf(false) }
    if (confirmerEffacement) {
        AlertDialog(
            onDismissRequest = { confirmerEffacement = false },
            title = { Text("Effacer les relevés Linky ?") },
            text = { Text("Les ${etat.jours.size} jours importés seront retirés du téléphone. Il faudra réimporter les fichiers d'Enedis.") },
            confirmButton = { TextButton(onClick = { confirmerEffacement = false; effacer() }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { confirmerEffacement = false }) { Text("Annuler") } },
        )
    }

    LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val b = etat.bilan
        if (etat.chargement) item(key = "chargement") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        etat.message?.let {
            item(key = "message") {
                Carte(Modifier.fillMaxWidth(), couleur = Sens.fondAttention) {
                    Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (b != null) {
            item(key = "bilan") {
                val gain = b.economie >= 0
                Carte(Modifier.fillMaxWidth(), couleur = if (gain) Sens.fondPositif else Sens.fondUrgent) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (gain) "Tempo t'a fait économiser" else "Tempo t'a coûté en plus",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            euro.format(abs(b.economie)),
                            style = MaterialTheme.typography.displaySmall,
                            color = if (gain) VertGain else RougeUrgent,
                        )
                        Text(
                            "Tempo ${euro.format(b.coutTempo)} · option Base ${euro.format(b.coutBase)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            "Du ${jourEnClair(b.debut)} au ${jourEnClair(b.fin)} · ${"%.0f".format(b.totalKwh)} kWh",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "claude") { SectionAvisClaude(avis, demandeEnCours, demanderClaude, conseilClaude) }
            etat.analyse?.let { a ->
                if (a.repartition != null) item(key = "repartition") { SectionRepartition(a) }
                if (a.profilSemaine != null || a.profilWeekend != null) {
                    item(key = "journee") { SectionJournee(a) }
                } else if (etat.jours.any { !it.estime }) {
                    item(key = "reimport") {
                        Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.surfaceContainer) {
                            Text(
                                "Réimporte ton export de consommation horaire : l'appli garde désormais le détail heure par heure (journée type, talon, pointe).",
                                Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                item(key = "reperes") { SectionReperes(a, etat.foyer, etat.meteo) }
                if (a.conseils.isNotEmpty()) item(key = "pistes") { SectionConseilsAppli(a.conseils) }
            }
            item(key = "couleurs") {
                Column {
                    TitreSection("Par couleur de jour")
                    Carte(Modifier.fillMaxWidth()) {
                        var premier = true
                        listOf(Couleur.BLEU, Couleur.BLANC, Couleur.ROUGE).forEach { c ->
                            val x = b.parCouleur[c] ?: return@forEach
                            if (!premier) Filet(retrait = 40.dp)
                            premier = false
                            LigneRepere(
                                titre = "Jours ${c.nom.lowercase()}s",
                                detail = "${x.jours} j · HP ${"%.0f".format(x.hpKwh)} kWh · HC ${"%.0f".format(x.hcKwh)} kWh",
                                repere = { Point(couleurTempo(c), taille = 14.dp) },
                                fin = { Text(euro.format(x.cout), style = MaterialTheme.typography.titleMedium) },
                            )
                        }
                    }
                    val notes = buildList {
                        add("HP = heures pleines, HC = heures creuses. Heures pleines des jours rouges : ${"%.1f".format(b.partRougeHp * 100)} % de ta consommation.")
                        if (etat.tarifs.aboTempo == 0.0 && etat.tarifs.aboBase == 0.0) add("Abonnements non comptés : renseigne-les dans Tarifs pour un calcul complet.")
                        if (b.joursSansCouleur > 0) add("${b.joursSansCouleur} jour(s) sans couleur connue, comptés en bleu.")
                        if (b.estime) add("Une partie des jours n'a pas de détail horaire : heures pleines et creuses estimées.")
                    }
                    Text(
                        notes.joinToString(" "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                    )
                }
            }
            if (etat.analyse == null && b.conseils.isNotEmpty()) {
                item(key = "conseils") {
                    Column {
                        TitreSection("Conseils")
                        Carte(Modifier.fillMaxWidth()) {
                            b.conseils.forEachIndexed { i, conseil ->
                                if (i > 0) Filet()
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PastilleIcone(Icons.Outlined.Lightbulb, MaterialTheme.colorScheme.secondary)
                                    Spacer(Modifier.width(12.dp))
                                    Text(conseil, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
            item(key = "mois") {
                Column {
                    TitreSection("Mois par mois")
                    Carte(Modifier.fillMaxWidth()) {
                        b.mois.reversed().forEachIndexed { i, m ->
                            if (i > 0) Filet(retrait = 16.dp)
                            val gain = m.coutBase >= m.coutTempo
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        YearMonth.parse(m.mois).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)).replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        "${"%.0f".format(m.kwh)} kWh · ${euro.format(m.coutTempo)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Pilule(
                                    (if (gain) "− " else "+ ") + euro.format(abs(m.coutBase - m.coutTempo)),
                                    couleur = if (gain) VertGain else RougeUrgent,
                                    fond = if (gain) Sens.fondPositif else Sens.fondUrgent,
                                )
                            }
                        }
                    }
                }
            }
        } else if (!etat.chargement) {
            item(key = "vide") {
                EtatVide(
                    Icons.Outlined.Bolt,
                    "Pas encore de consommation",
                    "Importe ton export Linky pour voir ce que Tempo te fait gagner, couleur par couleur.",
                )
            }
        }

        if (etat.jours.isNotEmpty()) item(key = "foyer") { SectionFoyer(etat.foyer) { foyer = true } }

        item(key = "import") {
            Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { choisir.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/*", "application/octet-stream", "application/vnd.ms-excel")) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (b == null) "Importer un export Linky" else "Importer un nouvel export Linky")
                    }
                    Text(
                        "Sur le site d'Enedis (compte particulier) : Mes données → Télécharger : le fichier Excel (.xlsx) convient tel quel. " +
                            "Prends de préférence la consommation horaire (courbe de charge, à activer une fois) : elle permet de séparer heures pleines et creuses. " +
                            "Le calcul se fait sur le téléphone, rien n'est envoyé.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        TextButton(onClick = { tarifs = true }) { Text("Tarifs…") }
                        if (etat.jours.isNotEmpty()) TextButton(onClick = { confirmerEffacement = true }) { Text("Effacer les données") }
                    }
                }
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
