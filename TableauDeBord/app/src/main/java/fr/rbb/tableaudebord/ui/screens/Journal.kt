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

private val Serif = FontFamily.Serif
private val formatDateUne = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)

/**
 * Page d'accueil en forme de quotidien : ta journée (tâches, agenda, conseils de Claude),
 * puis les actualités selon tes centres d'intérêt, et le courrier des lecteurs pour écrire à Claude.
 */
@Composable
fun EcranJournal(
    vue: VueTableau,
    actus: EtatActus,
    themes: List<Theme>,
    questions: List<QuestionEntite>,
    retoursEnAttente: Boolean,
    versTaches: () -> Unit,
    versDocuments: () -> Unit,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    ajouterTheme: (String) -> Unit,
    retirerTheme: (String) -> Unit,
    poser: (boite: String?, texte: String) -> Unit,
) {
    val contexte = LocalContext.current
    val aTraiter = vue.aTraiter
    val semaine = vue.echeances.filter { (joursRestants(it.first.jour) ?: 99) in 0..7 }

    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Manchette(vue) }

        // ---------- À la une : la tâche la plus pressante ----------
        item {
            Rubrique("À la une")
            val une = aTraiter.firstOrNull()
            if (une == null) {
                Paragraphe("Rien d'urgent ce matin. Profite de ta journée.", italique = true)
            } else {
                ArticleTache(une, versTaches)
            }
            if (aTraiter.size > 1) {
                Spacer(Modifier.height(8.dp))
                Surtitre("Aussi à traiter")
                aTraiter.drop(1).take(4).forEach { Breve(it, versTaches) }
                if (aTraiter.size > 5) {
                    LienSuite("Les ${aTraiter.size} tâches en page Tâches →", versTaches)
                }
            }
        }

        // ---------- Conseils de Claude, façon éditorial ----------
        if (vue.conseils.isNotEmpty()) {
            item { Rubrique("L'éditorial de Claude") }
            vue.conseils.forEachIndexed { i, (c, boite) ->
                item {
                    if (i > 0) FiletFin()
                    Colonne {
                        Surtitre("Conseil · " + AppViewModel.nomBoite(boite))
                        Titre(c.titre, grand = i == 0)
                        c.texte?.let { Paragraphe(it) }
                    }
                }
            }
        }

        // ---------- Agenda ----------
        item {
            Rubrique("L'agenda de la semaine")
            if (semaine.isEmpty()) Paragraphe("Aucun rendez-vous dans les 7 prochains jours.", italique = true)
            semaine.forEach { (e, _) ->
                Row(
                    Modifier.fillMaxWidth().clickable { ouvrirAgenda(contexte, e.jour) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    val heure = heureLisible(e.debut)
                    Text(
                        jourLisible(e.jour).replaceFirstChar { it.uppercase() } + (heure?.let { ", $it" } ?: ""),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.width(120.dp),
                    )
                    Text(e.titre, fontFamily = Serif, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // ---------- Actualités ----------
        item {
            Rubrique("Actualités")
            CentresInteret(themes, ajouterTheme, retirerTheme)
            if (actus.chargement) Paragraphe("Chargement des actualités…", italique = true)
            actus.erreur?.let { Paragraphe(it, italique = true) }
            if (actus.majLe > 0) {
                Text(
                    "Mis à jour " + depuis(actus.majLe),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }

        if (vue.articlesClaude.isNotEmpty()) {
            item {
                Surtitre("La sélection de Claude", Modifier.padding(top = 12.dp))
                vue.articlesClaude.forEach { a ->
                    Colonne(Modifier.clickable(enabled = a.lien != null) { a.lien?.let { ouvrirLien(contexte, it) } }) {
                        Titre(a.titre)
                        a.resume?.let { Paragraphe(it) }
                        Signature(listOfNotNull(a.source, a.theme).joinToString(" · "))
                    }
                }
            }
        }

        if (actus.aLaUne.isNotEmpty()) {
            item { SousRubrique("En France et dans le monde") }
            listeArticles(actus.aLaUne, contexte)
        }
        themes.forEach { t ->
            val articles = actus.parTheme[t.nom].orEmpty()
            item { SousRubrique(t.nom) }
            if (articles.isEmpty()) {
                item {
                    Paragraphe(
                        if (actus.chargement || t.nom !in actus.parTheme) "…" else "Rien de neuf ces deux derniers jours.",
                        italique = true,
                    )
                }
            } else {
                listeArticles(articles, contexte)
            }
        }

        // ---------- Documents ----------
        if (vue.documents.isNotEmpty()) {
            item {
                Rubrique("Pièces reçues")
                vue.documents.take(4).forEach { (d, _) ->
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            val id = d.driveId
                            if (id != null) ouvrirDocument(id, d.titre) else versDocuments()
                        }.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text(d.titre, fontFamily = Serif, fontWeight = FontWeight.SemiBold)
                        Signature(listOfNotNull(d.type, jourLisible(d.date).ifBlank { null }).joinToString(" · "), Modifier)
                    }
                }
                LienSuite("Tous les documents →", versDocuments)
            }
        }

        // ---------- Courrier des lecteurs (questions à Claude) ----------
        item { CourrierDesLecteurs(questions, retoursEnAttente, poser) }

        item { Pied(vue) }
    }
}

// ---------------------------------------------------------------------------
// Éléments de mise en page
// ---------------------------------------------------------------------------

@Composable
private fun Manchette(vue: VueTableau) {
    val perime = vue.passages.any { it.perime }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        HorizontalDivider(thickness = 3.dp, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Le Tableau de bord",
            fontFamily = Serif,
            fontWeight = FontWeight.Black,
            fontSize = 34.sp,
            lineHeight = 38.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onSurface)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatDateUne.format(LocalDate.now()).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelMedium,
                fontFamily = Serif,
                modifier = Modifier.weight(1f),
            )
            val edition = vue.passages.mapNotNull { it.genereLe }.maxOrNull()
            if (perime) {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = RougeUrgent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                when {
                    edition == null -> "Pas encore d'édition"
                    perime -> "Édition pas à jour"
                    else -> "Édition " + dateHeureLisible(edition)
                },
                style = MaterialTheme.typography.labelMedium,
                fontFamily = Serif,
                fontStyle = FontStyle.Italic,
                color = if (perime) RougeUrgent else MaterialTheme.colorScheme.onSurface,
            )
        }
        HorizontalDivider(thickness = 3.dp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Rubrique(titre: String) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp)) {
        Text(
            titre.uppercase(),
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            style = MaterialTheme.typography.titleSmall,
        )
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SousRubrique(titre: String) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 2.dp)) {
        Text(
            titre.replaceFirstChar { it.uppercase() },
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Italic,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider(thickness = 0.5.dp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun Surtitre(texte: String, modifier: Modifier = Modifier) {
    Text(
        texte.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

@Composable
private fun Titre(texte: String, grand: Boolean = false) {
    Text(
        texte,
        fontFamily = Serif,
        fontWeight = FontWeight.Bold,
        style = if (grand) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

@Composable
private fun Paragraphe(texte: String, italique: Boolean = false) {
    Text(
        texte,
        fontFamily = Serif,
        fontStyle = if (italique) FontStyle.Italic else FontStyle.Normal,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Justify,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun Signature(texte: String, modifier: Modifier = Modifier.padding(horizontal = 16.dp)) {
    if (texte.isBlank()) return
    Text(
        texte,
        style = MaterialTheme.typography.labelSmall,
        fontStyle = FontStyle.Italic,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun Colonne(modifier: Modifier = Modifier, contenu: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) { contenu() }
}

@Composable
private fun FiletFin() {
    HorizontalDivider(
        thickness = 0.5.dp,
        modifier = Modifier.padding(horizontal = 64.dp, vertical = 6.dp),
    )
}

@Composable
private fun LienSuite(texte: String, onClick: () -> Unit) {
    Text(
        texte,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

// ---------------------------------------------------------------------------
// Articles
// ---------------------------------------------------------------------------

@Composable
private fun ArticleTache(t: TacheVue, onClick: () -> Unit) {
    val restants = joursRestants(t.echeanceEffective)
    val urgent = t.tache.priorite == "haute" || (restants != null && restants <= 3)
    Colonne(Modifier.clickable(onClick = onClick)) {
        Surtitre(
            listOfNotNull(
                if (urgent) "Urgent" else "À traiter",
                AppViewModel.nomBoite(t.boite),
            ).joinToString(" · "),
        )
        Text(
            t.tache.titre,
            fontFamily = Serif,
            fontWeight = FontWeight.Black,
            style = MaterialTheme.typography.headlineMedium,
            color = if (urgent) RougeUrgent else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        t.tache.action?.let { Paragraphe(it) }
        val details = listOfNotNull(
            t.echeanceEffective?.let { "Avant " + jourLisible(it) },
            t.tache.source?.expediteur?.let { "De $it" },
        ).joinToString(" · ")
        Signature(details)
    }
}

@Composable
private fun Breve(t: TacheVue, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text("■ ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Column {
            Text(t.tache.titre, fontFamily = Serif, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            t.echeanceEffective?.let {
                Signature("Avant " + jourLisible(it), Modifier)
            }
        }
    }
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
                    fontFamily = Serif,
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

@Composable
private fun CourrierDesLecteurs(
    questions: List<QuestionEntite>,
    retoursEnAttente: Boolean,
    poser: (boite: String?, texte: String) -> Unit,
) {
    var texte by rememberSaveable { mutableStateOf("") }
    var boite by remember { mutableStateOf<String?>(null) }
    Rubrique("Courrier des lecteurs")
    Paragraphe(
        "Une question pour Claude ? Elle part avec tes retours, et la réponse paraît dans l'éditorial de la prochaine édition.",
        italique = true,
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = texte,
            onValueChange = { texte = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Ex. : comment contester les frais de rejet Fortuneo ?") },
            minLines = 3,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = boite == null, onClick = { boite = null }, label = { Text("Les deux") })
            FilterChip(selected = boite == "gmail", onClick = { boite = "gmail" }, label = { Text("Gmail") })
            FilterChip(selected = boite == "laposte", onClick = { boite = "laposte" }, label = { Text("La Poste") })
        }
        Button(
            onClick = {
                poser(boite, texte)
                texte = ""
            },
            enabled = texte.isNotBlank(),
        ) { Text("Envoyer à Claude") }
    }
    if (questions.isNotEmpty()) {
        Surtitre(
            if (retoursEnAttente) "Tes lettres (envoi à la prochaine connexion)" else "Tes lettres envoyées",
            Modifier.padding(top = 12.dp),
        )
        questions.take(5).forEach { q ->
            val jour = Instant.ofEpochMilli(q.le).atZone(ZoneId.systemDefault()).toLocalDate()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("« ${q.texte} »", fontFamily = Serif, fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodyMedium)
                Signature(
                    "${jour.dayOfMonth}/${jour.monthValue} · " + (q.boite?.let { AppViewModel.nomBoite(it) } ?: "les deux boîtes"),
                    Modifier,
                )
            }
        }
    }
}

@Composable
private fun Pied(vue: VueTableau) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp)) {
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onSurface)
        val lignes = if (vue.passages.isEmpty()) {
            listOf("Aucune synthèse reçue. Touche Actualiser pour te connecter à Google.")
        } else {
            vue.passages.map { p ->
                "Tri ${AppViewModel.nomBoite(p.boite)} : ${dateHeureLisible(p.genereLe)}" + if (p.perime) " (pas à jour)" else ""
            }
        }
        lignes.forEach {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = Serif,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
        Text(
            "Actualités : Google Actualités. Seuls tes sujets sont envoyés, jamais tes mails.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// Outils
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

private fun ouvrirLien(context: Context, lien: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(lien)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, "Aucun navigateur pour ouvrir l'article", Toast.LENGTH_LONG).show()
    }
}
