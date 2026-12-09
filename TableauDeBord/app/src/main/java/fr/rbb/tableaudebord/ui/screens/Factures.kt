package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.rbb.tableaudebord.data.BlocFacture
import fr.rbb.tableaudebord.data.CategorieFacture
import fr.rbb.tableaudebord.data.Contrat
import fr.rbb.tableaudebord.data.EtatFactures
import fr.rbb.tableaudebord.data.Facture
import fr.rbb.tableaudebord.data.Factures
import fr.rbb.tableaudebord.data.jourEnClair
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import java.text.NumberFormat
import java.util.Locale

private val euros = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val eurosRonds = NumberFormat.getCurrencyInstance(Locale.FRANCE).apply { maximumFractionDigits = 0 }

private fun mois(x: Double?) = x?.let { euros.format(it) + " / mois" } ?: "Montant inconnu"
private fun an(x: Double?) = x?.let { eurosRonds.format(it) + " / an" }

private fun nomType(t: String) = when (t) {
    "echeancier" -> "Échéancier"; "avis_echeance" -> "Avis d'échéance"; "regularisation" -> "Régularisation"
    "contrat" -> "Contrat"; "avenant" -> "Avenant"; "resiliation" -> "Résiliation"; else -> "Facture"
}

private fun nomFrequence(f: String?) = when (f) {
    "mensuel" -> "chaque mois"; "bimestriel" -> "tous les deux mois"; "trimestriel" -> "chaque trimestre"
    "semestriel" -> "deux fois par an"; "annuel" -> "une fois par an"; "ponctuel" -> "ponctuel"; else -> null
}

private fun nomPaiement(m: String?) = when (m) {
    "prelevement" -> "prélèvement"; "carte" -> "carte"; "virement" -> "virement"; "cheque" -> "chèque"; else -> m
}

/**
 * Volet en haut de Finance : total des contrats, puis une rangée de blocs (un par contrat).
 * Replié : une seule ligne. Vide : invite à retrouver les factures.
 */
@Composable
fun VoletFactures(
    etat: EtatFactures,
    suivi: List<Contrat>,
    replier: (Boolean) -> Unit,
    ouvrir: (BlocFacture) -> Unit,
    toutVoir: () -> Unit,
    retrouver: () -> Unit,
) {
    if (!etat.reglages.afficher) return
    val blocs = etat.blocs
    val total = Factures.total(blocs)
    val replie = etat.reglages.replie
    Column(Modifier.fillMaxWidth().padding(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { replier(!replie) }.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Factures", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (blocs.isEmpty()) "Claude range tes factures par contrat au tri du matin"
                    else buildString {
                        append(eurosRonds.format(total.mensuel)).append(" / mois · ").append(eurosRonds.format(total.annuel)).append(" / an")
                        append(" · ").append(total.contrats).append(if (total.contrats > 1) " contrats" else " contrat")
                        if (total.hausses > 0) append(" · ").append(total.hausses).append(if (total.hausses > 1) " hausses" else " hausse")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (blocs.isNotEmpty()) TextButton(onClick = toutVoir) { Text("Tout voir") }
            Icon(if (replie) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, contentDescription = if (replie) "Déplier" else "Replier")
        }
        if (!replie) {
            if (blocs.isEmpty()) {
                Carte(Modifier.fillMaxWidth().padding(top = 4.dp), couleur = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Électricité, eau, assurances, internet, crédits, abonnements : un bloc par contrat, avec le lien au contrat et le montant par mois et par an. " +
                                "Les nouvelles factures s'ajoutent à chaque tri.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(onClick = retrouver, modifier = Modifier.fillMaxWidth()) { Text("Retrouver mes factures des 12 derniers mois") }
                    }
                }
            } else {
                LazyRow(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(blocs, key = { it.id }) { b -> BlocCompact(b, Factures.resiliationProche(b, suivi) != null) { ouvrir(b) } }
                }
            }
            etat.probleme?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun BlocCompact(b: BlocFacture, echeanceProche: Boolean, ouvrir: () -> Unit) {
    val m = Factures.montants(b)
    val c = CategorieFacture.de(b.categorie)
    val resilie = b.statut == "resilie"
    Surface(
        onClick = ouvrir,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.width(156.dp).heightIn(min = 118.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.emoji, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                when {
                    resilie -> Pilule("Résilié")
                    b.hausse?.nouveau != null -> Pilule("Hausse", couleur = Sens.urgent, fond = Sens.fondUrgent)
                    echeanceProche -> Pilule("Échéance", couleur = Sens.attention, fond = Sens.fondAttention)
                    b.contrat?.introuvable == true || b.statut == "a_verifier" -> Pilule("À vérifier")
                }
            }
            Text(Factures.nom(b), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                b.fournisseur,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                m.mensuel?.let { (if (m.estime) "≈ " else "") + eurosRonds.format(it) + " / mois" } ?: "—",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            an(m.annuel)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Tous les blocs, par famille, avec le total de chaque famille. */
@Composable
fun EcranToutesFactures(etat: EtatFactures, suivi: List<Contrat>, fermer: () -> Unit, ouvrir: (BlocFacture) -> Unit) {
    PleinEcran("Factures par contrat", fermer) {
        val blocs = etat.blocs
        val total = Factures.total(blocs)
        LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "total") {
                Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text(eurosRonds.format(total.mensuel) + " par mois", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            eurosRonds.format(total.annuel) + " par an · " + total.contrats + " contrats en cours" +
                                (if (total.sansMontant > 0) " · ${total.sansMontant} sans montant connu" else ""),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            CategorieFacture.FAMILLES.forEach { famille ->
                val dans = blocs.filter { CategorieFacture.de(it.categorie).famille == famille }
                if (dans.isEmpty()) return@forEach
                item(key = "f-$famille") {
                    val t = Factures.total(dans)
                    Column {
                        TitreSection("$famille · ${eurosRonds.format(t.mensuel)} / mois")
                        Carte(Modifier.fillMaxWidth()) {
                            dans.forEachIndexed { i, b ->
                                if (i > 0) Filet(retrait = 56.dp)
                                val m = Factures.montants(b)
                                Row(
                                    Modifier.fillMaxWidth().clickable { ouvrir(b) }.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(CategorieFacture.de(b.categorie).emoji, style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(40.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(Factures.nom(b), style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            listOfNotNull(b.fournisseur.takeIf { it.isNotBlank() }, if (b.statut == "resilie") "résilié" else null,
                                                Factures.resiliationProche(b, suivi)?.let { "résilier avant le " + jourEnClair(it) }).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(m.mensuel?.let { (if (m.estime) "≈ " else "") + eurosRonds.format(it) } ?: "—", style = MaterialTheme.typography.titleSmall)
                                        an(m.annuel)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "note") {
                Text(
                    "« ≈ » : montant calculé (l'annuel divisé par 12, ou la dernière échéance multipliée par sa fréquence).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Détail d'un contrat : montants, échéances, contrat, factures, évolution, actions. */
@Composable
fun EcranBlocFacture(
    b: BlocFacture,
    tous: List<BlocFacture>,
    suivi: List<Contrat>,
    fermer: () -> Unit,
    ouvrirDocument: (String, String) -> Unit,
    deplacer: (factureId: String, versBloc: String) -> Unit,
    masquer: () -> Unit,
    resilier: (() -> Unit)?,
    question: (String) -> Unit,
    versEnergie: (() -> Unit)?,
) {
    val m = Factures.montants(b)
    val contratSuivi = suivi.firstOrNull { it.id == b.contrat?.suiviId }
    var aDeplacer by remember { mutableStateOf<Facture?>(null) }
    var poser by remember { mutableStateOf(false) }
    var confirmerMasquer by remember { mutableStateOf(false) }
    aDeplacer?.let { f ->
        AlertDialog(
            onDismissRequest = { aDeplacer = null },
            title = { Text("Ranger dans quel contrat ?") },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(tous.filter { it.id != b.id }, key = { it.id }) { autre ->
                        Text(
                            CategorieFacture.de(autre.categorie).emoji + "  " + Factures.nom(autre) + " — " + autre.fournisseur,
                            Modifier.fillMaxWidth().clickable { deplacer(f.id, autre.id); aDeplacer = null }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { aDeplacer = null }) { Text("Annuler") } },
        )
    }
    if (poser) {
        var texte by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { poser = false },
            title = { Text("Question à Claude") },
            text = {
                OutlinedTextField(texte, { texte = it }, placeholder = { Text("Puis-je payer moins cher ? Que couvre ce contrat ?") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { TextButton(enabled = texte.isNotBlank(), onClick = { question(texte); poser = false }) { Text("Envoyer") } },
            dismissButton = { TextButton(onClick = { poser = false }) { Text("Annuler") } },
        )
    }
    if (confirmerMasquer) {
        AlertDialog(
            onDismissRequest = { confirmerMasquer = false },
            title = { Text("Masquer ce contrat ?") },
            text = { Text("Il disparaît du volet Factures et du total. Pour le revoir : demande-le à Claude (réglages de l'appli, section factures).") },
            confirmButton = { TextButton(onClick = { confirmerMasquer = false; masquer() }) { Text("Masquer") } },
            dismissButton = { TextButton(onClick = { confirmerMasquer = false }) { Text("Annuler") } },
        )
    }

    PleinEcran(CategorieFacture.de(b.categorie).emoji + "  " + Factures.nom(b), fermer) {
        LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "montants") {
                Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(b.fournisseur, style = MaterialTheme.typography.labelLarge)
                        Text((if (m.estime && m.mensuel != null) "≈ " else "") + mois(m.mensuel), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        an(m.annuel)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                        val details = listOfNotNull(nomFrequence(b.frequence)?.let { "Payé $it" }, nomPaiement(b.modePaiement)?.let { "par $it" }).joinToString(" ")
                        if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodySmall)
                        b.hausse?.let { h ->
                            if (h.nouveau != null) Text(
                                "Hausse" + (h.depuis?.let { " depuis le " + jourEnClair(it) } ?: "") + " : " +
                                    (h.ancien?.let { euros.format(it) + " → " } ?: "") + euros.format(h.nouveau) +
                                    (h.pourcentage?.let { " (+${"%.1f".format(it)} %)" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Sens.urgent,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        b.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) }
                    }
                }
            }
            item(key = "contrat") {
                Column {
                    TitreSection("Contrat")
                    Carte(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val c = b.contrat
                            when {
                                c?.driveId != null -> TextButton(onClick = { ouvrirDocument(c.driveId, c.titre ?: "Contrat") }, contentPadding = PaddingValues(0.dp)) {
                                    Text("📄 " + (c.titre ?: "Ouvrir le contrat"))
                                }
                                c?.introuvable == true -> Text("Contrat introuvable dans Drive et Gmail : dépose-le dans l'appli (Documents), Claude le rattachera.", style = MaterialTheme.typography.bodyMedium)
                                else -> Text(c?.titre ?: "Pas encore de document de contrat rattaché.", style = MaterialTheme.typography.bodyMedium)
                            }
                            c?.debut?.let { Text("Depuis le " + jourEnClair(it), style = MaterialTheme.typography.bodySmall) }
                            (b.prochaineEcheance ?: contratSuivi?.dateEcheance)?.let { Text("Prochaine échéance : " + jourEnClair(it), style = MaterialTheme.typography.bodySmall) }
                            (b.resiliationAvant ?: contratSuivi?.resiliationAvant)?.let {
                                Text("À résilier avant le " + jourEnClair(it) + " pour ne pas être reconduit", style = MaterialTheme.typography.bodySmall)
                            }
                            if (contratSuivi?.resiliableATousMoment == true) Text("Résiliable à tout moment", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            val historique = b.factures.filter { it.montant != null && it.type in setOf("facture", "echeancier", "avis_echeance", "regularisation") }
                .sortedBy { it.date.orEmpty() }.takeLast(12)
            if (historique.size >= 2) item(key = "evolution") { Evolution(historique) }
            if (b.factures.isNotEmpty()) {
                item(key = "factures") {
                    Column {
                        TitreSection("Factures et documents")
                        Carte(Modifier.fillMaxWidth()) {
                            b.factures.forEachIndexed { i, f ->
                                if (i > 0) Filet(retrait = 16.dp)
                                LigneFacture(f, ouvrir = f.driveId?.let { id -> { ouvrirDocument(id, f.titre ?: nomType(f.type)) } }, deplacer = if (tous.size > 1) ({ aDeplacer = f }) else null)
                            }
                        }
                    }
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    versEnergie?.let { OutlinedButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Voir ma consommation (Énergie)") } }
                    OutlinedButton(onClick = { poser = true }, modifier = Modifier.fillMaxWidth()) { Text("Poser une question à Claude") }
                    if (resilier != null && b.statut != "resilie") OutlinedButton(onClick = resilier, modifier = Modifier.fillMaxWidth()) { Text("Préparer la résiliation") }
                    TextButton(onClick = { confirmerMasquer = true }, modifier = Modifier.fillMaxWidth()) { Text("Masquer ce contrat") }
                }
            }
        }
    }
}

@Composable
private fun LigneFacture(f: Facture, ouvrir: (() -> Unit)?, deplacer: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().let { if (ouvrir != null) it.clickable(onClick = ouvrir) else it }.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(nomType(f.type) + (f.periode?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
            Text(
                listOfNotNull(f.date?.let { jourEnClair(it) }, f.titre).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        f.montant?.let { Text(euros.format(it), style = MaterialTheme.typography.titleSmall) }
        if (deplacer != null) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "Options de la facture") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Pas le bon contrat…") }, onClick = { menu = false; deplacer() })
                }
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** Montants des 12 dernières échéances : barres simples, la dernière mise en avant. */
@Composable
private fun Evolution(h: List<Facture>) {
    val bleu = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF338CED) else Color(0xFF257DE0)
    val max = h.maxOf { it.montant!! }.takeIf { it > 0 } ?: 1.0
    var choisie by remember { mutableStateOf<Int?>(null) }
    Column {
        TitreSection("Évolution")
        Carte(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val i = choisie ?: h.lastIndex
                Text(
                    (h[i].date?.let { jourEnClair(it) } ?: h[i].periode ?: "") + " : " + euros.format(h[i].montant!!),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Row(
                    Modifier.fillMaxWidth().height(90.dp).semantics { contentDescription = "Montants des dernières échéances, de " + euros.format(h.first().montant!!) + " à " + euros.format(h.last().montant!!) },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    h.forEachIndexed { j, f ->
                        Box(Modifier.weight(1f).fillMaxHeight().clickable { choisie = j }, contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .fillMaxHeight((f.montant!! / max).toFloat().coerceIn(0.03f, 1f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(if (j == i) bleu else bleu.copy(alpha = 0.4f)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Écran plein (dialogue sans marges) avec une barre de retour. */
@Composable
private fun PleinEcran(titre: String, fermer: () -> Unit, contenu: @Composable () -> Unit) {
    Dialog(onDismissRequest = fermer, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = fermer) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Retour") }
                    Text(titre, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                contenu()
            }
        }
    }
}
