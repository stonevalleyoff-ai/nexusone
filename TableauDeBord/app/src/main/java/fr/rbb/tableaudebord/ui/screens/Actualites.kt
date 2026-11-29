package fr.rbb.tableaudebord.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.data.QuestionEntite
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.net.Article
import fr.rbb.tableaudebord.ui.AppViewModel
import fr.rbb.tableaudebord.ui.EtatActus
import fr.rbb.tableaudebord.ui.Theme
import fr.rbb.tableaudebord.ui.dateHeureLisible
import fr.rbb.tableaudebord.ui.heureLisible
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import fr.rbb.tableaudebord.ui.ouvrirAgenda
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale


/** Toutes les actualités : la sélection de Claude, la une, puis une rubrique par sujet. */
@Composable
fun EcranActualites(
    actus: EtatActus,
    themes: List<Theme>,
    articlesClaude: List<fr.rbb.tableaudebord.model.ArticleClaude>,
    ajouterTheme: (String) -> Unit,
    retirerTheme: (String) -> Unit,
) {
    val contexte = LocalContext.current
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            CentresInteret(themes, ajouterTheme, retirerTheme)
            if (actus.chargement) Note("Chargement des actualités…")
            actus.erreur?.let { Note(it) }
            if (actus.majLe > 0) Note("Mis à jour " + depuis(actus.majLe))
        }
        if (articlesClaude.isNotEmpty()) {
            item { Rubrique("La sélection de Claude") }
            articlesClaude.forEach { a ->
                item {
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = a.lien != null) { a.lien?.let { ouvrirLien(contexte, it) } }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(a.titre, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        a.resume?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp)) }
                        Signature(listOfNotNull(a.source, a.theme).joinToString(" · "), Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
        if (actus.aLaUne.isNotEmpty()) {
            item { Rubrique("À la une") }
            listeArticles(actus.aLaUne, contexte)
        }
        themes.forEach { t ->
            val articles = actus.parTheme[t.nom].orEmpty()
            item { Rubrique(t.nom.replaceFirstChar { it.uppercase() }) }
            if (articles.isEmpty()) {
                item { Note(if (actus.chargement || t.nom !in actus.parTheme) "…" else "Rien de neuf ces deux derniers jours.") }
            } else {
                listeArticles(articles, contexte)
            }
        }
        item {
            Note("Source : Google Actualités. Seuls tes sujets sont envoyés, jamais tes mails.")
        }
    }
}

@Composable
private fun Rubrique(titre: String) {
    Text(
        titre,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun Note(texte: String) {
    Text(
        texte,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun Signature(texte: String, modifier: Modifier = Modifier) {
    if (texte.isBlank()) return
    Text(
        texte,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

private fun LazyListScope.listeArticles(articles: List<Article>, contexte: Context) {
    articles.forEachIndexed { i, a ->
        item {
            Column(
                Modifier.fillMaxWidth().clickable { ouvrirLien(contexte, a.lien) }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    a.titre,
                                        fontWeight = if (i == 0) FontWeight.Bold else FontWeight.SemiBold,
                    style = if (i == 0) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Signature(listOfNotNull(a.source, a.publieLe.takeIf { it > 0 }?.let { depuis(it) }).joinToString(" · "), Modifier)
            }
            if (i < articles.lastIndex) {
                HorizontalDivider(thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Centres d'intérêt
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CentresInteret(themes: List<Theme>, ajouter: (String) -> Unit, retirer: (String) -> Unit) {
    var edition by rememberSaveable { mutableStateOf(false) }
    var nouveau by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (themes.isEmpty()) "Ajoute des sujets qui t'intéressent en ce moment."
                else "Tes sujets du moment",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { edition = !edition }) { Text(if (edition) "Terminé" else "Modifier") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            themes.forEach { t ->
                if (edition) {
                    InputChip(
                        selected = false,
                        onClick = { retirer(t.nom) },
                        label = { Text(t.nom) },
                        leadingIcon = if (t.deClaude) {
                            { Icon(Icons.Outlined.AutoAwesome, contentDescription = "Proposé par Claude", Modifier.size(InputChipDefaults.IconSize)) }
                        } else null,
                        trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = "Retirer", Modifier.size(InputChipDefaults.IconSize)) },
                    )
                } else {
                    FilterChip(
                        selected = true,
                        onClick = { edition = true },
                        label = { Text(t.nom) },
                        leadingIcon = if (t.deClaude) {
                            { Icon(Icons.Outlined.AutoAwesome, contentDescription = "Proposé par Claude", Modifier.size(16.dp)) }
                        } else null,
                    )
                }
            }
        }
        if (edition || themes.isEmpty()) {
            val valider = {
                ajouter(nouveau)
                nouveau = ""
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = nouveau,
                    onValueChange = { nouveau = it },
                    singleLine = true,
                    placeholder = { Text("Ex. : rugby, Annecy, voitures électriques") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { valider() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = valider, enabled = nouveau.isNotBlank()) { Text("Ajouter") }
            }
            if (themes.any { it.deClaude }) {
                Text(
                    "✦ = sujet proposé par Claude d'après tes mails. Touche un sujet pour le retirer.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Courrier des lecteurs
// ---------------------------------------------------------------------------

private fun depuis(ms: Long): String {
    val minutes = ChronoUnit.MINUTES.between(Instant.ofEpochMilli(ms), Instant.now())
    return when {
        minutes < 1 -> "à l'instant"
        minutes < 60 -> "il y a $minutes min"
        minutes < 24 * 60 -> "il y a ${minutes / 60} h"
        else -> "il y a ${minutes / (24 * 60)} j"
    }
}

