package fr.rbb.tableaudebord.ui.screens

import fr.rbb.tableaudebord.ui.itemsSurs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.TitreSection
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.model.Expediteur
import fr.rbb.tableaudebord.ui.InfoBoite
import fr.rbb.tableaudebord.ui.dateHeureLisible
import fr.rbb.tableaudebord.ui.jourLisible
import java.time.OffsetDateTime

/** Réglage de la boîte laposte.net relevée par l'appli. */
@Composable
fun DialogueBoite(
    info: InfoBoite,
    test: String?,
    nbExpediteurs: Int,
    tester: (adresse: String, mdp: String) -> Unit,
    enregistrer: (adresse: String, mdp: String) -> Unit,
    retirer: () -> Unit,
    releverMaintenant: () -> Unit,
    versExpediteurs: () -> Unit,
    fermer: () -> Unit,
) {
    var adresse by rememberSaveable { mutableStateOf(info.adresse ?: "") }
    var mdp by remember { mutableStateOf("") }
    val configuree = info.adresse != null
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Boîte La Poste") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "L'appli relève ta boîte laposte.net (sans rien marquer comme lu) et la dépose dans ton Drive. " +
                        "Le tri Claude du matin la traite avec Gmail, puis l'appli range les mails dans tes dossiers La Poste.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    adresse,
                    { adresse = it },
                    label = { Text("Adresse laposte.net") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    mdp,
                    { mdp = it },
                    label = { Text(if (configuree) "Nouveau mot de passe (facultatif)" else "Mot de passe") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Le mot de passe reste chiffré sur ce téléphone. Il ne va ni à Claude, ni dans Drive.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row {
                    TextButton(enabled = adresse.contains('@'), onClick = { tester(adresse, mdp) }) { Text("Tester") }
                    TextButton(
                        enabled = adresse.contains('@') && (mdp.isNotEmpty() || configuree),
                        onClick = { enregistrer(adresse, mdp); mdp = "" },
                    ) { Text("Enregistrer") }
                }
                test?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }

                if (configuree) {
                    HorizontalDivider()
                    Text(
                        "Dernière relève : " + (info.derniereReleve?.let { runCatching { dateHeureLisible(OffsetDateTime.parse(it)) }.getOrNull() } ?: "jamais"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        when {
                            info.rattrapageFini -> "Rattrapage : toute la boîte est indexée (${info.indexes} mails). Claude la trie sur les prochains matins."
                            info.indexes > 0 -> "Rattrapage en cours : ${info.indexes} mails indexés."
                            else -> "Rattrapage : se fait à la première relève (toute la boîte, une seule fois)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row {
                        TextButton(onClick = releverMaintenant) { Text("Relever maintenant") }
                        TextButton(onClick = versExpediteurs) { Text("Expéditeurs ($nbExpediteurs)") }
                    }
                    if (info.journal.isNotEmpty()) {
                        Text("Journal de la relève", style = MaterialTheme.typography.labelLarge)
                        Text(
                            info.journal.takeLast(10).joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = retirer) { Text("Retirer la boîte", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = fermer) { Text("Fermer") } },
    )
}

private val CLASSES = listOf(
    "priorite" to "À changer en priorité",
    "a_changer" to "À changer",
    "personne" to "Personnes à prévenir",
    "inutile" to "Inutile (publicités, newsletters)",
)

/** Organismes qui écrivent encore à l'ancienne adresse, à cocher au fur et à mesure. */
@Composable
fun EcranExpediteurs(
    expediteurs: List<Expediteur>,
    faits: Set<String>,
    cocher: (String, Boolean) -> Unit,
) {
    var voirInutiles by rememberSaveable { mutableStateOf(false) }
    // Classe inconnue (faute de frappe de Claude) : rangée avec « à changer », sinon l'organisme serait compté sans être montré.
    val parClasse = expediteurs.distinctBy { it.organisme.lowercase() }
        .groupBy { e -> e.classe?.takeIf { c -> CLASSES.any { it.first == c } } ?: "a_changer" }
    // Coche gardée même si Claude change la casse du nom (« EDF », « Edf »).
    val faitsMin = faits.map { it.lowercase() }.toSet()
    if (expediteurs.isEmpty()) {
        EtatVide(
            Icons.Outlined.MarkEmailRead,
            "La liste arrive bientôt",
            "Claude la remplit en triant ta boîte La Poste : tu y verras qui écrit encore à ton ancienne adresse.",
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "resume") {
            val utiles = expediteurs.distinctBy { it.organisme.lowercase() }.filter { it.classe != "inutile" }
            val faitsUtiles = utiles.count { it.organisme.lowercase() in faitsMin }
            val aFaire = utiles.size - faitsUtiles
            Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (aFaire == 0) "Tout le monde est prévenu" else "Encore $aFaire à prévenir",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    LinearProgressIndicator(
                        progress = { if (utiles.isEmpty()) 1f else faitsUtiles.toFloat() / utiles.size },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        drawStopIndicator = {},
                    )
                    Text(
                        "$faitsUtiles sur ${utiles.size} · remplace ton adresse laposte.net par ton adresse Gmail chez chacun, puis coche-le.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        CLASSES.forEach { (classe, titre) ->
            val liste = parClasse[classe].orEmpty().sortedByDescending { it.dernier ?: "" }
            if (liste.isEmpty()) return@forEach
            item(key = "titre-$classe") {
                if (classe == "inutile") {
                    TitreSection("$titre · ${liste.size}", action = if (voirInutiles) "Masquer" else "Afficher", surAction = { voirInutiles = !voirInutiles })
                } else {
                    TitreSection("$titre · ${liste.size}")
                }
            }
            if (classe != "inutile" || voirInutiles) {
                itemsSurs(liste, cle = { classe + it.organisme }) { e ->
                    val fait = e.organisme.lowercase() in faitsMin
                    Carte(Modifier.fillMaxWidth(), onClick = { cocher(e.organisme, !fait) }) {
                        Row(Modifier.padding(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = fait, onCheckedChange = { cocher(e.organisme, it) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    e.organisme,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (fait) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    textDecoration = if (fait) TextDecoration.LineThrough else null,
                                )
                                Text(
                                    listOfNotNull(
                                        e.categorie,
                                        e.nb?.let { "$it mail(s)" },
                                        e.dernier?.let { "dernier " + jourLisible(it) },
                                        e.domaine,
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
