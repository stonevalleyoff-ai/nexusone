package fr.rbb.tableaudebord.ui.screens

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import fr.rbb.tableaudebord.data.AnalyseSalaires
import fr.rbb.tableaudebord.data.Bulletin
import fr.rbb.tableaudebord.data.EtatSalaires
import fr.rbb.tableaudebord.data.variationNet
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val euro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val VertHausse = Color(0xFF2E7D32)
private fun e(v: Double?) = v?.let { euro.format(it) } ?: "—"
private fun moisLong(m: String) = runCatching {
    YearMonth.parse(m).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)).replaceFirstChar { it.uppercase() }
}.getOrDefault(m)
/** « Ministère des Armées (Armée de l'air…) » → « Ministère ». */
private fun employeurCourt(e: String?): String =
    e?.trim()?.split(' ', '(', ',')?.firstOrNull { it.length >= 3 }?.take(14) ?: "autre"

private fun moisCourt(m: String) = runCatching { YearMonth.parse(m).format(DateTimeFormatter.ofPattern("MMM yy", Locale.FRENCH)) }.getOrDefault(m)

/** Bulletins de salaire relevés et commentés par Claude. */
@Composable
fun VueSalaires(etat: EtatSalaires, deposer: (List<android.net.Uri>) -> Unit, marquerVu: () -> Unit) {
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) deposer(it) }
    val a = etat.analyse
    var moisChoisi by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(a?.dernier?.mois) { marquerVu() }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FilledTonalButton(onClick = { choisir.launch(arrayOf("application/pdf", "image/*", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Déposer des bulletins ou documents")
            }
            Text(
                "Même dépôt que dans Documents : Claude reconnaît les bulletins, les range dans Finance/Bulletins de salaire et les commente au prochain tri. Ceux reçus par mail sont pris aussi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        etat.probleme?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (a == null || a.bulletins.isEmpty()) {
            item { CarteVide("Pas encore de bulletin analysé. Les bulletins déjà dans tes archives seront repris à l'archivage du dimanche.") }
            return@LazyColumn
        }
        val liste = a.parMois
        // Identifiant de chaque bulletin : plusieurs peuvent tomber le même mois (deux employeurs, rappel…).
        val cles = fr.rbb.tableaudebord.ui.clesUniques(liste) { it.mois + "|" + it.employeur.orEmpty() }.map { it.toString() }
        val iChoisi = cles.indexOf(moisChoisi).takeIf { it >= 0 } ?: liste.lastIndex
        val b = liste[iChoisi]
        item {
            Text(
                "Analyse de Claude" + (a.genereLe?.let { " · " + jourLisible(it) } ?: "") + " · ${liste.size} bulletin(s)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (liste.size > 1) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), reverseLayout = true) {
                    // Du plus récent au plus ancien, le plus récent visible d'abord (comme avant).
                    val ordre = liste.indices.reversed().toList()
                    items(ordre.size, key = { cles[ordre[it]] }) { j ->
                        val i = ordre[j]
                        val x = liste[i]
                        val plusieurs = liste.count { it.mois == x.mois } > 1
                        FilterChip(
                            selected = i == iChoisi,
                            onClick = { moisChoisi = cles[i] },
                            label = { Text(moisCourt(x.mois) + if (plusieurs) " · " + employeurCourt(x.employeur) else "") },
                        )
                    }
                }
            }
        }
        item { CarteBulletin(a, b) }
        val alertes = a.alertes.sortedByDescending { it.mois.orEmpty() }
        if (alertes.isNotEmpty()) {
            item { Titre("Points à vérifier") }
            itemsSurs(alertes, cle = { "a" + (it.id ?: (it.type + it.libelle + it.mois)) }) { al ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp)) {
                        Row {
                            Text("⚠️ " + al.libelle, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            al.montant?.let { Text(e(it), fontWeight = FontWeight.SemiBold) }
                        }
                        al.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        al.mois?.let { Text(moisLong(it), style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
        val totaux = a.totauxParMois
        if (totaux.size >= 2) {
            item { Titre("Évolution") }
            item { Courbes(totaux) }
        }
        if (a.commentaires.isNotEmpty()) {
            item { Titre("Commentaires de Claude") }
            itemsSurs(a.commentaires, cle = { "c" + (it.id ?: it.titre) }) { c ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("💬 " + c.titre, fontWeight = FontWeight.Medium)
                        c.texte?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
            }
        }
        if (a.annees.isNotEmpty()) {
            item { Titre("Par année") }
            itemsSurs(a.annees.sortedByDescending { it.annee }, cle = { "y" + it.annee }) { y ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${y.annee}", fontWeight = FontWeight.SemiBold)
                        Ligne("Brut", y.brut)
                        Ligne("Net imposable", y.netImposable)
                        Ligne("Prélèvement à la source", y.prelevementSource)
                        Ligne("Net payé", y.netAPayer, gras = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun Titre(t: String) {
    Text(t, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Ligne(nom: String, v: Double?, gras: Boolean = false, detail: String? = null) {
    if (v == null) return
    Row {
        Text(nom + (detail?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(e(v), style = MaterialTheme.typography.bodyMedium, fontWeight = if (gras) FontWeight.SemiBold else null)
    }
}

@Composable
private fun CarteBulletin(a: AnalyseSalaires, b: Bulletin) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(moisLong(b.mois) + (b.employeur?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(e(b.netAPayer), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text("net à payer", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp))
                Spacer(Modifier.weight(1f))
                variationNet(a, b)?.takeIf { abs(it) >= 0.01 }?.let { v ->
                    Text(
                        (if (v > 0) "+" else "−") + euro.format(abs(v)),
                        color = if (v > 0) VertHausse else RougeUrgent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            val autres = a.memeMois(b)
            if (autres.isNotEmpty()) {
                val total = (listOf(b) + autres).mapNotNull { it.netAPayer }.sum()
                Text(
                    "Ce mois-ci aussi : " + autres.joinToString(", ") { (it.employeur ?: "autre bulletin") + " (" + e(it.netAPayer) + ")" } +
                        " · total du mois ${e(total)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            b.commentaire?.let {
                Text(
                    "💬 $it",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp)).padding(10.dp),
                )
            }
            Ligne("Salaire de base", b.salaireBase)
            Ligne("Brut", b.brut, gras = true)
            b.primes.forEach { p -> Ligne("  " + p.libelle, p.montant) }
            Ligne("Cotisations salariales", b.cotisations?.let { -abs(it) })
            Ligne("Net imposable", b.netImposable)
            Ligne("Prélèvement à la source", b.prelevementSource?.let { -abs(it) }, detail = b.tauxPas?.let { "taux ${"%.1f".format(it)} %" })
            Ligne("Coût total employeur", b.coutEmployeur)
            val heures = listOfNotNull(
                b.heures?.let { "${"%.2f".format(it)} h" },
                b.heuresSup?.takeIf { it > 0 }?.let { "dont ${"%.2f".format(it)} h sup." },
            ).joinToString(" ")
            if (heures.isNotEmpty()) Text("Heures : $heures", style = MaterialTheme.typography.bodySmall)
            val repos = listOfNotNull(
                b.conges?.solde?.let { "congés restants ${"%.1f".format(it)} j" },
                b.rttSolde?.let { "RTT ${"%.1f".format(it)} j" },
            ).joinToString(" · ")
            if (repos.isNotEmpty()) Text(repos.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Net à payer (couleur principale) et brut (gris), mois par mois, tous bulletins du mois additionnés. */
@Composable
private fun Courbes(mois: List<fr.rbb.tableaudebord.data.TotalMois>) {
    val net = mois.map { it.net }
    val brut = mois.map { it.brut }
    val valeurs = (net + brut).filterNotNull()
    if (valeurs.isEmpty()) return
    val couleurNet = MaterialTheme.colorScheme.primary
    val couleurBrut = MaterialTheme.colorScheme.outline
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val mini = valeurs.min() * 0.95
                val maxi = valeurs.max() * 1.02
                val pas = if (mois.size > 1) size.width / (mois.size - 1) else 0f
                fun y(v: Double) = (size.height - (v - mini) / (maxi - mini).coerceAtLeast(1.0) * size.height).toFloat()
                listOf(brut to couleurBrut, net to couleurNet).forEach { (serie, couleur) ->
                    val chemin = Path()
                    var debut = true
                    serie.forEachIndexed { i, v ->
                        if (v == null) return@forEachIndexed
                        if (debut) chemin.moveTo(i * pas, y(v)) else chemin.lineTo(i * pas, y(v))
                        debut = false
                    }
                    drawPath(chemin, couleur, style = Stroke(width = 2.5.dp.toPx()))
                    serie.lastOrNull()?.let { drawCircle(couleur, 3.dp.toPx(), Offset((serie.size - 1) * pas, y(it))) }
                }
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(couleurNet, CircleShape))
                Text(" Net à payer   ", style = MaterialTheme.typography.labelSmall)
                Box(Modifier.size(10.dp).background(couleurBrut, CircleShape))
                Text(" Brut", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                Text(moisCourt(mois.first().mois) + " → " + moisCourt(mois.last().mois), style = MaterialTheme.typography.labelSmall)
            }
            if (mois.any { it.nb > 1 }) {
                Text("Mois à plusieurs bulletins : montants additionnés.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
