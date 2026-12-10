package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.BilanEau
import fr.rbb.tableaudebord.data.BlocFacture
import fr.rbb.tableaudebord.data.Eau
import fr.rbb.tableaudebord.data.EtatEau
import fr.rbb.tableaudebord.data.ReleveEau
import fr.rbb.tableaudebord.data.TarifEau
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val euros = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val eurosRonds = NumberFormat.getCurrencyInstance(Locale.FRANCE).apply { maximumFractionDigits = 0 }
private val jourLong = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRANCE)

/** Finance → Analyse → Eau : relevés du compteur, estimation à l'année, prochaine facture ou régularisation. */
@Composable
fun VueEau(
    etat: EtatEau,
    bloc: BlocFacture?,
    personnes: Int?,
    ajouter: (ReleveEau) -> String?,
    supprimer: (String) -> Unit,
    changerTarif: (TarifEau) -> Unit,
    ouvrirContrat: (() -> Unit)?,
) {
    val b = remember(etat, bloc, personnes) { Eau.bilan(etat.releves, etat.tarif, bloc, personnes, LocalDate.now()) }
    var ajout by remember { mutableStateOf(false) }
    var tarif by remember { mutableStateOf(false) }
    var aSupprimer by remember { mutableStateOf<ReleveEau?>(null) }
    if (ajout) DialogueReleveEau(b.releves.firstOrNull(), fermer = { ajout = false }, valider = { r -> ajouter(r).also { if (it == null) ajout = false } })
    if (tarif) DialogueTarifEau(etat.tarif, b, bloc, fermer = { tarif = false }, valider = { changerTarif(it); tarif = false })
    aSupprimer?.let { r ->
        AlertDialog(
            onDismissRequest = { aSupprimer = null },
            title = { Text("Supprimer ce relevé ?") },
            text = { Text("${Eau.m3(r.index)} m³ le ${jourLong.format(Eau.jour(r.date))}.") },
            confirmButton = { TextButton(onClick = { supprimer(r.id); aSupprimer = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { aSupprimer = null }) { Text("Annuler") } },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "ajouter") {
            FilledTonalButton(onClick = { ajout = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Text("  Ajouter un relevé du compteur")
            }
        }
        if (b.fuite) {
            item(key = "fuite") {
                Carte(Modifier.fillMaxWidth(), couleur = Sens.fondUrgent) {
                    Text(
                        "💧 Fuite possible : %.0f L par jour depuis le dernier relevé, plus du double de d'habitude (%.0f L). ".format(b.litresJourRecent, b.litresJour) +
                            "Ferme tous les robinets et regarde si le compteur tourne encore.",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        item(key = "conso") { CarteConsoEau(b) }
        b.prochaine?.let { p ->
            item(key = "prochaine") {
                Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val regul = p.regularisation
                        Text(
                            if (regul != null) "Régularisation estimée" else "Prochaine facture estimée",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            when {
                                regul != null && regul >= 0 -> euros.format(regul) + " à payer en plus"
                                regul != null -> euros.format(-regul) + " remboursés"
                                p.montant != null -> euros.format(p.montant)
                                else -> "%.1f m³".format(Locale.FRANCE, p.m3)
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            buildString {
                                append("Vers le ").append(jourLong.format(p.date)).append(" · ")
                                append("%.1f m³ depuis le relevé du %s".format(Locale.FRANCE, p.m3, jourLong.format(p.depuis)))
                                if (regul != null && p.montant != null && p.dejaPaye != null) {
                                    append("\n").append(euros.format(p.montant)).append(" de consommation et d'abonnement, ")
                                    append(euros.format(p.dejaPaye)).append(" déjà prélevés en mensualités")
                                } else if (p.montant != null) {
                                    append(" (abonnement compris)")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Estimation au rythme de tes relevés : plus ils sont récents, plus elle est juste.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item(key = "tarif") {
            Carte(Modifier.fillMaxWidth(), onClick = { tarif = true }) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Tarif", style = MaterialTheme.typography.titleSmall)
                    Text(
                        (b.prixM3?.let { "%.2f € le m³".format(Locale.FRANCE, it) + " (" + b.sourcePrix + ")" } ?: "Prix du m³ inconnu") +
                            (if (b.abonnementAn > 0) " · abonnement " + eurosRonds.format(b.abonnementAn) + " par an" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    (etat.tarif.mensualite ?: bloc?.takeIf { it.frequence == "mensuel" }?.montantMensuel)?.let {
                        Text("Mensualité " + euros.format(it), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Toucher pour corriger", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (bloc != null && ouvrirContrat != null) {
            item(key = "contrat") {
                OutlinedButton(onClick = ouvrirContrat, modifier = Modifier.fillMaxWidth()) {
                    Text("Contrat d'eau : " + bloc.fournisseur.ifBlank { "voir dans Factures" })
                }
            }
        }
        if (b.releves.isNotEmpty()) {
            item(key = "releves") {
                Column {
                    TitreSection("Relevés")
                    Carte(Modifier.fillMaxWidth()) {
                        b.releves.forEachIndexed { i, r ->
                            if (i > 0) Filet(retrait = 16.dp)
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(Eau.m3(r.index) + " m³", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        jourLong.format(Eau.jour(r.date)) +
                                            (if (r.source == "facture") " · 🧾 lu sur la facture" else "") +
                                            (if (r.nouveauCompteur) " · nouveau compteur" else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (r.source != "facture") {
                                    IconButton(onClick = { aSupprimer = r }) { Icon(Icons.Outlined.Delete, contentDescription = "Supprimer") }
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "aide") {
            Text(
                "Le compteur se lit en m³ : les chiffres noirs (les rouges sont les litres, à mettre après la virgule). " +
                    "Claude ajoute aussi l'index et le prix du m³ de chaque facture d'eau qu'il range.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CarteConsoEau(b: BilanEau) {
    Carte(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("💧", style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(40.dp))
                Text("Ma consommation d'eau", style = MaterialTheme.typography.titleSmall)
            }
            if (b.m3An != null) {
                Text(
                    "%.0f m³ par an".format(Locale.FRANCE, b.m3An) + (b.coutAn?.let { " · ≈ " + eurosRonds.format(it) } ?: ""),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("%.0f litres par jour en moyenne".format(b.litresJour), style = MaterialTheme.typography.bodyMedium)
                b.litresJourRecent?.let {
                    Text("%.0f L par jour depuis l'avant-dernier relevé".format(it), style = MaterialTheme.typography.bodySmall)
                }
                b.repereM3An?.let { r ->
                    val ecart = (b.m3An - r) / r * 100
                    Text(
                        "Un foyer comme le tien : ≈ %.0f m³ par an · ".format(r) +
                            when {
                                ecart > 15 -> "tu es %.0f %% au-dessus".format(ecart)
                                ecart < -15 -> "tu es %.0f %% en dessous".format(-ecart)
                                else -> "tu es dans la moyenne"
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            b.facture12Mois?.let {
                Text("Facturé sur les 12 derniers mois : " + euros.format(it), style = MaterialTheme.typography.bodySmall)
            }
            b.manque?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueReleveEau(dernier: ReleveEau?, fermer: () -> Unit, valider: (ReleveEau) -> String?) {
    var date by remember { mutableStateOf(LocalDate.now()) }
    var index by remember { mutableStateOf("") }
    var nouveau by remember { mutableStateOf(false) }
    var erreur by remember { mutableStateOf<String?>(null) }
    var choixDate by remember { mutableStateOf(false) }
    if (choixDate) {
        val etat = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { choixDate = false },
            confirmButton = {
                TextButton(onClick = {
                    etat.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    choixDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { choixDate = false }) { Text("Annuler") } },
        ) { DatePicker(state = etat) }
    }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Relevé du compteur d'eau") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { choixDate = true }, modifier = Modifier.fillMaxWidth()) { Text("Le " + jourLong.format(date)) }
                OutlinedTextField(
                    value = index,
                    onValueChange = { index = it; erreur = null },
                    label = { Text("Index en m³") },
                    placeholder = { Text(dernier?.let { "dernier : " + Eau.m3(it.index) } ?: "ex. 1234,567") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().clickable { nouveau = !nouveau }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = nouveau, onCheckedChange = { nouveau = it })
                    Text("Nouveau compteur", style = MaterialTheme.typography.bodyMedium)
                }
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = Eau.lireIndex(index)
                erreur = if (v == null) "Index illisible." else valider(
                    ReleveEau("moi-" + System.currentTimeMillis(), date.toString(), v, source = "moi", nouveauCompteur = nouveau),
                )
            }) { Text("Ajouter") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

@Composable
private fun DialogueTarifEau(tarif: TarifEau, b: BilanEau, bloc: BlocFacture?, fermer: () -> Unit, valider: (TarifEau) -> Unit) {
    fun texte(v: Double?) = v?.let { "%.2f".format(Locale.FRANCE, it) }.orEmpty()
    var prix by remember { mutableStateOf(texte(tarif.prixM3)) }
    var abonnement by remember { mutableStateOf(texte(tarif.abonnementAn)) }
    var mensualite by remember { mutableStateOf(texte(tarif.mensualite)) }
    var prochaine by remember { mutableStateOf(tarif.prochaineFacture.orEmpty()) }
    var erreur by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Tarif de l'eau") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Laisse vide pour reprendre ce que Claude lit sur tes factures" +
                        (b.prixM3?.takeIf { tarif.prixM3 == null }?.let { " (%.2f € le m³)".format(Locale.FRANCE, it) } ?: "") + ".",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(prix, { prix = it; erreur = null }, label = { Text("Prix du m³ TTC (€)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(abonnement, { abonnement = it; erreur = null }, label = { Text("Abonnement par an (€)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(mensualite, { mensualite = it; erreur = null }, label = { Text("Mensualité, si mensualisé (€)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(prochaine, { prochaine = it; erreur = null }, label = { Text("Prochaine facture (AAAA-MM-JJ)") }, singleLine = true,
                    placeholder = { Text(bloc?.prochaineEcheance ?: b.prochaine?.date?.toString() ?: "") }, modifier = Modifier.fillMaxWidth())
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                fun nombre(s: String): Pair<Boolean, Double?> = if (s.isBlank()) true to null else Eau.lireIndex(s).let { (it != null && it >= 0) to it }
                val (okP, p) = nombre(prix)
                val (okA, a) = nombre(abonnement)
                val (okM, m) = nombre(mensualite)
                val okD = prochaine.isBlank() || Eau.jour(prochaine.trim()) != null
                if (okP && okA && okM && okD) valider(TarifEau(p, a, m, prochaine.trim().ifBlank { null }))
                else erreur = "Un montant ou la date n'est pas lisible."
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
