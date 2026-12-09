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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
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
import fr.rbb.tableaudebord.data.EtatEnergie
import fr.rbb.tableaudebord.data.LienPrelevements
import fr.rbb.tableaudebord.data.Rapprochement
import fr.rbb.tableaudebord.data.SuiviPrelevement
import fr.rbb.tableaudebord.data.jourEnClair
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import java.text.NumberFormat
import java.time.YearMonth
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
 * Onglet « Factures » de Finance : contrats, prélèvements et énergie au même endroit.
 * Un contrat par ligne, rangé par famille, avec le prélèvement qui le paie ; puis les prélèvements sans contrat.
 */
@Composable
fun VueCharges(
    etat: EtatFactures,
    suivi: List<Contrat>,
    rapprochement: Rapprochement,
    prelevements: List<SuiviPrelevement>,
    energie: EtatEnergie,
    ouvrir: (BlocFacture) -> Unit,
    ouvrirEnergie: () -> Unit,
    ouvrirPrelevement: (SuiviPrelevement) -> Unit,
    resilier: (String, String) -> Unit,
    demandee: (String) -> Boolean,
    retrouver: () -> Unit,
    importEnCours: Boolean,
    reimporter: () -> Unit,
) {
    val blocs = etat.blocs
    val total = Factures.total(blocs)
    // « En cours » : vu dans les 3 derniers mois saisis (le mois en préparation peut être incomplet).
    val seuil = prelevements.maxOfOrNull { it.dernier.first }?.let { YearMonth.parse(it).minusMonths(2).toString() } ?: ""
    val autres = rapprochement.autres
    val (autresActifs, arretes) = autres.partition { it.excel == null || it.excel.dernier.first >= seuil }
    val autresMensuel = autresActifs.sumOf { it.excel?.dernier?.second ?: if (it.banque?.frequence.estMensuel()) it.banque?.montantActuel ?: 0.0 else 0.0 }
    LazyColumn(
        contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "total") {
            Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(eurosRonds.format(total.mensuel + autresMensuel) + " par mois", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        buildString {
                            append(eurosRonds.format(total.mensuel)).append(" de contrats (").append(total.contrats)
                            append(if (total.contrats > 1) " contrats" else " contrat").append(")")
                            if (autresMensuel > 0) append(" + ").append(eurosRonds.format(autresMensuel)).append(" d'autres prélèvements")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        eurosRonds.format(total.annuel) + " par an pour les contrats" +
                            (if (total.hausses > 0) " · ${total.hausses} " + (if (total.hausses > 1) "hausses" else "hausse") else "") +
                            (if (total.sansMontant > 0) " · ${total.sansMontant} sans montant connu" else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        etat.probleme?.let { item(key = "probleme") { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
        if (blocs.isEmpty()) {
            item(key = "vide") {
                Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Électricité, eau, assurances, internet, crédits, abonnements : Claude range tes factures par contrat au tri du matin, " +
                                "avec le lien au contrat, le montant par mois et par an, et le prélèvement qui le paie.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(onClick = retrouver, modifier = Modifier.fillMaxWidth()) { Text("Retrouver mes factures des 12 derniers mois") }
                    }
                }
            }
        }
        val electricite = blocs.any { it.categorie == "electricite" }
        if (energie.jours.isNotEmpty() || electricite) {
            item(key = "energie") {
                Carte(Modifier.fillMaxWidth(), onClick = ouvrirEnergie) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("⚡", style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(40.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Ma consommation d'électricité", style = MaterialTheme.typography.titleSmall)
                            val b = energie.bilan
                            Text(
                                when {
                                    b != null -> "%.0f kWh du %s au %s · %s en Tempo".format(b.totalKwh, jourEnClair(b.debut), jourEnClair(b.fin), eurosRonds.format(b.coutTempo))
                                    energie.jours.isNotEmpty() -> "${energie.jours.size} jours de relevés Linky"
                                    else -> "Importe tes relevés Linky pour l'analyse et les conseils de Claude"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                    }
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
                            LigneBloc(b, rapprochement.parBloc[b.id], Factures.resiliationProche(b, suivi)) { ouvrir(b) }
                        }
                    }
                }
            }
        }
        if (autresActifs.isNotEmpty()) {
            item(key = "autres") {
                Column {
                    TitreSection("Autres prélèvements · ${eurosRonds.format(autresMensuel)} / mois")
                    Carte(Modifier.fillMaxWidth()) {
                        autresActifs.forEachIndexed { i, l ->
                            if (i > 0) Filet(retrait = 16.dp)
                            LigneAutrePrelevement(l, ouvrirPrelevement, resilier, demandee)
                        }
                    }
                    Text(
                        "Prélèvements sans facture rangée par Claude. Touche-en un pour voir son prix d'année en année ou préparer sa résiliation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                    )
                }
            }
        }
        if (arretes.isNotEmpty()) {
            item(key = "arretes") {
                Column {
                    TitreSection("Prélèvements arrêtés")
                    Carte(Modifier.fillMaxWidth()) {
                        arretes.forEachIndexed { i, l ->
                            if (i > 0) Filet(retrait = 16.dp)
                            LigneAutrePrelevement(l, ouvrirPrelevement, resilier, demandee)
                        }
                    }
                }
            }
        }
        item(key = "pied") {
            var confirmer by remember { mutableStateOf(false) }
            if (confirmer) {
                AlertDialog(
                    onDismissRequest = { confirmer = false },
                    title = { Text("Réimporter l'Excel ?") },
                    text = {
                        Text(
                            "Les mois présents dans finance-import.json remplaceront ceux de l'appli, avec leurs lignes et " +
                                "les modifications faites depuis. Les mois saisis seulement dans l'appli sont gardés.",
                        )
                    },
                    confirmButton = { TextButton(onClick = { confirmer = false; reimporter() }) { Text("Réimporter") } },
                    dismissButton = { TextButton(onClick = { confirmer = false }) { Text("Annuler") } },
                )
            }
            Column {
                Text(
                    "« ≈ » : montant calculé (l'annuel divisé par 12, ou la dernière échéance multipliée par sa fréquence). " +
                        "« prélevé » : dernier prélèvement vu sur tes relevés ou dans tes mois saisis.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (prelevements.isNotEmpty()) {
                    TextButton(onClick = { confirmer = true }, enabled = !importEnCours, modifier = Modifier.padding(top = 4.dp)) {
                        Text(if (importEnCours) "Import en cours…" else "Réimporter l'Excel")
                    }
                }
            }
        }
    }
}

private fun String?.estMensuel() = this == null || simpleFrequence(this) == "mensuel"
private fun simpleFrequence(f: String) = f.lowercase().trim().removeSuffix("le").let { if (it.startsWith("mensu")) "mensuel" else it }

@Composable
private fun LigneBloc(b: BlocFacture, lien: LienPrelevements?, resilierAvant: String?, ouvrir: () -> Unit) {
    val m = Factures.montants(b)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = ouvrir).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(CategorieFacture.de(b.categorie).emoji, style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            Text(Factures.nom(b), style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(
                    b.fournisseur.takeIf { it.isNotBlank() },
                    if (b.statut == "resilie") "résilié" else null,
                    lien?.dernierMontant?.let { "prélevé " + euros.format(it) },
                    resilierAvant?.let { "résilier avant le " + jourEnClair(it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                b.hausse?.nouveau != null -> Pilule("Hausse", couleur = Sens.urgent, fond = Sens.fondUrgent, modifier = Modifier.padding(top = 4.dp))
                b.contrat?.introuvable == true || b.statut == "a_verifier" -> Pilule("À vérifier", modifier = Modifier.padding(top = 4.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(m.mensuel?.let { (if (m.estime) "≈ " else "") + eurosRonds.format(it) } ?: "—", style = MaterialTheme.typography.titleSmall)
            an(m.annuel)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun LigneAutrePrelevement(
    l: LienPrelevements,
    ouvrirPrelevement: (SuiviPrelevement) -> Unit,
    resilier: (String, String) -> Unit,
    demandee: (String) -> Boolean,
) {
    val nom = l.excel?.nom ?: l.banque?.libelle.orEmpty()
    val cle = "prel:" + (l.banque?.libelle ?: nom)
    val dejaDemandee = demandee(cle)
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { menu = true }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(l.excel?.categorie ?: nom, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        l.excel?.organisme,
                        l.excel?.let { "depuis " + moisEnClair(it.premier.first) },
                        l.banque?.let { b -> listOfNotNull(b.frequence, b.banque).joinToString(" · ").ifBlank { null } },
                        if (dejaDemandee) "résiliation demandée" else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(l.dernierMontant?.let { euros.format(it) } ?: "—", style = MaterialTheme.typography.titleSmall)
                val ev = l.excel?.evolution
                if (ev != null && kotlin.math.abs(ev) >= 0.005) {
                    Text(
                        (if (ev > 0) "+" else "") + "%.0f %%".format(ev * 100) + " depuis le début",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ev > 0) Sens.urgent else Sens.positif,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            l.excel?.let { s -> DropdownMenuItem(text = { Text("Prix d'année en année") }, onClick = { menu = false; ouvrirPrelevement(s) }) }
            DropdownMenuItem(
                text = { Text(if (dejaDemandee) "Lettre de résiliation déjà demandée" else "Préparer la résiliation…") },
                enabled = !dejaDemandee,
                onClick = { menu = false; resilier(cle, l.banque?.libelle ?: nom) },
            )
        }
    }
}

private fun moisEnClair(m: String): String = runCatching {
    YearMonth.parse(m).format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.FRENCH))
}.getOrDefault(m)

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
    lien: LienPrelevements? = null,
    ouvrirPrelevement: (SuiviPrelevement) -> Unit = {},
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
            text = { Text("Il disparaît de l'onglet Factures et du total. Pour le revoir : demande-le à Claude (réglages de l'appli, section factures).") },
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
            if (lien != null && !lien.vide) {
                item(key = "prelevement") {
                    Column {
                        TitreSection("Prélèvement sur ton compte")
                        Carte(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                lien.banque?.let { r ->
                                    Text(
                                        (r.montantActuel?.let { euros.format(it) } ?: "—") + listOfNotNull(r.frequence, r.banque).joinToString(" · ", prefix = " · "),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        listOfNotNull(
                                            r.libelle,
                                            r.dernierDebit?.let { "dernier le " + jourEnClair(it) },
                                            r.montantPrecedent?.let { "avant : " + euros.format(it) },
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                lien.excel?.let { s ->
                                    Text(
                                        "Dans tes mois saisis : " + euros.format(s.dernier.second) + " par mois" +
                                            (s.evolution?.takeIf { kotlin.math.abs(it) >= 0.005 }?.let { " (" + (if (it > 0) "+" else "") + "%.0f %%".format(it * 100) + " depuis " + moisEnClair(s.premier.first) + ")" } ?: ""),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    TextButton(onClick = { ouvrirPrelevement(s) }, contentPadding = PaddingValues(0.dp)) { Text("Prix d'année en année") }
                                }
                                val facture = m.mensuel
                                val preleve = lien.dernierMontant
                                if (facture != null && preleve != null && kotlin.math.abs(preleve - facture) > maxOf(1.0, facture * 0.1) && b.frequence in setOf(null, "mensuel")) {
                                    Text(
                                        "Le prélèvement (" + euros.format(preleve) + ") ne correspond pas au montant des factures (" + euros.format(facture) + " par mois) : à vérifier.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Sens.attention,
                                    )
                                }
                            }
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
                    versEnergie?.let { OutlinedButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Voir ma consommation d'électricité") } }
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
internal fun PleinEcran(titre: String, fermer: () -> Unit, contenu: @Composable () -> Unit) {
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
