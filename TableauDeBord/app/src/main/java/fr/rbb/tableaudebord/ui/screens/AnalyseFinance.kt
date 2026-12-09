package fr.rbb.tableaudebord.ui.screens

import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.ui.itemsSurs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.AlerteFinance
import fr.rbb.tableaudebord.data.EtatAnalyse
import fr.rbb.tableaudebord.data.Recurrent
import fr.rbb.tableaudebord.data.ReleveAImporter
import fr.rbb.tableaudebord.data.ReleveRefuse
import fr.rbb.tableaudebord.data.Releves
import fr.rbb.tableaudebord.data.StatutsAlerte
import fr.rbb.tableaudebord.data.SyntheseMois
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.jourLisible
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val euro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val VertBaisse: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable get() = Sens.positif
private fun e(v: Double?) = v?.let { euro.format(it) } ?: "—"
private fun moisLisible(m: String) = runCatching {
    YearMonth.parse(m).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)).replaceFirstChar { it.uppercase() }
}.getOrDefault(m)

fun iconeAlerte(type: String) = when (type) {
    "hausse" -> "📈"
    "nouveau" -> "🆕"
    "illisible" -> "📄"
    else -> "⚠️"
}

/** « +3,20 € » en rouge pour une hausse, en vert pour une baisse. */
@Composable
private fun Variation(v: Double?) {
    if (v == null || abs(v) < 0.005) return
    Text(
        (if (v > 0) "+" else "−") + euro.format(abs(v)),
        style = MaterialTheme.typography.labelMedium,
        color = if (v > 0) RougeUrgent else VertBaisse,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun VueAnalyse(
    etat: EtatAnalyse,
    envoi: Boolean,
    importer: (List<android.net.Uri>) -> Unit,
    marquer: (AlerteFinance, String?) -> Unit,
    toutVu: () -> Unit,
    resilier: (Recurrent) -> Unit = {},
    demandee: (Recurrent) -> Boolean = { false },
) {
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importer(it) }
    val a = etat.analyse
    var moisChoisi by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FilledTonalButton(onClick = { choisir.launch(Releves.TYPES_SELECTEUR) }, enabled = !envoi, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (envoi) "Envoi…" else "Déposer des relevés ou documents")
            }
            if (envoi) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(
                "Même dépôt que dans Documents (et Partager → « Déposer pour Claude ») : n'importe quelle banque, CSV, PDF, Excel, OFX ou QIF. " +
                    "Claude reconnaît les relevés, les range dans Finance/Relevés et les analyse au prochain tri (ou après Actualiser).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        etat.probleme?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (etat.versionTropRecente) {
            item {
                Text(
                    "Analyse écrite dans un format plus récent que cette version de l'appli : certains éléments peuvent manquer. Mets l'appli à jour.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (a == null) {
            item { CarteVide("Pas encore d'analyse. Dépose un relevé (bouton Déposer, ou Partager → Tableau de bord) : Claude le range et l'analyse au prochain tri.") }
            return@LazyColumn
        }

        item {
            Text(
                "Analyse de Claude" + (a.genereLe?.let { " · " + jourLisible(it) } ?: "") +
                    (if (a.relevesTraites.isNotEmpty()) " · ${a.relevesTraites.size} relevé(s)" else ""),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        a.relevesIllisibles.forEach { r ->
            item {
                Text(
                    "📄 Relevé illisible : ${r.nom ?: r.id ?: "?"}" + (r.raison?.let { " — $it" } ?: ""),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Alertes à lire
        val nonLues = etat.nonLues
        if (nonLues.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TitreSection("Alertes (${nonLues.size})", Modifier.weight(1f))
                    TextButton(onClick = toutVu) { Text("Tout marquer vu") }
                }
            }
            itemsSurs(nonLues, cle = { "a" + it.cle }) { al -> CarteAlerte(al, null, marquer) }
        }

        // Conseils
        if (a.conseils.isNotEmpty()) {
            item { TitreSection("Conseils") }
            itemsSurs(a.conseils, cle = { "c" + (it.id ?: it.titre) }) { c ->
                Carte(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("💡 " + c.titre, fontWeight = FontWeight.Medium)
                        c.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                        c.economieEstimee?.takeIf { it > 0 }?.let {
                            Text(
                                "Économie estimée : ${e(it)} par an",
                                style = MaterialTheme.typography.labelMedium,
                                color = VertBaisse,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        // Prélèvements récurrents
        if (a.recurrents.isNotEmpty()) {
            item {
                TitreSection("Prélèvements récurrents (${a.recurrents.size})")
                Text(
                    "Touche un prélèvement pour faire préparer sa lettre de résiliation par Claude.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val tries = a.recurrents.sortedWith(compareByDescending<Recurrent> { (it.variation ?: 0.0) > 0.005 }.thenByDescending { it.montantActuel ?: 0.0 })
            itemsSurs(tries, cle = { "r" + it.libelle + it.banque.orEmpty() }) { r -> LigneRecurrent(r, demandee(r)) { resilier(r) } }
        }

        // Synthèse mensuelle
        if (a.syntheses.isNotEmpty()) {
            val liste = a.syntheses.sortedByDescending { it.mois }
            val choisi = liste.firstOrNull { it.mois == moisChoisi } ?: liste.first()
            item { TitreSection("Synthèse mensuelle") }
            if (liste.size > 1) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsSurs(liste, cle = { it.mois }) { s ->
                            FilterChip(selected = s.mois == choisi.mois, onClick = { moisChoisi = s.mois }, label = { Text(moisLisible(s.mois)) })
                        }
                    }
                }
            }
            item { CarteSynthese(choisi) }
        }

        // Historique : alertes déjà vues ou ignorées
        val traitees = a.alertes.filter { etat.statut(it) != null }.sortedByDescending { it.date.orEmpty() }
        if (traitees.isNotEmpty()) {
            item { TitreSection("Historique des alertes") }
            itemsSurs(traitees, cle = { "h" + it.cle }) { al -> CarteAlerte(al, etat.statut(al), marquer) }
        }
    }
}

@Composable
private fun TitreSection(t: String, modifier: Modifier = Modifier) {
    fr.rbb.tableaudebord.ui.TitreSection(t, modifier.padding(top = 4.dp))
}

@Composable
private fun CarteAlerte(a: AlerteFinance, statut: String?, marquer: (AlerteFinance, String?) -> Unit) {
    val lue = statut != null
    Carte(
        Modifier.fillMaxWidth(),
        // Hausse ou débit inattendu : rouge. Nouveau prélèvement, relevé illisible : simple point d'attention.
        couleur = when {
            lue -> Color.Unspecified
            a.type == "hausse" || a.type == "inattendu" -> MaterialTheme.colorScheme.errorContainer
            else -> Sens.fondAttention
        },
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(iconeAlerte(a.type) + " " + a.libelle, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                a.montant?.let { Text(e(it), fontWeight = FontWeight.SemiBold) }
            }
            a.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(a.date?.let { jourLisible(it) }, statut?.let { if (it == StatutsAlerte.IGNOREE) "ignorée" else "vue" })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
                if (lue) {
                    TextButton(onClick = { marquer(a, null) }) { Text("Remettre") }
                } else {
                    TextButton(onClick = { marquer(a, StatutsAlerte.IGNOREE) }) { Text("Ignorer") }
                    TextButton(onClick = { marquer(a, StatutsAlerte.VUE) }) { Text("Vu") }
                }
            }
        }
    }
}

@Composable
private fun LigneRecurrent(r: Recurrent, demandee: Boolean, resilier: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Carte(Modifier.fillMaxWidth(), onClick = { menu = true }) {
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(if (demandee) "Lettre de résiliation déjà demandée" else "Préparer la résiliation…") },
                enabled = !demandee,
                onClick = { menu = false; resilier() },
            )
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.libelle, fontWeight = FontWeight.Medium)
                Text(
                    listOfNotNull(r.categorie, r.frequence, r.banque, r.dernierDebit?.let { "dernier " + jourLisible(it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val points = r.historique.sortedBy { it.mois }.mapNotNull { it.montant }
            if (points.size >= 2) {
                MiniCourbe(points, Modifier.size(width = 64.dp, height = 28.dp).padding(horizontal = 6.dp))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(e(r.montantActuel), fontWeight = FontWeight.SemiBold)
                Variation(r.variation ?: r.montantActuel?.let { act -> r.montantPrecedent?.let { act - it } })
            }
        }
    }
}

/** Petite courbe de l'évolution d'un prélèvement, mois par mois. */
@Composable
private fun MiniCourbe(points: List<Double>, modifier: Modifier) {
    val couleur = if (points.last() > points.first() + 0.005) RougeUrgent else MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val mini = points.min()
        val maxi = points.max()
        val ecart = (maxi - mini).takeIf { it > 0.0001 } ?: 1.0
        val pas = size.width / (points.size - 1)
        fun y(v: Double) = (size.height - (v - mini) / ecart * size.height).toFloat()
        val chemin = Path()
        points.forEachIndexed { i, v -> if (i == 0) chemin.moveTo(0f, y(v)) else chemin.lineTo(i * pas, y(v)) }
        drawPath(chemin, couleur, style = Stroke(width = 2.dp.toPx()))
        drawCircle(couleur, 2.5.dp.toPx(), Offset(size.width, y(points.last())))
    }
}

@Composable
private fun CarteSynthese(s: SyntheseMois) {
    Carte(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(moisLisible(s.mois), fontWeight = FontWeight.SemiBold)
            s.totalRevenus?.let { LigneMontant("Revenus", it) }
            s.totalDepenses?.let { LigneMontant("Dépenses", it, gras = true) }
            s.totalPrelevements?.let { LigneMontant("dont prélèvements", it) }
            val cats = s.parCategorie.entries.sortedByDescending { it.value }
            val maxi = cats.maxOfOrNull { it.value }?.takeIf { it > 0 } ?: 1.0
            if (cats.isNotEmpty()) Text("Par catégorie", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            cats.forEach { (cat, v) ->
                Column {
                    Row {
                        Text(cat, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(e(v), style = MaterialTheme.typography.bodySmall)
                    }
                    Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp))) {
                        Box(
                            Modifier.fillMaxWidth((v / maxi).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LigneMontant(nom: String, v: Double, gras: Boolean = false) {
    Row {
        Text(nom, modifier = Modifier.weight(1f), fontWeight = if (gras) FontWeight.SemiBold else null)
        Text(e(v), fontWeight = if (gras) FontWeight.SemiBold else null)
    }
}

// ---------------------------------------------------------------------------
// Confirmation de l'import
// ---------------------------------------------------------------------------

private val periodeValide = Regex("20\\d\\d-(0[1-9]|1[0-2])")

@Composable
fun DialogueImportReleves(
    releves: List<ReleveAImporter>,
    refuses: List<ReleveRefuse>,
    modifier: (ReleveAImporter, ReleveAImporter) -> Unit,
    retirer: (ReleveAImporter) -> Unit,
    envoyer: () -> Unit,
    annuler: () -> Unit,
) {
    val valide = releves.isNotEmpty() && releves.all { periodeValide.matches(it.periode) && it.banque.isNotBlank() }
    AlertDialog(
        onDismissRequest = annuler,
        title = { Text(if (releves.isEmpty()) "Import impossible" else "Importer ${releves.size} relevé(s)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (releves.isNotEmpty()) {
                    Text(
                        "Vérifie la banque et le mois : ils servent à nommer le fichier dans Drive (banque_AAAA-MM). " +
                            "Pour le compte, un nom (ex. Compte joint), jamais de numéro.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                releves.forEach { r ->
                    Carte(couleur = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${r.nomOrigine} · ${r.format}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                IconButton(onClick = { retirer(r) }) { Icon(Icons.Outlined.Close, contentDescription = "Retirer") }
                            }
                            OutlinedTextField(
                                value = r.banque, onValueChange = { modifier(r, r.copy(banque = it)) },
                                label = { Text("Banque") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = r.compte, onValueChange = { modifier(r, r.copy(compte = it)) },
                                label = { Text("Compte (facultatif)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = r.periode, onValueChange = { modifier(r, r.copy(periode = it.trim())) },
                                label = { Text("Mois (AAAA-MM)") }, singleLine = true, isError = !periodeValide.matches(r.periode),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                refuses.forEach { Text("✗ ${it.nom} : ${it.raison}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (releves.isEmpty()) TextButton(onClick = annuler) { Text("OK") }
            else TextButton(onClick = envoyer, enabled = valide) { Text("Envoyer dans Drive") }
        },
        dismissButton = { if (releves.isNotEmpty()) TextButton(onClick = annuler) { Text("Annuler") } },
    )
}

