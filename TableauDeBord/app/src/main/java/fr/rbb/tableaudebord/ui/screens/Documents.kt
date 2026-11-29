package fr.rbb.tableaudebord.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.EtatDocuments
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.ouvrirAvecAutreAppli
import fr.rbb.tableaudebord.ui.partager
import java.io.File

@Composable
fun EcranDocuments(
    etat: EtatDocuments,
    ouvrirDossier: (DriveFichier) -> Unit,
    remonter: () -> Unit,
    chercher: (String) -> Unit,
    telecharger: (DriveFichier, (File) -> Unit) -> Unit,
    ouvrirPdf: (File, String) -> Unit,
    aDeposer: List<Depot.FichierADeposer>,
    preparerDepot: (List<Uri>) -> Unit,
    deposer: (note: String) -> Unit,
    retirerDuDepot: (Depot.FichierADeposer) -> Unit,
    annulerDepot: () -> Unit,
) {
    val contexte = LocalContext.current
    var saisie by remember(etat.recherche) { mutableStateOf(etat.recherche) }
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { preparerDepot(it) }
    val racine = etat.pile.size == 1 && etat.recherche.isEmpty()

    if (aDeposer.isNotEmpty()) {
        DialogueDepot(aDeposer, deposer, retirerDuDepot, annulerDepot, ajouter = { choisir.launch(arrayOf("*/*")) })
    }

    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = saisie,
            onValueChange = { saisie = it },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            singleLine = true,
            placeholder = { Text("Chercher un document (ex. GMF, facture)") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { chercher(saisie) }),
        )

        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (etat.pile.size > 1 || etat.recherche.isNotEmpty()) {
                IconButton(onClick = { saisie = ""; remonter() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                }
            }
            Text(
                if (etat.recherche.isNotEmpty()) "Résultats pour « ${etat.recherche} »"
                else etat.pile.joinToString(" › ") { it.second },
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        if (racine) {
            FilledTonalButton(
                onClick = { choisir.launch(arrayOf("*/*")) },
                enabled = etat.envoi == null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (etat.envoi != null) "Envoi de ${etat.envoi}…" else "Déposer des fichiers pour Claude")
            }
            if (etat.envoi != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        }

        if (etat.chargement || etat.telechargement != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            etat.telechargement?.let {
                Text("Téléchargement de $it…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            }
        }
        etat.erreur?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (racine && etat.aTrier.isNotEmpty()) {
                item {
                    Text(
                        "À trier par Claude (${etat.aTrier.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Renommés et rangés dans le dossier du mois au tri de 6h42.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(etat.aTrier, key = { "t" + it.id }) { f ->
                    Card(
                        Modifier.fillMaxWidth().clickable {
                            if (f.estPdf) telecharger(f) { fichier -> ouvrirPdf(fichier, f.name) }
                            else telecharger(f) { fichier -> ouvrirAvecAutreAppli(contexte, fichier) }
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.HourglassTop, contentDescription = "En attente")
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.Medium)
                                f.modifiedTime?.let { Text("Déposé " + jourLisible(it), style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Rangés",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (!etat.chargement && etat.contenu.isEmpty() && etat.erreur == null) {
                item { CarteVide("Aucun document ici. Touche Actualiser si tu viens d'ouvrir l'appli.") }
            }
            items(etat.contenu, key = { it.id }) { f ->
                LigneFichier(
                    f = f,
                    ouvrir = {
                        when {
                            f.estDossier -> ouvrirDossier(f)
                            f.estPdf -> telecharger(f) { fichier -> ouvrirPdf(fichier, f.name) }
                            else -> telecharger(f) { fichier -> ouvrirAvecAutreAppli(contexte, fichier) }
                        }
                    },
                    partager = { telecharger(f) { fichier -> partager(contexte, fichier, f.name) } },
                )
            }
        }
    }
}

@Composable
private fun LigneFichier(f: DriveFichier, ouvrir: () -> Unit, partager: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = ouvrir)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when {
                    f.estDossier -> Icons.Outlined.Folder
                    f.estPdf -> Icons.Outlined.PictureAsPdf
                    else -> Icons.Outlined.Description
                },
                contentDescription = null,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, fontWeight = FontWeight.Medium)
                f.modifiedTime?.let {
                    Text("Modifié " + jourLisible(it), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!f.estDossier) {
                IconButton(onClick = partager) { Icon(Icons.Outlined.Share, contentDescription = "Partager") }
            }
        }
    }
}

@Composable
private fun DialogueDepot(
    fichiers: List<Depot.FichierADeposer>,
    deposer: (String) -> Unit,
    retirer: (Depot.FichierADeposer) -> Unit,
    annuler: () -> Unit,
    ajouter: () -> Unit,
) {
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = annuler,
        title = { Text(if (fichiers.size == 1) "Déposer ce fichier ?" else "Déposer ces ${fichiers.size} fichiers ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fichiers.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            f.nom + "  ·  " + taille(f.fichier.length()),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        IconButton(onClick = { retirer(f) }) { Icon(Icons.Outlined.Close, contentDescription = "Retirer") }
                    }
                }
                TextButton(onClick = ajouter) { Text("Ajouter d'autres fichiers") }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Une précision pour Claude ? (facultatif)") },
                    placeholder = { Text("Ex. : facture du garage, à payer avant le 15") },
                    minLines = 2,
                )
                Text(
                    "Les fichiers vont dans le dossier Drive « À trier ». Au tri du matin, Claude les renomme, " +
                        "les range dans le dossier du mois et crée une tâche s'il y a quelque chose à faire.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { deposer(note) }) { Text("Déposer") } },
        dismissButton = { TextButton(onClick = annuler) { Text("Annuler") } },
    )
}

private fun taille(octets: Long): String = when {
    octets >= 1_000_000 -> String.format(java.util.Locale.FRANCE, "%.1f Mo", octets / 1_000_000.0)
    octets >= 1_000 -> "${octets / 1_000} ko"
    else -> "$octets o"
}
