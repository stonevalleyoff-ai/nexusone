package fr.rbb.tableaudebord.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.data.DepotFinance
import fr.rbb.tableaudebord.data.EtatFinance
import fr.rbb.tableaudebord.data.LigneFinance
import fr.rbb.tableaudebord.data.AlerteFinance
import fr.rbb.tableaudebord.data.EtatAnalyse
import fr.rbb.tableaudebord.data.ReleveAImporter
import fr.rbb.tableaudebord.data.ReleveRefuse
import fr.rbb.tableaudebord.data.Releves
import fr.rbb.tableaudebord.net.JetonInvalide
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.YearMonth

class FinanceViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TdbApp
    private val depot = app.finance

    /** null tant que la base n'est pas lue. */
    val etat: StateFlow<EtatFinance?> = depot.etat.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _mois = MutableStateFlow(DepotFinance.moisCourant())
    val mois: StateFlow<String> = _mois.asStateFlow()

    private val _annee = MutableStateFlow(YearMonth.now().year)
    val annee: StateFlow<Int> = _annee.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _import = MutableStateFlow(false)
    val importEnCours: StateFlow<Boolean> = _import.asStateFlow()

    fun messageLu() {
        _message.value = null
    }

    // ---------- Navigation ----------

    fun decalerMois(n: Long) {
        _mois.value = YearMonth.parse(_mois.value).plusMonths(n).toString()
    }

    fun moisActuel() {
        _mois.value = DepotFinance.moisCourant()
    }

    fun allerAuMois(m: String) {
        _mois.value = m
    }

    fun decalerAnnee(n: Int) {
        _annee.value += n
    }

    // ---------- Saisie ----------

    fun salaire(m: String, valeur: Double?) = lancer { depot.definirSalaire(m, valeur) }
    fun enregistrer(l: LigneFinance) = lancer { depot.enregistrerLigne(l) }
    fun supprimer(l: LigneFinance) = lancer { depot.supprimerLigne(l) }
    fun archiver(m: String, archive: Boolean) = lancer {
        depot.archiver(m, archive)
        _message.value = if (archive) "Mois archivé." else "Mois rouvert : tu peux le modifier."
    }
    fun preparer(m: String, modele: String?) = lancer { depot.preparer(m, modele) }

    private fun lancer(bloc: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                bloc()
            } catch (e: Exception) {
                _message.value = e.message ?: "Erreur"
            }
        }
    }

    // ---------- Import de l'Excel ----------

    fun importer() {
        if (_import.value) return
        if (app.auth.jeton == null) {
            _message.value = "Connecte-toi d'abord à Google : touche Actualiser en haut, puis réessaie."
            return
        }
        _import.value = true
        viewModelScope.launch {
            _message.value = try {
                val r = depot.importerDepuisDrive(app.api)
                "Excel importé : ${r.mois} mois, ${r.lignes} lignes." +
                    if (r.ignorees > 0) " ${r.ignorees} ligne(s) au type inconnu ignorée(s) (attendu : prelevement, courant ou epargne)." else ""
            } catch (e: JetonInvalide) {
                app.auth.oublierJeton()
                "Connexion Google expirée : touche Actualiser, puis réessaie."
            } catch (e: IOException) {
                "Pas de connexion internet."
            } catch (e: Exception) {
                e.message ?: "Import impossible."
            }
            _import.value = false
        }
    }

    // ---------- Analyse de Claude ----------

    val analyse: StateFlow<EtatAnalyse> = app.analyse.etat

    /** Onglet à ouvrir (depuis Aujourd'hui ou un partage) : 3 = Analyse. */
    private val _ongletDemande = MutableStateFlow<Int?>(null)
    val ongletDemande: StateFlow<Int?> = _ongletDemande.asStateFlow()

    fun ouvrirAnalyse() {
        _ongletDemande.value = ONGLET_ANALYSE
    }

    /** Ouvre un onglet de Finance (depuis une notification). */
    fun ouvrirOnglet(n: Int) {
        _ongletDemande.value = n
    }

    fun ongletOuvert() {
        _ongletDemande.value = null
    }

    fun marquerAlerte(a: AlerteFinance, statut: String?) = app.analyse.marquer(a, statut)

    fun toutVu() = app.analyse.toutMarquerVu()

    // ---------- Import de relevés ----------

    private val _aImporter = MutableStateFlow<List<ReleveAImporter>>(emptyList())
    val aImporter: StateFlow<List<ReleveAImporter>> = _aImporter.asStateFlow()

    private val _refuses = MutableStateFlow<List<ReleveRefuse>>(emptyList())
    val refuses: StateFlow<List<ReleveRefuse>> = _refuses.asStateFlow()

    private val _envoiReleves = MutableStateFlow(false)
    val envoiReleves: StateFlow<Boolean> = _envoiReleves.asStateFlow()

    /** Copie tout de suite les fichiers reçus (l'accès à un fichier partagé ne dure pas) et devine banque et mois. */
    fun preparerImport(uris: List<Uri>) {
        if (uris.isEmpty()) return
        ouvrirAnalyse()
        viewModelScope.launch {
            val acceptes = mutableListOf<ReleveAImporter>()
            val refuses = mutableListOf<ReleveRefuse>()
            withContext(Dispatchers.IO) {
                val cr = app.contentResolver
                val dossier = File(app.cacheDir, "releves").apply { mkdirs() }
                for (uri in uris) {
                    val (nom, taille) = runCatching {
                        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) to (if (c.isNull(1)) -1L else c.getLong(1)) else null
                        }
                    }.getOrNull() ?: ((uri.lastPathSegment?.substringAfterLast('/') ?: "releve") to -1L)
                    // Taille inconnue : on la vérifie après la copie.
                    val refusAvant = Releves.refus(nom, if (taille < 0) 1 else taille)
                    if (refusAvant != null) {
                        refuses += ReleveRefuse(nom, refusAvant)
                        continue
                    }
                    val cible = File(dossier, System.nanoTime().toString() + "." + Releves.extension(nom))
                    val ok = runCatching { cr.openInputStream(uri)!!.use { e -> cible.outputStream().use { e.copyTo(it) } } }.isSuccess
                    val raison = if (!ok) "illisible" else Releves.refus(nom, cible.length())
                    if (raison != null) {
                        cible.delete()
                        refuses += ReleveRefuse(nom, raison)
                    } else {
                        acceptes += Releves.preparer(cible, nom, cr.getType(uri) ?: "application/octet-stream")
                    }
                }
            }
            _aImporter.value = _aImporter.value + acceptes
            _refuses.value = refuses
        }
    }

    fun modifierImport(ancien: ReleveAImporter, nouveau: ReleveAImporter) {
        _aImporter.value = _aImporter.value.map { if (it === ancien) nouveau else it }
    }

    fun retirerImport(r: ReleveAImporter) {
        r.fichier.delete()
        _aImporter.value = _aImporter.value - r
    }

    fun annulerImport() {
        _aImporter.value.forEach { it.fichier.delete() }
        _aImporter.value = emptyList()
        _refuses.value = emptyList()
    }

    fun importerReleves() {
        val releves = _aImporter.value
        if (releves.isEmpty() || _envoiReleves.value) return
        if (app.auth.jeton == null) {
            _message.value = "Connecte-toi d'abord à Google : touche Actualiser en haut, puis réessaie."
            return
        }
        _envoiReleves.value = true
        viewModelScope.launch {
            _message.value = try {
                val n = app.analyse.importer(app.api, releves)
                _aImporter.value = emptyList()
                _refuses.value = emptyList()
                "$n relevé(s) déposé(s) dans Drive. Claude les analysera au prochain tri (ou touche Actualiser)."
            } catch (e: JetonInvalide) {
                app.auth.oublierJeton()
                "Connexion Google expirée : touche Actualiser, puis réessaie."
            } catch (e: IOException) {
                "Pas de connexion internet : les relevés restent prêts à envoyer."
            } catch (e: Exception) {
                e.message ?: "Envoi impossible."
            }
            // Envoi interrompu : ceux déjà partis ne sont plus proposés.
            _aImporter.value = _aImporter.value.filter { it.fichier.exists() }
            _envoiReleves.value = false
        }
    }

    // ---------- Bulletins de salaire (analysés par Claude) ----------

    val salaires: StateFlow<fr.rbb.tableaudebord.data.EtatSalaires> = app.salaires.etat

    fun salaireVu() = app.salaires.marquerVu()

    fun ouvrirSalaire() {
        _ongletDemande.value = ONGLET_SALAIRE
    }

    // ---------- Énergie (Linky × Tempo) ----------

    val energie: StateFlow<fr.rbb.tableaudebord.data.EtatEnergie> = app.energie.etat

    fun importerLinky(uri: Uri) {
        viewModelScope.launch {
            val octets = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        .also { require(it.size < 40 * 1024 * 1024) { "fichier trop gros" } }
                }
            }
            _message.value = octets.fold({ app.energie.importerFichier(it) }, { "Lecture impossible : ${it.message}" })
        }
    }

    fun recalculerEnergie() {
        viewModelScope.launch { app.energie.recalculer() }
    }

    fun changerTarifs(t: fr.rbb.tableaudebord.data.Tarifs) = app.energie.changerTarifs(t)

    fun effacerEnergie() = app.energie.effacer()

    fun changerFoyer(f: fr.rbb.tableaudebord.data.Foyer) = app.energie.changerFoyer(f)

    /** Relevés du compteur d'eau et tarif corrigé (Finance → Analyse → Eau). */
    val eau: StateFlow<fr.rbb.tableaudebord.data.EtatEau> = app.eau.etat

    /** Ajoute un relevé ; renvoie le refus en clair, ou null. */
    fun ajouterReleveEau(r: fr.rbb.tableaudebord.data.ReleveEau): String? =
        app.eau.ajouter(r, fr.rbb.tableaudebord.data.Eau.contrat(app.factures.etat.value.blocs)).also { if (it == null) publierEau() }

    fun supprimerReleveEau(id: String) { app.eau.supprimer(id); publierEau() }

    fun changerTarifEau(t: fr.rbb.tableaudebord.data.TarifEau) { app.eau.changerTarif(t); publierEau() }

    /** eau.json pour Claude ; sans réseau, ce sera à la prochaine modification. */
    private fun publierEau() {
        viewModelScope.launch {
            runCatching {
                app.eau.publier(app.api, fr.rbb.tableaudebord.data.Eau.contrat(app.factures.etat.value.blocs), app.energie.etat.value.foyer.personnes)
            }
        }
    }

    /** Dernier avis de Claude sur la consommation (section « energie » de ses synthèses). */
    val avisEnergie: StateFlow<fr.rbb.tableaudebord.model.AvisEnergie?> =
        kotlinx.coroutines.flow.flow { app.depot.vue.collect { emit(it.contenus.energie) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _demandeEnergie = MutableStateFlow(false)
    /** Une demande de conseils part (publication d'energie.json, puis relais Claude). */
    val demandeEnergie: StateFlow<Boolean> = _demandeEnergie.asStateFlow()

    /**
     * Envoie une consigne à Claude par le relais. [avant] prépare Drive (publication d'un fichier…) et renvoie
     * un message d'erreur, ou null pour continuer. Renvoie le message à afficher.
     */
    private suspend fun envoyerAClaude(
        cle: String,
        nom: String,
        consigne: (tdb: String, pj: String) -> String,
        reussi: String,
        attendus: List<String> = listOf("claude"),
        avant: suspend () -> String? = { null },
    ): String = try {
        when {
            !app.lanceur.relaisPret -> "Le relais Claude n'est pas réglé : Plus → Tâches planifiées → Relais."
            app.auth.autoriser(app) !is fr.rbb.tableaudebord.auth.GoogleAuth.Resultat.Ok -> "Connexion Google à refaire."
            else -> {
                runCatching { fr.rbb.tableaudebord.data.Dossiers.assurer(app.api) }
                if (!fr.rbb.tableaudebord.data.Dossiers.prets) {
                    "Dossiers Drive introuvables : réessaie après une synchronisation."
                } else {
                    avant() ?: run {
                        val quand = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                        val r = app.lanceur.envoyer(
                            cle,
                            fr.rbb.tableaudebord.data.Consignes.enveloppe(nom, "demandé depuis l'appli", quand,
                                consigne(fr.rbb.tableaudebord.data.Dossiers.tdb, fr.rbb.tableaudebord.data.Dossiers.pj)),
                            attendus,
                        )
                        if (r == "Envoyé à Claude") reussi else r
                    }
                }
            }
        }
    } catch (e: JetonInvalide) {
        app.auth.oublierJeton()
        "Connexion Google à refaire."
    } catch (e: IOException) {
        "Pas de connexion : réessaie plus tard."
    }

    /** Demande à Claude ses conseils (analyse complète, ou réponse à [question]) : energie.json publié d'abord. */
    fun demanderConseilsEnergie(question: String?) {
        if (_demandeEnergie.value) return
        _demandeEnergie.value = true
        viewModelScope.launch {
            val q = question?.trim()?.takeIf { it.isNotEmpty() }
            _message.value = try {
                envoyerAClaude(
                    "energie-" + (q?.hashCode() ?: System.currentTimeMillis().hashCode()),
                    if (q == null) "Conseils énergie" else "Question énergie",
                    { tdb, pj -> fr.rbb.tableaudebord.data.Consignes.energie(q, tdb, pj) },
                    "Demande envoyée à Claude : ses conseils arrivent dans quelques minutes, ici même.",
                    avant = { if (!app.energie.publier(app.api)) "Importe d'abord un export Linky." else null },
                )
            } finally {
                _demandeEnergie.value = false
            }
        }
    }

    // ---------- Factures par contrat (Finance/factures.json, écrit par Claude) ----------

    val factures: StateFlow<fr.rbb.tableaudebord.data.EtatFactures> = app.factures.etat


    fun masquerBloc(id: String) = app.factures.masquer(id)

    /** Facture dans le mauvais bloc : corrigée tout de suite ici, et signalée à Claude (retours.json). */
    fun deplacerFacture(factureId: String, versBloc: String) {
        app.factures.corriger(factureId, versBloc)
        viewModelScope.launch {
            app.depot.marquer(factureId, "note", null, fr.rbb.tableaudebord.data.DepotFactures.PREFIXE_CORRECTION + versBloc)
            runCatching { if (app.auth.jeton != null) app.depot.synchroniser(app.api) }
        }
    }

    /** Inventaire des 12 derniers mois de factures, tout de suite (sinon à l'archivage du dimanche). */
    fun retrouverFactures() {
        viewModelScope.launch {
            _message.value = envoyerAClaude(
                "factures-inventaire-" + java.time.LocalDate.now(),
                "Inventaire des factures",
                { tdb, pj ->
                    fr.rbb.tableaudebord.data.Consignes.inventaireFactures(tdb, pj, force = true) +
                        "\n\nRéponse finale courte : contrats trouvés par famille, total par mois, contrats sans montant ou dont le contrat est introuvable."
                },
                "Demande envoyée à Claude : il retrouve tes factures (cela peut prendre un moment), puis Actualiser.",
                attendus = emptyList(),
            )
        }
    }

    /** Question à Claude sur un contrat (réponse dans la page Aujourd'hui, en conseil). */
    fun questionContrat(bloc: fr.rbb.tableaudebord.data.BlocFacture, texte: String) {
        if (texte.isBlank()) return
        viewModelScope.launch {
            val q = "Sur mon contrat « ${fr.rbb.tableaudebord.data.Factures.nom(bloc)} » (${bloc.fournisseur}, bloc « ${bloc.id} » de Finance/factures.json) : ${texte.trim()}"
            _message.value = envoyerAClaude(
                "question-" + q.hashCode(),
                "Question",
                { tdb, _ -> fr.rbb.tableaudebord.data.Consignes.question(q, tdb) },
                "Question envoyée : réponse dans quelques minutes, dans Aujourd'hui.",
            )
        }
    }

    /** Un conseil de Claude fait ou écarté : il disparaît, et Claude ne le repropose pas tel quel. */
    fun conseilEnergie(id: String, statut: String) {
        viewModelScope.launch {
            app.depot.marquer(id, statut, null, null)
            runCatching { if (app.auth.jeton != null) app.depot.synchroniser(app.api) }
        }
    }

    // ---------- Résiliation assistée (depuis un prélèvement récurrent) ----------

    val suivi: StateFlow<fr.rbb.tableaudebord.data.EtatSuiviVue> = app.suivi.etat

    fun demanderResiliation(cible: String, organisme: String, motif: String?) {
        app.suivi.demanderResiliation(cible, organisme, motif)
        _message.value = "Demande enregistrée : Claude préparera la lettre en brouillon Gmail au prochain tri."
        // Envoyée tout de suite dans demandes.json (comme depuis l'écran Suivi), pas seulement à la prochaine synchro.
        if (app.auth.jeton != null) viewModelScope.launch { runCatching { app.suivi.synchroniser(app.api) } }
    }

    companion object {
        const val ONGLET_FACTURES = 2
        const val ONGLET_ANALYSE = 3
        const val ONGLET_SALAIRE = 4
    }
}
