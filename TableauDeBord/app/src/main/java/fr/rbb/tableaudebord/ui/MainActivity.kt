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
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ForwardToInbox
import androidx.compose.material.icons.outlined.MarkunreadMailbox
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Psychology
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

internal enum class Onglet(val route: String, val titre: String, val icone: ImageVector, val iconeActive: ImageVector) {
    Accueil("accueil", "Aujourd'hui", Icons.Outlined.Today, Icons.Filled.Today),
    Taches("taches", "Tâches", Icons.Outlined.Checklist, Icons.Filled.Checklist),
    Agenda("agenda", "Agenda", Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth),
    Documents("documents", "Documents", Icons.Outlined.Folder, Icons.Filled.Folder),
    Finance("finance", "Finance", Icons.Outlined.Savings, Icons.Filled.Savings),
}

/** Pages sans onglet, ouvertes depuis la page « Plus » ou le fil. */
private const val ROUTE_EXPEDITEURS = "expediteurs"
private const val ROUTE_SUIVI = "suivi"
private const val ROUTE_PROGRAMMES = "programmes"
private const val ROUTE_PLUS = "plus"
private const val ROUTE_MAISON = "maison"
private const val ROUTE_SKILLS = "skills"
private const val ROUTE_REGLAGES_CLAUDE = "reglages_claude"
private const val ROUTE_IMPRIMER = "imprimer"

private val TITRES_SOUS_PAGES = mapOf(
    ROUTE_EXPEDITEURS to "Expéditeurs à prévenir",
    ROUTE_SUIVI to "Suivi administratif",
    ROUTE_PROGRAMMES to "Tâches planifiées",
    ROUTE_PLUS to "Plus",
    ROUTE_MAISON to "Maison",
    ROUTE_IMPRIMER to "À imprimer",
    ROUTE_SKILLS to "Skills de Claude",
    ROUTE_REGLAGES_CLAUDE to "Réglages par Claude",
)

private val formatDateDuJour = java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.FRENCH)

private fun salutation(heure: Int = java.time.LocalTime.now().hour) = when (heure) {
    in 5..11 -> "Bonjour"
    in 12..17 -> "Bon après-midi"
    else -> "Bonsoir"
}

/** « 7h00 · du lundi au vendredi », ou « Désactivé ». */
private fun resumeReveil(c: fr.rbb.tableaudebord.reveil.ConfigReveil): String {
    if (!c.actif || c.jours.isEmpty()) return "Désactivé · il sonne puis te lit le récap du jour"
    val noms = listOf("lun", "mar", "mer", "jeu", "ven", "sam", "dim")
    val jours = when (c.jours) {
        setOf(1, 2, 3, 4, 5, 6, 7) -> "tous les jours"
        setOf(1, 2, 3, 4, 5) -> "du lundi au vendredi"
        setOf(6, 7) -> "le week-end"
        else -> c.jours.sorted().joinToString(" ") { noms[it - 1] }
    }
    return "${c.heure.hour}h" + "%02d".format(c.heure.minute) + " · " + jours
}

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
        if (savedInstanceState == null) {
            recevoirPartage(intent)
            intent?.getStringExtra(fr.rbb.tableaudebord.notif.Cible.EXTRA)?.let { vm.cibleDemandee.value = it }
        }
        // Rotation de l'écran : on ne redemande pas l'empreinte. Mais si Android a tué l'appli pendant qu'elle était
        // en arrière-plan, l'état restauré est horodaté : au-delà du délai du verrou, l'empreinte est redemandée.
        val vuA = savedInstanceState?.getLong("vuA") ?: 0L
        val ecart = SystemClock.elapsedRealtime() - vuA
        deverrouille = savedInstanceState?.getBoolean("deverrouille") == true && vuA > 0 && ecart in 0..Config.VERROU_APRES_MS
        premiereSynchroFaite = savedInstanceState?.getBoolean("synchro") ?: false
        // Pas de capture d'écran ni d'aperçu dans les applis récentes.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            TdbTheme {
                // Page ouverte, dialogue et texte en cours de saisie sont gardés pendant le verrou : après une minute
                // dans une autre appli, on retrouve l'écran tel qu'on l'avait laissé.
                val garde = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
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
                    garde.SaveableStateProvider("racine") {
                        Racine(vm, actualiser = { vm.actualiser(this) })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        recevoirPartage(intent)
        intent.getStringExtra(fr.rbb.tableaudebord.notif.Cible.EXTRA)?.let { vm.cibleDemandee.value = it }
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

    override fun onResume() {
        super.onResume()
        // Retour des réglages Android : l'état « notifications bloquées » est relu.
        vm.rafraichirReglagesNotifs()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("deverrouille", deverrouille)
        outState.putLong("vuA", SystemClock.elapsedRealtime())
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
    // Documents à imprimer : un fichier Drive est téléchargé puis imprimé tel quel (PDF) ;
    // un document de Claude est mis en page par l'appli puis passé au service d'impression d'Android.
    val imprimerDoc: (fr.rbb.tableaudebord.model.Impression) -> Unit = { i ->
        val nom = fr.rbb.tableaudebord.data.Impressions.nomFichier(i)
        val id = i.driveId
        if (!id.isNullOrBlank() && i.contenu.isNullOrBlank() && i.lettre == null) {
            vm.telecharger(DriveFichier(id, "$nom.pdf", "application/pdf")) { fichier ->
                if (estUnPdf(fichier)) fr.rbb.tableaudebord.ui.screens.Imprimante.imprimerPdf(contexte, nom, fichier)
                else ouvrirAvecAutreAppli(contexte, fichier)
            }
        } else {
            fr.rbb.tableaudebord.ui.screens.Imprimante.imprimerHtml(contexte, nom, fr.rbb.tableaudebord.data.Impressions.html(i), i.paysage)
        }
    }
    val aDeposer by vm.aDeposer.collectAsStateWithLifecycle()
    val vmFinance: FinanceViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val vmMaison: MaisonViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val vueMaison by vmMaison.vue.collectAsStateWithLifecycle()
    val reglagesSkills by vm.skills.collectAsStateWithLifecycle()
    val journalReglages by vm.journalReglages.collectAsStateWithLifecycle()
    val etatsEnvoi by vm.etatsEnvoi.collectAsStateWithLifecycle()
    val alertesDossiers by vm.alertesDossiers.collectAsStateWithLifecycle()
    val mailsModifies by vm.mailsModifies.collectAsStateWithLifecycle()
    val tris by vm.tris.collectAsStateWithLifecycle()
    val analyseFin by vmFinance.analyse.collectAsStateWithLifecycle()
    val etatArchives by vm.archives.collectAsStateWithLifecycle()
    val etatSuivi by vm.suiviAdmin.collectAsStateWithLifecycle()
    val salairesFin by vmFinance.salaires.collectAsStateWithLifecycle()
    val themes by vm.themes.collectAsStateWithLifecycle()
    val jetons by vm.jetons.collectAsStateWithLifecycle()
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
    var reglageCouple by remember { mutableStateOf(false) }
    val appCouple = contexte.applicationContext as fr.rbb.tableaudebord.TdbApp
    var versionCouple by remember { mutableStateOf(0) }
    if (reglageCouple) {
        fr.rbb.tableaudebord.ui.screens.DialogueCouple(
            reglages = appCouple.commun.reglages,
            dossier = appCouple.commun.dossierActuel,
            fermer = { reglageCouple = false },
            valider = { appCouple.commun.reglages = it; versionCouple++; reglageCouple = false; vm.synchroniserCouple() },
        )
    }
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
            changerClaude = vm::changerNotifClaude,
        )
    }

    // Aller sur un onglet : les pages ouvertes par-dessus (Plus, Suivi…) sont d'abord fermées. Sinon la navigation
    // les range sous l'onglet du dessous et les rouvre à sa place quand on le redemande.
    val allerOnglet: (String) -> Unit = { route ->
        while (nav.currentDestination?.route in TITRES_SOUS_PAGES) {
            if (!nav.popBackStack()) break
        }
        nav.navigate(route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    // Notification touchée : ouvrir l'endroit qu'elle concerne.
    val cible by vm.cibleDemandee.collectAsStateWithLifecycle()
    LaunchedEffect(cible) {
        val c = cible ?: return@LaunchedEffect
        vm.cibleDemandee.value = null
        val finance = Onglet.Finance.route
        when {
            c == "aujourdhui" || c == "mails" -> allerOnglet(Onglet.Accueil.route)
            c == "taches" -> allerOnglet(Onglet.Taches.route)
            c.startsWith("tache:") || c.startsWith("dossier:") || c.startsWith("liste:") -> {
                vm.focusTaches.value = c
                allerOnglet(Onglet.Taches.route)
            }
            c == "agenda" -> allerOnglet(Onglet.Agenda.route)
            c == "documents" -> allerOnglet(Onglet.Documents.route)
            c == "finance" -> allerOnglet(finance)
            c == "factures" -> { vmFinance.ouvrirOnglet(FinanceViewModel.ONGLET_FACTURES); allerOnglet(finance) }
            c == "analyse" || c == "energie" -> { vmFinance.ouvrirAnalyse(); allerOnglet(finance) }
            c == "salaire" -> { vmFinance.ouvrirSalaire(); allerOnglet(finance) }
            c == "suivi" -> nav.navigate(ROUTE_SUIVI) { launchSingleTop = true }
            c == "reglages_claude" -> nav.navigate(ROUTE_REGLAGES_CLAUDE) { launchSingleTop = true }
            c == "imprimer" -> nav.navigate(ROUTE_IMPRIMER) { launchSingleTop = true }
        }
    }

    // Relevés partagés depuis une autre appli : on ouvre Finance → Analyse pour confirmer.
    val relevesAImporter by vmFinance.aImporter.collectAsStateWithLifecycle()
    val relevesRefuses by vmFinance.refuses.collectAsStateWithLifecycle()
    LaunchedEffect(relevesAImporter.isNotEmpty() || relevesRefuses.isNotEmpty()) {
        if ((relevesAImporter.isNotEmpty() || relevesRefuses.isNotEmpty()) && nav.currentDestination?.route != Onglet.Finance.route) {
            allerOnglet(Onglet.Finance.route)
        }
    }
    // Fichiers partagés depuis une autre appli : on ouvre l'onglet Documents pour confirmer.
    LaunchedEffect(aDeposer.isNotEmpty()) {
        if (aDeposer.isNotEmpty() && nav.currentDestination?.route != Onglet.Documents.route) {
            allerOnglet(Onglet.Documents.route)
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
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BarreHaut(
                route = routeCourante,
                synchroEnCours = synchro.enCours,
                majDisponible = etatMaj.disponible != null,
                bandeau = if (releve.enCours) releve.message else tris,
                retour = { nav.popBackStack() },
                actualiser = actualiser,
                versPlus = { nav.navigate(ROUTE_PLUS) { launchSingleTop = true } },
                oublierBandeau = { vm.oublierEtatTris() },
            )
        },
        bottomBar = {
            BarreBas(routeCourante, vue.aTraiter.size, allerOnglet)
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
                    versTaches = { allerOnglet(Onglet.Taches.route) },
                    versAgenda = { allerOnglet(Onglet.Agenda.route) },
                    versFinance = { allerOnglet(Onglet.Finance.route) },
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
                        allerOnglet(Onglet.Finance.route)
                    },
                    versSuivi = { nav.navigate(ROUTE_SUIVI) { launchSingleTop = true } },
                    rappelFait = { vm.terminer(it) },
                    masquerCarte = { vm.terminer(it, "ignore") },
                    cocherLigne = { id, fait -> vm.terminer(id, if (fait) "fait" else "a_faire") },
                    etatsEnvoi = etatsEnvoi,
                    envoyerMail = vm::envoyerMail,
                    annulerMail = vm::annulerMail,
                    envois = remember(vue, mailsModifies) { fr.rbb.tableaudebord.data.ModifsEnvoi.fusionner(vue.contenus.envois, mailsModifies) },
                    mailsModifies = remember(vue, mailsModifies) {
                        fr.rbb.tableaudebord.data.ModifsEnvoi.fusionner(vue.contenus.envois, mailsModifies)
                            .filter { e -> mailsModifies[e.id] === e }.map { it.id }.toSet()
                    },
                    modifierMail = vm::modifierMail,
                    retablirMail = vm::retablirMail,
                    alertesDossiers = alertesDossiers,
                    alerteVue = vm::alerteVue,
                    ouvrir = { vm.cibleDemandee.value = it },
                    cocherTache = { vm.terminer(it) },
                    reporterTache = vm::reporterADemain,
                    versAnalyse = {
                        vmFinance.ouvrirAnalyse()
                        allerOnglet(Onglet.Finance.route)
                    },
                    versArchives = {
                        vm.afficherArchives(true, fr.rbb.tableaudebord.data.DepotArchives.NOM_A_CLASSER)
                        allerOnglet(Onglet.Documents.route)
                    },
                    marquerAlerte = vmFinance::marquerAlerte,
                    aImprimer = vue.contenus.impressions,
                    versImpressions = { nav.navigate(ROUTE_IMPRIMER) { launchSingleTop = true } },
                    imprimer = imprimerDoc,
                )
            }
            composable(ROUTE_PLUS) {
                val romain = Config.PROFIL == "romain"
                val prochain = remember(tris) { vm.prochainProgramme() }
                // Relu à chaque fermeture du réglage du réveil.
                val reveil = remember(reglageReveil) {
                    resumeReveil(fr.rbb.tableaudebord.reveil.ReglagesReveil(contexte).config)
                }
                val terre = MaterialTheme.colorScheme.tertiary
                val caramel = MaterialTheme.colorScheme.secondary
                val bleu = fr.rbb.tableaudebord.ui.theme.Sens.info
                fr.rbb.tableaudebord.ui.screens.EcranPlus(
                    rubriques = listOf(
                        fr.rbb.tableaudebord.ui.screens.RubriquePlus(
                            "Suivre",
                            listOfNotNull(
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.AutoMirrored.Outlined.FactCheck,
                                    "Suivi administratif",
                                    "Contrats, papiers, santé, colis et résiliations",
                                    etiquette = etatSuivi.rappels.size.takeIf { it > 0 }?.toString(),
                                    onClick = { nav.navigate(ROUTE_SUIVI) { launchSingleTop = true } },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Print,
                                    "À imprimer",
                                    if (vue.contenus.impressions.isEmpty()) "Courriers, recommandés, planning des repas préparés par Claude"
                                    else "${vue.contenus.impressions.size} document(s) prêt(s) à imprimer",
                                    etiquette = fr.rbb.tableaudebord.ui.screens.nombrePresses(vue.contenus.impressions).takeIf { it > 0 }?.toString(),
                                    onClick = { nav.navigate(ROUTE_IMPRIMER) { launchSingleTop = true } },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Schedule,
                                    "Tâches planifiées",
                                    prochain ?: "Tri des mails, archivage : aux horaires de ton choix",
                                    onClick = { nav.navigate(ROUTE_PROGRAMMES) { launchSingleTop = true } },
                                ),
                                if (romain) fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.ForwardToInbox,
                                    "Expéditeurs à prévenir",
                                    if (vue.expediteurs.isEmpty()) "Qui prévenir du changement d'adresse mail"
                                    else "${vue.expediteurs.size} organisme(s) écrivent encore à l'ancienne adresse",
                                    onClick = { nav.navigate(ROUTE_EXPEDITEURS) { launchSingleTop = true } },
                                ) else null,
                            ),
                        ),
                        fr.rbb.tableaudebord.ui.screens.RubriquePlus(
                            "Mon quotidien",
                            listOf(
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Home,
                                    "Maison",
                                    when {
                                        !vueMaison.appaire -> "NEXUS et Home Assistant : à brancher"
                                        (vueMaison.etat?.propositions?.size ?: 0) > 0 -> "NEXUS attend ta réponse"
                                        else -> "Lumières, prises, volets, chauffage (NEXUS)"
                                    },
                                    teinte = caramel,
                                    etiquette = vueMaison.etat?.propositions?.size?.takeIf { it > 0 }?.toString(),
                                    onClick = { nav.navigate(ROUTE_MAISON) { launchSingleTop = true } },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.People,
                                    "Couple",
                                    remember(versionCouple, vue) {
                                        fr.rbb.tableaudebord.ui.screens.resumeCouple(appCouple.commun.reglages, appCouple.commun.dossierActuel)
                                    },
                                    teinte = caramel,
                                    onClick = { reglageCouple = true },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Alarm, "Réveil parlant", reveil, teinte = caramel,
                                    onClick = { reglageReveil = true },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.WbSunny, "Météo", meteo.ville?.nom ?: "Choisir une ville", teinte = caramel,
                                    onClick = { choixVille = true },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Notifications,
                                    "Notifications",
                                    if (notifs.autorisees) "Résumé du matin, Tempo, relève, suivi" else "Bloquées par Android : touche pour les autoriser",
                                    teinte = caramel,
                                    etiquette = if (notifs.autorisees) null else "!",
                                    onClick = { vm.rafraichirReglagesNotifs(); reglageNotifs = true },
                                ),
                            ),
                        ),
                        fr.rbb.tableaudebord.ui.screens.RubriquePlus(
                            "Claude",
                            listOfNotNull(
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.AutoAwesome,
                                    "Tris de Claude",
                                    if (jetons.isNotEmpty() && !reglagesTris && vm.relaisPret) "Relais prêt : Actualiser lance aussi le tri"
                                    else "Adresse et jeton du relais à enregistrer",
                                    teinte = terre,
                                    onClick = { reglagesTris = true },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.ContentPaste,
                                    "Consignes pour Claude",
                                    "Le texte à coller dans la tâche Claude",
                                    teinte = terre,
                                    onClick = { consignes = true },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Psychology,
                                    "Skills de Claude",
                                    reglagesSkills.skills.filter { it.actif }.joinToString(", ") { it.nom }.ifEmpty { "Aucune skill active" } +
                                        if (reglagesSkills.cartes.actif) " · cartes" else "",
                                    teinte = terre,
                                    onClick = { nav.navigate(ROUTE_SKILLS) { launchSingleTop = true } },
                                ),
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.Tune,
                                    "Réglages par Claude",
                                    journalReglages.firstOrNull()?.let { "Dernier : " + (it.traitee.raison ?: it.traitee.changements.firstOrNull().orEmpty()) }
                                        ?: "Claude peut changer les réglages de l'appli quand tu le lui demandes",
                                    teinte = terre,
                                    onClick = { nav.navigate(ROUTE_REGLAGES_CLAUDE) { launchSingleTop = true } },
                                ),
                                if (romain) fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.MarkunreadMailbox,
                                    "Boîte La Poste",
                                    infoBoite.adresse ?: "Relevée par le téléphone : à configurer",
                                    teinte = terre,
                                    onClick = { reglageBoite = true },
                                ) else null,
                            ),
                        ),
                        fr.rbb.tableaudebord.ui.screens.RubriquePlus(
                            "Application",
                            listOf(
                                fr.rbb.tableaudebord.ui.screens.EntreePlus(
                                    Icons.Outlined.SystemUpdate,
                                    "Mises à jour",
                                    etatMaj.disponible?.let { "La version n°${it.numero} est prête à installer" }
                                        ?: ("Version n°${vm.versionActuelle}" + if (etatMaj.aJour) " · à jour" else ""),
                                    teinte = bleu,
                                    etiquette = if (etatMaj.disponible != null) "Nouveau" else null,
                                    onClick = { vm.verifierMaj(); reglageMaj = true },
                                ),
                            ),
                        ),
                    ),
                    pied = "Tableau de bord · version n°${vm.versionActuelle}\nTes données restent sur ton téléphone et dans ton Google Drive.",
                )
            }
            composable(ROUTE_PROGRAMMES) {
                val etatProgrammes by vm.programmes.collectAsStateWithLifecycle()
                val jetonsTris by vm.jetons.collectAsStateWithLifecycle()
                fr.rbb.tableaudebord.ui.screens.EcranProgrammes(
                    etat = etatProgrammes,
                    relaisPret = jetonsTris.isNotEmpty() && !reglagesTris && vm.relaisPret,
                    prochain = remember(etatProgrammes.programmes) { vm.prochainProgramme() },
                    nouveau = vm::nouveauProgramme,
                    sauver = vm::sauverProgramme,
                    supprimer = vm::supprimerProgramme,
                    lancer = vm::lancerProgramme,
                    configurerRelais = { reglagesTris = true },
                )
            }
            composable(ROUTE_SKILLS) {
                fr.rbb.tableaudebord.ui.screens.EcranSkills(
                    reglagesSkills,
                    sauver = vm::sauverSkill,
                    supprimer = vm::supprimerSkill,
                    reglerCartes = vm::reglerCartes,
                    partagerSkill = {
                        runCatching { fr.rbb.tableaudebord.data.PaquetSkill.creer(contexte) }
                            .onSuccess { partager(contexte, it, "Skill tableau-de-bord pour Claude") }
                            .onFailure { android.widget.Toast.makeText(contexte, it.message ?: "Impossible de préparer la skill", android.widget.Toast.LENGTH_LONG).show() }
                    },
                )
            }
            composable(ROUTE_REGLAGES_CLAUDE) {
                fr.rbb.tableaudebord.ui.screens.EcranReglagesClaude(
                    journalReglages,
                    retablir = { vm.retablirReglages(it) },
                    envoiParClaude = vm.confirmationParClaude,
                    changerEnvoiParClaude = { vm.confirmationParClaude = it },
                )
            }
            composable(ROUTE_IMPRIMER) {
                var apercu by remember { mutableStateOf<fr.rbb.tableaudebord.model.Impression?>(null) }
                fr.rbb.tableaudebord.ui.screens.EcranImpressions(
                    liste = vue.contenus.impressions,
                    apercu = { i ->
                        val id = i.driveId
                        if (!id.isNullOrBlank() && i.contenu.isNullOrBlank() && i.lettre == null) {
                            val f = DriveFichier(id, fr.rbb.tableaudebord.data.Impressions.nomFichier(i) + ".pdf", "application/pdf")
                            vm.telecharger(f) { fichier -> if (estUnPdf(fichier)) vm.ouvrirPdf(fichier, i.titre) else ouvrirAvecAutreAppli(contexte, fichier) }
                        } else apercu = i
                    },
                    imprimer = imprimerDoc,
                    imprime = { vm.terminer(it) },
                    ecarter = { vm.terminer(it, "ignore") },
                )
                apercu?.let { i -> fr.rbb.tableaudebord.ui.screens.ApercuImpression(i, { apercu = null }, imprimerDoc) }
            }
            composable(ROUTE_MAISON) {
                // Rafraîchi tant que la page est affichée, plus du tout ensuite.
                androidx.compose.runtime.DisposableEffect(Unit) {
                    vmMaison.suivre(true)
                    onDispose { vmMaison.suivre(false) }
                }
                fr.rbb.tableaudebord.ui.screens.EcranMaison(vueMaison, vmMaison)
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
                val focus by vm.focusTaches.collectAsStateWithLifecycle()
                EcranTaches(
                    vue = vue,
                    marquer = vm::marquer,
                    annuler = vm::annuler,
                    terminer = { id, statut -> vm.terminer(id, statut) },
                    reporterADemain = vm::reporterADemain,
                    ajouterTache = vm::ajouterTache,
                    ajouterDossier = vm::ajouterDossier,
                    coupleActif = remember(versionCouple) { vm.coupleActif },
                    ouvrirDocument = { id, titre ->
                        val f = DriveFichier(id, titre, if (titre.endsWith(".pdf", true)) "application/pdf" else "")
                        vm.telecharger(f) { fichier ->
                            if (f.estPdf) vm.ouvrirPdf(fichier, titre) else ouvrirAvecAutreAppli(contexte, fichier)
                        }
                    },
                    versAgenda = { allerOnglet(Onglet.Agenda.route) },
                    focus = focus,
                    focusVu = { vm.focusTaches.value = null },
                    dossierVu = vm::dossierVu,
                )
            }
            composable(Onglet.Agenda.route) {
                val planning by vm.planning.collectAsStateWithLifecycle()
                val reglagesPlanning by vm.reglagesPlanning.collectAsStateWithLifecycle()
                val planningClaude by vm.planningClaude.collectAsStateWithLifecycle()
                val touchesPlanning by vm.touchesPlanning.collectAsStateWithLifecycle()
                val ecriturePlanning by vm.ecriturePlanning.collectAsStateWithLifecycle()
                val messagePlanning by vm.messagePlanning.collectAsStateWithLifecycle()
                EcranAgenda(
                    evenements = planning,
                    echeancesClaude = vue.echeances.map { it.first },
                    taches = vue.taches,
                    reglages = reglagesPlanning,
                    claude = planningClaude,
                    touches = remember(touchesPlanning) { touchesPlanning.map { it.eventId }.toSet() },
                    ecriture = ecriturePlanning,
                    message = messagePlanning,
                    actions = remember(vm) {
                        fr.rbb.tableaudebord.ui.screens.ActionsPlanning(
                            voirSemaine = vm::voirSemaine,
                            enregistrer = vm::enregistrerPlanning,
                            supprimer = vm::supprimerPlanning,
                            changerReglages = vm::changerReglagesPlanning,
                            messageLu = vm::messagePlanningLu,
                        )
                    },
                )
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
                EcranFinance(
                    vmFinance,
                    deposer = { vm.preparerDepot(it) },
                    ouvrirDocument = { id, titre ->
                        val f = DriveFichier(id, titre, if (titre.endsWith(".pdf", true)) "application/pdf" else "")
                        vm.telecharger(f) { fichier ->
                            if (f.estPdf) vm.ouvrirPdf(fichier, titre) else ouvrirAvecAutreAppli(contexte, fichier)
                        }
                    },
                )
            }
        }
    }
}

/** Barre du haut : salutation et date sur Aujourd'hui, titre ailleurs ; Actualiser et la page « Plus » à droite. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BarreHaut(
    route: String?,
    synchroEnCours: Boolean,
    majDisponible: Boolean,
    bandeau: String?,
    retour: () -> Unit,
    actualiser: () -> Unit,
    versPlus: () -> Unit,
    oublierBandeau: () -> Unit,
) {
    val sousPage = route in TITRES_SOUS_PAGES
    Column {
        TopAppBar(
            title = {
                if (route == Onglet.Accueil.route) {
                    Column {
                        Text(salutation(), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        Text(
                            formatDateDuJour.format(java.time.LocalDate.now()).replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        TITRES_SOUS_PAGES[route]
                            ?: Onglet.entries.firstOrNull { it.route == route }?.titre ?: "Tableau de bord",
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            },
            navigationIcon = {
                if (sousPage) {
                    IconButton(onClick = retour) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                }
            },
            actions = {
                IconButton(onClick = actualiser, enabled = !synchroEnCours) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Actualiser et lancer les tris de Claude")
                }
                if (route != ROUTE_PLUS) {
                    IconButton(onClick = versPlus) {
                        androidx.compose.material3.BadgedBox(badge = {
                            if (majDisponible) androidx.compose.material3.Badge()
                        }) {
                            Icon(Icons.Outlined.Menu, contentDescription = "Plus : suivi, réveil, réglages")
                        }
                    }
                }
            },
            colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                scrolledContainerColor = MaterialTheme.colorScheme.background,
            ),
        )
        if (synchroEnCours) LinearProgressIndicator(Modifier.fillMaxWidth())
        bandeau?.let { t ->
            androidx.compose.material3.Surface(
                onClick = oublierBandeau,
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = MargeEcran, vertical = 4.dp),
            ) {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        t,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/** Les cinq onglets. Sur une page sans onglet, aucun n'est allumé mais ils restent à portée de pouce. */
@Composable
internal fun BarreBas(route: String?, aTraiter: Int, aller: (String) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp) {
        Onglet.entries.forEach { o ->
            val choisi = route == o.route
            NavigationBarItem(
                selected = choisi,
                onClick = { aller(o.route) },
                icon = {
                    val icone = if (choisi) o.iconeActive else o.icone
                    if (o == Onglet.Taches && aTraiter > 0) {
                        androidx.compose.material3.BadgedBox(badge = {
                            androidx.compose.material3.Badge(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary,
                            ) { Text(aTraiter.toString()) }
                        }) { Icon(icone, contentDescription = o.titre) }
                    } else {
                        Icon(icone, contentDescription = o.titre)
                    }
                },
                label = { Text(o.titre, maxLines = 1, softWrap = false) },
                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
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
                            "sans horaire. Puis Déclencheur → + → API → générer un jeton, et dans l'appli page Plus → Tris de Claude pour coller l'adresse et le jeton. " +
                            "Les horaires se règlent ensuite dans page Plus → Tâches planifiées."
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
