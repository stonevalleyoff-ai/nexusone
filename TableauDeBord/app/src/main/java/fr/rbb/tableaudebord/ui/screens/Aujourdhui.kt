package fr.rbb.tableaudebord.ui.screens

import fr.rbb.tableaudebord.ui.itemsSurs
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.data.BilanMois
import fr.rbb.tableaudebord.data.QuestionEntite
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.Conseil
import fr.rbb.tableaudebord.model.DocumentLie
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.ui.AppViewModel
import fr.rbb.tableaudebord.data.AlerteFinance
import fr.rbb.tableaudebord.data.RappelSuivi
import fr.rbb.tableaudebord.data.ConseilFinance
import fr.rbb.tableaudebord.data.StatutsAlerte
import fr.rbb.tableaudebord.ui.dateHeureLisible
import fr.rbb.tableaudebord.ui.heureLisible
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import fr.rbb.tableaudebord.ui.ouvrirAgenda
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val formatDate = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
private val formatEuro = NumberFormat.getCurrencyInstance(Locale.FRANCE)

/** Groupes du fil, dans l'ordre d'affichage. */
private enum class Groupe(val titre: String) {
    Aujourdhui("Aujourd'hui"),
    Demain("Demain"),
    Semaine("Dans la semaine"),
    SansDate("Plus tard"),
}

/** Un élément du fil. [rang] ordonne par importance à l'intérieur d'un groupe. */
private sealed class Entree(val groupe: Groupe, val rang: Int, val tri: String, val cle: String) {
    class Tache(val t: TacheVue, val urgent: Boolean, g: Groupe) :
        Entree(g, if (urgent) 0 else 2, t.echeanceEffective ?: "9999", "t" + t.tache.id)
    class Evenement(val titre: String, val jour: String?, val heure: String?, val lien: String?, g: Groupe, tri: String, cle: String) :
        Entree(g, 1, tri, cle)
    class Document(val d: DocumentLie, val boite: String) :
        Entree(Groupe.Aujourdhui, 3, d.date ?: "", "d" + (d.driveId ?: d.titre))
    class Finance(val b: BilanMois) : Entree(Groupe.Aujourdhui, 4, "", "finance")
    class Tempo(val couleur: fr.rbb.tableaudebord.tempo.Couleur, g: Groupe, val restants: Int?) :
        Entree(g, 1, "", "tempo" + g.name)
    class Avis(val c: Conseil, val boite: String) : Entree(Groupe.Aujourdhui, 5, "", "c" + (c.id ?: c.titre))
    class AlerteFin(val a: AlerteFinance) : Entree(Groupe.Aujourdhui, 2, a.date?.let { "~" + it } ?: "~", "af" + a.cle)
    class AutresAlertes(val n: Int) : Entree(Groupe.Aujourdhui, 2, "~~", "af+")
    class ConseilFin(val c: ConseilFinance) : Entree(Groupe.Aujourdhui, 5, "~", "cf" + (c.id ?: c.titre))
    class AClasserDocs(val n: Int) : Entree(Groupe.Aujourdhui, 4, "~", "aclasser")
    class Rappel(val r: RappelSuivi, g: Groupe) : Entree(g, 1, r.date ?: "", "rs" + r.id)
    class NouveauBulletin(val b: fr.rbb.tableaudebord.data.Bulletin, val variation: Double?) : Entree(Groupe.Aujourdhui, 3, "~", "bulletin" + b.mois)
}

/** Ce que l'analyse des relevés et l'archivage ajoutent au fil. */
data class FilFinance(
    val alertes: List<AlerteFinance> = emptyList(),
    val conseils: List<ConseilFinance> = emptyList(),
    val aClasser: Int = 0,
    val rappels: List<RappelSuivi> = emptyList(),
    /** Dernier bulletin de salaire analysé et pas encore regardé. */
    val bulletin: fr.rbb.tableaudebord.data.Bulletin? = null,
    val variationBulletin: Double? = null,
)

private fun groupeDuJour(jour: String?): Groupe? {
    val n = joursRestants(jour) ?: return null
    return when {
        n <= 0 -> Groupe.Aujourdhui
        n == 1L -> Groupe.Demain
        n <= 7 -> Groupe.Semaine
        else -> null
    }
}

private fun construireFil(
    vue: VueTableau,
    agenda: List<EvenementAgenda>?,
    finance: BilanMois?,
    tempo: fr.rbb.tableaudebord.tempo.EtatTempo?,
    extra: FilFinance = FilFinance(),
): List<Entree> {
    val fil = mutableListOf<Entree>()

    // Jours Tempo rouges ou blancs : aujourd'hui et demain.
    tempo?.pourAujourdhui()?.let { (auj, dem) ->
        val alerte = setOf(fr.rbb.tableaudebord.tempo.Couleur.ROUGE, fr.rbb.tableaudebord.tempo.Couleur.BLANC)
        if (auj in alerte) fil += Entree.Tempo(auj, Groupe.Aujourdhui, tempo.restants(auj))
        if (dem in alerte) fil += Entree.Tempo(dem, Groupe.Demain, tempo.restants(dem))
    }

    // Tâches : en retard, urgentes ou dues aujourd'hui en tête ; les autres selon leur date.
    val sansDate = mutableListOf<Entree.Tache>()
    vue.aTraiter.forEach { t ->
        val restants = joursRestants(t.echeanceEffective)
        val urgent = t.tache.priorite == "haute" || (restants != null && restants <= 1)
        val g = groupeDuJour(t.echeanceEffective)
        when {
            urgent && (g == null || g == Groupe.Aujourdhui) -> fil += Entree.Tache(t, true, Groupe.Aujourdhui)
            g != null -> fil += Entree.Tache(t, urgent, g)
            else -> sansDate += Entree.Tache(t, false, Groupe.SansDate)
        }
    }
    fil += sansDate

    // Rendez-vous : l'agenda Google, plus les échéances de Claude qui n'y sont pas encore.
    val idsAgenda = mutableSetOf<String>()
    agenda.orEmpty().forEach { e ->
        val jour = e.start?.dateHeure?.take(10) ?: e.start?.date
        val g = groupeDuJour(jour) ?: return@forEach
        if (joursRestants(jour) ?: -1 < 0) return@forEach
        idsAgenda += e.id
        fil += Entree.Evenement(
            titre = e.summary ?: "(sans titre)",
            jour = jour,
            heure = heureLisible(e.start?.dateHeure),
            lien = e.htmlLink,
            g = g,
            tri = e.start?.dateHeure ?: (jour + "T00"),
            cle = "e" + e.id,
        )
    }
    vue.echeances.forEach { (e, _) ->
        if (e.agendaId != null && e.agendaId in idsAgenda) return@forEach
        val g = groupeDuJour(e.jour) ?: return@forEach
        fil += Entree.Evenement(e.titre, e.jour, heureLisible(e.debut), null, g, e.debut ?: (e.jour + "T00"), "s" + e.titre + e.jour)
    }

    // Documents reçus hier ou aujourd'hui.
    vue.documents.filter { (d, _) -> (joursRestants(d.date) ?: -99) >= -1 }.take(3).forEach { (d, b) -> fil += Entree.Document(d, b) }

    finance?.let { fil += Entree.Finance(it) }

    // Alertes de l'analyse des relevés (non lues), un conseil d'économie, documents à classer.
    extra.alertes.take(3).forEach { fil += Entree.AlerteFin(it) }
    if (extra.alertes.size > 3) fil += Entree.AutresAlertes(extra.alertes.size - 3)
    extra.conseils.firstOrNull()?.let { fil += Entree.ConseilFin(it) }
    if (extra.aClasser > 0) fil += Entree.AClasserDocs(extra.aClasser)
    extra.bulletin?.let { fil += Entree.NouveauBulletin(it, extra.variationBulletin) }
    // À anticiper (suivi administratif) : à sa date limite, sinon aujourd'hui.
    extra.rappels.forEach { r -> fil += Entree.Rappel(r, groupeDuJour(r.date)?.takeIf { it != Groupe.SansDate } ?: Groupe.Aujourdhui) }

    vue.conseils.take(2).forEach { (c, b) -> fil += Entree.Avis(c, b) }

    return fil.sortedWith(compareBy<Entree>({ it.groupe.ordinal }, { it.rang }, { it.tri }))
}

@Composable
fun EcranAujourdhui(
    vue: VueTableau,
    agenda: List<EvenementAgenda>?,
    finance: BilanMois?,
    tempo: fr.rbb.tableaudebord.tempo.EtatTempo?,
    questions: List<QuestionEntite>,
    retoursEnAttente: Boolean,
    versTaches: () -> Unit,
    versFinance: () -> Unit,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    poser: (boite: String?, texte: String) -> Unit,
    extra: FilFinance = FilFinance(),
    versAnalyse: () -> Unit = versFinance,
    versArchives: () -> Unit = {},
    versSuivi: () -> Unit = {},
    versSalaire: () -> Unit = {},
    marquerAlerte: (AlerteFinance, String?) -> Unit = { _, _ -> },
    meteo: fr.rbb.tableaudebord.meteo.EtatMeteo? = null,
    rafraichirMeteo: () -> Unit = {},
    choisirVille: () -> Unit = {},
) {
    val contexte = LocalContext.current
    val fil = remember(vue, agenda, finance, tempo, extra) { construireFil(vue, agenda, finance, tempo, extra) }
    var demander by remember { mutableStateOf(false) }
    val sansDate = fil.count { it.groupe == Groupe.SansDate }

    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { EnTete(vue, tempo) }
        if (meteo != null) item(key = "meteo") { CarteMeteo(meteo, rafraichirMeteo, choisirVille) }

        if (fil.none { it.groupe != Groupe.SansDate }) {
            item {
                Text(
                    "Rien de prévu. Profite de ta journée.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }

        Groupe.entries.forEach { g ->
            val elements = fil.filter { it.groupe == g }.let { if (g == Groupe.SansDate) it.take(3) else it }
            if (elements.isEmpty()) return@forEach
            item(key = "g" + g.name) { TitreGroupe(g.titre) }
            itemsSurs(elements, cle = { it.cle }) { e ->
                when (e) {
                    is Entree.Tache -> LigneTache(e, versTaches)
                    is Entree.Evenement -> Ligne(
                        icone = if (e.titre.startsWith("⏰")) "⏰" else "📅",
                        titre = e.titre.removePrefix("⏰").trim(),
                        detail = listOfNotNull(
                            if (g == Groupe.Semaine) jourLisible(e.jour).replaceFirstChar { it.uppercase() } else null,
                            e.heure ?: "Toute la journée",
                        ).joinToString(" · "),
                        onClick = { ouvrirAgenda(contexte, e.jour, e.lien) },
                    )
                    is Entree.Document -> Ligne(
                        icone = "📄",
                        titre = e.d.titre,
                        detail = listOfNotNull("Nouveau document", e.d.type, AppViewModel.nomBoite(e.boite)).joinToString(" · "),
                        onClick = { e.d.driveId?.let { ouvrirDocument(it, e.d.titre) } },
                    )
                    is Entree.Finance -> LigneFinance(e.b, versFinance)
                    is Entree.Avis -> LigneConseil(e)
                    is Entree.AlerteFin -> Ligne(
                        icone = iconeAlerte(e.a.type),
                        titre = e.a.libelle + (e.a.montant?.let { " · " + formatEuro.format(it) } ?: ""),
                        detail = listOfNotNull(e.a.message, "Finance").joinToString(" · "),
                        couleurTitre = if (e.a.type == "hausse" || e.a.type == "inattendu") RougeUrgent else Color.Unspecified,
                        onClick = versAnalyse,
                        suite = {
                            Row {
                                TextButton(onClick = { marquerAlerte(e.a, StatutsAlerte.VUE) }) { Text("Vu") }
                                TextButton(onClick = { marquerAlerte(e.a, StatutsAlerte.IGNOREE) }) { Text("Ignorer") }
                            }
                        },
                    )
                    is Entree.AutresAlertes -> Lien("${e.n} autre(s) alerte(s) finance →", versAnalyse)
                    is Entree.ConseilFin -> Ligne(
                        icone = "💡",
                        titre = e.c.titre,
                        detail = listOfNotNull(
                            e.c.economieEstimee?.takeIf { it > 0 }?.let { "jusqu'à " + formatEuro.format(it) + " par an" },
                            "Conseil finance",
                        ).joinToString(" · "),
                        onClick = versAnalyse,
                    )
                    is Entree.NouveauBulletin -> Ligne(
                        icone = "💼",
                        titre = "Bulletin de " + runCatching {
                            java.time.YearMonth.parse(e.b.mois).format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH))
                        }.getOrDefault(e.b.mois) + " : " + (e.b.netAPayer?.let { formatEuro.format(it) } ?: "analysé"),
                        detail = listOfNotNull(
                            e.variation?.takeIf { kotlin.math.abs(it) >= 0.01 }?.let { (if (it > 0) "+" else "−") + formatEuro.format(kotlin.math.abs(it)) + " par rapport au mois précédent" },
                            e.b.commentaire?.take(140),
                        ).joinToString(" · ").ifBlank { "Commentaire de Claude dans Finance → Salaire" },
                        onClick = versSalaire,
                    )
                    is Entree.Rappel -> Ligne(
                        icone = e.r.categorie.icone,
                        titre = e.r.titre,
                        detail = e.r.detail.ifBlank { null },
                        couleurTitre = if (e.r.categorie == fr.rbb.tableaudebord.data.Categorie.REMBOURSEMENT) RougeUrgent else Color.Unspecified,
                        onClick = versSuivi,
                    )
                    is Entree.AClasserDocs -> Ligne(
                        icone = "📂",
                        titre = "${e.n} document(s) à classer",
                        detail = "Claude n'a pas su les archiver : choisis leur dossier",
                        onClick = versArchives,
                    )
                    is Entree.Tempo -> Ligne(
                        icone = e.couleur.pastille,
                        titre = "Jour ${e.couleur.nom.uppercase()} Tempo",
                        detail = "Heures pleines 6h–22h " +
                            (if (e.couleur == fr.rbb.tableaudebord.tempo.Couleur.ROUGE) "au tarif le plus cher : décale lave-linge, sèche-linge et four après 22h" else "plus chères qu'un jour bleu") +
                            (e.restants?.let { " · encore $it dans la saison" } ?: ""),
                        couleurTitre = if (e.couleur == fr.rbb.tableaudebord.tempo.Couleur.ROUGE) RougeUrgent else Color.Unspecified,
                        onClick = null,
                    )
                }
            }
            if (g == Groupe.SansDate && sansDate > 3) {
                item { Lien("Les ${vue.aTraiter.size} tâches →", versTaches) }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { demander = true }) { Text("Demander à Claude") }
                }
                if (questions.isNotEmpty()) {
                    Text(
                        "${questions.size} question(s) envoyée(s) à Claude" +
                            if (retoursEnAttente) ", en attente de connexion." else ". Réponse au prochain tri.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (demander) DialogueQuestion(fermer = { demander = false }, poser = { b, t -> poser(b, t); demander = false })
}

// ---------------------------------------------------------------------------

@Composable
private fun EnTete(vue: VueTableau, tempo: fr.rbb.tableaudebord.tempo.EtatTempo?) {
    val tris = vue.passages.filter { it.estUnTri }
    val perimes = tris.filter { it.perime }
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)) {
        Text(
            formatDate.format(LocalDate.now()).replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        val texte = when {
            tris.isEmpty() -> "Aucune synthèse reçue : touche Actualiser."
            perimes.isNotEmpty() -> "Tri " + perimes.joinToString(" et ") { AppViewModel.nomBoite(it.boite) } + " pas à jour"
            else -> "Mis à jour " + dateHeureLisible(tris.mapNotNull { it.genereLe }.maxOrNull())
        }
        Text(
            texte,
            style = MaterialTheme.typography.bodySmall,
            color = if (perimes.isNotEmpty()) RougeUrgent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        tempo?.pourAujourdhui()?.let { (auj, dem) ->
            if (auj == fr.rbb.tableaudebord.tempo.Couleur.INCONNUE) return@let
            Text(
                "⚡ Tempo : aujourd'hui ${auj.pastille} ${auj.nom}" +
                    if (dem != fr.rbb.tableaudebord.tempo.Couleur.INCONNUE) " · demain ${dem.pastille} ${dem.nom}" else " · demain vers 11h",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
            val r = listOfNotNull(
                tempo.bleusRestants?.let { "$it bleus" },
                tempo.blancsRestants?.let { "$it blancs" },
                tempo.rougesRestants?.let { "$it rouges" },
            )
            if (r.isNotEmpty()) {
                Text(
                    "Restants dans la saison : " + r.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TitreGroupe(titre: String) {
    Text(
        titre,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun Ligne(
    icone: String,
    titre: String,
    detail: String?,
    couleurTitre: Color = Color.Unspecified,
    maxLignes: Int = 3,
    onClick: (() -> Unit)?,
    suite: @Composable (() -> Unit)? = null,
) {
    Column {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(icone, fontSize = 18.sp, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    titre,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = couleurTitre,
                    maxLines = maxLignes,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                suite?.invoke()
            }
        }
        HorizontalDivider(Modifier.padding(start = 52.dp), thickness = 0.5.dp)
    }
}

@Composable
private fun LigneTache(e: Entree.Tache, versTaches: () -> Unit) {
    val t = e.t
    val restants = joursRestants(t.echeanceEffective)
    val quand = when {
        restants == null -> null
        restants < 0 -> "En retard (" + jourLisible(t.echeanceEffective) + ")"
        else -> "Avant " + jourLisible(t.echeanceEffective)
    }
    Ligne(
        icone = if (e.urgent) "🔴" else "🟠",
        titre = t.tache.titre,
        detail = listOfNotNull(quand, t.tache.action, AppViewModel.nomBoite(t.boite)).joinToString(" · "),
        couleurTitre = if (restants != null && restants < 0) RougeUrgent else Color.Unspecified,
        onClick = versTaches,
    )
}

@Composable
private fun LigneFinance(b: BilanMois, versFinance: () -> Unit) {
    val mois = java.time.YearMonth.parse(b.mois)
        .format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH))
    val adp = b.argentDePoche
    Ligne(
        icone = "💶",
        titre = "Argent de poche de $mois : " + (adp?.let { formatEuro.format(it) } ?: "salaire à saisir"),
        detail = "Dépensé " + formatEuro.format(b.depense) + (b.salaire?.let { " sur " + formatEuro.format(it) } ?: "") +
            " · épargne " + formatEuro.format(b.epargne),
        couleurTitre = if (adp != null && adp < 0) RougeUrgent else Color.Unspecified,
        onClick = versFinance,
    )
}

@Composable
private fun LigneConseil(e: Entree.Avis) {
    var ouvert by rememberSaveable(e.cle) { mutableStateOf(false) }
    Ligne(
        icone = "💡",
        titre = e.c.titre,
        detail = if (ouvert) null else "Conseil de Claude · toucher pour lire",
        maxLignes = if (ouvert) 6 else 2,
        onClick = { ouvert = !ouvert },
        suite = {
            if (ouvert) {
                Text(
                    e.c.texte.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp).animateContentSize(),
                )
            }
        },
    )
}

@Composable
private fun Lien(texte: String, onClick: () -> Unit) {
    Text(
        texte,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

@Composable
private fun DialogueQuestion(fermer: () -> Unit, poser: (String?, String) -> Unit) {
    var texte by rememberSaveable { mutableStateOf("") }
    var boite by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Demander à Claude") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = texte,
                    onValueChange = { texte = it },
                    placeholder = { Text("Ex. : comment contester les frais de rejet Fortuneo ?") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = boite == null, onClick = { boite = null }, label = { Text("Les deux") })
                    FilterChip(selected = boite == "gmail", onClick = { boite = "gmail" }, label = { Text("Gmail") })
                    FilterChip(selected = boite == "laposte", onClick = { boite = "laposte" }, label = { Text("La Poste") })
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "La réponse apparaît dans le fil, en conseil, après le prochain tri.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(enabled = texte.isNotBlank(), onClick = { poser(boite, texte) }) { Text("Envoyer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
