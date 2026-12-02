package fr.rbb.tableaudebord.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.ui.screens.EcranAgenda
import fr.rbb.tableaudebord.ui.screens.EcranDocuments
import fr.rbb.tableaudebord.ui.screens.EcranFinance
import fr.rbb.tableaudebord.ui.screens.EcranAujourdhui
import fr.rbb.tableaudebord.ui.screens.EcranPdf
import fr.rbb.tableaudebord.ui.screens.EcranTaches
import fr.rbb.tableaudebord.ui.theme.TdbTheme

private enum class Onglet(val route: String, val titre: String, val icone: ImageVector) {
    Accueil("accueil", "Aujourd'hui", Icons.Outlined.Today),
    Taches("taches", "Tâches", Icons.Outlined.Checklist),
    Agenda("agenda", "Agenda", Icons.Outlined.CalendarMonth),
    Documents("documents", "Documents", Icons.Outlined.Folder),
    Finance("finance", "Finance", Icons.Outlined.Savings),
}

/** Page des actualités, ouverte depuis le fil (pas d'onglet à elle). */
private const val ROUTE_EXPEDITEURS = "expediteurs"
private const val ROUTE_SUIVI = "suivi"
private const val ROUTE_PROGRAMMES = "programmes"

class MainActivity : FragmentActivity() {

    private val vm: AppViewModel by viewModels()
    /** Le même que celui de l'onglet Finance (même propriétaire : l'activité). */
    private val vmFinance: FinanceViewModel by viewModels()
    private var deverrouille by mutableStateOf(false)
    private var quitteA = 0L
    private var premiereSynchroFaite = false

    private val consentement = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.apresConsentement(this, r.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) recevoirPartage(intent)
        // Rotation de l'écran : on ne redemande pas l'empreinte.
        deverrouille = savedInstanceState?.getBoolean("deverrouille") ?: false
        premiereSynchroFaite = savedInstanceState?.getBoolean("synchro") ?: false
        // Pas de capture d'écran ni d'aperçu dans les applis récentes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            TdbTheme {
                if (!deverrouille) {
                    EcranVerrou(this) { surDeverrouillage() }
                } else {
                    val pi by vm.consentement.collectAsStateWithLifecycle()
                    LaunchedEffect(pi) {
                        pi?.let {
                            vm.consentementLance()
                            consentement.launch(IntentSenderRequest.Builder(it.intentSender).build())
                        }
                    }
                    Racine(vm, actualiser = { vm.actualiser(this) })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        recevoirPartage(intent)
    }

    /** « Partager → Tableau de bord » depuis Fichiers, Galerie, Gmail… */
    private fun recevoirPartage(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        // Même écran, deux entrées dans « Partager » : relevé bancaire ou dépôt pour Claude.
        vm.preparerDepot(uris)
    }

    private fun surDeverrouillage() {
        deverrouille = true
        if (!premiereSynchroFaite) {
            premiereSynchroFaite = true
            vm.synchroniser(this)
        }
    }

    override fun onStart() {
        super.onStart()
        (application as fr.rbb.tableaudebord.TdbApp).auPremierPlan = true
        if (deverrouille && quitteA > 0 && SystemClock.elapsedRealtime() - quitteA > Config.VERROU_APRES_MS) {
            deverrouille = false
            premiereSynchroFaite = false // nouvelle ouverture = nouvelle synchro
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("deverrouille", deverrouille)
        outState.putBoolean("synchro", premiereSynchroFaite)
    }

    override fun onStop() {
        super.onStop()
        (application as fr.rbb.tableaudebord.TdbApp).auPremierPlan = false
        quitteA = SystemClock.elapsedRealtime()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Racine(vm: AppViewModel, actualiser: () -> Unit) {
    val contexte = LocalContext.current
    val nav = rememberNavController()
    val vue by vm.vue.collectAsStateWithLifecycle()
    val synchro by vm.synchro.collectAsStateWithLifecycle()
    val agenda by vm.agenda.collectAsStateWithLifecycle()
    val docs by vm.docs.collectAsStateWithLifecycle()
    val questions by vm.questions.collectAsStateWithLifecycle()
    val pdf by vm.pdf.collectAsStateWithLifecycle()
    val aDeposer by vm.aDeposer.collectAsStateWithLifecycle()
    val vmFinance: FinanceViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val tris by vm.tris.collectAsStateWithLifecycle()
    val analyseFin by vmFinance.analyse.collectAsStateWithLifecycle()
    val etatArchives by vm.archives.collectAsStateWithLifecycle()
    val etatSuivi by vm.suiviAdmin.collectAsStateWithLifecycle()
    val salairesFin by vmFinance.salaires.collectAsStateWithLifecycle()
    val themes by vm.themes.collectAsStateWithLifecycle()
    val jetons by vm.jetons.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var reglagesTris by remember { mutableStateOf(false) }
    if (reglagesTris) {
        DialogueTris(
            jetons,
            enregistrer = vm::enregistrerJeton,
            idTri = vm::idTri,
            enregistrerAdresse = vm::enregistrerAdresseTri,
            fermer = { reglagesTris = false },
        )
    }
    var consignes by remember { mutableStateOf(false) }
    var reglageMaj by remember { mutableStateOf(false) }
    val etatMaj by vm.maj.collectAsStateWithLifecycle()
    if (reglageMaj) {
        fr.rbb.tableaudebord.ui.screens.DialogueMaj(
            etat = etatMaj,
            versionActuelle = vm.versionActuelle,
            automatique = vm.majAutomatique,
            autorisee = vm.majAutorisee(),
            verifier = vm::verifierMaj,
            installer = vm::installerMaj,
            changerAuto = vm::changerMajAuto,
            fermer = { reglageMaj = false },
        )
    }
    if (consignes) DialogueConsignes(vm, fermer = { consignes = false })
    val infoBoite by vm.boite.collectAsStateWithLifecycle()
    val testBoite by vm.testBoite.collectAsStateWithLifecycle()
    val releve by vm.etatReleve.collectAsStateWithLifecycle()
    var reglageBoite by remember { mutableStateOf(false) }
    var reglageNotifs by remember { mutableStateOf(false) }
    var reglageReveil by remember { mutableStateOf(false) }
    val meteo by vm.meteo.collectAsStateWithLifecycle()
    var choixVille by remember { mutableStateOf(false) }
    if (choixVille) {
        fr.rbb.tableaudebord.ui.screens.DialogueVille(
            actuelle = meteo.ville,
            chercher = vm::chercherVilles,
            choisir = vm::choisirVille,
            fermer = { choixVille = false },
        )
    }
    if (reglageReveil) fr.rbb.tableaudebord.ui.screens.DialogueReveil(fermer = { reglageReveil = false })
    val notifs by vm.notifs.collectAsStateWithLifecycle()
    val tempo by vm.tempo.collectAsStateWithLifecycle()

    // Android 13+ : demander une fois l'autorisation d'afficher des notifications.
    val demandeNotifs = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { vm.rafraichirReglagesNotifs() }
    LaunchedEffect(Unit) {
        val app = contexte.applicationContext as fr.rbb.tableaudebord.TdbApp
        if (android.os.Build.VERSION.SDK_INT >= 33 && !fr.rbb.tableaudebord.notif.Notifs.autorisees(contexte) &&
            !app.reglagesNotifs.permissionDemandee
        ) {
            app.reglagesNotifs.permissionDemandee = true
            demandeNotifs.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (reglageNotifs) {
        fr.rbb.tableaudebord.ui.screens.DialogueNotifications(
            r = notifs,
            changer = { a, b, c -> vm.changerNotifs(a, b, c) },
            tester = vm::notificationTest,
            fermer = { reglageNotifs = false },
            changerSuivi = vm::changerNotifSuivi,
        )
    }

    // Relevés partagés depuis une autre appli : on ouvre Finance → Analyse pour confirmer.
    val relevesAImporter by vmFinance.aImporter.collectAsStateWithLifecycle()
    val relevesRefuses by vmFinance.refuses.collectAsStateWithLifecycle()
    LaunchedEffect(relevesAImporter.isNotEmpty() || relevesRefuses.isNotEmpty()) {
        if ((relevesAImporter.isNotEmpty() || relevesRefuses.isNotEmpty()) && nav.currentDestination?.route != Onglet.Finance.route) {
            nav.navigate(Onglet.Finance.route) { launchSingleTop = true }
        }
    }
    // Fichiers partagés depuis une autre appli : on ouvre l'onglet Documents pour confirmer.
    LaunchedEffect(aDeposer.isNotEmpty()) {
        if (aDeposer.isNotEmpty() && nav.currentDestination?.route != Onglet.Documents.route) {
            nav.navigate(Onglet.Documents.route) { launchSingleTop = true }
        }
    }
    val snack = remember { SnackbarHostState() }
    var retoursEnAttente by remember { mutableStateOf(false) }

    LaunchedEffect(synchro.message) {
        synchro.message?.let { snack.showSnackbar(it) }
    }
    LaunchedEffect(synchro.enCours, questions) {
        retoursEnAttente = (contexte.applicationContext as fr.rbb.tableaudebord.TdbApp).depot.retoursEnAttente
    }

    val ouvert = pdf
    if (ouvert != null) {
        BackHandler { vm.fermerPdf() }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(ouvert.second, maxLines = 1) },
                    navigationIcon = {
                        IconButton(onClick = { vm.fermerPdf() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Fermer")
                        }
                    },
                    actions = {
                        IconButton(onClick = { partager(contexte, ouvert.first, ouvert.second) }) {
                            Icon(Icons.Outlined.Share, contentDescription = "Partager")
                        }
                        IconButton(onClick = { ouvrirAvecAutreAppli(contexte, ouvert.first) }) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Ouvrir avec une autre appli")
                        }
                    },
                )
            },
        ) { marges ->
            Box(Modifier.padding(marges)) { EcranPdf(ouvert.first) }
        }
        return
    }

    val entree by nav.currentBackStackEntryAsState()
    val routeCourante = entree?.destination?.route

    if (reglageBoite) {
        fr.rbb.tableaudebord.ui.screens.DialogueBoite(
            info = infoBoite,
            test = testBoite,
            nbExpediteurs = vue.expediteurs.size,
            tester = vm::testerBoite,
            enregistrer = vm::enregistrerBoite,
            retirer = vm::retirerBoite,
            releverMaintenant = vm::releverMaintenant,
            versExpediteurs = { reglageBoite = false; nav.navigate(ROUTE_EXPEDITEURS) { launchSingleTop = true } },
            fermer = { reglageBoite = false },
        )
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            if (routeCourante == ROUTE_EXPEDITEURS) "Expéditeurs à prévenir"
                            else if (routeCourante == ROUTE_SUIVI) "Suivi administratif"
                            else if (routeCourante == ROUTE_PROGRAMMES) "Tâches planifiées"
                            else Onglet.entries.firstOrNull { it.route == routeCourante }?.titre ?: "Tableau de bord",
                        )
                    },
                    actions = {
                        IconButton(onClick = actualiser, enabled = !synchro.enCours) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Actualiser et lancer les tris de Claude")
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Menu") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Suivi administratif" + if (etatSuivi.rappels.isNotEmpty()) " (${etatSuivi.rappels.size})" else "") },
                                    onClick = { menu = false; nav.navigate(ROUTE_SUIVI) { launchSingleTop = true } },
                                )
                                DropdownMenuItem(
                                    text = { Text("Tâches planifiées") },
                                    onClick = { menu = false; nav.navigate(ROUTE_PROGRAMMES) { launchSingleTop = true } },
                                )
                                DropdownMenuItem(
                                    text = { Text("Tris de Claude…") },
                                    onClick = { menu = false; reglagesTris = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Consignes pour Claude…") },
                                    onClick = { menu = false; consignes = true },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (etatMaj.disponible != null) "Mises à jour… (n°${etatMaj.disponible!!.numero} dispo)" else "Mises à jour…") },
                                    onClick = { menu = false; vm.verifierMaj(); reglageMaj = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Réveil…") },
                                    onClick = { menu = false; reglageReveil = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Notifications…") },
                                    onClick = { menu = false; vm.rafraichirReglagesNotifs(); reglageNotifs = true },
                                )
                                if (Config.PROFIL == "romain") {
                                    DropdownMenuItem(
                                        text = { Text("Boîte La Poste…") },
                                        onClick = { menu = false; reglageBoite = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Expéditeurs à prévenir") },
                                        onClick = { menu = false; nav.navigate(ROUTE_EXPEDITEURS) { launchSingleTop = true } },
                                    )
                                }
                            }
                        }
                    },
                )
                if (synchro.enCours) LinearProgressIndicator(Modifier.fillMaxWidth())
                (if (releve.enCours) releve.message else tris)?.let { t ->
                    Text(
                        t,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .clickable { vm.oublierEtatTris() }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar {
                Onglet.entries.forEach { o ->
                    NavigationBarItem(
                        selected = routeCourante == o.route,
                        onClick = {
                            nav.navigate(o.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            if (o == Onglet.Taches && vue.aTraiter.isNotEmpty()) {
                                androidx.compose.material3.BadgedBox(badge = {
                                    androidx.compose.material3.Badge { Text(vue.aTraiter.size.toString()) }
                                }) { Icon(o.icone, contentDescription = o.titre) }
                            } else {
                                Icon(o.icone, contentDescription = o.titre)
                            }
                        },
                        label = { Text(o.titre) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { marges ->
        NavHost(nav, startDestination = Onglet.Accueil.route, modifier = Modifier.padding(marges).fillMaxSize()) {
            composable(Onglet.Accueil.route) {
                val fin by vmFinance.etat.collectAsStateWithLifecycle()
                EcranAujourdhui(
                    vue = vue,
                    agenda = agenda,
                    finance = fin?.bilan(fr.rbb.tableaudebord.data.DepotFinance.moisCourant()),
                    tempo = tempo,
                    meteo = meteo,
                    rafraichirMeteo = { vm.rafraichirMeteo() },
                    choisirVille = { choixVille = true },
                    questions = questions,
                    retoursEnAttente = retoursEnAttente,
                    versTaches = { nav.navigate(Onglet.Taches.route) { launchSingleTop = true } },
                    versFinance = { nav.navigate(Onglet.Finance.route) { launchSingleTop = true } },
                    ouvrirDocument = { id, titre ->
                        val f = DriveFichier(id, titre, if (titre.endsWith(".pdf", true)) "application/pdf" else "")
                        vm.telecharger(f) { fichier ->
                            if (f.estPdf) vm.ouvrirPdf(fichier, titre) else ouvrirAvecAutreAppli(contexte, fichier)
                        }
                    },
                    poser = vm::poserQuestion,
                    extra = fr.rbb.tableaudebord.ui.screens.FilFinance(
                        alertes = analyseFin.nonLues,
                        conseils = analyseFin.analyse?.conseils.orEmpty(),
                        aClasser = etatArchives.journal?.aClasser?.size ?: 0,
                        rappels = etatSuivi.rappels,
                        bulletin = salairesFin.nouveau,
                        variationBulletin = salairesFin.nouveau?.let { b -> salairesFin.analyse?.let { fr.rbb.tableaudebord.data.variationNet(it, b) } },
                    ),
                    versSalaire = {
                        vmFinance.ouvrirSalaire()
                        nav.navigate(Onglet.Finance.route) { launchSingleTop = true }
                    },
                    versSuivi = { nav.navigate(ROUTE_SUIVI) { launchSingleTop = true } },
                    versAnalyse = {
                        vmFinance.ouvrirAnalyse()
                        nav.navigate(Onglet.Finance.route) { launchSingleTop = true }
                    },
                    versArchives = {
                        vm.afficherArchives(true, fr.rbb.tableaudebord.data.DepotArchives.NOM_A_CLASSER)
                        nav.navigate(Onglet.Documents.route) { launchSingleTop = true }
                    },
                    marquerAlerte = vmFinance::marquerAlerte,
                )
            }
            composable(ROUTE_PROGRAMMES) {
                val etatProgrammes by vm.programmes.collectAsStateWithLifecycle()
                val jetonsTris by vm.jetons.collectAsStateWithLifecycle()
                fr.rbb.tableaudebord.ui.screens.EcranProgrammes(
                    etat = etatProgrammes,
                    relaisPret = jetonsTris.isNotEmpty() && vm.relaisPret,
                    prochain = remember(etatProgrammes.programmes) { vm.prochainProgramme() },
                    nouveau = vm::nouveauProgramme,
                    sauver = vm::sauverProgramme,
                    supprimer = vm::supprimerProgramme,
                    lancer = vm::lancerProgramme,
                    configurerRelais = { reglagesTris = true },
                )
            }
            composable(ROUTE_SUIVI) {
                fr.rbb.tableaudebord.ui.screens.EcranSuivi(
                    etat = etatSuivi,
                    marquer = vm::marquerSuivi,
                    demanderResiliation = vm::demanderResiliation,
                    annulerDemande = vm::annulerDemande,
                )
            }
            composable(ROUTE_EXPEDITEURS) {
                val faits by vm.expediteursFaits.collectAsStateWithLifecycle()
                fr.rbb.tableaudebord.ui.screens.EcranExpediteurs(vue.expediteurs.map { it.first }, faits, vm::cocherExpediteur)
            }
            composable(Onglet.Taches.route) {
                EcranTaches(vue.taches, marquer = vm::marquer, annuler = vm::annuler)
            }
            composable(Onglet.Agenda.route) {
                EcranAgenda(agenda, vue.echeances.map { it.first })
            }
            composable(Onglet.Documents.route) {
                BackHandler(enabled = docs.pile.size > 1 || docs.recherche.isNotEmpty()) { vm.remonter() }
                EcranDocuments(
                    etat = docs,
                    ouvrirDossier = vm::ouvrirDossier,
                    remonter = { vm.remonter() },
                    chercher = vm::chercher,
                    telecharger = vm::telecharger,
                    ouvrirPdf = vm::ouvrirPdf,
                    aDeposer = aDeposer,
                    preparerDepot = vm::preparerDepot,
                    deposer = vm::deposer,
                    retirerDuDepot = vm::retirerDuDepot,
                    annulerDepot = vm::annulerDepot,
                    archives = etatArchives,
                    afficherArchives = { vm.afficherArchives(it) },
                    themes = themes,
                    chargerThemes = vm::chargerThemes,
                    reclasser = vm::reclasser,
                    annulerClassement = vm::annulerClassement,
                    retirerCorrection = vm::retirerCorrection,
                )
            }
            composable(Onglet.Finance.route) {
                EcranFinance(vmFinance, deposer = { vm.preparerDepot(it) })
            }
        }
    }
}

/** Jetons des tâches planifiées de Claude : le bouton Actualiser lance les tris qui en ont un. */
@Composable
private fun DialogueTris(
    jetons: Set<String>,
    enregistrer: (String, String?) -> Unit,
    idTri: (String) -> String,
    enregistrerAdresse: (String, String) -> Boolean,
    fermer: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Tris de Claude") },
        text = {
            androidx.compose.foundation.layout.Column(
                Modifier.defilement(),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Avec un jeton, le bouton Actualiser lance aussi le tri. Pour l'obtenir, sur claude.ai/code/routines : " +
                        "ouvre la tâche, menu ⋮ → Modifier, ligne Déclencheur → + → API → Générer un jeton, " +
                        "puis copie le jeton (sk-ant-oat01-…). Il n'est affiché qu'une fois.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Chaque lancement consomme ton forfait Claude comme un tri normal. Pas de relance à moins de 10 minutes d'intervalle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Config.TRIS.keys.forEach { b ->
                    var saisie by remember { mutableStateOf("") }
                    Text(
                        "Tri ${AppViewModel.nomBoite(b)}" + if (b in jetons) " · jeton enregistré ✓" else "",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    run {
                        // Adresse de lancement de la tâche relais (affichée avec le jeton) : remplace celle d'origine.
                        var adresse by remember { mutableStateOf("") }
                        var id by remember { mutableStateOf(idTri(b)) }
                        var refus by remember { mutableStateOf(false) }
                        Text(
                            if (id.isEmpty()) "Adresse de lancement : pas encore enregistrée" else "Tâche : $id ✓",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        androidx.compose.material3.OutlinedTextField(
                            value = adresse,
                            onValueChange = { adresse = it; refus = false },
                            singleLine = true,
                            isError = refus,
                            label = { Text("Adresse de lancement (…/trig_…/fire)") },
                            supportingText = if (refus) ({ Text("Aucun identifiant trig_… dans ce texte.") }) else null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        androidx.compose.material3.TextButton(
                            enabled = adresse.isNotBlank(),
                            onClick = {
                                if (enregistrerAdresse(b, adresse)) { id = idTri(b); adresse = "" } else refus = true
                            },
                        ) { Text("Enregistrer l'adresse") }
                    }
                    androidx.compose.material3.OutlinedTextField(
                        value = saisie,
                        onValueChange = { saisie = it },
                        singleLine = true,
                        placeholder = { Text(if (b in jetons) "Coller un nouveau jeton" else "sk-ant-oat01-…") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.TextButton(
                            enabled = saisie.trim().startsWith("sk-ant-"),
                            onClick = { enregistrer(b, saisie.trim()); saisie = "" },
                        ) { Text("Enregistrer") }
                        if (b in jetons) {
                            androidx.compose.material3.TextButton(onClick = { enregistrer(b, null) }) { Text("Supprimer") }
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = fermer) { Text("Fermer") } },
    )
}

/** Consignes à coller dans les tâches planifiées Claude (tri du matin, archivage de la semaine), avec les dossiers Drive de cette appli. */
@Composable
private fun DialogueConsignes(vm: AppViewModel, fermer: () -> Unit) {
    val contexte = LocalContext.current
    var textes by remember { mutableStateOf<Pair<String, String>?>(null) }
    var echec by remember { mutableStateOf(false) }
    var archivage by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        textes = vm.consignes()
        echec = textes == null
    }
    val texte = textes?.let { if (archivage) it.second else it.first }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Consignes pour Claude") },
        text = {
            androidx.compose.foundation.layout.Column(
                Modifier.defilement(),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            ) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(selected = !archivage, onClick = { archivage = false }, label = { Text("Relais à coller") })
                    androidx.compose.material3.FilterChip(selected = archivage, onClick = { archivage = true }, label = { Text("Aperçu du tri") })
                }
                Text(
                    if (archivage) {
                        "Ce que l'appli envoie au relais quand le tri de la boîte mail se lance (lecture seule : les consignes sont dans l'appli)."
                    } else {
                        "Une seule tâche Claude suffit, sans horaire : l'appli décide quand elle tourne et lui envoie la consigne. " +
                            "Sur claude.ai/code/routines : Nouvelle tâche, connecteurs Gmail, Google Drive et Google Calendar, colle ce texte comme consigne, " +
                            "sans horaire. Puis Déclencheur → + → API → générer un jeton, et dans l'appli menu ⋮ → Tris de Claude… pour coller l'adresse et le jeton. " +
                            "Les horaires se règlent ensuite dans menu ⋮ → Tâches planifiées."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                when {
                    texte != null -> Text(
                        texte,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                    )
                    echec -> Text("Impossible de préparer les dossiers Drive. Vérifie la connexion Google puis réessaie.")
                    else -> LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = texte != null,
                onClick = {
                    val cb = contexte.getSystemService(android.content.ClipboardManager::class.java)
                    cb.setPrimaryClip(android.content.ClipData.newPlainText("Consigne", texte))
                    android.widget.Toast.makeText(contexte, "Consigne copiée", android.widget.Toast.LENGTH_SHORT).show()
                },
            ) { Text("Copier") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = fermer) { Text("Fermer") } },
    )
}

@Composable
private fun Modifier.defilement(): Modifier =
    this.verticalScroll(androidx.compose.foundation.rememberScrollState())
