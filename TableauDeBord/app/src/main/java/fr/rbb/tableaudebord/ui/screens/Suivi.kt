package fr.rbb.tableaudebord.ui.screens

import androidx.compose.ui.graphics.Color
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.ui.itemsSurs
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.Categorie
import fr.rbb.tableaudebord.data.EtatSuiviVue
import fr.rbb.tableaudebord.data.RappelSuivi
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.util.Locale

private val euro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private fun e(v: Double?) = v?.let { euro.format(it) }

/** Ouvre les brouillons de Gmail (appli Gmail si elle est installée). */
fun ouvrirBrouillonsGmail(contexte: android.content.Context) {
    runCatching {
        contexte.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://mail.google.com/mail/u/0/#drafts")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Contrats, papiers, santé, colis et résiliations, tenus à jour par Claude (suivi.json). */
@Composable
fun EcranSuivi(
    etat: EtatSuiviVue,
    marquer: (String, String?) -> Unit,
    demanderResiliation: (cible: String, organisme: String, motif: String?) -> Unit,
    annulerDemande: (fr.rbb.tableaudebord.data.DemandeResiliation) -> Unit,
) {
    val contexte = LocalContext.current
    val s = etat.suivi
    val regles = etat.regles
    var aResilier by remember { mutableStateOf<Pair<String, String>?>(null) }
    aResilier?.let { (cible, organisme) ->
        DialogueResiliation(organisme, fermer = { aResilier = null }, valider = { motif -> demanderResiliation(cible, organisme, motif); aResilier = null })
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        etat.probleme?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (s == null) {
            item {
                CarteVide(
                    "Rien pour l'instant. Claude remplit ce suivi au tri du matin (mails du jour) et à l'archivage du dimanche " +
                        "(tous tes documents) : contrats, papiers, ordonnances, remboursements, colis.",
                )
            }
            return@LazyColumn
        }
        item {
            Text(
                "Mis à jour par Claude" + (s.genereLe?.let { " · " + jourLisible(it) } ?: ""),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val rappels = etat.rappels
        if (rappels.isNotEmpty()) {
            item { Titre("À anticiper (${rappels.size})") }
            itemsSurs(rappels, cle = { "r" + it.id }) { r ->
                CarteRappel(r, marquer, ouvrirGmail = { ouvrirBrouillonsGmail(contexte) })
            }
        }

        if (s.contrats.isNotEmpty()) {
            item { Titre("Contrats (${s.contrats.count { it.statut == "actif" }})") }
            itemsSurs(s.contrats.sortedBy { it.resiliationAvant ?: it.dateEcheance ?: "9999" }, cle = { "c" + it.id }) { c ->
                val demande = etat.demandeEnCours(c.id)
                // Lettre rattachée au contrat par sa cible ; à défaut (ancien format), par l'organisme.
                val faite = s.resiliations.firstOrNull { it.cible == c.id }
                    ?: s.resiliations.firstOrNull { it.cible == null && it.organisme.equals(c.organisme, true) }
                val regle = etat.contratRegle(c)
                Ligne(
                    titre = c.objet ?: c.organisme,
                    lignes = listOfNotNull(
                        listOfNotNull(c.organisme.takeIf { c.objet != null }, c.type, e(c.montant)?.let { it + (c.frequence?.let { f -> " · $f" } ?: "") }).joinToString(" · "),
                        c.dateEcheance?.let { "Échéance : " + jourLisible(it) },
                        c.resiliationAvant?.let { "Résiliable jusqu'au " + jourLisible(it) + (c.preavisJours?.let { p -> " (préavis $p j)" } ?: "") },
                        if (c.resiliableATousMoment == true) "Résiliable à tout moment" else null,
                        c.hausse?.let { h -> "Hausse : " + listOfNotNull(e(h.ancien), e(h.nouveau)).joinToString(" → ") + (h.depuis?.let { " depuis $it" } ?: "") },
                        if (c.statut != "actif") "Statut : ${c.statut}" else null,
                    ),
                    alerte = c.hausse != null,
                    regle = regle,
                ) {
                    when {
                        c.statut != "actif" -> {}
                        regle -> TextButton(onClick = { marquer(c.id, null) }) { Text("Remettre") }
                        demande != null -> {
                            Text("Lettre demandée, préparée au prochain tri", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { annulerDemande(demande) }) { Text("Annuler") }
                        }
                        faite?.statut == "impossible" -> Text(
                            "Pas de lettre possible : résiliation à faire toi-même" + (faite.note?.let { " ($it)" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                        )
                        faite != null -> TextButton(onClick = { ouvrirBrouillonsGmail(contexte) }) { Text("Voir le brouillon") }
                        else -> TextButton(onClick = { aResilier = c.id to c.organisme }) { Text("Préparer la résiliation") }
                    }
                }
            }
        }

        if (s.papiers.isNotEmpty()) {
            item { Titre("Papiers") }
            itemsSurs(s.papiers.sortedBy { it.expireLe ?: "9999" }, cle = { "p" + it.id }) { p ->
                Ligne(
                    titre = p.type + (p.titulaire?.let { " · $it" } ?: ""),
                    lignes = listOfNotNull(p.expireLe?.let { "Expire " + jourLisible(it) }, p.prevoirLe?.let { "Démarche à lancer " + jourLisible(it) }, p.conseil),
                    regle = p.id in regles,
                ) { BoutonsRegle(p.id, p.id in regles, marquer) }
            }
        }

        if (s.ordonnances.isNotEmpty() || s.remboursements.isNotEmpty()) {
            item { Titre("Santé") }
            itemsSurs(s.ordonnances, cle = { "o" + it.id }) { o ->
                Ligne(
                    titre = "Ordonnance" + (o.medecin?.let { " · $it" } ?: ""),
                    lignes = listOfNotNull(o.objet, o.date?.let { "Du " + jourLisible(it) }, o.renouvelerLe?.let { "À renouveler " + jourLisible(it) }),
                    regle = o.id in regles,
                ) { BoutonsRegle(o.id, o.id in regles, marquer) }
            }
            itemsSurs(s.remboursements, cle = { "b" + it.id }) { b ->
                Ligne(
                    titre = "Remboursement · ${b.acte}",
                    lignes = listOfNotNull(
                        listOfNotNull(b.dateActe?.let { "Acte du " + jourLisible(it) }, e(b.montant)).joinToString(" · "),
                        when (b.statut) {
                            "recu" -> "Reçu"
                            "en_retard" -> "Pas encore reçu : à réclamer"
                            else -> "Attendu" + (b.verifierLe?.let { ", vérifié " + jourLisible(it) } ?: "")
                        },
                        b.detail,
                    ),
                    alerte = b.statut == "en_retard",
                    regle = b.id in regles,
                ) { if (b.statut != "recu") BoutonsRegle(b.id, b.id in regles, marquer) }
            }
        }

        if (s.retours.isNotEmpty()) {
            item { Titre("Colis et retours") }
            itemsSurs(s.retours.sortedBy { it.retourAvant ?: "9999" }, cle = { "t" + it.id }) { t ->
                Ligne(
                    titre = t.marchand + (t.objet?.let { " · $it" } ?: ""),
                    lignes = listOfNotNull(
                        t.livreLe?.let { "Livré " + jourLisible(it) },
                        t.retourAvant?.let { "Retour possible jusqu'au " + jourLisible(it) },
                        t.remboursement?.let { r ->
                            "Remboursement " + (e(r.montant)?.let { "$it " } ?: "") + when (r.statut) {
                                "recu" -> "reçu"
                                "en_retard" -> "non reçu, à réclamer"
                                else -> "attendu"
                            }
                        },
                    ),
                    alerte = t.remboursement?.statut == "en_retard",
                    regle = t.id in regles,
                ) { BoutonsRegle(t.id, t.id in regles, marquer) }
            }
        }

        if (s.resiliations.isNotEmpty()) {
            item { Titre("Résiliations préparées") }
            itemsSurs(s.resiliations, cle = { "x" + it.id }) { x ->
                Ligne(
                    titre = x.organisme,
                    lignes = listOfNotNull(
                        if (x.statut == "brouillon") "Brouillon dans Gmail" + (x.destinataire?.let { " pour $it" } ?: "") else "À faire toi-même",
                        x.objet, x.note, x.creeLe?.let { "Préparée " + jourLisible(it) },
                    ),
                    regle = x.id in regles,
                ) {
                    if (x.statut == "brouillon") TextButton(onClick = { ouvrirBrouillonsGmail(contexte) }) { Text("Ouvrir Gmail") }
                    BoutonsRegle(x.id, x.id in regles, marquer)
                }
            }
        }
        item {
            Text(
                "Claude ne résilie jamais rien lui-même : il prépare la lettre en brouillon, c'est toi qui la relis et l'envoies.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Titre(t: String) {
    fr.rbb.tableaudebord.ui.TitreSection(t, Modifier.padding(top = 4.dp))
}

@Composable
private fun Ligne(
    titre: String,
    lignes: List<String>,
    alerte: Boolean = false,
    regle: Boolean = false,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Carte(Modifier.fillMaxWidth(), couleur = if (regle) MaterialTheme.colorScheme.surfaceContainer else Color.Unspecified) {
        Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    titre,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (alerte && !regle) RougeUrgent else Color.Unspecified,
                    modifier = Modifier.weight(1f),
                )
                if (regle) {
                    fr.rbb.tableaudebord.ui.Pilule("Réglé", couleur = Sens.positif, fond = Sens.fondPositif, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
                }
            }
            lignes.filter { it.isNotBlank() }.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) { actions() }
        }
    }
}

@Composable
private fun BoutonsRegle(id: String, regle: Boolean, marquer: (String, String?) -> Unit) {
    if (regle) {
        TextButton(onClick = { marquer(id, null) }) { Text("Remettre") }
    } else {
        TextButton(onClick = { marquer(id, "ignore") }) { Text("Ignorer") }
        TextButton(onClick = { marquer(id, "fait") }) { Text("Fait") }
    }
}

@Composable
private fun CarteRappel(r: RappelSuivi, marquer: (String, String?) -> Unit, ouvrirGmail: () -> Unit) {
    Carte(Modifier.fillMaxWidth(), couleur = Sens.fondAttention) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                fr.rbb.tableaudebord.ui.PastilleEmoji(r.categorie.icone, Sens.attention, taille = 38.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                    Text(r.titre, style = MaterialTheme.typography.titleMedium)
                    if (r.detail.isNotBlank()) Text(r.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.date?.let { jourLisible(it).replaceFirstChar { c -> c.uppercase() } }.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = Sens.attention,
                    modifier = Modifier.weight(1f),
                )
                if (r.categorie == Categorie.RESILIATION) TextButton(onClick = ouvrirGmail) { Text("Gmail") }
                TextButton(onClick = { marquer(r.id.removeSuffix("-remb"), "ignore") }) { Text("Ignorer") }
                TextButton(onClick = { marquer(r.id.removeSuffix("-remb"), "fait") }) { Text("Fait") }
            }
        }
    }
}

/** Demande à Claude de préparer la lettre de résiliation (brouillon Gmail). */
@Composable
fun DialogueResiliation(organisme: String, fermer: () -> Unit, valider: (String?) -> Unit) {
    var motif by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Résilier : $organisme") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Au prochain tri (ou après Actualiser), Claude prépare la lettre de résiliation dans tes brouillons Gmail, " +
                        "avec le bon motif légal s'il y en a un (loi Hamon, Chatel, déménagement…). Il ne l'envoie jamais : " +
                        "tu la relis et l'envoies toi-même. Si un recommandé est obligatoire, il te le dira.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = motif,
                    onValueChange = { motif = it },
                    label = { Text("Motif ou précision (facultatif)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { valider(motif) }) { Text("Préparer la lettre") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
