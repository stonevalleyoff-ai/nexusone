package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import android.content.Context
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.data.BlocPlanning
import fr.rbb.tableaudebord.data.ExceptionPlanning
import fr.rbb.tableaudebord.data.FichierPlanningClaude
import fr.rbb.tableaudebord.data.JourType
import fr.rbb.tableaudebord.data.Plage
import fr.rbb.tableaudebord.data.Semainier
import fr.rbb.tableaudebord.data.ReglagesPlanning
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.model.Echeance
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.OngletsPilules
import fr.rbb.tableaudebord.ui.ouvrirAgenda
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val PREFS_AGENDA = "tdb_agenda"
private const val HEURE_DEFAUT = 64f
private const val HEURE_MIN = 40f
private const val HEURE_MAX = 160f
private val MARGE = 40.dp
private val COLONNE_SEMAINE = 104.dp
private val BLOC_MIN = 24.dp
private val fmtJour = DateTimeFormatter.ofPattern("EEE", Locale.FRANCE)
private val fmtLong = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)
private val fmtMois = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)
private val fmtHeure = DateTimeFormatter.ofPattern("HH:mm")

/** Ce qui n'a pas d'heure : journées entières, exceptions, tâches à échéance. */
private data class Bandeau(val texte: String, val couleur: Int, val ev: EvenementAgenda? = null, val jourIso: String? = null)

data class ActionsPlanning(
    val voirSemaine: (LocalDate) -> Unit,
    val enregistrer: (EvenementAgenda?, String, LocalDateTime, LocalDateTime, String?) -> Unit,
    val supprimer: (EvenementAgenda) -> Unit,
    val changerReglages: (ReglagesPlanning) -> Unit,
    val messageLu: () -> Unit,
)

/**
 * Onglet Agenda : planning heure par heure (semaine, 3 jours ou jour), tiré de Google Agenda.
 * Claude y place rendez-vous, tâches et démarches ; ce que tu crées, déplaces ou supprimes ici, il n'y touche plus.
 */
@Composable
fun EcranAgenda(
    evenements: List<EvenementAgenda>?,
    echeancesClaude: List<Echeance>,
    taches: List<TacheVue>,
    reglages: ReglagesPlanning,
    claude: FichierPlanningClaude,
    touches: Set<String>,
    ecriture: Boolean,
    message: String?,
    actions: ActionsPlanning,
) {
    val contexte = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val prefs = remember { contexte.getSharedPreferences(PREFS_AGENDA, Context.MODE_PRIVATE) }
    // 0 semaine, 1 trois jours, 2 jour ; 3 jours par défaut, la vue choisie est gardée.
    var vue by rememberSaveable { mutableStateOf(prefs.getInt("vue", 1).coerceIn(0, 2)) }
    var debutIso by rememberSaveable { mutableStateOf((if (vue == 0) LocalDate.now().with(DayOfWeek.MONDAY) else LocalDate.now()).toString()) }
    val nbJours = when (vue) { 0 -> 7; 1 -> 3; else -> 1 }
    val debut = LocalDate.parse(debutIso)
    val jours = (0 until nbJours).map { debut.plusDays(it.toLong()) }
    LaunchedEffect(debutIso) { actions.voirSemaine(debut.with(DayOfWeek.MONDAY)) }

    var ouvert by remember { mutableStateOf<BlocPlanning?>(null) }
    var journeeOuverte by remember { mutableStateOf<EvenementAgenda?>(null) }
    var edition by remember { mutableStateOf<Edition?>(null) }
    var horaires by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); actions.messageLu() } }

    val places = remember(claude) { claude.evenements.map { it.id }.toSet() }
    val blocs = remember(evenements, places, touches) { Semainier.blocs(evenements.orEmpty(), places, touches, zone) }
    val conflits = remember(blocs) { Semainier.conflits(blocs) }
    val enConflit: Map<String, String> = remember(conflits, claude) {
        val m = mutableMapOf<String, String>()
        conflits.forEach { c -> m[c.a.id] = c.texte; m[c.b.id] = c.texte }
        claude.conflits.forEach { c -> c.ids.forEach { m[it] = c.texte } }
        m
    }
    val bandeaux: Map<LocalDate, List<Bandeau>> = remember(evenements, places, jours, reglages, taches, echeancesClaude) {
        val m = jours.associateWith { mutableListOf<Bandeau>() }
        jours.forEach { j ->
            Semainier.travail(reglages, j).exception?.let { e -> m[j]!! += Bandeau(Semainier.emoji(e.type) + " " + (e.lieu ?: Semainier.nomType(e.type)), 1) }
        }
        Semainier.journees(evenements.orEmpty(), places).forEach { je ->
            je.jours.forEach { j -> m[j]?.add(Bandeau((if (je.ev.commun) "👫 " else "") + je.titre, if (je.ev.commun) 1 else if (je.deClaude) 2 else 0, ev = je.ev)) }
        }
        taches.filterNot { it.terminee }.forEach { t ->
            val j = t.echeanceEffective?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return@forEach
            m[j]?.add(Bandeau("✓ " + t.tache.titre, 3, jourIso = j.toString()))
        }
        if (evenements == null) echeancesClaude.forEach { e ->
            val j = e.jour?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return@forEach
            m[j]?.add(Bandeau("⏰ " + e.titre.removePrefix("⏰").trim(), 2, jourIso = j.toString()))
        }
        m
    }

    ouvert?.let { b ->
        FicheEvenement(
            b.ev, b.deClaude, b.parMoi, enConflit[b.id], ecriture,
            fermer = { ouvert = null },
            modifier = { edition = Edition(b.ev, b.titre, b.debutReel, b.finReelle, b.lieu); ouvert = null },
            supprimer = { actions.supprimer(b.ev); ouvert = null },
            ouvrir = { ouvrirAgenda(contexte, b.jour.toString(), b.ev.htmlLink) },
        )
    }
    journeeOuverte?.let { ev ->
        FicheEvenement(
            ev, Semainier.estDeClaude(ev, places), ev.id in touches, enConflit[ev.id], ecriture,
            fermer = { journeeOuverte = null }, modifier = null,
            supprimer = { actions.supprimer(ev); journeeOuverte = null },
            ouvrir = { ouvrirAgenda(contexte, ev.start?.date, ev.htmlLink) },
        )
    }
    edition?.let { e -> DialogueEvenement(e, fermer = { edition = null }, valider = { t, d, f, l -> actions.enregistrer(e.ev, t, d, f, l); edition = null }) }
    if (horaires) DialogueHoraires(reglages, fermer = { horaires = false }, valider = { actions.changerReglages(it); horaires = false })

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            OngletsPilules(listOf("Semaine", "3 jours", "Jour"), choisi = vue) { v ->
                vue = v
                prefs.edit().putInt("vue", v).apply()
                debutIso = when {
                    v == 0 -> debut.with(DayOfWeek.MONDAY)
                    LocalDate.now() in jours -> LocalDate.now()
                    else -> debut
                }.toString()
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { debutIso = debut.minusDays(nbJours.toLong()).toString() }) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Avant")
                }
                Text(
                    if (nbJours == 1) fmtLong.format(debut).replaceFirstChar { it.uppercase() }
                    else fmtMois.format(debut) + " – " + fmtMois.format(jours.last()),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { debutIso = (if (vue == 0) LocalDate.now().with(DayOfWeek.MONDAY) else LocalDate.now()).toString() }) { Text("Aujourd'hui") }
                IconButton(onClick = { horaires = true }) { Icon(Icons.Outlined.Schedule, contentDescription = "Mes horaires") }
                IconButton(onClick = { debutIso = debut.plusDays(nbJours.toLong()).toString() }) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Après")
                }
            }
            if (ecriture) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (evenements == null) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    CarteVide("Agenda hors ligne : touche Actualiser. En attendant, seules les échéances repérées par Claude sont affichées.")
                }
            }
            GrillePlanning(
                jours = jours,
                blocs = blocs,
                bandeaux = bandeaux,
                reglages = reglages,
                enConflit = enConflit.keys,
                ouvrirBloc = { ouvert = it },
                ouvrirBandeau = { b -> b.ev?.let { journeeOuverte = it } ?: b.jourIso?.let { ouvrirAgenda(contexte, it) } },
                creer = { j, t -> edition = Edition(null, "", j.atTime(t), j.atTime(t).plusHours(1), null) },
                ouvrirJour = { j -> vue = 2; debutIso = j.toString() },
                precedent = { debutIso = debut.minusDays(nbJours.toLong()).toString() },
                suivant = { debutIso = debut.plusDays(nbJours.toLong()).toString() },
            )
        }
        FloatingActionButton(
            onClick = {
                val maintenant = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS).plusHours(1)
                val j = if (maintenant.toLocalDate() in jours) maintenant else debut.atTime(9, 0)
                edition = Edition(null, "", j, j.plusHours(1), null)
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Filled.Add, contentDescription = "Ajouter au planning") }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
}

private data class Edition(val ev: EvenementAgenda?, val titre: String, val debut: LocalDateTime, val fin: LocalDateTime, val lieu: String?)

@Composable
private fun GrillePlanning(
    jours: List<LocalDate>,
    blocs: List<BlocPlanning>,
    bandeaux: Map<LocalDate, List<Bandeau>>,
    reglages: ReglagesPlanning,
    enConflit: Set<String>,
    ouvrirBloc: (BlocPlanning) -> Unit,
    ouvrirBandeau: (Bandeau) -> Unit,
    creer: (LocalDate, LocalTime) -> Unit,
    ouvrirJour: (LocalDate) -> Unit,
    precedent: () -> Unit,
    suivant: () -> Unit,
) {
    val contexte = LocalContext.current
    val prefs = remember { contexte.getSharedPreferences(PREFS_AGENDA, Context.MODE_PRIVATE) }
    // Hauteur d'une heure : réglable en pinçant la grille, gardée d'une fois sur l'autre.
    var hauteur by remember { mutableFloatStateOf(prefs.getFloat("heure_dp", HEURE_DEFAUT).coerceIn(HEURE_MIN, HEURE_MAX)) }
    val heure = hauteur.dp
    val densite = LocalDensity.current
    val auj = LocalDate.now()
    val semaine = jours.size == 7
    val visibles = blocs.filter { it.jour in jours }
    // Heures affichées : la journée réglée, élargie aux événements qui en sortent.
    val hDebut = minOf(Semainier.heure(reglages.journeeDebut)?.hour ?: 7, visibles.minOfOrNull { it.debut.hour } ?: 23)
    val hFin = maxOf(Semainier.heure(reglages.journeeFin)?.hour ?: 22, visibles.maxOfOrNull { if (it.fin == LocalTime.MAX) 24 else it.fin.hour + (if (it.fin.minute > 0) 1 else 0) } ?: 0).coerceAtMost(24)
    val couleurs = MaterialTheme.colorScheme
    val travailFond = couleurs.secondaryContainer.copy(alpha = 0.35f)
    val ligneHeure = couleurs.outlineVariant
    val ligneDemi = couleurs.outlineVariant.copy(alpha = 0.35f)
    val maxBandeaux = when (jours.size) { 7 -> 2; 1 -> 8; else -> 3 }
    val precedentActuel by rememberUpdatedState(precedent)
    val suivantActuel by rememberUpdatedState(suivant)

    var maintenant by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); maintenant = LocalTime.now() } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val dispo = maxWidth - MARGE
        // En semaine, des colonnes lisibles quitte à faire défiler de côté ; sinon, toute la largeur.
        val col = if (semaine) maxOf(dispo / 7, COLONNE_SEMAINE) else dispo / jours.size
        val defilH = rememberScrollState()
        val defilV = rememberScrollState()
        // À l'ouverture : vers l'heure qu'il est (ou le début de la journée), et vers aujourd'hui en semaine.
        LaunchedEffect(jours.first(), jours.size) {
            val h = if (auj in jours) (LocalTime.now().hour - 1).coerceAtLeast(hDebut) else hDebut
            snapshotFlow { defilV.maxValue }.first { it in 1 until Int.MAX_VALUE }
            defilV.scrollTo(with(densite) { (heure * (h - hDebut)).roundToPx() })
        }
        LaunchedEffect(jours.first(), jours.size, col) {
            if (!semaine || auj !in jours) { defilH.scrollTo(0); return@LaunchedEffect }
            snapshotFlow { defilH.maxValue }.first { it in 1 until Int.MAX_VALUE }
            defilH.scrollTo(with(densite) { (col * jours.indexOf(auj)).roundToPx() })
        }

        Column(Modifier.fillMaxSize()) {
            // En-tête : jour, date, journées entières.
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(MARGE))
                Row(Modifier.weight(1f).horizontalScroll(defilH, enabled = semaine)) {
                    jours.forEach { j ->
                        val estAuj = j == auj
                        Column(
                            Modifier.width(col).padding(horizontal = 2.dp)
                                .then(if (jours.size > 1) Modifier.clip(RoundedCornerShape(8.dp)).clickable { ouvrirJour(j) } else Modifier)
                                .padding(bottom = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                fmtJour.format(j).replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (estAuj) couleurs.primary else couleurs.onSurfaceVariant,
                            )
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(if (estAuj) couleurs.primary else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    j.dayOfMonth.toString(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (estAuj) FontWeight.Bold else FontWeight.Medium,
                                    color = if (estAuj) couleurs.onPrimary else couleurs.onSurface,
                                )
                            }
                            val bs = bandeaux[j].orEmpty()
                            bs.take(maxBandeaux).forEach { b ->
                                val fond = when (b.couleur) { 1 -> couleurs.tertiaryContainer; 2 -> couleurs.secondaryContainer; 3 -> couleurs.surfaceContainerHighest; else -> couleurs.primaryContainer }
                                Text(
                                    b.texte,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp).clip(RoundedCornerShape(6.dp)).background(fond)
                                        .clickable { ouvrirBandeau(b) }.padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            }
                            if (bs.size > maxBandeaux) {
                                Text(
                                    "+${bs.size - maxBandeaux} autre" + (if (bs.size - maxBandeaux > 1) "s" else ""),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = couleurs.primary,
                                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp))
                                        .clickable { ouvrirJour(j) }.padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider()

            Box(
                Modifier.weight(1f).fillMaxWidth()
                    // Pincer pour agrandir ou réduire les heures.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var change = false
                            do {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (ev.changes.count { it.pressed } >= 2) {
                                    val z = ev.calculateZoom()
                                    if (z != 1f) {
                                        hauteur = (hauteur * z).coerceIn(HEURE_MIN, HEURE_MAX)
                                        change = true
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (change) prefs.edit().putFloat("heure_dp", hauteur).apply()
                        }
                    }
                    // Glisser de côté pour passer à la période d'avant ou d'après (la semaine défile, elle).
                    .then(
                        if (semaine) Modifier else Modifier.pointerInput(Unit) {
                            var dx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dx = 0f },
                                onDragEnd = {
                                    val seuil = 72.dp.toPx()
                                    if (dx > seuil) precedentActuel() else if (dx < -seuil) suivantActuel()
                                },
                            ) { c, d -> c.consume(); dx += d }
                        },
                    ),
            ) {
                Row(Modifier.fillMaxSize().verticalScroll(defilV).padding(bottom = 88.dp)) {
                    Column(Modifier.width(MARGE)) {
                        (hDebut until hFin).forEach { h ->
                            Box(Modifier.height(heure).fillMaxWidth()) {
                                Text(
                                    "$h h",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = couleurs.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 6.dp, top = 2.dp),
                                )
                            }
                        }
                    }
                    Row(Modifier.weight(1f).horizontalScroll(defilH, enabled = semaine)) {
                        jours.forEach { j ->
                            fun y(t: LocalTime): Dp = heure * ((t.toSecondOfDay() / 3600f) - hDebut).coerceAtLeast(0f)
                            Box(
                                Modifier.width(col).height(heure * (hFin - hDebut))
                                    .background(if (j == auj) couleurs.primary.copy(alpha = 0.04f) else Color.Transparent)
                                    .drawBehind {
                                        val pas = heure.toPx()
                                        drawLine(ligneHeure, Offset(0f, 0f), Offset(0f, size.height), 1f)
                                        for (i in 0 until (hFin - hDebut)) {
                                            drawLine(ligneHeure, Offset(0f, i * pas), Offset(size.width, i * pas), 1f)
                                            drawLine(ligneDemi, Offset(0f, i * pas + pas / 2), Offset(size.width, i * pas + pas / 2), 1f)
                                        }
                                    }
                                    // Toucher un créneau vide crée un événement à la demi-heure touchée.
                                    .pointerInput(j, hDebut, hauteur) {
                                        detectTapGestures { pos ->
                                            val minutes = (hDebut * 60 + (pos.y / heure.toPx() * 60).toInt()) / 30 * 30
                                            creer(j, LocalTime.of((minutes / 60).coerceIn(0, 23), minutes % 60))
                                        }
                                    },
                            ) {
                                // Heures de travail (semaine type ou exception).
                                Semainier.travail(reglages, j).plages.forEach { (d, f) ->
                                    Box(Modifier.offset(y = y(d)).fillMaxWidth().height(y(f) - y(d)).background(travailFond))
                                }
                                Semainier.disposer(visibles.filter { it.jour == j }).forEach { p ->
                                    val b = p.bloc
                                    val haut = y(b.debut)
                                    val fin = if (b.fin == LocalTime.MAX) heure * (hFin - hDebut) else y(b.fin)
                                    val h = (fin - haut).coerceAtLeast(BLOC_MIN)
                                    // Créneaux qui se chevauchent : décalés en cascade plutôt que coupés en bandes étroites.
                                    val w = if (p.colonnes == 1) col else maxOf(col / p.colonnes, col * 0.7f)
                                    val x = if (p.colonnes == 1) 0.dp else (col - w) * (p.colonne.toFloat() / (p.colonnes - 1))
                                    val conflit = b.id in enConflit
                                    val claude = b.deClaude && !b.parMoi
                                    val couple = b.ev.commun
                                    val fond = when { couple -> couleurs.tertiaryContainer; claude -> couleurs.secondaryContainer; else -> couleurs.primaryContainer }
                                    val texte = when { couple -> couleurs.onTertiaryContainer; claude -> couleurs.onSecondaryContainer; else -> couleurs.onPrimaryContainer }
                                    val accent = when { conflit -> couleurs.error; couple -> couleurs.tertiary; claude -> couleurs.secondary; else -> couleurs.primary }
                                    val forme = RoundedCornerShape(6.dp)
                                    val titre = (if (conflit && w >= 96.dp) "⚠ " else "") + (if (couple) "👫 " else if (claude) "✦ " else "") + b.titre
                                    val horaire = fmtHeure.format(b.debutReel) + "–" + fmtHeure.format(b.finReelle)
                                    Row(
                                        Modifier.offset(x = x, y = haut).width(w).height(h).padding(horizontal = 1.5.dp, vertical = 1.dp)
                                            .clip(forme).background(fond)
                                            .border(if (conflit) 2.dp else 1.dp, if (conflit) couleurs.error else couleurs.surface, forme)
                                            .clickable { ouvrirBloc(b) },
                                    ) {
                                        Box(Modifier.width(4.dp).fillMaxHeight().background(accent))
                                        val etroit = w < 90.dp
                                        val taille = if (etroit) 12.sp else 13.sp
                                        Column(Modifier.padding(horizontal = if (etroit) 3.dp else 5.dp, vertical = 2.dp)) {
                                            if (h < 44.dp) {
                                                // Créneau court : le titre, puis l'heure s'il reste de la place.
                                                Text(
                                                    titre + (if (w >= 96.dp) "  " + fmtHeure.format(b.debutReel) else ""),
                                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = taille, lineHeight = 16.sp),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = texte,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            } else {
                                                val lignes = (((h - 4.dp) / 16.dp).toInt() - 1).coerceIn(1, 4)
                                                Text(
                                                    titre,
                                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = taille, lineHeight = 16.sp),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = texte,
                                                    maxLines = lignes,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    horaire + (b.lieu?.let { " · $it" } ?: ""),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                                                    color = texte.copy(alpha = 0.8f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (j == auj && maintenant.hour in hDebut until hFin) {
                                    Box(Modifier.offset(y = y(maintenant) - 1.dp).fillMaxWidth().height(2.dp).background(couleurs.error))
                                    Box(Modifier.offset(x = (-4).dp, y = y(maintenant) - 5.dp).size(10.dp).clip(CircleShape).background(couleurs.error))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FicheEvenement(
    ev: EvenementAgenda,
    deClaude: Boolean,
    parMoi: Boolean,
    conflit: String?,
    ecriture: Boolean,
    fermer: () -> Unit,
    modifier: (() -> Unit)?,
    supprimer: () -> Unit,
    ouvrir: () -> Unit,
) {
    val commun = ev.commun
    var confirmer by remember { mutableStateOf(false) }
    if (confirmer) {
        AlertDialog(
            onDismissRequest = { confirmer = false },
            title = { Text("Supprimer « ${ev.summary ?: "sans titre"} » ?") },
            text = { Text("Il disparaît aussi de Google Agenda" + (if (deClaude) ", et Claude ne le replacera pas." else ".")) },
            confirmButton = { TextButton(onClick = { confirmer = false; supprimer() }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { confirmer = false }) { Text("Annuler") } },
        )
    }
    ModalBottomSheet(onDismissRequest = fermer) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ev.summary ?: "(sans titre)", style = MaterialTheme.typography.titleLarge)
            val zone = ZoneId.systemDefault()
            val quand = ev.start?.dateHeure?.let { d ->
                val a = java.time.OffsetDateTime.parse(d).atZoneSameInstant(zone)
                val b = ev.end?.dateHeure?.let { java.time.OffsetDateTime.parse(it).atZoneSameInstant(zone) }
                fmtLong.format(a).replaceFirstChar { it.uppercase() } + ", " + fmtHeure.format(a) + (b?.let { " – " + fmtHeure.format(it) } ?: "")
            } ?: ev.start?.date?.let { runCatching { fmtLong.format(LocalDate.parse(it)).replaceFirstChar { c -> c.uppercase() } + " · journée" }.getOrNull() }
            quand?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            ev.location?.let { Text("📍 $it", style = MaterialTheme.typography.bodyMedium) }
            Semainier.descriptionPropre(ev)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis) }
            Text(
                when {
                    commun -> "👫 Agenda du couple : à modifier dans Google Agenda."
                    parMoi -> "Modifié par toi : Claude n'y touche plus."
                    deClaude -> "✦ Placé par Claude. Si tu le modifies ou le supprimes, il n'y touchera plus."
                    else -> "Dans ton agenda : Claude n'y touche pas."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            conflit?.let { Text("⚠️ $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!commun) {
                    modifier?.let { OutlinedButton(onClick = it, enabled = !ecriture) { Text("Modifier") } }
                    OutlinedButton(onClick = { confirmer = true }, enabled = !ecriture) { Text("Supprimer") }
                }
                TextButton(onClick = ouvrir) { Text("Google Agenda") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DialogueEvenement(e: Edition, fermer: () -> Unit, valider: (String, LocalDateTime, LocalDateTime, String?) -> Unit) {
    var titre by remember { mutableStateOf(e.titre) }
    var jour by remember { mutableStateOf(e.debut.toLocalDate()) }
    var debut by remember { mutableStateOf(fmtHeure.format(e.debut)) }
    var fin by remember { mutableStateOf(fmtHeure.format(e.fin)) }
    var lieu by remember { mutableStateOf(e.lieu.orEmpty()) }
    var erreur by remember { mutableStateOf<String?>(null) }
    var choixJour by remember { mutableStateOf(false) }
    if (choixJour) {
        val etat = rememberDatePickerState(initialSelectedDateMillis = jour.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { choixJour = false },
            confirmButton = {
                TextButton(onClick = {
                    etat.selectedDateMillis?.let { jour = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    choixJour = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { choixJour = false }) { Text("Annuler") } },
        ) { DatePicker(state = etat) }
    }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(if (e.ev == null) "Ajouter au planning" else "Modifier") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(titre, { titre = it; erreur = null }, label = { Text("Titre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { choixJour = true }, modifier = Modifier.fillMaxWidth()) { Text(fmtLong.format(jour).replaceFirstChar { it.uppercase() }) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(debut, { debut = it; erreur = null }, label = { Text("Début") }, singleLine = true, placeholder = { Text("09:00") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(fin, { fin = it; erreur = null }, label = { Text("Fin") }, singleLine = true, placeholder = { Text("10:00") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(lieu, { lieu = it }, label = { Text("Lieu (facultatif)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val d = heureSaisie(debut)
                val f = heureSaisie(fin)
                erreur = when {
                    titre.isBlank() -> "Donne un titre."
                    d == null || f == null -> "Heure illisible (ex. 09:30)."
                    !f.isAfter(d) && f != LocalTime.MIDNIGHT -> "La fin doit être après le début."
                    else -> null
                }
                if (erreur == null) {
                    val fin2 = if (f == LocalTime.MIDNIGHT) jour.plusDays(1).atStartOfDay() else jour.atTime(f)
                    valider(titre, jour.atTime(d), fin2, lieu)
                }
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

/** « 9 », « 9h », « 9h30 », « 09:30 », « 930 » → heure. */
internal fun heureSaisie(s: String): LocalTime? {
    val t = s.trim().lowercase().replace('h', ':').replace('.', ':').trimEnd(':')
    val (h, m) = when {
        ':' in t -> t.substringBefore(':') to t.substringAfter(':').ifEmpty { "0" }
        t.length <= 2 -> t to "0"
        t.length in 3..4 -> t.dropLast(2) to t.takeLast(2)
        else -> return null
    }
    val hh = h.toIntOrNull() ?: return null
    val mm = m.toIntOrNull() ?: return null
    if (hh == 24 && mm == 0) return LocalTime.MIDNIGHT
    return if (hh in 0..23 && mm in 0..59) LocalTime.of(hh, mm) else null
}

/** Semaine type (horaires de chaque jour) et exceptions : télétravail, déplacement, congé, horaires changés. */
@Composable
private fun DialogueHoraires(r: ReglagesPlanning, fermer: () -> Unit, valider: (ReglagesPlanning) -> Unit) {
    // Un champ texte par jour : « 08:30-12:00 13:30-17:30 », vide = pas travaillé.
    val textes = remember {
        (1..7).associateWith { j -> r.semaineType.firstOrNull { it.jour == j }?.plages?.joinToString(" ") { it.debut + "-" + it.fin }.orEmpty() }
            .toMutableMap().let { m -> androidx.compose.runtime.mutableStateMapOf<Int, String>().apply { putAll(m) } }
    }
    val tele = remember { androidx.compose.runtime.mutableStateMapOf<Int, Boolean>().apply { (1..7).forEach { j -> put(j, r.semaineType.firstOrNull { it.jour == j }?.lieu == "teletravail") } } }
    var exceptions by remember { mutableStateOf(r.exceptions) }
    var claudePlace by remember { mutableStateOf(r.claudePlace) }
    var notifier by remember { mutableStateOf(r.notifierConflits) }
    var journee by remember { mutableStateOf(r.journeeDebut + "-" + r.journeeFin) }
    var ajoutException by remember { mutableStateOf(false) }
    var erreur by remember { mutableStateOf<String?>(null) }
    if (ajoutException) DialogueException(fermer = { ajoutException = false }, valider = { exceptions = (exceptions + it).sortedBy { e -> e.du }; ajoutException = false })

    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Mes horaires") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Semaine type, par ex. « 08:30-12:00 13:30-17:30 » (vide = pas travaillé). Claude place tes tâches en dehors, " +
                        "et parfois une petite chose dans la journée. Tu peux aussi lui dire « jeudi je suis en télétravail ».",
                    style = MaterialTheme.typography.bodySmall,
                )
                (1..7).forEach { j ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Semainier.nomJour(j).take(3), modifier = Modifier.width(40.dp), style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(textes[j].orEmpty(), { textes[j] = it; erreur = null }, singleLine = true, modifier = Modifier.weight(1f),
                            textStyle = MaterialTheme.typography.bodySmall)
                        Checkbox(checked = tele[j] == true, onCheckedChange = { tele[j] = it })
                        Text("🏠", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedTextField(journee, { journee = it; erreur = null }, label = { Text("Journée affichée et vie perso") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Exceptions", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                exceptions.forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Semainier.emoji(e.type) + " " + Semainier.nomType(e.type) + (e.lieu?.let { " · $it" } ?: "") + " · " + e.du + (e.au?.let { " → $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { exceptions = exceptions - e }) { Text("Retirer") }
                    }
                }
                OutlinedButton(onClick = { ajoutException = true }, modifier = Modifier.fillMaxWidth()) { Text("Ajouter une exception") }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { claudePlace = !claudePlace }) {
                    Checkbox(checked = claudePlace, onCheckedChange = { claudePlace = it })
                    Text("Claude place lui-même tâches et rappels", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { notifier = !notifier }) {
                    Checkbox(checked = notifier, onCheckedChange = { notifier = it })
                    Text("Me notifier des conflits", style = MaterialTheme.typography.bodyMedium)
                }
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val semaine = mutableListOf<JourType>()
                var faute: String? = null
                (1..7).forEach { j ->
                    val ps = lirePlages(textes[j].orEmpty())
                    if (ps == null) faute = "Horaires du " + Semainier.nomJour(j) + " illisibles (ex. 08:30-12:00 13:30-17:30)."
                    else if (ps.isNotEmpty()) semaine += JourType(j, ps, if (tele[j] == true) "teletravail" else "bureau")
                }
                val jr = lirePlages(journee)?.singleOrNull()
                if (jr == null) faute = faute ?: "Journée : une plage, ex. 07:00-22:00."
                erreur = faute
                if (faute == null) valider(r.copy(semaineType = semaine, exceptions = exceptions, claudePlace = claudePlace, notifierConflits = notifier, journeeDebut = jr!!.debut, journeeFin = jr.fin))
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

/** « 08:30-12:00 13:30-17:30 » → plages ; null si illisible. */
internal fun lirePlages(s: String): List<Plage>? = s.split(Regex("[ ,;]+")).filter { it.isNotBlank() }.map { p ->
    val morceaux = p.split('-', '–')
    if (morceaux.size != 2) return null
    val d = heureSaisie(morceaux[0]) ?: return null
    val f = heureSaisie(morceaux[1]) ?: return null
    if (!f.isAfter(d)) return null
    Plage(d.toString(), f.toString())
}

@Composable
private fun DialogueException(fermer: () -> Unit, valider: (ExceptionPlanning) -> Unit) {
    var type by remember { mutableStateOf("teletravail") }
    var du by remember { mutableStateOf(LocalDate.now().plusDays(1).toString()) }
    var au by remember { mutableStateOf("") }
    var lieu by remember { mutableStateOf("") }
    var horaires by remember { mutableStateOf("") }
    var erreur by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Exception") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Semainier.TYPES.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { type = t }) {
                        androidx.compose.material3.RadioButton(selected = type == t, onClick = { type = t })
                        Text(Semainier.emoji(t) + " " + Semainier.nomType(t))
                    }
                }
                OutlinedTextField(du, { du = it; erreur = null }, label = { Text("Du (AAAA-MM-JJ)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(au, { au = it; erreur = null }, label = { Text("Au (facultatif)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (type == "deplacement") OutlinedTextField(lieu, { lieu = it }, label = { Text("Où") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (type != "conge") OutlinedTextField(horaires, { horaires = it; erreur = null }, label = { Text("Horaires (vide = habituels)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                erreur?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val d = runCatching { LocalDate.parse(du.trim()) }.getOrNull()
                val a = au.trim().ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: LocalDate.MIN }
                val ps = horaires.trim().ifEmpty { null }?.let { lirePlages(it) ?: emptyList() }
                erreur = when {
                    d == null -> "Date de début illisible (AAAA-MM-JJ)."
                    a == LocalDate.MIN -> "Date de fin illisible."
                    a != null && a.isBefore(d) -> "La fin est avant le début."
                    ps != null && ps.isEmpty() -> "Horaires illisibles (ex. 09:00-17:00)."
                    else -> null
                }
                if (erreur == null) valider(ExceptionPlanning("ex-moi-" + System.currentTimeMillis(), d.toString(), a?.toString(), type, lieu.trim().ifEmpty { null }, ps))
            }) { Text("Ajouter") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
