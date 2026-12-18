package fr.rbb.tableaudebord.ui.screens

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalUriHandler
import fr.rbb.tableaudebord.data.AlerteDossier
import fr.rbb.tableaudebord.data.Commun
import fr.rbb.tableaudebord.data.Contenus
import fr.rbb.tableaudebord.data.Organisation
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleEmoji
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Point
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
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
import fr.rbb.tableaudebord.ui.jourEvenement
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import fr.rbb.tableaudebord.ui.ouvrirAgenda
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

private val formatEuro = NumberFormat.getCurrencyInstance(Locale.FRANCE)
private val formatEuroRond = NumberFormat.getCurrencyInstance(Locale.FRANCE).apply { maximumFractionDigits = 0 }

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

    // Tâches : seulement ce qui tombe aujourd'hui (en retard, prioritaire, due aujourd'hui) et demain ;
    // le reste vit dans l'onglet Tâches.
    vue.aTraiter.forEach { t ->
        val restants = joursRestants(t.echeanceEffective)
        val urgent = t.tache.priorite == "haute" || (restants != null && restants <= 0)
        when (groupeDuJour(t.echeanceEffective)) {
            Groupe.Aujourdhui -> fil += Entree.Tache(t, true, Groupe.Aujourdhui)
            Groupe.Demain -> fil += Entree.Tache(t, urgent, Groupe.Demain)
            else -> if (t.tache.priorite == "haute" && t.echeanceEffective == null) fil += Entree.Tache(t, true, Groupe.Aujourdhui)
        }
    }

    // Rendez-vous : l'agenda Google, plus les échéances de Claude qui n'y sont pas encore.
    val idsAgenda = mutableSetOf<String>()
    agenda.orEmpty().forEach { e ->
        // Un événement de plusieurs jours déjà commencé (vacances…) compte pour aujourd'hui.
        val jour = jourEvenement(e) ?: return@forEach
        val g = groupeDuJour(jour)?.takeIf { it == Groupe.Aujourdhui || it == Groupe.Demain } ?: return@forEach
        val commenceCeJour = jour == (e.start?.dateHeure ?: e.start?.date)?.take(10)
        idsAgenda += e.id
        fil += Entree.Evenement(
            titre = e.summary ?: "(sans titre)",
            jour = jour,
            heure = if (commenceCeJour) heureLisible(e.start?.dateHeure) else null,
            lien = e.htmlLink,
            g = g,
            tri = if (commenceCeJour) e.start?.dateHeure ?: (jour + "T00") else jour + "T00",
            cle = "e" + e.id,
        )
    }
    vue.echeances.forEach { (e, _) ->
        if (e.agendaId != null && e.agendaId in idsAgenda) return@forEach
        val g = groupeDuJour(e.jour)?.takeIf { it == Groupe.Aujourdhui || it == Groupe.Demain } ?: return@forEach
        fil += Entree.Evenement(e.titre, e.jour, heureLisible(e.debut), null, g, e.debut ?: (e.jour + "T00"), "s" + e.titre + e.jour)
    }

    // Alertes de l'analyse des relevés (non lues), documents à classer, nouveau bulletin.
    extra.alertes.take(2).forEach { fil += Entree.AlerteFin(it) }
    if (extra.alertes.size > 2) fil += Entree.AutresAlertes(extra.alertes.size - 2)
    if (extra.aClasser > 0) fil += Entree.AClasserDocs(extra.aClasser)
    extra.bulletin?.let { fil += Entree.NouveauBulletin(it, extra.variationBulletin) }
    // À anticiper (suivi administratif) : le jour même, la veille, ou sans date.
    extra.rappels.forEach { r ->
        val g = if (r.date == null) Groupe.Aujourdhui else groupeDuJour(r.date)?.takeIf { it == Groupe.Aujourdhui || it == Groupe.Demain }
        if (g != null) fil += Entree.Rappel(r, g)
    }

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
    versAgenda: () -> Unit = {},
    rappelFait: (String) -> Unit = {},
    masquerCarte: (String) -> Unit = {},
    cocherLigne: (String, Boolean) -> Unit = { _, _ -> },
    etatsEnvoi: Map<String, String> = emptyMap(),
    envoyerMail: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit = {},
    annulerMail: (String) -> Unit = {},
    /** Les mails de Claude avec tes modifications (null : ceux de la vue). */
    envois: List<fr.rbb.tableaudebord.model.EnvoiMail>? = null,
    mailsModifies: Set<String> = emptySet(),
    modifierMail: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit = {},
    retablirMail: (String) -> Unit = {},
    /** Dossiers nouveaux, modifiés ou à relancer depuis la dernière fois qu'on les a regardés. */
    alertesDossiers: List<AlerteDossier> = emptyList(),
    alerteVue: (AlerteDossier) -> Unit = {},
    /** Ouvre un endroit précis : « tache:<id> », « dossier:<id> », « liste:<id> »… */
    ouvrir: (String) -> Unit = { versTaches() },
    cocherTache: ((String) -> Unit)? = null,
    reporterTache: ((String) -> Unit)? = null,
    /** Documents préparés par Claude à imprimer. */
    aImprimer: List<fr.rbb.tableaudebord.model.Impression> = emptyList(),
    versImpressions: () -> Unit = {},
    imprimer: (fr.rbb.tableaudebord.model.Impression) -> Unit = {},
) {
    val mails = envois ?: vue.contenus.envois
    val fil = remember(vue, agenda, finance, tempo, extra) { construireFil(vue, agenda, finance, tempo, extra) }
    var demander by rememberSaveable { mutableStateOf(false) }
    var demainOuvert by rememberSaveable { mutableStateOf(false) }
    val courses = remember(vue) { Organisation.aAcheter(vue.contenus.cartes.filter { Contenus.estPratique(it.id) }) }
    val conseil = remember(vue) {
        vue.conseils.lastOrNull { it.first.titre.startsWith("Réponse", ignoreCase = true) } ?: vue.conseils.firstOrNull()
    }
    val uri = LocalUriHandler.current

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 104.dp),
        ) {
            item(key = "resume") { Resume(vue, fil, finance, versTaches, versAgenda, versFinance) }
            if (mails.isNotEmpty()) item(key = "envois") {
                MailsAEnvoyer(mails, etatsEnvoi, ouvrirDocument, envoyerMail, annulerMail, mailsModifies, modifierMail, retablirMail)
            }
            if (aImprimer.isNotEmpty()) item(key = "imprimer") { AImprimer(aImprimer, versImpressions, imprimer) }
            if (meteo != null) item(key = "meteo") { CarteMeteo(meteo, rafraichirMeteo, choisirVille) }
            if (tempo != null) item(key = "tempo") { CarteTempo(tempo) }
            if (vue.contenus.rappels.isNotEmpty()) item(key = "rappels") { RappelsProches(vue.contenus.rappels, rappelFait) }

            // Les dossiers qui ont bougé : toucher ouvre le dossier dans Tâches, et l'alerte disparaît.
            if (alertesDossiers.isNotEmpty()) item(key = "dossiers") {
                Column(Modifier.padding(top = 10.dp)) {
                    TitreSection("Dossiers qui bougent", action = "Tous les dossiers", surAction = versTaches)
                    Carte(Modifier.fillMaxWidth()) {
                        alertesDossiers.take(5).forEachIndexed { i, a ->
                            if (i > 0) Filet()
                            key(a.cle) {
                                LigneRepere(
                                    titre = (if (Commun.estCommun(a.carte.id)) "👫 " else "") + a.carte.titre,
                                    detail = a.texte,
                                    maxLignesDetail = 2,
                                    repere = { PastilleEmoji(EMOJIS[a.carte.icone] ?: "🗂", couleurSens(a.carte.sens)) },
                                    couleurTitre = if (a.relance) RougeUrgent else Color.Unspecified,
                                    onClick = { alerteVue(a); ouvrir("dossier:" + a.carte.id) },
                                    chevron = false,
                                    fin = {
                                        IconButton(onClick = { alerteVue(a) }) { Icon(Icons.Outlined.Close, contentDescription = "Vu") }
                                    },
                                )
                            }
                        }
                        if (alertesDossiers.size > 5) {
                            Filet()
                            LigneRepere(
                                titre = "${alertesDossiers.size - 5} autre(s) dossier(s) ont bougé",
                                repere = { PastilleIcone(Icons.Outlined.MoreHoriz, MaterialTheme.colorScheme.secondary) },
                                onClick = versTaches,
                            )
                        }
                    }
                }
            }

            // Raccourci courses : seulement s'il reste quelque chose à acheter.
            if (courses.isNotEmpty()) item(key = "courses") {
                Carte(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    courses.forEachIndexed { i, (c, n) ->
                        if (i > 0) Filet()
                        LigneRepere(
                            titre = (if (Commun.estCommun(c.id)) "👫 " else "") + c.titre + " · $n à acheter",
                            detail = c.lignes.filterNot { it.fait }.take(4).joinToString(", ") { it.texte },
                            maxLignesDetail = 1,
                            repere = { PastilleIcone(Icons.Outlined.ShoppingCart, MaterialTheme.colorScheme.primary) },
                            onClick = { ouvrir("liste:" + c.id) },
                        )
                    }
                }
            }

            val aujourdhui = fil.filter { it.groupe == Groupe.Aujourdhui }
            val demain = fil.filter { it.groupe == Groupe.Demain }
            if (aujourdhui.isEmpty() && alertesDossiers.isEmpty()) {
                item(key = "vide") {
                    EtatVide(
                        Icons.Outlined.Spa,
                        "Rien pour aujourd'hui",
                        "Profite de ta journée : tes dossiers et le reste de tes tâches sont dans l'onglet Tâches.",
                    )
                }
            }
            if (aujourdhui.isNotEmpty()) item(key = "g" + Groupe.Aujourdhui.name) {
                Column(Modifier.padding(top = 10.dp)) {
                    TitreSection(Groupe.Aujourdhui.titre, action = "Toutes les tâches", surAction = versTaches)
                    Carte(Modifier.fillMaxWidth()) {
                        aujourdhui.forEachIndexed { i, e ->
                            if (i > 0) Filet()
                            key(e.cle + "#" + i) {
                                LigneDuFilBalayable(
                                    e, Groupe.Aujourdhui, versTaches, versFinance, versAnalyse, versArchives, versSuivi, versSalaire,
                                    ouvrirDocument, marquerAlerte, ouvrir, cocherTache, reporterTache,
                                )
                            }
                        }
                    }
                }
            }

            conseil?.let { (c, b) ->
                item(key = "conseil") {
                    Column(Modifier.padding(top = 10.dp)) {
                        TitreSection("Conseil du jour")
                        Carte(Modifier.fillMaxWidth()) { LigneConseil(Entree.Avis(c, b)) }
                    }
                }
            }

            if (vue.actualites.isNotEmpty()) item(key = "actualites") {
                Column(Modifier.padding(top = 10.dp)) {
                    TitreSection("Actualités")
                    Carte(Modifier.fillMaxWidth()) {
                        vue.actualites.forEachIndexed { i, a ->
                            if (i > 0) Filet()
                            LigneRepere(
                                titre = a.titre,
                                detail = listOfNotNull(a.resume, a.source).joinToString(" · ").ifBlank { null },
                                maxLignesTitre = 2,
                                maxLignesDetail = 3,
                                repere = { PastilleIcone(Icons.Outlined.Newspaper, MaterialTheme.colorScheme.secondary) },
                                onClick = a.lien?.takeIf { it.startsWith("https://") }?.let { l -> { runCatching { uri.openUri(l) } } },
                            )
                        }
                    }
                }
            }

            if (demain.isNotEmpty()) item(key = "g" + Groupe.Demain.name) {
                Column(Modifier.padding(top = 10.dp)) {
                    TitreSection(
                        Groupe.Demain.titre + " · " + demain.size,
                        action = if (demainOuvert) "Replier" else "Voir",
                        surAction = { demainOuvert = !demainOuvert },
                    )
                    if (demainOuvert) Carte(Modifier.fillMaxWidth().animateContentSize()) {
                        demain.forEachIndexed { i, e ->
                            if (i > 0) Filet()
                            key(e.cle + "#" + i) {
                                LigneDuFilBalayable(
                                    e, Groupe.Demain, versTaches, versFinance, versAnalyse, versArchives, versSuivi, versSalaire,
                                    ouvrirDocument, marquerAlerte, ouvrir, cocherTache, reporterTache,
                                )
                            }
                        }
                    }
                }
            }

            // Les questions restent 30 jours dans retours.json ; le rappel n'est montré que le jour où on les pose.
            val recentes = questions.count { System.currentTimeMillis() - it.le < 24 * 3_600_000L }
            if (recentes > 0) {
                item(key = "questions") {
                    Text(
                        "$recentes question(s) envoyée(s) à Claude" +
                            if (retoursEnAttente) ", en attente de connexion." else ". La réponse arrivera en conseil dans le fil.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 16.dp),
                    )
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { demander = true },
            icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
            text = { Text("Demander à Claude") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    if (demander) DialogueQuestion(fermer = { demander = false }, poser = { b, t -> poser(b, t); demander = false })
}

// ---------------------------------------------------------------------------

/** Le coup d'œil du matin : une phrase, l'état du tri, et trois chiffres qui mènent aux onglets. */
@Composable
private fun Resume(
    vue: VueTableau,
    fil: List<Entree>,
    finance: BilanMois?,
    versTaches: () -> Unit,
    versAgenda: () -> Unit,
    versFinance: () -> Unit,
) {
    val tris = vue.passages.filter { it.estUnTri }
    val perimes = tris.filter { it.perime }
    val duJour = fil.filter { it.groupe == Groupe.Aujourdhui }
    val aFaire = duJour.count { it is Entree.Tache || it is Entree.Evenement || it is Entree.Rappel }
    val rendezVous = fil.count { it is Entree.Evenement && it.groupe != Groupe.SansDate }
    Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp)) {
            Text(
                when (aFaire) {
                    0 -> "Rien d'urgent aujourd'hui"
                    1 -> "1 chose à faire aujourd'hui"
                    else -> "$aFaire choses à faire aujourd'hui"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Point(if (perimes.isNotEmpty() || tris.isEmpty()) Sens.urgent else Sens.positif, 8.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        tris.isEmpty() -> "Aucune synthèse reçue : touche Actualiser"
                        perimes.isNotEmpty() -> "Tri " + perimes.joinToString(" et ") { AppViewModel.nomBoite(it.boite) } + " pas à jour"
                        else -> "Mis à jour " + dateHeureLisible(tris.mapNotNull { it.genereLe }.maxOrNull())
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chiffre(vue.aTraiter.size.toString(), if (vue.aTraiter.size > 1) "tâches" else "tâche", versTaches, Modifier.weight(1f))
                Chiffre(rendezVous.toString(), "rendez-vous\nsous 7 jours", versAgenda, Modifier.weight(1f))
                val adp = finance?.argentDePoche
                Chiffre(
                    adp?.let { formatEuroRond.format(it) } ?: "—",
                    "argent de poche",
                    versFinance,
                    Modifier.weight(1.25f),
                    alerte = adp != null && adp < 0,
                )
            }
            // La dernière semaine du mois : le prélèvement de la carte à débit différé, pour ne pas être surpris.
            val auj = java.time.LocalDate.now()
            finance?.takeIf { it.carteDifferee > 0 && it.mois == java.time.YearMonth.from(auj).toString() && auj.dayOfMonth > auj.lengthOfMonth() - 7 }?.let { b ->
                val depenses = java.time.YearMonth.parse(b.mois).minusMonths(2)
                Text(
                    "💳 Fin du mois : ${formatEuroRond.format(b.carteDifferee)} de carte à débit différé prélevés (dépenses de " +
                        java.time.format.DateTimeFormatter.ofPattern("MMMM", java.util.Locale.FRANCE).format(depenses) + ")",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(top = 10.dp).clickable(onClick = versFinance),
                )
            }
        }
    }
}

@Composable
private fun Chiffre(valeur: String, legende: String, onClick: () -> Unit, modifier: Modifier = Modifier, alerte: Boolean = false) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(76.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Text(
                valeur,
                style = MaterialTheme.typography.titleLarge,
                color = if (alerte) Sens.urgent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                legende,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                lineHeight = 13.sp,
            )
        }
    }
}

/** Couleur d'un jour Tempo. */
@Composable
fun couleurTempo(c: fr.rbb.tableaudebord.tempo.Couleur): Color = when (c) {
    fr.rbb.tableaudebord.tempo.Couleur.BLEU -> Sens.info
    fr.rbb.tableaudebord.tempo.Couleur.ROUGE -> Sens.urgent
    else -> MaterialTheme.colorScheme.outline
}

@Composable
private fun CarteTempo(tempo: fr.rbb.tableaudebord.tempo.EtatTempo) {
    val (auj, dem) = tempo.pourAujourdhui()
    if (auj == fr.rbb.tableaudebord.tempo.Couleur.INCONNUE) return
    val restants = listOfNotNull(
        tempo.bleusRestants?.let { "$it bleus" },
        tempo.blancsRestants?.let { "$it blancs" },
        tempo.rougesRestants?.let { "$it rouges" },
    )
    Carte(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            PastilleIcone(Icons.Outlined.Bolt, couleurTempo(auj))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Tempo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(10.dp))
                    JourTempo("Aujourd'hui", auj)
                    Spacer(Modifier.width(6.dp))
                    JourTempo("Demain", dem)
                }
                if (restants.isNotEmpty()) {
                    Text(
                        "Restants dans la saison : " + restants.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun JourTempo(quand: String, c: fr.rbb.tableaudebord.tempo.Couleur) {
    val inconnue = c == fr.rbb.tableaudebord.tempo.Couleur.INCONNUE
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!inconnue) {
            Point(couleurTempo(c), 8.dp)
            Spacer(Modifier.width(5.dp))
        }
        Text(
            if (inconnue) "$quand : vers 11h" else "$quand ${c.nom.lowercase()}",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/** Une ligne du fil, selon sa nature. */
/** Une ligne du fil ; une tâche se glisse (droite = faite, gauche = demain) et s'ouvre dans l'onglet Tâches. */
@Composable
private fun LigneDuFilBalayable(
    e: Entree,
    g: Groupe,
    versTaches: () -> Unit,
    versFinance: () -> Unit,
    versAnalyse: () -> Unit,
    versArchives: () -> Unit,
    versSuivi: () -> Unit,
    versSalaire: () -> Unit,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    marquerAlerte: (AlerteFinance, String?) -> Unit,
    ouvrir: (String) -> Unit,
    cocher: ((String) -> Unit)?,
    reporter: ((String) -> Unit)?,
) {
    if (e is Entree.Tache) {
        val id = e.t.tache.id
        val ligne: @Composable () -> Unit = {
            Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) { LigneTache(e) { ouvrir("tache:$id") } }
        }
        if (cocher != null && reporter != null) Balayable({ cocher(id) }, { reporter(id) }) { ligne() } else ligne()
    } else {
        LigneDuFil(e, g, versTaches, versFinance, versAnalyse, versArchives, versSuivi, versSalaire, ouvrirDocument, marquerAlerte)
    }
}

@Composable
private fun LigneDuFil(
    e: Entree,
    g: Groupe,
    versTaches: () -> Unit,
    versFinance: () -> Unit,
    versAnalyse: () -> Unit,
    versArchives: () -> Unit,
    versSuivi: () -> Unit,
    versSalaire: () -> Unit,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    marquerAlerte: (AlerteFinance, String?) -> Unit,
) {
    val contexte = LocalContext.current
    when (e) {
        is Entree.Tache -> LigneTache(e, versTaches)
        is Entree.Evenement -> {
            val rappel = e.titre.startsWith("⏰")
            LigneRepere(
                titre = e.titre.removePrefix("⏰").trim(),
                detail = listOfNotNull(
                    if (g == Groupe.Semaine) jourLisible(e.jour).replaceFirstChar { it.uppercase() } else null,
                    e.heure ?: "Toute la journée",
                ).joinToString(" · "),
                repere = { PastilleIcone(if (rappel) Icons.Outlined.Alarm else Icons.Outlined.Event, MaterialTheme.colorScheme.primary) },
                onClick = { ouvrirAgenda(contexte, e.jour, e.lien) },
            )
        }
        is Entree.Document -> LigneRepere(
            titre = e.d.titre,
            detail = listOfNotNull("Nouveau document", e.d.type, AppViewModel.nomBoite(e.boite)).joinToString(" · "),
            repere = { PastilleIcone(Icons.Outlined.Description, Sens.info) },
            onClick = { e.d.driveId?.let { ouvrirDocument(it, e.d.titre) } },
        )
        is Entree.Finance -> LigneFinance(e.b, versFinance)
        is Entree.Avis -> LigneConseil(e)
        is Entree.AlerteFin -> LigneRepere(
            titre = e.a.libelle + (e.a.montant?.let { " · " + formatEuro.format(it) } ?: ""),
            detail = listOfNotNull(e.a.message, "Finance").joinToString(" · "),
            repere = { PastilleEmoji(iconeAlerte(e.a.type), MaterialTheme.colorScheme.tertiary) },
            couleurTitre = if (e.a.type == "hausse" || e.a.type == "inattendu") RougeUrgent else Color.Unspecified,
            onClick = versAnalyse,
            chevron = false,
            suite = {
                Row {
                    TextButton(onClick = { marquerAlerte(e.a, StatutsAlerte.VUE) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Vu") }
                    TextButton(onClick = { marquerAlerte(e.a, StatutsAlerte.IGNOREE) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Ignorer") }
                }
            },
        )
        is Entree.AutresAlertes -> LigneRepere(
            titre = "${e.n} autre(s) alerte(s) finance",
            repere = { PastilleIcone(Icons.Outlined.MoreHoriz, MaterialTheme.colorScheme.tertiary) },
            onClick = versAnalyse,
        )
        is Entree.ConseilFin -> LigneRepere(
            titre = e.c.titre,
            detail = listOfNotNull(
                e.c.economieEstimee?.takeIf { it > 0 }?.let { "jusqu'à " + formatEuro.format(it) + " par an" },
                "Conseil finance",
            ).joinToString(" · "),
            repere = { PastilleIcone(Icons.Outlined.Lightbulb, MaterialTheme.colorScheme.secondary) },
            onClick = versAnalyse,
        )
        is Entree.NouveauBulletin -> LigneRepere(
            titre = "Bulletin de " + runCatching {
                java.time.YearMonth.parse(e.b.mois).format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH))
            }.getOrDefault(e.b.mois) + " : " + (e.b.netAPayer?.let { formatEuro.format(it) } ?: "analysé"),
            detail = listOfNotNull(
                e.variation?.takeIf { kotlin.math.abs(it) >= 0.01 }?.let { (if (it > 0) "+" else "−") + formatEuro.format(kotlin.math.abs(it)) + " par rapport au mois précédent" },
                e.b.commentaire?.take(140),
            ).joinToString(" · ").ifBlank { "Commentaire de Claude dans Finance → Salaire" },
            repere = { PastilleIcone(Icons.Outlined.WorkOutline, Sens.info) },
            onClick = versSalaire,
        )
        is Entree.Rappel -> LigneRepere(
            titre = e.r.titre,
            detail = e.r.detail.ifBlank { null },
            repere = { PastilleEmoji(e.r.categorie.icone, MaterialTheme.colorScheme.secondary) },
            couleurTitre = if (e.r.categorie == fr.rbb.tableaudebord.data.Categorie.REMBOURSEMENT) RougeUrgent else Color.Unspecified,
            onClick = versSuivi,
        )
        is Entree.AClasserDocs -> LigneRepere(
            titre = "${e.n} document(s) à classer",
            detail = "Claude n'a pas su les archiver : choisis leur dossier",
            repere = { PastilleIcone(Icons.Outlined.FolderOpen, Sens.attention) },
            onClick = versArchives,
        )
        is Entree.Tempo -> LigneRepere(
            titre = "Jour ${e.couleur.nom.lowercase()} Tempo",
            detail = "Heures pleines 6h–22h " +
                (if (e.couleur == fr.rbb.tableaudebord.tempo.Couleur.ROUGE) "au tarif le plus cher : décale lave-linge, sèche-linge et four après 22h" else "plus chères qu'un jour bleu") +
                (e.restants?.let { " · encore $it dans la saison" } ?: ""),
            repere = { PastilleIcone(Icons.Outlined.Bolt, couleurTempo(e.couleur)) },
            couleurTitre = if (e.couleur == fr.rbb.tableaudebord.tempo.Couleur.ROUGE) RougeUrgent else Color.Unspecified,
        )
    }
}

@Composable
private fun LigneTache(e: Entree.Tache, versTaches: () -> Unit) {
    val t = e.t
    val restants = joursRestants(t.echeanceEffective)
    val retard = restants != null && restants < 0
    val quand = when {
        restants == null -> null
        retard -> "En retard (" + jourLisible(t.echeanceEffective) + ")"
        else -> "Avant " + jourLisible(t.echeanceEffective)
    }
    LigneRepere(
        titre = t.tache.titre,
        detail = listOfNotNull(quand, t.tache.action, AppViewModel.nomBoite(t.boite)).joinToString(" · "),
        repere = { PastilleIcone(Icons.Outlined.TaskAlt, if (e.urgent) Sens.urgent else Sens.attention) },
        couleurTitre = if (retard) RougeUrgent else Color.Unspecified,
        onClick = versTaches,
    )
}

@Composable
private fun LigneFinance(b: BilanMois, versFinance: () -> Unit) {
    val mois = java.time.YearMonth.parse(b.mois)
        .format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH))
    val adp = b.argentDePoche
    LigneRepere(
        titre = "Argent de poche de $mois : " + (adp?.let { formatEuro.format(it) } ?: "salaire à saisir"),
        detail = "Dépensé " + formatEuro.format(b.depense) + (b.salaire?.let { " sur " + formatEuro.format(it) } ?: "") +
            " · épargne " + formatEuro.format(b.epargne),
        repere = { PastilleIcone(Icons.Outlined.Savings, if (adp != null && adp < 0) Sens.urgent else Sens.positif) },
        couleurTitre = if (adp != null && adp < 0) RougeUrgent else Color.Unspecified,
        onClick = versFinance,
    )
}

@Composable
private fun LigneConseil(e: Entree.Avis) {
    var ouvert by rememberSaveable(e.cle) { mutableStateOf(false) }
    LigneRepere(
        titre = e.c.titre,
        detail = if (ouvert) null else "Conseil de Claude · toucher pour lire",
        repere = { PastilleIcone(Icons.Outlined.Lightbulb, MaterialTheme.colorScheme.secondary) },
        maxLignesTitre = if (ouvert) 6 else 2,
        onClick = { ouvert = !ouvert },
        chevron = false,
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
private fun DialogueQuestion(fermer: () -> Unit, poser: (String?, String) -> Unit) {
    var texte by rememberSaveable { mutableStateOf("") }
    var boite by rememberSaveable { mutableStateOf<String?>(null) }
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
                // La boîte La Poste n'existe que dans l'appli de Romain.
                if (fr.rbb.tableaudebord.Config.PROFIL == "romain") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = boite == null, onClick = { boite = null }, label = { Text("Les deux") })
                        FilterChip(selected = boite == "gmail", onClick = { boite = "gmail" }, label = { Text("Gmail") })
                        FilterChip(selected = boite == "laposte", onClick = { boite = "laposte" }, label = { Text("La Poste") })
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "La réponse arrive en conseil dans le fil : en quelques minutes si le relais Claude est prêt, sinon après le prochain tri.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(enabled = texte.isNotBlank(), onClick = { poser(boite, texte) }) { Text("Envoyer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}
