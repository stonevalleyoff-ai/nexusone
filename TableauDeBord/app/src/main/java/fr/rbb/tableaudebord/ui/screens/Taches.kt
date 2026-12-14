package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.Commun
import fr.rbb.tableaudebord.data.Organisation
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.Carte as CarteClaude
import fr.rbb.tableaudebord.ui.AppViewModel
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.OngletsPilules
import fr.rbb.tableaudebord.ui.PastilleEmoji
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Filtre de l'onglet : tout, ce qui est à moi, ou ce qui est commun au couple. */
private enum class Filtre(val titre: String) { Tout("Tout"), Moi("Moi"), Nous("👫 Nous") }

private fun Filtre.garde(id: String): Boolean = when (this) {
    Filtre.Tout -> true
    Filtre.Moi -> !Commun.estCommun(id)
    Filtre.Nous -> Commun.estCommun(id)
}

/** Les blocs de la page, dans l'ordre : sert aussi à retrouver où défiler quand une notification ouvre un dossier. */
private sealed class Bloc(val cle: String) {
    class Titre(val texte: String, val detail: String?, k: String) : Bloc(k)
    class Dossier(val carte: CarteClaude, val taches: List<TacheVue>) : Bloc("d:" + carte.id)
    class Petite(val t: TacheVue) : Bloc("t:" + t.tache.id)
    class Liste(val carte: CarteClaude) : Bloc("l:" + carte.id)
    class Vide(val titre: String, val detail: String, k: String) : Bloc(k)
    class Faites(val n: Int, val ouvert: Boolean) : Bloc("faites")
    object Filtres : Bloc("filtres")
}

/** Demande d'ajout : [dossier] non nul = une tâche dans ce dossier. */
private data class Ajout(val dossier: CarteClaude?)

/**
 * L'onglet Tâches, « où en sont mes affaires » : les dossiers suivis (Claude y met tâches, attentes et documents),
 * les petites tâches (glisser à droite = fait, à gauche = demain), puis les listes et les notes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EcranTaches(
    vue: VueTableau,
    marquer: (id: String, statut: String, nouvelleEcheance: String?, note: String?) -> Unit,
    annuler: (id: String) -> Unit,
    terminer: (id: String, statut: String) -> Unit = { _, _ -> },
    reporterADemain: (String) -> Unit = {},
    ajouterTache: (titre: String, echeance: String?, commun: Boolean, dossier: String?) -> Unit = { _, _, _, _ -> },
    ajouterDossier: (titre: String, texte: String?, commun: Boolean) -> Unit = { _, _, _ -> },
    coupleActif: Boolean = false,
    ouvrirDocument: (driveId: String, titre: String) -> Unit = { _, _ -> },
    versAgenda: () -> Unit = {},
    /** « dossier:<id> », « tache:<id> » ou « liste:<id> » : ouvert par une notification ou la page Aujourd'hui. */
    focus: String? = null,
    focusVu: () -> Unit = {},
    /** Un dossier déplié compte comme vu : son alerte quitte la page Aujourd'hui. */
    dossierVu: (String) -> Unit = {},
) {
    val org = remember(vue) { Organisation.organiser(vue) }
    var filtre by rememberSaveable { mutableStateOf(Filtre.Tout) }
    val avecCouple = coupleActif || vue.taches.any { Commun.estCommun(it.tache.id) } || vue.contenus.cartes.any { Commun.estCommun(it.id) }
    val f = if (avecCouple) filtre else Filtre.Tout
    var ouverts by remember { mutableStateOf(setOf<String>()) }
    var faitesOuvertes by rememberSaveable { mutableStateOf(false) }
    var aReporter by remember { mutableStateOf<TacheVue?>(null) }
    var aNoter by remember { mutableStateOf<TacheVue?>(null) }
    var ajout by remember { mutableStateOf<Ajout?>(null) }
    var surligne by remember { mutableStateOf<String?>(null) }

    val blocs = remember(org, f, faitesOuvertes) {
        buildList {
            if (avecCouple) add(Bloc.Filtres)
            val dossiers = org.dossiers.filter { f.garde(it.first.id) }
            add(Bloc.Titre("Dossiers suivis", if (dossiers.isEmpty()) null else dossiers.size.toString(), "td"))
            if (dossiers.isEmpty()) {
                add(Bloc.Vide("Aucun dossier suivi", "Claude crée un dossier pour chaque démarche qui dure : tâches, mails attendus, documents. Tu peux aussi en créer un avec +.", "vd"))
            }
            dossiers.forEach { (c, t) -> add(Bloc.Dossier(c, t)) }
            val petites = org.petites.filter { f.garde(it.tache.id) }
            val ouvertes = petites.filterNot { it.terminee }
            val faites = petites.filter { it.terminee }
            add(Bloc.Titre("Petites tâches", if (ouvertes.isEmpty()) null else ouvertes.size.toString(), "tp"))
            if (ouvertes.isEmpty()) add(Bloc.Vide("Tout est fait", "Glisse une tâche à droite pour la cocher, à gauche pour la reporter à demain.", "vp"))
            ouvertes.forEach { add(Bloc.Petite(it)) }
            if (faites.isNotEmpty()) {
                add(Bloc.Faites(faites.size, faitesOuvertes))
                if (faitesOuvertes) faites.forEach { add(Bloc.Petite(it)) }
            }
            val listes = org.listes.filter { f.garde(it.id) }
            if (listes.isNotEmpty()) {
                add(Bloc.Titre("Listes et notes", null, "tl"))
                listes.forEach { add(Bloc.Liste(it)) }
            }
        }
    }
    val etatListe = rememberLazyListState()

    // Ouvert depuis une notification : déplier le dossier et y défiler.
    LaunchedEffect(focus, blocs) {
        val c = focus ?: return@LaunchedEffect
        val type = c.substringBefore(':')
        val id = c.substringAfter(':')
        if (filtre != Filtre.Tout) { filtre = Filtre.Tout; return@LaunchedEffect }
        val dossierDeLaTache = org.dossiers.firstOrNull { (_, t) -> t.any { it.tache.id == id } }?.first?.id
        val cle = when (type) {
            "dossier" -> { ouverts = ouverts + id; dossierVu(id); "d:$id" }
            "tache" -> if (dossierDeLaTache != null) { ouverts = ouverts + dossierDeLaTache; "d:$dossierDeLaTache" } else "t:$id"
            "liste" -> "l:$id"
            else -> null
        }
        surligne = cle
        val index = blocs.indexOfFirst { it.cle == cle }
        if (index >= 0) etatListe.animateScrollToItem(index)
        focusVu()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = etatListe,
            contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(blocs, key = { it.cle }) { b ->
                when (b) {
                    Bloc.Filtres -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Filtre.entries.forEach { x -> FilterChip(selected = filtre == x, onClick = { filtre = x }, label = { Text(x.titre) }) }
                    }
                    is Bloc.Titre -> Box(Modifier.padding(top = 8.dp)) {
                        TitreSection(b.texte + (b.detail?.let { " · $it" } ?: ""))
                    }
                    is Bloc.Vide -> Text(
                        b.titre + " — " + b.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                    )
                    is Bloc.Dossier -> DossierSuivi(
                        c = b.carte,
                        taches = b.taches,
                        ouvert = b.carte.id in ouverts,
                        surligne = surligne == b.cle,
                        basculer = {
                            if (b.carte.id in ouverts) ouverts = ouverts - b.carte.id
                            else { ouverts = ouverts + b.carte.id; dossierVu(b.carte.id) }
                        },
                        cocherTache = { t -> if (t.terminee) annuler(t.tache.id) else marquer(t.tache.id, "fait", null, null) },
                        terminer = terminer,
                        ouvrirDocument = ouvrirDocument,
                        versAgenda = versAgenda,
                        ajouterTache = { ajout = Ajout(b.carte) },
                    )
                    is Bloc.Petite -> {
                        val t = b.t
                        if (t.terminee) {
                            // Décocher remet la tâche à faire sans perdre son report ni sa note pour Claude.
                            val rouvrir = {
                                when {
                                    t.etat?.nouvelleEcheance != null -> marquer(t.tache.id, "reporte", null, null)
                                    t.etat?.note != null -> marquer(t.tache.id, "note", null, null)
                                    else -> annuler(t.tache.id)
                                }
                            }
                            CarteTache(t, cocher = rouvrir, reporter = {}, ignorer = {}, noter = {}, annuler = rouvrir)
                        } else {
                            PetiteTache(
                                t,
                                surligne = surligne == b.cle,
                                cocher = { marquer(t.tache.id, "fait", null, null) },
                                demain = { reporterADemain(t.tache.id) },
                                reporter = { aReporter = t },
                                ignorer = { marquer(t.tache.id, "ignore", null, null) },
                                noter = { aNoter = t },
                                annuler = { annuler(t.tache.id) },
                            )
                        }
                    }
                    is Bloc.Faites -> TextButton(onClick = { faitesOuvertes = !faitesOuvertes }) {
                        Text((if (b.ouvert) "Masquer" else "Voir") + " les ${b.n} tâche(s) faites · Claude les retire au prochain tri")
                    }
                    is Bloc.Liste -> CarteDeClaude(
                        b.carte,
                        masquer = { terminer(it, "ignore") },
                        versTaches = {},
                        ouvrirDocument = ouvrirDocument,
                        versAgenda = versAgenda,
                        cocher = { id, fait -> terminer(id, if (fait) "fait" else "a_faire") },
                    )
                }
            }
        }
        FloatingActionButton(
            onClick = { ajout = Ajout(null) },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Filled.Add, contentDescription = "Ajouter une petite tâche ou un dossier") }
    }

    ajout?.let { a ->
        DialogueAjout(
            dossier = a.dossier,
            coupleActif = coupleActif,
            communParDefaut = a.dossier?.let { Commun.estCommun(it.id) } ?: (f == Filtre.Nous),
            fermer = { ajout = null },
            tache = { titre, echeance, commun -> ajouterTache(titre, echeance, commun, a.dossier?.id); ajout = null },
            dossierNouveau = { titre, texte, commun -> ajouterDossier(titre, texte, commun); ajout = null },
        )
    }
    aReporter?.let { t ->
        DialogueReport(
            fermer = { aReporter = null },
            valider = { jour ->
                marquer(t.tache.id, "reporte", jour, null)
                aReporter = null
            },
        )
    }
    aNoter?.let { t ->
        DialogueNote(
            initiale = t.etat?.note ?: "",
            fermer = { aNoter = null },
            valider = { note ->
                marquer(t.tache.id, t.etat?.statut ?: "note", t.etat?.nouvelleEcheance, note)
                aNoter = null
            },
        )
    }
}

/** Un dossier suivi : replié, une ligne de résumé ; déplié, son état, ses tâches, ses attentes et ses documents. */
@Composable
private fun DossierSuivi(
    c: CarteClaude,
    taches: List<TacheVue>,
    ouvert: Boolean,
    surligne: Boolean,
    basculer: () -> Unit,
    cocherTache: (TacheVue) -> Unit,
    terminer: (String, String) -> Unit,
    ouvrirDocument: (String, String) -> Unit,
    versAgenda: () -> Unit,
    ajouterTache: () -> Unit,
) {
    val teinte = couleurSens(c.sens)
    val relances = Organisation.aRelancer(c)
    val documents = c.liens.filter { it.type == "document" }
    val autresLiens = c.liens.filter { it.type == "agenda" || (it.type == "web" && it.id.startsWith("https://")) }
    val aFaire = taches.count { !it.terminee }
    val navigateur = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    Carte(
        Modifier.fillMaxWidth(),
        couleur = if (surligne) MaterialTheme.colorScheme.secondaryContainer else Color.Unspecified,
        onClick = basculer,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = if (ouvert) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            PastilleEmoji(EMOJIS[c.icone] ?: "🗂️", teinte = teinte, taille = 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    (if (Commun.estCommun(c.id)) "👫 " else "") + c.titre,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val resume = listOfNotNull(
                    aFaire.takeIf { it > 0 }?.let { "$it à faire" },
                    c.attentes.size.takeIf { it > 0 }?.let { "$it en attente" },
                    documents.size.takeIf { it > 0 }?.let { "$it document" + if (it > 1) "s" else "" },
                ).joinToString(" · ").ifBlank { c.majLe?.takeIf { it.length >= 10 }?.let { "Mis à jour " + jourLisible(it) } ?: "" }
                if (resume.isNotBlank()) Text(resume, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (relances.isNotEmpty()) Pilule("⏰ À relancer", couleur = Sens.urgent, fond = Sens.fondUrgent)
            }
            Icon(if (ouvert) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = if (ouvert) "Replier" else "Déplier",
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Actions du dossier") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Ajouter une tâche") }, onClick = { menu = false; ajouterTache() })
                    DropdownMenuItem(text = { Text("Clore ce dossier") }, onClick = { menu = false; terminer(c.id, "ignore") })
                }
            }
        }
        c.avancement?.let { a ->
            LinearProgressIndicator(progress = { a / 100f }, Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp).height(4.dp), color = teinte)
        }
        if (!ouvert) return@Carte
        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            c.texte?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (c.lignes.isNotEmpty()) {
                SousTitre("Étapes")
                c.lignes.forEach { l ->
                    Row(
                        if (l.id != null) Modifier.fillMaxWidth().clickable { terminer(l.id, if (l.fait) "a_faire" else "fait") }.padding(vertical = 2.dp) else Modifier,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(if (l.fait) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, contentDescription = null,
                            Modifier.size(18.dp), tint = if (l.fait) Sens.positif else MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.width(8.dp))
                        Text(l.texte, style = MaterialTheme.typography.bodyMedium, textDecoration = if (l.fait) TextDecoration.LineThrough else null)
                    }
                }
            }
            if (taches.isNotEmpty()) {
                SousTitre("À faire")
                taches.forEach { t ->
                    Row(Modifier.fillMaxWidth().clickable { cocherTache(t) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (t.terminee) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, contentDescription = null,
                            Modifier.size(20.dp), tint = if (t.terminee) Sens.positif else MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.tache.titre, style = MaterialTheme.typography.bodyMedium, textDecoration = if (t.terminee) TextDecoration.LineThrough else null)
                            t.echeanceEffective?.takeIf { !t.terminee }?.let {
                                val retard = (joursRestants(it) ?: 1) < 0
                                Text((if (retard) "En retard · " else "Avant ") + jourLisible(it), style = MaterialTheme.typography.labelSmall,
                                    color = if (retard) Sens.urgent else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (c.attentes.isNotEmpty()) {
                SousTitre("En attente")
                c.attentes.forEach { a ->
                    val enRetard = a.relance != null && a.relance.take(10) <= LocalDate.now().toString()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("⏳", Modifier.padding(end = 8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.texte, style = MaterialTheme.typography.bodyMedium)
                            val detail = listOfNotNull(
                                a.depuis?.let { "depuis " + jourLisible(it) },
                                a.relance?.let { (if (enRetard) "à relancer depuis " else "relance le ") + jourLisible(it) },
                            ).joinToString(" · ")
                            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall,
                                color = if (enRetard) Sens.urgent else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { terminer(a.id, "fait") }) { Text("Reçu") }
                    }
                }
            }
            if (documents.isNotEmpty()) {
                SousTitre("Documents")
                documents.forEach { d ->
                    Text(
                        "📎 " + (d.titre ?: "Document"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { ouvrirDocument(d.id, d.titre ?: "Document") }.padding(vertical = 4.dp),
                    )
                }
            }
            if (autresLiens.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                autresLiens.take(3).forEach { l ->
                    TextButton(onClick = { if (l.type == "web") runCatching { navigateur.openUri(l.id) } else versAgenda() }) {
                        Text(l.titre ?: if (l.type == "web") "Ouvrir" else "Agenda", maxLines = 1)
                    }
                }
            }
            TextButton(onClick = ajouterTache, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("+ Ajouter une tâche à ce dossier") }
        }
    }
}

@Composable
private fun SousTitre(texte: String) {
    Text(texte, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
}

/** Une petite tâche qu'on glisse : vers la droite = faite, vers la gauche = reportée à demain. */
@Composable
private fun PetiteTache(
    t: TacheVue,
    surligne: Boolean,
    cocher: () -> Unit,
    demain: () -> Unit,
    reporter: () -> Unit,
    ignorer: () -> Unit,
    noter: () -> Unit,
    annuler: () -> Unit,
) {
    Balayable(cocher, demain, enabled = !t.terminee) {
        CarteTache(t, cocher, reporter, ignorer, noter, annuler, surligne = surligne)
    }
}

/** Glisser vers la droite = fait, vers la gauche = demain. Partagé avec la page Aujourd'hui. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Balayable(cocher: () -> Unit, demain: () -> Unit, enabled: Boolean = true, contenu: @Composable () -> Unit) {
    val etat = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            when (v) {
                SwipeToDismissBoxValue.StartToEnd -> cocher()
                SwipeToDismissBoxValue.EndToStart -> demain()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false // la ligne revient en place ; la vue se met à jour avec le nouvel état
        },
        positionalThreshold = { it * 0.35f },
    )
    SwipeToDismissBox(
        state = etat,
        enableDismissFromStartToEnd = enabled,
        enableDismissFromEndToStart = enabled,
        backgroundContent = {
            val versDroite = etat.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val versGauche = etat.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Row(
                Modifier.fillMaxSize().background(
                    when {
                        versDroite -> Sens.fondPositif
                        versGauche -> Sens.fondAttention
                        else -> Color.Transparent
                    },
                    MaterialTheme.shapes.large,
                ).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (versGauche) Arrangement.End else Arrangement.Start,
            ) {
                if (versDroite) { Icon(Icons.Outlined.Done, null, tint = Sens.positif); Spacer(Modifier.width(8.dp)); Text("Fait", color = Sens.positif) }
                if (versGauche) { Text("Demain", color = Sens.attention); Spacer(Modifier.width(8.dp)); Icon(Icons.Outlined.Schedule, null, tint = Sens.attention) }
            }
        },
    ) { contenu() }
}

@Composable
private fun CarteTache(
    t: TacheVue,
    cocher: () -> Unit,
    reporter: () -> Unit,
    ignorer: () -> Unit,
    noter: () -> Unit,
    annuler: () -> Unit,
    surligne: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    val restants = joursRestants(t.echeanceEffective)
    val retard = !t.terminee && restants != null && restants < 0
    val proche = !t.terminee && restants != null && restants in 0..3
    Carte(Modifier.fillMaxWidth(), couleur = when {
        t.terminee -> MaterialTheme.colorScheme.surfaceContainer
        surligne -> MaterialTheme.colorScheme.secondaryContainer
        else -> Color.Unspecified
    }) {
        Row(Modifier.padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = t.terminee, onCheckedChange = { cocher() })
            Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    t.tache.titre,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (t.terminee) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    textDecoration = if (t.terminee) TextDecoration.LineThrough else null,
                )
                t.tache.action?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (!t.terminee && (t.echeanceEffective != null || t.tache.priorite == "haute")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        t.echeanceEffective?.let { e ->
                            val reporte = t.etat?.statut == "reporte"
                            val texte = when {
                                retard -> "En retard · " + jourLisible(e)
                                reporte -> "Reportée au " + jourLisible(e)
                                else -> "Avant " + jourLisible(e)
                            }
                            when {
                                retard -> Pilule(texte, couleur = Sens.urgent, fond = Sens.fondUrgent)
                                proche -> Pilule(texte, couleur = Sens.attention, fond = Sens.fondAttention)
                                else -> Pilule(
                                    texte,
                                    couleur = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fond = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            }
                        }
                        if (t.tache.priorite == "haute" && !retard) Pilule("Prioritaire", couleur = Sens.urgent, fond = Sens.fondUrgent)
                    }
                }
                t.tache.source?.let { s ->
                    Text(
                        listOfNotNull(AppViewModel.nomBoite(t.boite), s.expediteur, s.objet, jourLisible(s.date).ifBlank { null })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                t.etat?.note?.let {
                    Text("Ta note : $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Actions", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (t.terminee) {
                        DropdownMenuItem(text = { Text("Remettre à faire") }, onClick = { menu = false; annuler() })
                    } else {
                        DropdownMenuItem(text = { Text("Reporter à une date…") }, onClick = { menu = false; reporter() })
                        DropdownMenuItem(text = { Text("Note pour Claude…") }, onClick = { menu = false; noter() })
                        DropdownMenuItem(text = { Text("Ignorer") }, onClick = { menu = false; ignorer() })
                        if (t.etat != null) {
                            DropdownMenuItem(text = { Text("Annuler mes changements") }, onClick = { menu = false; annuler() })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueReport(fermer: () -> Unit, valider: (String) -> Unit) {
    val etat = rememberDatePickerState()
    DatePickerDialog(
        onDismissRequest = fermer,
        confirmButton = {
            TextButton(
                enabled = etat.selectedDateMillis != null,
                onClick = {
                    etat.selectedDateMillis?.let { ms ->
                        valider(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
                    }
                },
            ) { Text("Reporter") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    ) {
        DatePicker(state = etat)
    }
}

@Composable
private fun DialogueNote(initiale: String, fermer: () -> Unit, valider: (String) -> Unit) {
    var texte by rememberSaveable { mutableStateOf(initiale) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Note pour Claude") },
        text = {
            OutlinedTextField(
                value = texte,
                onValueChange = { texte = it },
                placeholder = { Text("Ex. : déjà payé par virement le 25/11") },
                minLines = 3,
            )
        },
        confirmButton = { TextButton(onClick = { valider(texte.trim()) }, enabled = texte.isNotBlank()) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

/** Le bouton « + » : petite tâche ou dossier à suivre (ou une tâche dans un dossier donné). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueAjout(
    dossier: CarteClaude?,
    coupleActif: Boolean,
    communParDefaut: Boolean,
    fermer: () -> Unit,
    tache: (titre: String, echeance: String?, commun: Boolean) -> Unit,
    dossierNouveau: (titre: String, texte: String?, commun: Boolean) -> Unit,
) {
    var genre by rememberSaveable { mutableStateOf(0) } // 0 = petite tâche, 1 = dossier
    var titre by rememberSaveable { mutableStateOf("") }
    var texte by rememberSaveable { mutableStateOf("") }
    var jour by rememberSaveable { mutableStateOf<String?>(null) }
    var commun by rememberSaveable { mutableStateOf(communParDefaut) }
    var choisirDate by remember { mutableStateOf(false) }
    val aujourdhui = LocalDate.now().toString()
    val demain = LocalDate.now().plusDays(1).toString()
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(dossier?.let { "Tâche dans « ${it.titre} »" } ?: "Ajouter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (dossier == null) OngletsPilules(listOf("Petite tâche", "Dossier à suivre"), genre) { genre = it }
                OutlinedTextField(
                    value = titre,
                    onValueChange = { titre = it.take(80) },
                    label = { Text(if (genre == 0 || dossier != null) "Ce qu'il faut faire" else "Nom du dossier") },
                    placeholder = { Text(if (genre == 0 || dossier != null) "Ex. : appeler le garage" else "Ex. : changement de mutuelle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (genre == 0 || dossier != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = jour == null, onClick = { jour = null }, label = { Text("Sans date") })
                        FilterChip(selected = jour == aujourdhui, onClick = { jour = aujourdhui }, label = { Text("Aujourd'hui") })
                        FilterChip(selected = jour == demain, onClick = { jour = demain }, label = { Text("Demain") })
                    }
                    TextButton(onClick = { choisirDate = true }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text(jour?.takeIf { it != aujourdhui && it != demain }?.let { "Pour le " + jourLisible(it) } ?: "Choisir une date…")
                    }
                } else {
                    OutlinedTextField(
                        value = texte,
                        onValueChange = { texte = it.take(400) },
                        label = { Text("Où ça en est (facultatif)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Claude pourra y ajouter des tâches, les mails attendus et les documents.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (coupleActif && dossier == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("👫 Pour nous deux", Modifier.weight(1f))
                        Switch(checked = commun, onCheckedChange = { commun = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = titre.isNotBlank(), onClick = {
                if (genre == 0 || dossier != null) tache(titre.trim(), jour, commun) else dossierNouveau(titre.trim(), texte.trim().ifBlank { null }, commun)
            }) { Text("Ajouter") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
    if (choisirDate) {
        val etat = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { choisirDate = false },
            confirmButton = {
                TextButton(enabled = etat.selectedDateMillis != null, onClick = {
                    etat.selectedDateMillis?.let { jour = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                    choisirDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { choisirDate = false }) { Text("Annuler") } },
        ) { DatePicker(state = etat) }
    }
}
