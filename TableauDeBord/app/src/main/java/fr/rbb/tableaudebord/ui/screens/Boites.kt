package fr.rbb.tableaudebord.ui.screens

import fr.rbb.tableaudebord.ui.itemsSurs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
                        "Le tri Claude de 6h42 la traite avec Gmail, puis l'appli range les mails dans tes dossiers La Poste.",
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
    val parClasse = expediteurs.distinctBy { it.organisme.lowercase() }.groupBy { it.classe ?: "a_changer" }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            val aFaire = expediteurs.count { it.classe != "inutile" && it.organisme !in faits }
            Text(
                if (expediteurs.isEmpty()) {
                    "La liste arrive après le rattrapage : Claude la remplit en triant l'index de ta boîte La Poste."
                } else {
                    "Remplace ton adresse laposte.net par ton adresse Gmail chez chacun, puis coche-le. Encore $aFaire à faire."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        CLASSES.forEach { (classe, titre) ->
            val liste = parClasse[classe].orEmpty().sortedByDescending { it.dernier ?: "" }
            if (liste.isEmpty()) return@forEach
            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp)
                        .then(if (classe == "inutile") Modifier.clickable { voirInutiles = !voirInutiles } else Modifier),
                ) {
                    Text(
                        "$titre (${liste.size})" + if (classe == "inutile") (if (voirInutiles) " ▲" else " ▼") else "",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (classe != "inutile" || voirInutiles) {
                itemsSurs(liste, cle = { classe + it.organisme }) { e ->
                    val fait = e.organisme in faits
                    Row(Modifier.fillMaxWidth().clickable { cocher(e.organisme, !fait) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = fait, onCheckedChange = { cocher(e.organisme, it) })
                        Column(Modifier.weight(1f)) {
                            Text(e.organisme, fontWeight = FontWeight.Medium, color = if (fait) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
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
