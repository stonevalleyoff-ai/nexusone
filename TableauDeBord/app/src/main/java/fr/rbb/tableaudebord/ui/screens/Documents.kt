package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.text.style.TextOverflow
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Segments
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.ui.itemsSurs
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.Depot
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.ui.EtatDocuments
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.ouvrirAvecAutreAppli
import fr.rbb.tableaudebord.ui.partager
import java.io.File
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import fr.rbb.tableaudebord.data.EtatArchives
import fr.rbb.tableaudebord.data.Deplacement
import fr.rbb.tableaudebord.data.Correction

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
    archives: EtatArchives = EtatArchives(),
    afficherArchives: (Boolean) -> Unit = {},
    themes: List<String> = emptyList(),
    chargerThemes: () -> Unit = {},
    reclasser: (DriveFichier, String) -> Unit = { _, _ -> },
    annulerClassement: (Deplacement) -> Unit = {},
    retirerCorrection: (Correction) -> Unit = {},
) {
    val contexte = LocalContext.current
    var saisie by remember(etat.recherche) { mutableStateOf(etat.recherche) }
    var aReclasser by remember { mutableStateOf<DriveFichier?>(null) }
    aReclasser?.let { f ->
        DialogueReclasser(f, themes, chargerThemes, fermer = { aReclasser = null }, valider = { reclasser(f, it); aReclasser = null })
    }
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { preparerDepot(it) }
    val racine = etat.pile.size == 1 && etat.recherche.isEmpty()

    if (aDeposer.isNotEmpty()) {
        DialogueDepot(aDeposer, deposer, retirerDuDepot, annulerDepot, ajouter = { choisir.launch(arrayOf("*/*")) })
    }

    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = saisie,
            onValueChange = { saisie = it },
            modifier = Modifier.fillMaxWidth().padding(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 10.dp),
            singleLine = true,
            shape = RoundedCornerShape(50),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
            placeholder = { Text("Chercher un document") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { chercher(saisie) }),
        )

        Segments(
            listOf("Par mois", "Archives par thème"),
            choisi = if (etat.enArchives) 1 else 0,
            modifier = Modifier.padding(horizontal = MargeEcran),
        ) { i -> if ((i == 1) != etat.enArchives) afficherArchives(i == 1) }

        if (!racine) {
            Row(Modifier.padding(start = 4.dp, end = MargeEcran, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { saisie = ""; remonter() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                }
                Text(
                    if (etat.recherche.isNotEmpty()) "Résultats pour « ${etat.recherche} »"
                    else etat.pile.drop(1).joinToString(" › ") { it.second },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (racine && !etat.enArchives) {
            Carte(
                Modifier.fillMaxWidth().padding(start = MargeEcran, end = MargeEcran, top = 12.dp),
                couleur = MaterialTheme.colorScheme.primaryContainer,
                onClick = if (etat.envoi == null) ({ choisir.launch(arrayOf("*/*")) }) else null,
            ) {
                LigneRepere(
                    titre = if (etat.envoi != null) "Envoi de ${etat.envoi}…" else "Déposer des fichiers pour Claude",
                    detail = "Photo, PDF, relevé, bulletin : Claude les reconnaît, les renomme et les range",
                    repere = { PastilleIcone(Icons.Outlined.UploadFile, MaterialTheme.colorScheme.onPrimaryContainer) },
                    maxLignesDetail = 2,
                    chevron = etat.envoi == null,
                )
                if (etat.envoi != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        if (etat.chargement || etat.telechargement != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(start = MargeEcran, end = MargeEcran, top = 10.dp))
            etat.telechargement?.let {
                Text("Téléchargement de $it…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            }
        }
        etat.erreur?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }

        LazyColumn(
            contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (racine && etat.enArchives) {
                if (archives.enAttente.isNotEmpty()) {
                    item { TitreListe("Corrections en attente (${archives.enAttente.size})", "Appliquées par Claude au prochain archivage.") }
                    itemsSurs(archives.enAttente, cle = { "c" + it.id }) { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                c.titre + " → " + c.vers.removePrefix("Archives/") + if (c.annulation) " (annulation)" else "",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { retirerCorrection(c) }) { Text("Retirer") }
                        }
                    }
                }
                val derniers = archives.derniers.filter { !it.annulation }.take(8)
                if (derniers.isNotEmpty()) {
                    item { TitreListe("Derniers classements", archives.journal?.majLe?.let { "Archivage du " + jourLisible(it) }) }
                    itemsSurs(derniers, cle = { "j" + it.id + it.le }) { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.titre, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "→ " + d.vers.removePrefix("Archives/") + " · " + jourLisible(d.le),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (d.de != null && archives.enAttentePour(d.id) == null) {
                                TextButton(onClick = { annulerClassement(d) }) { Text("Annuler") }
                            }
                        }
                    }
                }
                item { TitreListe("Dossiers", null) }
            }
            if (racine && !etat.enArchives && etat.aTrier.isNotEmpty()) {
                item { TitreListe("À trier par Claude (${etat.aTrier.size})", "Renommés et rangés dans le dossier du mois au prochain tri.") }
                items(etat.aTrier, key = { "t" + it.id }) { f ->
                    Carte(
                        Modifier.fillMaxWidth(),
                        couleur = MaterialTheme.colorScheme.secondaryContainer,
                        onClick = {
                            if (f.estPdf) telecharger(f) { fichier -> ouvrirPdf(fichier, f.name) }
                            else telecharger(f) { fichier -> ouvrirAvecAutreAppli(contexte, fichier) }
                        },
                    ) {
                        LigneRepere(
                            titre = f.name,
                            detail = f.modifiedTime?.let { "Déposé " + jourLisible(it) + " · en attente du tri" },
                            repere = { PastilleIcone(Icons.Outlined.HourglassTop, MaterialTheme.colorScheme.onSecondaryContainer) },
                            maxLignesTitre = 2,
                            chevron = false,
                        )
                    }
                }
                item { TitreListe("Rangés", null) }
            }
            if (!etat.chargement && etat.contenu.isEmpty() && etat.erreur == null) {
                item {
                    EtatVide(
                        Icons.Outlined.Folder,
                        "Aucun document ici",
                        "Touche Actualiser si tu viens d'ouvrir l'appli.",
                    )
                }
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
                    reclasser = if (etat.enArchives && !f.estDossier) ({ aReclasser = f }) else null,
                    note = archives.enAttentePour(f.id)?.let { "→ " + it.vers.removePrefix("Archives/") + " au prochain archivage" },
                )
            }
        }
    }
}

@Composable
private fun LigneFichier(
    f: DriveFichier,
    ouvrir: () -> Unit,
    partager: () -> Unit,
    reclasser: (() -> Unit)? = null,
    note: String? = null,
) {
    Carte(Modifier.fillMaxWidth(), onClick = ouvrir) {
        Row(Modifier.heightIn(min = 60.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                f.estDossier -> PastilleIcone(Icons.Outlined.Folder, MaterialTheme.colorScheme.secondary)
                f.estPdf -> PastilleIcone(Icons.Outlined.PictureAsPdf, MaterialTheme.colorScheme.tertiary)
                else -> PastilleIcone(Icons.Outlined.Description, Sens.info)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                f.modifiedTime?.let {
                    Text("Modifié " + jourLisible(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
            if (reclasser != null) {
                IconButton(onClick = reclasser) {
                    Icon(Icons.Outlined.DriveFileMove, contentDescription = "Reclasser", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!f.estDossier) {
                IconButton(onClick = partager) {
                    Icon(Icons.Outlined.Share, contentDescription = "Partager", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(end = 10.dp).size(20.dp),
                )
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
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = annuler,
        // Un doigt qui touche à côté ne doit pas jeter les fichiers préparés : seul « Annuler » le fait.
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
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

@Composable
private fun TitreListe(titre: String, sousTitre: String?) {
    Column(Modifier.padding(top = 6.dp)) {
        TitreSection(titre)
        sousTitre?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

/** Choix du dossier d'archive : un thème de themes.json, ou un autre chemin « Thème/Sous-thème ». */
@Composable
private fun DialogueReclasser(
    f: DriveFichier,
    themes: List<String>,
    chargerThemes: () -> Unit,
    fermer: () -> Unit,
    valider: (String) -> Unit,
) {
    LaunchedEffect(Unit) { chargerThemes() }
    var choix by remember { mutableStateOf<String?>(null) }
    var autre by remember { mutableStateOf("") }
    val cible = autre.trim().trim('/').takeIf { it.isNotEmpty() }
        ?.let { if (it.startsWith("Archives/")) it else "Archives/$it" } ?: choix
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Reclasser") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(f.name, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Claude le déplacera au prochain archivage (chaque semaine).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (themes.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                themes.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { choix = t; autre = "" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choix == t && autre.isBlank(), onClick = { choix = t; autre = "" })
                        Text(
                            t.removePrefix("Archives/"),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = if (t.count { it == '/' } > 1) 16.dp else 0.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = autre,
                    onValueChange = { autre = it },
                    label = { Text("Autre dossier (Thème/Sous-thème)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { cible?.let(valider) }, enabled = cible != null) { Text("Reclasser") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
