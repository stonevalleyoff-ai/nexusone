package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.runtime.ReadOnlyComposable
import fr.rbb.tableaudebord.ui.BoutonRond
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.OngletsPilules
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Point
import fr.rbb.tableaudebord.ui.theme.Sens
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.rbb.tableaudebord.data.BilanMois
import fr.rbb.tableaudebord.data.EtatFinance
import fr.rbb.tableaudebord.data.LigneFinance
import fr.rbb.tableaudebord.data.SuiviPrelevement
import fr.rbb.tableaudebord.data.TypeLigne
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.FinanceViewModel
import java.text.NumberFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

// ---------------------------------------------------------------------------
// Formats et couleurs
// ---------------------------------------------------------------------------

private val FR = Locale.FRANCE
private val formatEuro = NumberFormat.getCurrencyInstance(FR)
private val formatMoisAnnee = DateTimeFormatter.ofPattern("MMMM yyyy", FR)
private val formatMoisCourt = DateTimeFormatter.ofPattern("MMM yyyy", FR)
private val initialesMois = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
private val nomsMoisCourts = listOf("Janv.", "Févr.", "Mars", "Avril", "Mai", "Juin", "Juil.", "Août", "Sept.", "Oct.", "Nov.", "Déc.")

private val Vert: Color
    @Composable @ReadOnlyComposable get() = Sens.positif
private val Rouge: Color
    @Composable @ReadOnlyComposable get() = Sens.urgent

/** Couleurs des trois postes, partout les mêmes : prélèvements, dépenses courantes, épargne. */
private data class CouleursPostes(val prelevement: Color, val courant: Color, val epargne: Color)

@Composable
private fun couleursPostes() = MaterialTheme.colorScheme.let { CouleursPostes(it.tertiary, it.secondary, it.primary) }

private fun euros(v: Double?): String = v?.let { formatEuro.format(it) } ?: "—"
private fun pourcent(v: Double?, signe: Boolean = false): String =
    v?.let { String.format(FR, if (signe) "%+.1f %%" else "%.1f %%", it * 100) } ?: ""
private fun moisLong(m: String) = formatMoisAnnee.format(YearMonth.parse(m)).replaceFirstChar { it.uppercase() }
private fun moisCourt(m: String) = formatMoisCourt.format(YearMonth.parse(m))
private fun lireMontant(t: String): Double? = t.replace(" ", "").replace(" ", "").replace("€", "").replace(',', '.').toDoubleOrNull()
private fun texteMontant(v: Double?): String = v?.let { String.format(FR, "%.2f", it) } ?: ""

private fun nomType(t: String) = when (t) {
    TypeLigne.PRELEVEMENT -> "Prélèvements"
    TypeLigne.COURANT -> "Dépenses courantes"
    TypeLigne.CARTE_DIFFEREE -> "Carte à débit différé"
    else -> "Épargne"
}

/** « octobre » : le mois seul, en minuscules. */
private fun moisSeul(m: String) = DateTimeFormatter.ofPattern("MMMM", FR).format(YearMonth.parse(m))

/** Les prochains prélèvements de la carte à débit différé, pour ne pas être surpris en fin de mois. */
@Composable
private fun CartePrevisions(echeances: List<fr.rbb.tableaudebord.data.EcheanceCarte>, versMois: (String) -> Unit) {
    Carte(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp)) {
            Text("💳 Prochains prélèvements de la carte", style = MaterialTheme.typography.titleMedium)
            Text(
                "Chaque mois de dépenses est prélevé en une fois, à la fin du mois qui suit de deux mois.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
            )
        }
        echeances.forEachIndexed { i, e ->
            if (i > 0) Filet(retrait = 16.dp)
            Row(
                Modifier.fillMaxWidth().clickable { versMois(e.moisDepenses) }.heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Fin ${moisSeul(e.moisPrelevement)}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "Dépenses de ${moisSeul(e.moisDepenses)}" + when {
                            e.enCours -> " (en cours, peut encore monter)"
                            e.nbDepenses == 0 -> " : rien de noté"
                            else -> " · ${e.nbDepenses} dépense" + if (e.nbDepenses > 1) "s" else ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    (if (e.enCours && e.montant > 0) "≥ " else "") + euros(e.montant),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (e.montant > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

// ---------------------------------------------------------------------------
// Écran
// ---------------------------------------------------------------------------

@Composable
fun EcranFinance(
    vm: FinanceViewModel,
    deposer: (List<android.net.Uri>) -> Unit = vm::preparerImport,
    ouvrirDocument: (driveId: String, titre: String) -> Unit = { _, _ -> },
) {
    val salaires by vm.salaires.collectAsStateWithLifecycle()
    val etat by vm.etat.collectAsStateWithLifecycle()
    val mois by vm.mois.collectAsStateWithLifecycle()
    val annee by vm.annee.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val importEnCours by vm.importEnCours.collectAsStateWithLifecycle()
    val analyse by vm.analyse.collectAsStateWithLifecycle()
    val aImporter by vm.aImporter.collectAsStateWithLifecycle()
    val refuses by vm.refuses.collectAsStateWithLifecycle()
    val avisEnergie by vm.avisEnergie.collectAsStateWithLifecycle()
    val demandeEnergie by vm.demandeEnergie.collectAsStateWithLifecycle()
    val envoiReleves by vm.envoiReleves.collectAsStateWithLifecycle()
    val ongletDemande by vm.ongletDemande.collectAsStateWithLifecycle()
    val energie by vm.energie.collectAsStateWithLifecycle()
    val suivi by vm.suivi.collectAsStateWithLifecycle()
    var aResilier by remember { mutableStateOf<Pair<String, String>?>(null) }
    aResilier?.let { (cle, nom) ->
        DialogueResiliation(nom, fermer = { aResilier = null }, valider = { motif ->
            vm.demanderResiliation(cle, nom, motif)
            aResilier = null
        })
    }
    var onglet by rememberSaveable { mutableStateOf(0) }
    val snack = remember { SnackbarHostState() }
    val factures by vm.factures.collectAsStateWithLifecycle()
    val contratsSuivi = suivi.suivi?.contrats.orEmpty()
    var blocOuvert by rememberSaveable { mutableStateOf<String?>(null) }
    // Sous-onglet d'Analyse : 0 Banque, 1 Électricité, 2 Eau.
    var sousAnalyse by rememberSaveable { mutableStateOf(0) }
    val eau by vm.eau.collectAsStateWithLifecycle()
    var prelevementOuvert by rememberSaveable { mutableStateOf<String?>(null) }
    val prelevements = remember(etat) { etat?.prelevements.orEmpty() }
    val rapprochement = remember(factures.blocs, prelevements, analyse.analyse) {
        fr.rbb.tableaudebord.data.Charges.rapprocher(factures.blocs, prelevements, analyse.analyse?.recurrents.orEmpty())
    }
    var aResilierBloc by remember { mutableStateOf<fr.rbb.tableaudebord.data.BlocFacture?>(null) }
    aResilierBloc?.let { b ->
        DialogueResiliation(b.fournisseur.ifBlank { fr.rbb.tableaudebord.data.Factures.nom(b) }, fermer = { aResilierBloc = null }, valider = { motif ->
            vm.demanderResiliation(b.contrat?.suiviId ?: ("facture:" + b.id), b.fournisseur.ifBlank { fr.rbb.tableaudebord.data.Factures.nom(b) }, motif)
            aResilierBloc = null
        })
    }
    factures.blocs.firstOrNull { it.id == blocOuvert }?.let { b ->
        EcranBlocFacture(
            b = b,
            tous = factures.blocs,
            suivi = contratsSuivi,
            fermer = { blocOuvert = null },
            ouvrirDocument = ouvrirDocument,
            deplacer = vm::deplacerFacture,
            masquer = { vm.masquerBloc(b.id); blocOuvert = null },
            resilier = { aResilierBloc = b },
            question = { vm.questionContrat(b, it) },
            versConso = when (b.categorie) {
                "electricite" -> ({ blocOuvert = null; onglet = FinanceViewModel.ONGLET_ANALYSE; sousAnalyse = 1 })
                "eau" -> ({ blocOuvert = null; onglet = FinanceViewModel.ONGLET_ANALYSE; sousAnalyse = 2 })
                else -> null
            },
            lien = rapprochement.parBloc[b.id],
            ouvrirPrelevement = { prelevementOuvert = it.cle },
        )
    }
    prelevements.firstOrNull { it.cle == prelevementOuvert }?.let { s ->
        PleinEcran(s.nom, fermer = { prelevementOuvert = null }) { DetailPrelevement(s, retour = { prelevementOuvert = null }, entete = false) }
    }
    LaunchedEffect(message) {
        message?.let {
            snack.showSnackbar(it)
            vm.messageLu()
        }
    }
    LaunchedEffect(ongletDemande) {
        ongletDemande?.let { onglet = it; if (it == FinanceViewModel.ONGLET_ANALYSE) sousAnalyse = 0; vm.ongletOuvert() }
    }
    if (aImporter.isNotEmpty() || refuses.isNotEmpty()) {
        DialogueImportReleves(
            releves = aImporter,
            refuses = refuses,
            modifier = vm::modifierImport,
            retirer = vm::retirerImport,
            envoyer = vm::importerReleves,
            annuler = vm::annulerImport,
        )
    }

    Box(Modifier.fillMaxSize()) {
        val e = etat
        if (e == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else {
            Column(Modifier.fillMaxSize()) {
                val nonLues = analyse.nonLues.size
                OngletsPilules(
                    listOf(
                        "Mois", "Année", "Factures",
                        if (nonLues > 0) "Analyse · $nonLues" else "Analyse",
                        if (salaires.nouveau != null) "Salaire · 1" else "Salaire",
                    ),
                    choisi = onglet,
                ) { onglet = it }
                when {
                    onglet == FinanceViewModel.ONGLET_ANALYSE -> Column(Modifier.fillMaxSize()) {
                        OngletsPilules(listOf("Banque", "⚡ Électricité", "💧 Eau"), choisi = sousAnalyse) { sousAnalyse = it }
                        when (sousAnalyse) {
                            1 -> VueEnergie(
                                etat = energie,
                                importer = vm::importerLinky,
                                recalculer = vm::recalculerEnergie,
                                changerTarifs = vm::changerTarifs,
                                effacer = vm::effacerEnergie,
                                changerFoyer = vm::changerFoyer,
                                avis = avisEnergie,
                                demandeEnCours = demandeEnergie,
                                demanderClaude = vm::demanderConseilsEnergie,
                                conseilClaude = vm::conseilEnergie,
                            )
                            2 -> {
                                val contratEau = remember(factures.blocs) { fr.rbb.tableaudebord.data.Eau.contrat(factures.blocs) }
                                VueEau(
                                    etat = eau,
                                    bloc = contratEau,
                                    personnes = energie.foyer.personnes,
                                    ajouter = vm::ajouterReleveEau,
                                    supprimer = vm::supprimerReleveEau,
                                    changerTarif = vm::changerTarifEau,
                                    ouvrirContrat = contratEau?.let { c -> { blocOuvert = c.id } },
                                )
                            }
                            else -> VueAnalyse(
                                etat = analyse,
                                envoi = envoiReleves,
                                importer = deposer,
                                marquer = vm::marquerAlerte,
                                toutVu = vm::toutVu,
                            )
                        }
                    }
                    onglet == FinanceViewModel.ONGLET_SALAIRE -> VueSalaires(salaires, deposer, vm::salaireVu)
                    onglet == FinanceViewModel.ONGLET_FACTURES -> VueCharges(
                        etat = factures,
                        suivi = contratsSuivi,
                        rapprochement = rapprochement,
                        prelevements = prelevements,
                        ouvrir = { blocOuvert = it.id },
                        ouvrirPrelevement = { prelevementOuvert = it.cle },
                        resilier = { cle, nom -> aResilier = cle to nom },
                        demandee = { cle -> suivi.demandeEnCours(cle) != null },
                        retrouver = vm::retrouverFactures,
                        importEnCours = importEnCours,
                        reimporter = vm::importer,
                    )
                    e.vide -> Accueil(importEnCours, importer = vm::importer, commencer = { vm.preparer(mois, null) })
                    onglet == 0 -> VueMois(
                        e,
                        mois,
                        remember(vm) {
                            ActionsMois(
                                decaler = { vm.decalerMois(it) },
                                moisActuel = { vm.moisActuel() },
                                preparer = { m, modele -> vm.preparer(m, modele) },
                                archiver = { m, archive -> vm.archiver(m, archive) },
                                enregistrer = { vm.enregistrer(it) },
                                supprimer = { vm.supprimer(it) },
                                salaire = { m, v -> vm.salaire(m, v) },
                            )
                        },
                    )
                    else -> VueAnnee(e, annee, decalerAnnee = vm::decalerAnnee, versMois = { m -> vm.allerAuMois(m); onglet = 0 })
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Accueil(importEnCours: Boolean, importer: () -> Unit, commencer: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PastilleIcone(Icons.Outlined.Savings, MaterialTheme.colorScheme.primary, taille = 64.dp)
        Text("Tes finances", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Importe ton fichier Excel : les mois archivés depuis 2022, le détail de chaque prélèvement et le mois en cours. " +
                "Le fichier finance-import.json doit être dans le dossier Drive « Tableau de bord ».",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = importer, enabled = !importEnCours) {
            Text(if (importEnCours) "Import en cours…" else "Importer les données de l'Excel")
        }
        TextButton(onClick = commencer) { Text("Commencer sans import") }
    }
}

// ---------------------------------------------------------------------------
// Mois
// ---------------------------------------------------------------------------

/** Ce que la vue du mois peut demander : le modèle en vrai, rien dans les captures d'écran. */
internal class ActionsMois(
    val decaler: (Long) -> Unit = {},
    val moisActuel: () -> Unit = {},
    val preparer: (String, String?) -> Unit = { _, _ -> },
    val archiver: (String, Boolean) -> Unit = { _, _ -> },
    val enregistrer: (LigneFinance) -> Unit = {},
    val supprimer: (LigneFinance) -> Unit = {},
    val salaire: (String, Double?) -> Unit = { _, _ -> },
)

@Composable
internal fun VueMois(e: EtatFinance, mois: String, a: ActionsMois) {
    val bilan = e.bilan(mois)
    val archive = bilan?.archive == true
    var edition by remember { mutableStateOf<LigneFinance?>(null) }
    var salaire by remember { mutableStateOf(false) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoutonRond(Icons.Filled.ChevronLeft, "Mois précédent") { a.decaler(-1) }
                Column(Modifier.weight(1f).clickable { a.moisActuel() }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(moisLong(mois), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        when {
                            bilan == null -> "Aucune donnée"
                            archive -> "Archivé"
                            else -> "En cours"
                        } + if (mois != fr.rbb.tableaudebord.data.DepotFinance.moisCourant()) " · toucher pour revenir à ce mois" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BoutonRond(Icons.Filled.ChevronRight, "Mois suivant") { a.decaler(1) }
            }
        }

        if (bilan == null) {
            item {
                val modele = e.moisModele(mois)
                Carte(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Rien n'est encore saisi pour ce mois.")
                        if (modele != null) {
                            Text(
                                "Je reprends les prélèvements de ${moisLong(modele)} avec leurs montants, " +
                                    "et les catégories de dépenses courantes et d'épargne (montants à saisir).",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(onClick = { a.preparer(mois, modele) }) { Text("Préparer à partir de ${moisCourt(modele)}") }
                        }
                        OutlinedButton(onClick = { a.preparer(mois, null) }) { Text("Commencer un mois vide") }
                    }
                }
            }
            return@LazyColumn
        }
        // Mois commencé vide (par erreur) : on peut encore le préparer depuis le précédent tant qu'il n'a aucune ligne.
        val modeleTardif = e.moisModele(mois)
        if (modeleTardif != null && e.lignes[mois].isNullOrEmpty() && !archive && !bilan.importe) {
            item(key = "preparer") {
                Carte(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Ce mois est encore vide.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { a.preparer(mois, modeleTardif) }) { Text("Reprendre ${moisCourt(modeleTardif)}") }
                    }
                }
            }
        }

        item { CarteBilan(bilan, onSalaire = { if (!archive) salaire = true }) }

        if (e.aUneCarteDifferee) {
            item(key = "carte-previsions") {
                CartePrevisions(e.echeancesCarte(mois)) { m ->
                    a.decaler(YearMonth.parse(m).let { java.time.temporal.ChronoUnit.MONTHS.between(YearMonth.parse(mois), it) })
                }
            }
        }

        if (bilan.importe) {
            item {
                Text(
                    "Totaux repris de ton Excel. Ils seront recalculés à partir des lignes si tu modifies ce mois.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        (TypeLigne.TOUS + TypeLigne.CARTE_DIFFEREE).forEach { type ->
            val lignes = e.lignesDe(mois, type)
            // Mois archivé sans carte : rien à montrer.
            if (type == TypeLigne.CARTE_DIFFEREE && archive && lignes.isEmpty()) return@forEach
            val carteDebitee = if (type == TypeLigne.PRELEVEMENT) bilan.carteDifferee else 0.0
            item(key = "type$type") {
                val postes = couleursPostes()
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp).heightIn(min = 48.dp)) {
                        Point(
                            when (type) {
                                TypeLigne.PRELEVEMENT, TypeLigne.CARTE_DIFFEREE -> postes.prelevement
                                TypeLigne.COURANT -> postes.courant
                                else -> postes.epargne
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(nomType(type), style = MaterialTheme.typography.titleMedium)
                            if (type == TypeLigne.CARTE_DIFFEREE) {
                                Text(
                                    "Prélevé fin ${moisSeul(YearMonth.parse(mois).plusMonths(TypeLigne.DECALAGE_CARTE).toString())}, pas ce mois-ci",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(euros(lignes.sumOf { it.montant ?: 0.0 } + carteDebitee), style = MaterialTheme.typography.titleMedium)
                        if (!archive) {
                            IconButton(onClick = {
                                // Une nouvelle dépense de carte reprend le nom de la dernière carte utilisée.
                                val derniereCarte = if (type == TypeLigne.CARTE_DIFFEREE) {
                                    e.lignes.values.flatten().filter { it.type == type && !it.organisme.isNullOrBlank() }.maxByOrNull { it.mois }?.organisme
                                } else null
                                edition = LigneFinance(mois = mois, type = type, categorie = "", organisme = derniereCarte)
                            }) { Icon(Icons.Outlined.Add, "Ajouter une ligne", tint = MaterialTheme.colorScheme.primary) }
                        } else {
                            Spacer(Modifier.width(12.dp))
                        }
                    }
                    Carte(Modifier.fillMaxWidth()) {
                        if (carteDebitee > 0) {
                            // Ligne calculée : les dépenses de carte d'il y a deux mois, prélevées à la fin de ce mois.
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { a.decaler(-TypeLigne.DECALAGE_CARTE) }
                                    .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("💳 Carte à débit différé", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        "Dépenses de ${moisSeul(e.moisDepensesCarte(mois))}, prélevées en fin de mois",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(euros(carteDebitee), style = MaterialTheme.typography.bodyLarge)
                            }
                            if (lignes.isNotEmpty()) Filet(retrait = 16.dp)
                        }
                        if (lignes.isEmpty() && carteDebitee <= 0) {
                            Text(
                                when {
                                    archive -> "Aucune ligne."
                                    type == TypeLigne.CARTE_DIFFEREE ->
                                        "Une carte affaire à débit différé ? Touche + pour noter ses dépenses : elles comptent dans les prélèvements deux mois plus tard."
                                    else -> "Aucune ligne : touche + pour en ajouter une."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        lignes.forEachIndexed { i, l ->
                            if (i > 0) Filet(retrait = 16.dp)
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = !archive) { edition = l }
                                    .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(l.categorie, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    val details = listOfNotNull(l.organisme, l.banque).joinToString(" · ")
                                    if (details.isNotEmpty()) {
                                        Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Text(
                                    if (l.montant == null) "à saisir" else euros(l.montant),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (l.montant == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            if (archive) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mois archivé, en lecture seule.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { a.archiver(mois, false) }) { Text("Rouvrir") }
                }
            } else {
                androidx.compose.material3.FilledTonalButton(onClick = { a.archiver(mois, true) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Archiver ${moisLong(mois).lowercase()}")
                }
            }
        }
    }

    edition?.let { l ->
        DialogueLigne(
            ligne = l,
            fermer = { edition = null },
            enregistrer = { a.enregistrer(it); edition = null },
            supprimer = { a.supprimer(it); edition = null },
        )
    }
    if (salaire) {
        DialogueMontant(
            titre = "Salaire de ${moisLong(mois).lowercase()}",
            valeur = bilan?.salaire,
            fermer = { salaire = false },
            valider = { a.salaire(mois, it); salaire = false },
        )
    }
}

@Composable
private fun CarteBilan(b: BilanMois, onSalaire: () -> Unit) {
    val postes = couleursPostes()
    Carte(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val adp = b.argentDePoche
            Text("Argent de poche", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (adp == null) "Salaire à saisir" else euros(adp),
                style = if (adp == null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                color = when {
                    adp == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    adp < 0 -> Rouge
                    else -> Vert
                },
            )
            // Répartition du salaire : ce qui part en prélèvements, en dépenses, en épargne ; le reste est l'argent de poche.
            b.salaire?.takeIf { it > 0 }?.let { s ->
                val reste = (s - b.depense - b.epargne).coerceAtLeast(0.0)
                Row(
                    Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf(b.prelevement to postes.prelevement, b.courant to postes.courant, b.epargne to postes.epargne, reste to Color.Transparent)
                        .filter { it.first > 0 }
                        .forEach { (v, c) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c)) }
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onSalaire).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Salaire", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (b.salaire == null) "à saisir" else euros(b.salaire),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (b.salaire == null) MaterialTheme.colorScheme.primary else Color.Unspecified,
                )
                if (!b.archive) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = "Modifier le salaire",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp).size(16.dp),
                    )
                }
            }
            HorizontalDivider()
            LigneBilan("Prélèvements", b.prelevement, b.part(b.prelevement), point = postes.prelevement)
            LigneBilan("Dépenses courantes", b.courant, b.part(b.courant), point = postes.courant)
            LigneBilan("Épargne", b.epargne, b.part(b.epargne), point = postes.epargne)
            HorizontalDivider()
            LigneBilan("Dépense totale", b.depense, b.part(b.depense), gras = true)
            b.epargneRestante?.let { r ->
                Text(
                    if (r > 0.005) "Objectif d'épargne (15 % du salaire) : encore ${euros(r)} à mettre de côté."
                    else "Objectif d'épargne de 15 % atteint.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (r > 0.005) MaterialTheme.colorScheme.onSurfaceVariant else Vert,
                )
            }
        }
    }
}

@Composable
private fun LigneBilan(nom: String, montant: Double, part: Double?, gras: Boolean = false, point: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (point != null) {
            Point(point)
            Spacer(Modifier.width(8.dp))
        }
        Text(nom, Modifier.weight(1f), fontWeight = if (gras) FontWeight.SemiBold else FontWeight.Normal)
        Text(
            pourcent(part),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(euros(montant), fontWeight = if (gras) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun DialogueLigne(
    ligne: LigneFinance,
    fermer: () -> Unit,
    enregistrer: (LigneFinance) -> Unit,
    supprimer: (LigneFinance) -> Unit,
) {
    var categorie by remember { mutableStateOf(ligne.categorie) }
    var organisme by remember { mutableStateOf(ligne.organisme.orEmpty()) }
    var montant by remember { mutableStateOf(texteMontant(ligne.montant)) }
    var banque by remember { mutableStateOf(ligne.banque.orEmpty()) }
    val montantOk = montant.isBlank() || lireMontant(montant) != null
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(if (ligne.id == 0L) "Ajouter · ${nomType(ligne.type)}" else nomType(ligne.type)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val carte = ligne.type == TypeLigne.CARTE_DIFFEREE
                OutlinedTextField(categorie, { categorie = it }, label = { Text(if (carte) "Dépense (hôtel, train, restaurant…)" else "Catégorie") }, singleLine = true)
                if (ligne.type == TypeLigne.PRELEVEMENT || carte) {
                    OutlinedTextField(organisme, { organisme = it }, label = { Text(if (carte) "Carte" else "Organisme") }, singleLine = true)
                }
                if (carte) {
                    Text(
                        "Prélevée fin ${moisSeul(YearMonth.parse(ligne.mois).plusMonths(TypeLigne.DECALAGE_CARTE).toString())}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    montant,
                    { montant = it },
                    label = { Text("Montant (€)") },
                    singleLine = true,
                    isError = !montantOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (ligne.type != TypeLigne.EPARGNE) {
                    OutlinedTextField(banque, { banque = it }, label = { Text("Banque") }, singleLine = true)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = categorie.isNotBlank() && montantOk,
                onClick = {
                    enregistrer(
                        ligne.copy(
                            categorie = categorie.trim(),
                            organisme = organisme.trim().ifEmpty { null },
                            montant = lireMontant(montant),
                            banque = banque.trim().ifEmpty { null },
                        ),
                    )
                },
            ) { Text("Enregistrer") }
        },
        dismissButton = {
            Row {
                if (ligne.id != 0L) TextButton(onClick = { supprimer(ligne) }) { Text("Supprimer", color = Rouge) }
                TextButton(onClick = fermer) { Text("Annuler") }
            }
        },
    )
}

@Composable
private fun DialogueMontant(titre: String, valeur: Double?, fermer: () -> Unit, valider: (Double?) -> Unit) {
    var texte by remember { mutableStateOf(texteMontant(valeur)) }
    val ok = texte.isBlank() || lireMontant(texte) != null
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(titre) },
        text = {
            OutlinedTextField(
                texte,
                { texte = it },
                label = { Text("Montant net (€)") },
                singleLine = true,
                isError = !ok,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = { TextButton(enabled = ok, onClick = { valider(lireMontant(texte)) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

// ---------------------------------------------------------------------------
// Année
// ---------------------------------------------------------------------------

@Composable
internal fun VueAnnee(e: EtatFinance, annee: Int, decalerAnnee: (Int) -> Unit = {}, versMois: (String) -> Unit = {}) {
    val bilans = e.bilansAnnee(annee)
    val annees = e.annees
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoutonRond(Icons.Filled.ChevronLeft, "Année précédente", actif = annees.any { it < annee }) { decalerAnnee(-1) }
                Text(
                    annee.toString(),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.headlineSmall,
                )
                BoutonRond(Icons.Filled.ChevronRight, "Année suivante", actif = annees.any { it > annee }) { decalerAnnee(1) }
            }
        }
        if (bilans.isEmpty()) {
            item { CarteVide("Aucun mois saisi en $annee.") }
            return@LazyColumn
        }

        // Le mois en cours, encore en préparation (montants à saisir), fausserait les moyennes : elles portent sur
        // les mois archivés ou passés. Salaire et argent de poche : seulement les mois dont le salaire est connu.
        val enCours = fr.rbb.tableaudebord.data.DepotFinance.moisCourant()
        fun complets(l: List<BilanMois>) = l.filter { it.archive || it.mois < enCours }.ifEmpty { l }
        fun moy(l: List<BilanMois>, f: (BilanMois) -> Double) = if (l.isEmpty()) 0.0 else l.sumOf(f) / l.size
        val cetteAnnee = complets(bilans)
        item {
            val n = bilans.size
            val avecSalaire = bilans.filter { it.salaire != null }
            val salaire = avecSalaire.sumOf { it.salaire ?: 0.0 }
            val prel = bilans.sumOf { it.prelevement }
            val cour = bilans.sumOf { it.courant }
            val ep = bilans.sumOf { it.epargne }
            val adp = avecSalaire.sumOf { it.argentDePoche ?: 0.0 }
            val moyAvecSalaire = cetteAnnee.filter { it.salaire != null }
            Carte(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Bilan $annee · $n mois", style = MaterialTheme.typography.titleMedium)
                    HorizontalDivider()
                    LigneTotal("Salaires", salaire, moy(moyAvecSalaire) { it.salaire ?: 0.0 })
                    LigneTotal("Prélèvements", prel, moy(cetteAnnee) { it.prelevement })
                    LigneTotal("Dépenses courantes", cour, moy(cetteAnnee) { it.courant })
                    LigneTotal("Dépense totale", prel + cour, moy(cetteAnnee) { it.prelevement + it.courant }, gras = true)
                    LigneTotal("Épargne", ep, moy(cetteAnnee) { it.epargne })
                    LigneTotal(
                        "Argent de poche", adp, moy(moyAvecSalaire) { it.argentDePoche ?: 0.0 },
                        gras = true, couleur = if (adp < 0) Rouge else Vert,
                    )
                    if (salaire > 0) {
                        // Mêmes mois au numérateur et au dénominateur : ceux dont le salaire est connu.
                        val epS = avecSalaire.sumOf { it.epargne }
                        val depS = avecSalaire.sumOf { it.prelevement + it.courant }
                        Text(
                            "Taux d'épargne : ${pourcent(epS / salaire)} · dépenses : ${pourcent(depS / salaire)} du salaire",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "Colonne de droite : moyenne par mois" +
                            if (cetteAnnee.size < bilans.size) " (sans le mois en cours)." else ".",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Comparaison avec l'année précédente (moyennes mensuelles).
        val avant = complets(e.bilansAnnee(annee - 1))
        if (avant.isNotEmpty()) {
            item {
                Carte(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Par rapport à ${annee - 1} (moyenne mensuelle)", style = MaterialTheme.typography.titleMedium)
                        Comparaison("Prélèvements", moy(avant) { it.prelevement }, moy(cetteAnnee) { it.prelevement })
                        Comparaison("Dépenses courantes", moy(avant) { it.courant }, moy(cetteAnnee) { it.courant })
                        Comparaison("Épargne", moy(avant) { it.epargne }, moy(cetteAnnee) { it.epargne }, hausseBonne = true)
                        Comparaison(
                            "Salaire",
                            moy(avant.filter { it.salaire != null }) { it.salaire ?: 0.0 },
                            moy(cetteAnnee.filter { it.salaire != null }) { it.salaire ?: 0.0 },
                            hausseBonne = true,
                        )
                    }
                }
            }
        }

        item {
            Carte(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Mois par mois", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    GraphiqueAnnee(annee, bilans)
                    Legende()
                }
            }
        }

        item(key = "tableau") {
            Carte(Modifier.fillMaxWidth()) {
                val entete = MaterialTheme.typography.labelSmall
                val gris = MaterialTheme.colorScheme.onSurfaceVariant
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp)) {
                    Text("Mois", Modifier.weight(1.1f), style = entete, color = gris)
                    Text("Salaire", Modifier.weight(1.3f), style = entete, color = gris, textAlign = TextAlign.End)
                    Text("Dépense", Modifier.weight(1.3f), style = entete, color = gris, textAlign = TextAlign.End)
                    Text("Épargne", Modifier.weight(1.2f), style = entete, color = gris, textAlign = TextAlign.End)
                    Text("Poche", Modifier.weight(1.3f), style = entete, color = gris, textAlign = TextAlign.End)
                }
                bilans.forEach { b ->
                    val i = b.mois.takeLast(2).toInt() - 1
                    Filet(retrait = 16.dp)
                    Row(
                        Modifier.fillMaxWidth().clickable { versMois(b.mois) }.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(Modifier.weight(1.1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(nomsMoisCourts[i], style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            if (!b.archive) {
                                Spacer(Modifier.width(4.dp))
                                Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            }
                        }
                        Text(euroCourt(b.salaire), Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                        Text(euroCourt(b.depense), Modifier.weight(1.3f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                        Text(euroCourt(b.epargne), Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                        val adp = b.argentDePoche
                        Text(
                            euroCourt(adp),
                            Modifier.weight(1.3f),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End,
                            fontWeight = FontWeight.SemiBold,
                            color = if (adp != null && adp < 0) Rouge else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Toutes les années, pour voir la tendance.
        if (annees.size > 1) {
            item {
                Carte(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Toutes les années (moyenne par mois)", style = MaterialTheme.typography.titleMedium)
                        Row {
                            Text("Année", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            Text("Prélèv.", Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
                            Text("Dépense", Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
                            Text("Épargne", Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
                        }
                        annees.forEach { a ->
                            val l = e.bilansAnnee(a)
                            if (l.isNotEmpty()) {
                                Row(Modifier.clickable { decalerAnnee(a - annee) }) {
                                    Text(
                                        "$a (${l.size})",
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (a == annee) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    Text(euroCourt(l.sumOf { it.prelevement } / l.size), Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                                    Text(euroCourt(l.sumOf { it.depense } / l.size), Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                                    Text(euroCourt(l.sumOf { it.epargne } / l.size), Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun euroCourt(v: Double?): String = v?.let { String.format(FR, "%,.0f €", it) } ?: "—"

@Composable
private fun LigneTotal(nom: String, total: Double, moyenne: Double, gras: Boolean = false, couleur: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(nom, Modifier.weight(1f), fontWeight = if (gras) FontWeight.SemiBold else FontWeight.Normal)
        Text(
            euros(total),
            fontWeight = if (gras) FontWeight.SemiBold else FontWeight.Normal,
            color = couleur ?: MaterialTheme.colorScheme.onSurface,
        )
        Text(
            euroCourt(moyenne),
            Modifier.width(76.dp),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Comparaison(nom: String, avant: Double, apres: Double, hausseBonne: Boolean = false) {
    val ecart = if (avant > 0) apres / avant - 1 else null
    Row {
        Text(nom, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text("${euroCourt(avant)} → ${euroCourt(apres)}", style = MaterialTheme.typography.bodySmall)
        Text(
            pourcent(ecart, signe = true),
            Modifier.width(64.dp),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = when {
                ecart == null || abs(ecart) < 0.005 -> MaterialTheme.colorScheme.onSurfaceVariant
                (ecart > 0) == hausseBonne -> Vert
                else -> Rouge
            },
        )
    }
}

@Composable
private fun Legende() {
    val c = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val postes = couleursPostes()
        listOf("Prélèvements" to postes.prelevement, "Courant" to postes.courant, "Épargne" to postes.epargne, "Salaire" to c.onSurface).forEach { (n, col) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(col))
                Spacer(Modifier.width(4.dp))
                Text(n, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Barres empilées (prélèvements, courant, épargne) et trait du salaire pour chaque mois. */
@Composable
private fun GraphiqueAnnee(annee: Int, bilans: List<BilanMois>) {
    val parMois = bilans.associateBy { it.mois.takeLast(2).toInt() - 1 }
    val c = MaterialTheme.colorScheme
    val mesure = rememberTextMeasurer()
    val styleAxe = TextStyle(fontSize = 10.sp, color = c.onSurfaceVariant)
    val maxi = max(1.0, bilans.maxOf { max(it.salaire ?: 0.0, it.depense + it.epargne) })
    val postes = couleursPostes()
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val bas = size.height - 16.dp.toPx()
        val largeurCol = size.width / 12f
        val largeurBarre = largeurCol * 0.6f
        fun y(v: Double) = bas - (v / maxi * (bas - 4.dp.toPx())).toFloat()
        drawLine(c.outlineVariant, Offset(0f, bas), Offset(size.width, bas), strokeWidth = 1.dp.toPx())
        for (i in 0 until 12) {
            val x = i * largeurCol + (largeurCol - largeurBarre) / 2
            val b = parMois[i]
            if (b != null) {
                var haut = bas
                listOf(b.prelevement to postes.prelevement, b.courant to postes.courant, b.epargne to postes.epargne).forEach { (v, col) ->
                    if (v > 0) {
                        val h = bas - y(v)
                        drawRect(col, Offset(x, haut - h), Size(largeurBarre, h))
                        haut -= h
                    }
                }
                b.salaire?.let { s ->
                    val ys = y(s)
                    drawLine(c.onSurface, Offset(x - 2.dp.toPx(), ys), Offset(x + largeurBarre + 2.dp.toPx(), ys), strokeWidth = 2.dp.toPx())
                }
            }
            val t = mesure.measure(initialesMois[i], styleAxe)
            drawText(t, topLeft = Offset(i * largeurCol + (largeurCol - t.size.width) / 2, bas + 2.dp.toPx()))
        }
    }
}

// ---------------------------------------------------------------------------
// Prélèvements : évolution des prix
// ---------------------------------------------------------------------------

@Composable
internal fun DetailPrelevement(s: SuiviPrelevement, retour: () -> Unit, entete: Boolean = true) {
    val annees = s.parAnnee
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (entete) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = retour) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
                Column {
                    Text(s.categorie, style = MaterialTheme.typography.headlineSmall)
                    s.organisme?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item {
            Carte(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Aujourd'hui : ${euros(s.dernier.second)} par mois", style = MaterialTheme.typography.titleMedium)
                    val ev = s.evolution
                    Text(
                        "${moisLong(s.premier.first)} : ${euros(s.premier.second)}" +
                            (ev?.let { " → ${pourcent(it, signe = true)}" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = when {
                            ev == null || abs(ev) < 0.005 -> MaterialTheme.colorScheme.onSurface
                            ev > 0 -> Rouge
                            else -> Vert
                        },
                    )
                    Text(
                        "Payé au total : ${euros(s.points.sumOf { it.second })} sur ${s.points.size} mois",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        item {
            Carte(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Prix mensuel moyen par année", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    GraphiqueAnnees(s)
                }
            }
        }
        item {
            Carte(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Mois par mois", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    GraphiqueEscalier(s)
                }
            }
        }
        if (s.changements.isNotEmpty()) {
            item { TitreSection("Changements de prix") }
            items(s.changements.reversed()) { (m, ancien, nouveau) ->
                val ev = if (ancien > 0) nouveau / ancien - 1 else null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(moisLong(m), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${euros(ancien)} → ${euros(nouveau)}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        pourcent(ev, signe = true),
                        Modifier.width(72.dp),
                        textAlign = TextAlign.End,
                        fontWeight = FontWeight.SemiBold,
                        color = if ((ev ?: 0.0) > 0) Rouge else Vert,
                    )
                }
            }
        }
        item { TitreSection("Par année") }
        items(annees) { a ->
            Row {
                Text("${a.annee} (${a.nbMois} mois)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("moy. ${euros(a.moyenneMensuelle)}", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
                Text("total ${euroCourt(a.total)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Une barre par année (prix mensuel moyen), avec la hausse ou la baisse par rapport à l'année d'avant. */
@Composable
private fun GraphiqueAnnees(s: SuiviPrelevement) {
    val annees = s.parAnnee
    val c = MaterialTheme.colorScheme
    val mesure = rememberTextMeasurer()
    val styleAxe = TextStyle(fontSize = 11.sp, color = c.onSurfaceVariant)
    val styleValeur = TextStyle(fontSize = 11.sp, color = c.onSurface, fontWeight = FontWeight.SemiBold)
    val maxi = max(0.01, annees.maxOf { it.moyenneMensuelle })
    val rouge = Rouge
    val vert = Vert
    Canvas(Modifier.fillMaxWidth().height(200.dp)) {
        val bas = size.height - 18.dp.toPx()
        val hautUtile = bas - 34.dp.toPx()
        val n = annees.size
        val largeurCol = size.width / n
        val largeurBarre = minOf(largeurCol * 0.55f, 56.dp.toPx())
        drawLine(c.outlineVariant, Offset(0f, bas), Offset(size.width, bas), strokeWidth = 1.dp.toPx())
        annees.forEachIndexed { i, a ->
            val h = (a.moyenneMensuelle / maxi * hautUtile).toFloat()
            val x = i * largeurCol + (largeurCol - largeurBarre) / 2
            val ev = if (i > 0 && annees[i - 1].moyenneMensuelle > 0) a.moyenneMensuelle / annees[i - 1].moyenneMensuelle - 1 else null
            val couleur = when {
                ev == null || abs(ev) < 0.005 -> c.primary
                ev > 0 -> rouge
                else -> vert
            }
            drawRect(couleur, Offset(x, bas - h), Size(largeurBarre, h))
            val v = mesure.measure(String.format(FR, "%.2f €", a.moyenneMensuelle), styleValeur)
            drawText(v, topLeft = Offset(i * largeurCol + (largeurCol - v.size.width) / 2, bas - h - v.size.height - 2.dp.toPx()))
            if (ev != null && abs(ev) >= 0.005) {
                val p = mesure.measure(pourcent(ev, signe = true), styleAxe.copy(color = couleur, fontWeight = FontWeight.Bold))
                drawText(p, topLeft = Offset(i * largeurCol + (largeurCol - p.size.width) / 2, bas - h - v.size.height - p.size.height - 2.dp.toPx()))
            }
            val t = mesure.measure(a.annee.toString(), styleAxe)
            drawText(t, topLeft = Offset(i * largeurCol + (largeurCol - t.size.width) / 2, bas + 3.dp.toPx()))
        }
    }
}

/** Le prix de chaque mois, en escalier : on voit la date de chaque hausse. */
@Composable
private fun GraphiqueEscalier(s: SuiviPrelevement) {
    val pts = s.points
    val c = MaterialTheme.colorScheme
    val mesure = rememberTextMeasurer()
    val styleAxe = TextStyle(fontSize = 10.sp, color = c.onSurfaceVariant)
    val mini = pts.minOf { it.second }
    val maxi = pts.maxOf { it.second }
    val bas0 = if (maxi - mini < 0.01) mini * 0.8 else mini - (maxi - mini) * 0.2
    val haut0 = if (maxi - mini < 0.01) maxi * 1.2 + 0.01 else maxi + (maxi - mini) * 0.2
    val debut = YearMonth.parse(pts.first().first)
    val fin = YearMonth.parse(pts.last().first)
    val nbMois = (fin.year * 12 + fin.monthValue) - (debut.year * 12 + debut.monthValue) + 1
    Canvas(Modifier.fillMaxWidth().height(160.dp)) {
        val gauche = 44.dp.toPx()
        val bas = size.height - 16.dp.toPx()
        val largeur = size.width - gauche
        fun x(m: String): Float {
            val ym = YearMonth.parse(m)
            val i = (ym.year * 12 + ym.monthValue) - (debut.year * 12 + debut.monthValue)
            return gauche + i * largeur / nbMois
        }
        fun y(v: Double) = (bas - (v - bas0) / (haut0 - bas0) * (bas - 4.dp.toPx())).toFloat()
        // Repères : min et max.
        listOf(mini, maxi).distinct().forEach { v ->
            drawLine(c.outlineVariant, Offset(gauche, y(v)), Offset(size.width, y(v)), strokeWidth = 0.5.dp.toPx())
            val t = mesure.measure(String.format(FR, "%.2f", v), styleAxe)
            drawText(t, topLeft = Offset(0f, y(v) - t.size.height / 2))
        }
        // Escalier.
        val chemin = Path()
        pts.forEachIndexed { i, (m, v) ->
            val xd = x(m)
            val xf = if (i < pts.lastIndex) x(pts[i + 1].first) else gauche + largeur
            if (i == 0) chemin.moveTo(xd, y(v)) else chemin.lineTo(xd, y(v))
            chemin.lineTo(xf, y(v))
        }
        drawPath(chemin, c.primary, style = Stroke(width = 2.5.dp.toPx()))
        // Années sur l'axe.
        (debut.year..fin.year).forEach { an ->
            val m = if (an == debut.year) debut.toString() else String.format(Locale.ROOT, "%04d-01", an)
            val t = mesure.measure(an.toString(), styleAxe)
            val xa = x(m)
            drawLine(c.outlineVariant, Offset(xa, bas), Offset(xa, bas + 3.dp.toPx()))
            drawText(t, topLeft = Offset(minOf(xa, size.width - t.size.width), bas + 2.dp.toPx()))
        }
    }
}
