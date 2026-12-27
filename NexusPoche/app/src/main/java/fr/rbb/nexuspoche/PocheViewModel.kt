package fr.rbb.nexuspoche

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.nexuspoche.memoire.Faits
import fr.rbb.nexuspoche.memoire.Memoire
import fr.rbb.nexuspoche.memoire.Souvenir
import fr.rbb.nexuspoche.memoire.Trouvaille
import fr.rbb.nexuspoche.modele.Annule
import fr.rbb.nexuspoche.modele.Distant
import fr.rbb.nexuspoche.modele.FichierVoix
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import fr.rbb.nexuspoche.moteur.Chrono
import fr.rbb.nexuspoche.moteur.Echange
import fr.rbb.nexuspoche.moteur.Fil
import fr.rbb.nexuspoche.moteur.Fin
import fr.rbb.nexuspoche.moteur.LectureArretee
import fr.rbb.nexuspoche.moteur.MoteurLlama
import fr.rbb.nexuspoche.moteur.Processeur
import fr.rbb.nexuspoche.savoir.Controle
import fr.rbb.nexuspoche.savoir.Demande
import fr.rbb.nexuspoche.savoir.Demandes
import fr.rbb.nexuspoche.savoir.Extrait
import fr.rbb.nexuspoche.savoir.Ou
import fr.rbb.nexuspoche.savoir.Recherche
import fr.rbb.nexuspoche.savoir.SansReponse
import fr.rbb.nexuspoche.savoir.Trouve
import fr.rbb.nexuspoche.voix.Bouche
import fr.rbb.nexuspoche.voix.Conversation
import fr.rbb.nexuspoche.voix.Dire
import fr.rbb.nexuspoche.voix.Phrases
import fr.rbb.nexuspoche.voix.PriseDeParole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

enum class Page { ACCUEIL, DISCUSSION, MESURE, APROPOS, SOUVENIRS }

data class Message(
    val deMoi: Boolean, val texte: String, val note: String? = null, val chrono: Chrono? = null, val voixS: Double? = null,
    /** D'où vient ce que NEXUS sait pour répondre. */
    val source: String? = null,
    /** Ce que NEXUS a retenu de ce message, avec ce que ça remplace. */
    val retenus: List<Pair<Souvenir, Souvenir?>> = emptyList(),
    /** Les passages cités, quand la réponse vient de pages lues sur Internet. */
    val pages: List<Extrait> = emptyList(),
    /** Ce qui est sorti du téléphone pour répondre. */
    val cherche: String? = null,
    /** Une recherche que la personne peut lancer d'un geste. */
    val offre: Demande? = null,
    /** NEXUS attend un accord avant de lancer [offre]. */
    val accord: Boolean = false,
)

/** Une discussion gardée, telle que la liste la montre. */
data class Passee(val id: Long, val titre: String, val quand: String, val questions: Int)

data class Souvenirs(
    val actifs: Boolean = true,
    val faits: List<Souvenir> = emptyList(),
    /** De la plus récente à la plus ancienne. */
    val passees: List<Passee> = emptyList(),
    /** La discussion à l'écran. */
    val enCours: Long? = null,
)

/** Où la personne permet de chercher. Rien par défaut. */
data class Savoir(val permis: Set<Ou> = emptySet(), /** La recherche en cours. */ val enCours: Ou? = null)

sealed interface Reception {
    data class EnCours(val recu: Long, val octetsS: Long) : Reception
    data class Verification(val part: Int) : Reception
}

/** Où en est la conversation à la voix. OUVRE : le micro tourne déjà, le modèle d'écoute s'ouvre. */
enum class Moment { REPOS, OUVRE, ECOUTE, REPONSE, PAROLE }

data class Voix(
    val installee: Boolean = false,
    /** Octets déjà téléchargés. */
    val recu: Long = 0,
    /** La personne a touché « Parler » sans avoir encore la voix. */
    val proposee: Boolean = false,
    val moment: Moment = Moment.REPOS,
    val entendu: String = "",
    /** Réécouter après chaque réponse. */
    val mainsLibres: Boolean = true,
)

data class Etat(
    val page: Page = Page.ACCUEIL,
    val modele: Modele = Modele.MALIN,
    val conseille: Modele = Modele.MALIN,
    val installes: Set<Modele> = emptySet(),
    /** Octets déjà téléchargés des modèles commencés, pour proposer de reprendre. */
    val commences: Map<Modele, Long> = emptyMap(),
    val reception: Reception? = null,
    /** Le téléchargement en cours est celui de la voix, pas du modèle. */
    val recoitVoix: Boolean = false,
    val voix: Voix = Voix(),
    val souvenirs: Souvenirs = Souvenirs(),
    val savoir: Savoir = Savoir(),
    /** L'écran d'où l'on a ouvert les souvenirs. */
    val avant: Page = Page.ACCUEIL,
    val chargement: Boolean = false,
    /** Le modèle en mémoire, prêt à répondre. */
    val pret: Modele? = null,
    val chargementS: Double = 0.0,
    /** Le modèle lit ses consignes ; on peut déjà lui écrire. */
    val prepare: Boolean = false,
    val messages: List<Message> = emptyList(),
    val repond: Boolean = false,
    /** Part de la question déjà lue, tant que la réponse n'a pas commencé. */
    val lecture: Int? = null,
    val mesure: Pair<Int, String>? = null,
    val bilan: Bilan? = null,
    val rapport: String? = null,
    val erreur: String? = null,
    val incompatible: Boolean = false,
) {
    val occupe get() = repond || chargement || mesure != null || voix.moment != Moment.REPOS
}

class PocheViewModel(app: Application) : AndroidViewModel(app) {
    private val reglages = app.getSharedPreferences("poche", Context.MODE_PRIVATE)
    private val dossier = app.noBackupFilesDir.resolve("modeles")
    private val processeur = Processeur()

    /** Un seul fil d'exécution touche au modèle : le moteur n'accepte pas deux demandes à la fois. */
    private val calcul = Executors.newSingleThreadExecutor { Thread(it, "moteur") }.asCoroutineDispatcher()

    /** Et un seul à l'écoute : la voix suit la même règle. */
    private val parole = Executors.newSingleThreadExecutor { Thread(it, "parole") }.asCoroutineDispatcher()
    private val dossierVoix = app.noBackupFilesDir.resolve("voix")
    private val conversation = Conversation(dossierVoix)
    private val prise = PriseDeParole(app) { arreter() }
    private val souvenirs = Memoire(app.noBackupFilesDir.resolve("memoire"))
    private val recherche = Recherche()
    /** De quoi parlait la dernière page citée : « et sa superficie ? » s'y rapporte. */
    @Volatile private var sujet: String? = null

    @Volatile private var moteur: MoteurLlama? = null
    private var fil: Fil? = null
    private var econome = false
    private var memoireAuDepart: String? = null
    @Volatile private var continuer = true
    @Volatile private var recevoir = true
    private var enEffort = false
    @Volatile private var aLEcran = true
    private var receptionJob: Job? = null

    private val _etat = MutableStateFlow(depart())
    val etat: StateFlow<Etat> = _etat.asStateFlow()

    init { viewModelScope.launch(Dispatchers.IO) { montrerSouvenirs() } }

    private fun depart(): Etat {
        val conseille = Modele.conseille(memoire().totalMem)
        val choisi = Modele.entries.firstOrNull { it.name == reglages.getString("modele", null) } ?: conseille
        val effort = reglages.getInt(EFFORT, 0)
        if (effort != 0) {
            surveiller(false)
            reglages.edit().putInt(ECONOME, BuildConfig.VERSION_CODE).apply()
        }
        return Etat(modele = choisi, conseille = conseille, savoir = Savoir(Ou.entries.filter { reglages.getBoolean(it.name, false) }.toSet()), incompatible = !processeur.compatible, erreur = when (effort) {
            0 -> null
            1 -> "La dernière fois, l'appli s'est fermée en plein calcul, sans doute faute de mémoire. Elle en utilisera moins : réessaie."
            else -> "L'appli s'est encore fermée en plein calcul, même en ménageant la mémoire. " +
                if (choisi != Modele.VIF) "Essaie un modèle plus petit." else "Ferme les autres applis avant de réessayer."
        }).avecFichiers()
    }

    private fun Etat.avecFichiers(): Etat {
        val t = Telechargement(dossier)
        return copy(
            installes = Modele.entries.filter { it.installe(dossier) }.toSet(),
            commences = Modele.entries.associateWith { t.provisoire(it).length() }.filterValues { it > 0 },
            voix = voix.copy(installee = FichierVoix.installes(dossierVoix), recu = FichierVoix.recus(dossierVoix, Telechargement(dossierVoix)),
                mainsLibres = reglages.getBoolean(MAINS_LIBRES, true)),
        )
    }

    private fun memoire() = ActivityManager.MemoryInfo().also {
        (getApplication<Application>().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

    fun aller(page: Page) {
        if (page != Page.DISCUSSION) quitterVoix()
        _etat.update { it.copy(page = page, erreur = null, avant = if (page != Page.SOUVENIRS) it.avant else if (it.page == Page.DISCUSSION) it.page else Page.ACCUEIL) }
        if (page == Page.DISCUSSION) { preparer(); preparerVoix() }
    }

    fun retour() = aller(if (_etat.value.page == Page.SOUVENIRS) _etat.value.avant else Page.ACCUEIL)
    fun dire(souci: String) = _etat.update { it.copy(erreur = souci) }

    fun choisir(m: Modele) {
        if (_etat.value.reception != null || _etat.value.occupe) return
        reglages.edit().putString("modele", m.name).apply()
        _etat.update { it.copy(modele = m, erreur = null) }
    }

    /** Vrai si le téléphone est sur une connexion au volume compté (données mobiles, partage). */
    fun connexionComptee(): Boolean =
        (getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    fun telecharger() {
        val m = _etat.value.modele
        if (m !in _etat.value.installes) recevoir(listOf(m), dossier, voix = false)
    }

    fun telechargerVoix() = recevoir(FichierVoix.entries, dossierVoix, voix = true)

    private fun recevoir(fichiers: List<Distant>, ou: File, voix: Boolean) {
        if (receptionJob?.isActive == true) return
        recevoir = true
        val t = Telechargement(ou)
        fun recus() = fichiers.sumOf { if (it.installe(ou)) it.taille else t.provisoire(it).length() }
        val depart = recus()
        _etat.update { it.copy(reception = Reception.EnCours(depart, 0), recoitVoix = voix, erreur = null) }
        receptionJob = viewModelScope.launch(Dispatchers.IO) {
            val debut = System.nanoTime()
            var affiche = 0L
            val erreur = try {
                for (f in fichiers) {
                    if (f.installe(ou)) continue
                    val avant = recus() - t.provisoire(f).length()
                    t.lancer(f, { recevoir }, surProgres = { n ->
                        val t0 = System.nanoTime()
                        if (t0 - affiche > 250_000_000) {
                            affiche = t0
                            val s = (t0 - debut) / 1e9
                            _etat.update { it.copy(reception = Reception.EnCours(avant + n, if (s > 1) ((avant + n - depart) / s).toLong() else 0)) }
                        }
                    }, surVerification = { p -> if (f.taille > 100_000_000) _etat.update { it.copy(reception = Reception.Verification(p)) } })
                }
                if (voix) reglages.edit().putBoolean(PARLE, true).apply()
                null
            } catch (e: Annule) {
                null
            } catch (e: Exception) {
                e.message ?: "Le téléchargement a échoué."
            }
            _etat.update { it.copy(reception = null, recoitVoix = false, erreur = erreur).avecFichiers() }
        }
    }

    fun arreterTelechargement() { recevoir = false }

    fun supprimer(m: Modele) {
        if (_etat.value.occupe || _etat.value.reception != null) return
        interrompre()
        viewModelScope.launch(calcul) {
            if (_etat.value.pret == m) fermer()
            m.dans(dossier).delete()
            Telechargement(dossier).provisoire(m).delete()
            _etat.update { it.avecFichiers() }
        }
    }

    fun supprimerVoix() {
        if (_etat.value.occupe || _etat.value.reception != null) return
        viewModelScope.launch(parole) {
            conversation.fermer()
            dossierVoix.deleteRecursively()
            reglages.edit().remove(PARLE).apply()
            _etat.update { it.avecFichiers() }
        }
    }

    /** Charge le modèle choisi s'il ne l'est pas déjà, puis ouvre [page], avec l'ancienne discussion [reprise] s'il y en a une. */
    fun ouvrir(page: Page, reprise: Long? = null) {
        val m = _etat.value.modele
        if (_etat.value.chargement) return
        if (_etat.value.pret == m) { if (reprise != null) remettre(reprise); aller(page); return }
        if (m !in _etat.value.installes) { dire("Télécharge d'abord un modèle : c'est lui qui répond."); return }
        interrompre()
        _etat.update { it.copy(chargement = true, erreur = null) }
        viewModelScope.launch(calcul) {
            fermer()
            val libre = memoire().availMem
            // On essaie toujours : c'est Android qui sait ce qu'il peut libérer, pas nous.
            val pourLaVoix = if (voixProbable) Conversation.MEMOIRE else 0
            econome = m.econome(libre - pourLaVoix) || reglages.getInt(ECONOME, 0) == BuildConfig.VERSION_CODE
            memoireAuDepart = "${Telechargement.enGo(libre)} libres au départ, " + if (econome) "mode économe" else "mode rapide"
            surveiller(true)
            val debut = System.nanoTime()
            try {
                val nouveau = MoteurLlama.ouvrir(m.dans(dossier), fils(), econome)
                moteur = nouveau
                fil = Fil(nouveau, m.dialogue, { consigne(internet = _etat.value.savoir.permis.isNotEmpty()) }, reserve = getApplication<Application>().cacheDir.resolve("consignes"),
                    cle = "${m.sha256} $econome ${BuildConfig.VERSION_CODE}")
                surveiller(false)
                _etat.update {
                    it.copy(chargement = false, pret = m, page = page, bilan = null, rapport = null, chargementS = (System.nanoTime() - debut) / 1e9)
                }
                remettre(reprise)
                if (page == Page.DISCUSSION) { preparer(); preparerVoix() }
            } catch (e: Throwable) {
                // Error compris : une bibliothèque absente ou une mémoire refusée ne doit pas fermer l'appli sans un mot.
                surveiller(false)
                _etat.update { it.copy(chargement = false, erreur = e.message ?: "Le modèle n'a pas pu être chargé.") }
            }
        }
    }

    /** Le modèle lit ses consignes pendant que la personne écrit sa question, qui n'aura plus à les attendre. */
    private fun preparer() {
        viewModelScope.launch(calcul) {
            val f = fil ?: return@launch
            if (!f.aPreparer) return@launch
            _etat.update { it.copy(prepare = true) }
            surveiller(true)
            try {
                moteur?.reglerFils(if (voixProbable) processeur.enParlant(fils()) else fils())
                f.preparer()
            } catch (e: Exception) {
                // Interrompu ou raté : la première question lira les consignes elle-même.
            } finally {
                surveiller(false)
                _etat.update { it.copy(prepare = false) }
            }
        }
    }

    private fun interrompre() { if (_etat.value.prepare) moteur?.demanderArret() }

    /**
     * Quand la mémoire manque, Android ferme l'appli d'un coup, sans prévenir. On note donc le mode employé (1 rapide,
     * 2 économe) avant un gros effort, et on l'efface après : s'il est encore là au démarrage, l'effort a mal fini.
     * Seulement quand l'appli est à l'écran : la quitter en plein calcul n'est pas une panne.
     */
    @Synchronized private fun surveiller(effort: Boolean) {
        enEffort = effort
        reglages.edit().putInt(EFFORT, if (!effort || !aLEcran) 0 else if (econome) 2 else 1).commit()
    }

    @Synchronized fun affichee(oui: Boolean) {
        aLEcran = oui
        if (oui && _etat.value.page == Page.DISCUSSION) preparerVoix()
        if (!oui) quitterVoix()              // jamais de micro ouvert, ni de voix qui parle, derrière une autre appli
        if (enEffort) surveiller(true)
    }

    private fun fils() = reglages.getInt("fils", processeur.rapides)

    private fun fermer() {
        val ancien = moteur
        moteur = null
        fil = null
        ancien?.close()
        _etat.update { it.copy(pret = null) }
    }

    /** « Parler » : une question à la voix, et la réponse dite. */
    fun parler() {
        if (!_etat.value.voix.installee) { proposerVoix(true); return }
        if (moteur == null || _etat.value.occupe) return
        ecouter(suite = false)
    }

    /** La dernière question était à la voix, ou la voix vient d'être installée : la prochaine sera sans doute à la voix. */
    private val voixProbable get() = _etat.value.voix.installee && reglages.getBoolean(PARLE, false)

    private fun preparerVoix() {
        if (voixProbable && _etat.value.pret != null)
            viewModelScope.launch(parole) { try { conversation.preparer() } catch (e: Throwable) { /* redit au moment de parler */ } }
    }

    fun proposerVoix(oui: Boolean) = _etat.update { it.copy(voix = it.voix.copy(proposee = oui)) }

    fun mainsLibres(oui: Boolean) {
        reglages.edit().putBoolean(MAINS_LIBRES, oui).apply()
        _etat.update { it.copy(voix = it.voix.copy(mainsLibres = oui)) }
    }

    fun conclure() = conversation.conclure()

    private fun voix(m: Moment, entendu: String = "") = _etat.update { it.copy(voix = it.voix.copy(moment = m, entendu = entendu, proposee = false)) }

    /** [suite] : l'appli réécoute d'elle-même après une réponse ; elle le signale, et se tait si personne ne répond. */
    private fun ecouter(suite: Boolean) {
        conversation.autoriser()
        prise.prendre()
        voix(Moment.OUVRE)
        _etat.update { it.copy(erreur = null) }
        viewModelScope.launch {
            var souci: String? = null
            val texte = withContext(parole) {
                try {
                    conversation.ecouter(suite, { voix(Moment.ECOUTE) }, { voix(Moment.ECOUTE, it) })
                } catch (e: Throwable) {
                    souci = e.message ?: "L'écoute n'a pas pu démarrer."
                    null
                }
            }
            if (texte != null && texte.isEmpty() && !suite) souci = "Je n'ai rien entendu. Touche « Parler », puis pose ta question."
            voix(Moment.REPOS)
            if (!texte.isNullOrEmpty() && !Dire.adieu(texte)) demander(texte, aVoixHaute = true)
            else _etat.update { it.copy(erreur = souci) }
            if (_etat.value.voix.moment == Moment.REPOS) prise.rendre()
        }
    }

    /** Coupe le micro et la voix, et rend leur mémoire. */
    private fun quitterVoix() {
        conversation.annuler()
        conversation.taire()
        viewModelScope.launch(parole) { conversation.fermer() }
    }

    fun demander(question: String) = demander(question, aVoixHaute = false)

    /** Autorise ou coupe un endroit où chercher. */
    fun permettre(ou: Ou, oui: Boolean) {
        reglages.edit().putBoolean(ou.name, oui).apply()
        _etat.update { it.copy(savoir = it.savoir.copy(permis = if (oui) it.savoir.permis + ou else it.savoir.permis - ou)) }
        viewModelScope.launch(calcul) { fil?.relire() }           // sa consigne dit s'il peut compter sur Internet
    }

    /** Lance la recherche proposée sous une réponse ; [accorde] : la personne vient de l'autoriser. */
    fun chercher(d: Demande, accorde: Boolean) = chercher(d, accorde, aVoixHaute = false)

    private fun chercher(d: Demande, accorde: Boolean, aVoixHaute: Boolean) {
        if (_etat.value.occupe) return
        if (!accorde) { demander("Cherche sur ${d.ou.nom} : ${d.quoi}", aVoixHaute, d.copy(explicite = true)); return }
        permettre(d.ou, true)
        val question = _etat.value.messages.lastOrNull { it.deMoi }?.texte ?: d.quoi
        // La demande d'accord n'a plus lieu d'être : la réponse prend sa place.
        _etat.update { if (it.messages.lastOrNull()?.accord == true) it.copy(messages = it.messages.dropLast(2)) else it }
        demander(question, aVoixHaute, d.copy(explicite = true))
    }

    /** Demande au modèle de répondre avec ses mots, d'après le dernier passage cité. */
    fun expliquer() {
        val pages = _etat.value.messages.lastOrNull()?.pages ?: return
        if (pages.isNotEmpty()) demander("Avec cet extrait, réponds à ma question en une ou deux phrases simples.", aVoixHaute = false, sur = pages.take(1))
    }

    private fun demander(question: String, aVoixHaute: Boolean, voulue: Demande? = null, sur: List<Extrait> = emptyList()) {
        val q = question.trim()
        val f = fil ?: return
        val m = moteur ?: return
        if (q.isEmpty() || _etat.value.occupe) return
        val attend = _etat.value.messages.lastOrNull()?.takeIf { it.accord }?.offre
        if (attend != null && voulue == null && Demandes.accord(q) == true) { chercher(attend, accorde = true, aVoixHaute); return }
        continuer = true
        val id = souvenirs.enCours ?: souvenirs.nouvelle().also { souvenirs.enCours = it }
        val envoi = System.nanoTime() / 1_000_000
        _etat.update { it.copy(messages = it.messages + Message(true, q) + Message(false, ""), repond = true, lecture = 0, erreur = null) }
        reglages.edit().putBoolean(PARLE, aVoixHaute).apply()
        val bouche = if (aVoixHaute) { voix(Moment.REPONSE); conversation.parler { premierSon(envoi) } } else null
        val suivi = viewModelScope.launch {
            while (true) { delay(200); _etat.update { if (it.lecture != null) it.copy(lecture = m.avancement) else it } }
        }
        val reponse = viewModelScope.launch(Dispatchers.IO) {
            try {
                val retenus = souvenirs.reperer(q)
                if (retenus.isNotEmpty()) _etat.update { it.copy(messages = it.messages.dropLast(2) + it.messages[it.messages.size - 2].copy(retenus = retenus) + it.messages.last()) }
                // Un secret ne sort jamais du téléphone, même quand la personne demande de chercher.
                if (attend != null && Demandes.accord(q) == false) { repondreDeMemoire(f, id, q, "D'accord, je ne cherche pas.", bouche); return@launch }
                val lue = if (sur.isNotEmpty()) null else voulue ?: Demandes.lire(q, sujet)
                val secret = Faits.secretDonne(q)
                if (secret && lue?.explicite == true) { repondreDeMemoire(f, id, q, "Je n'envoie pas ce message : il contient un code ou un mot de passe.", bouche); return@launch }
                val d = lue.takeIf { !secret }
                if (d?.explicite == true) { chercherSurDemande(f, id, q, d, bouche); return@launch }
                // Ce que le code sait répondre part tout de suite, sans attendre que le modèle ait fini de lire ses consignes.
                val su = if (sur.isEmpty()) souvenirs.chercher(q) else null
                if (su is Trouvaille.Reponse) { repondreDeMemoire(f, id, q, su.texte, bouche); return@launch }
                val (trouve, souci) = if (d == null) null to null else chercherDOffice(d)
                if (trouve != null) citer(f, id, q, trouve, bouche)
                else repondre(f, m, id, q, su as? Trouvaille.Aide, envoi, bouche, sur, souci, d)
            } catch (e: LectureArretee) {
                // La question est retirée : ce qu'elle avait appris à NEXUS aussi.
                val retires = _etat.value.messages.takeLast(2).flatMap { it.retenus }
                _etat.update { it.copy(messages = it.messages.dropLast(2)) }
                for ((s, ancien) in retires) { souvenirs.oublier(s.id); if (ancien != null) souvenirs.retenir(ancien.texte) }
            } catch (e: Exception) {
                _etat.update { it.copy(messages = it.messages.dropLast(1), erreur = e.message) }
            } finally {
                suivi.cancel()
                montrerSouvenirs()
                _etat.update { it.copy(repond = false, lecture = null) }
            }
        }
        if (bouche != null) viewModelScope.launch {
            reponse.join()
            val souci = withContext(parole) { conversation.finirDeDire() }
            voix(Moment.REPOS)
            if (souci != null) _etat.update { it.copy(erreur = it.erreur ?: "La voix n'a pas pu lire la réponse : ${souci.message}") }
            // Arrêté ou en échec, on ne rouvre pas le micro sans qu'on le demande.
            val e = _etat.value
            if (souci == null && continuer && aLEcran && e.erreur == null && e.voix.mainsLibres && e.page == Page.DISCUSSION) ecouter(suite = true)
            else prise.rendre()
        }
    }

    private fun lire(d: Demande): Trouve? {
        if (!continuer) throw LectureArretee()
        if ((getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).activeNetwork == null)
            throw SansReponse("Pas de connexion à Internet.")
        _etat.update { it.copy(savoir = it.savoir.copy(enCours = d.ou)) }
        try {
            return recherche.chercher(d)
        } catch (e: java.io.IOException) {
            if (!continuer) throw LectureArretee()
            throw e as? SansReponse ?: SansReponse("La connexion à Internet a été coupée.")
        } finally {
            _etat.update { it.copy(savoir = it.savoir.copy(enCours = null)) }
        }
    }

    /** Une question de fait : NEXUS cherche de lui-même là où la personne l'a permis. Renvoie aussi ce qui a manqué. */
    private fun chercherDOffice(d: Demande): Pair<Trouve?, String?> {
        val permis = _etat.value.savoir.permis
        // Wikipédia répond mal à ce qui change tout le temps ; Internet peut remplacer Wikipédia.
        val ou = (if (d.ou == Ou.WIKIPEDIA) listOf(Ou.WIKIPEDIA, Ou.INTERNET) else listOf(Ou.INTERNET)).filter { it in permis }
        if (ou.isEmpty()) return null to null
        var souci = "Rien trouvé sur ${ou.joinToString(" ni sur ") { it.nom }}."
        for (o in ou) try { lire(d.copy(ou = o))?.let { return it to null } } catch (e: SansReponse) { souci = e.message!! }
        return null to "$souci Cette réponse vient du modèle, à vérifier."
    }

    private fun chercherSurDemande(f: Fil, id: Long, q: String, d: Demande, bouche: Bouche?) {
        if (d.ou !in _etat.value.savoir.permis) {
            val texte = if (d.ou == Ou.WIKIPEDIA) ACCORD_WIKIPEDIA else ACCORD_INTERNET
            derniere(Message(false, texte, offre = d, accord = true))
            if (bouche != null) dire(texte, bouche)
            return
        }
        val trouve = try { lire(d) } catch (e: SansReponse) { return repondreDeMemoire(f, id, q, "Je n'ai pas pu chercher. ${e.message}", bouche) }
        if (trouve != null) return citer(f, id, q, trouve, bouche)
        repondreDeMemoire(f, id, q, "Je n'ai rien trouvé sur ${d.ou.nom} pour « ${d.quoi} ».", bouche)
        if (d.ou == Ou.WIKIPEDIA) derniere(_etat.value.messages.last().copy(offre = d.copy(ou = Ou.INTERNET)))
    }

    /** Montre les passages trouvés, mot pour mot, avec leurs pages. Le modèle les lira avant la question suivante. */
    private fun citer(f: Fil, id: Long, q: String, t: Trouve, bouche: Bouche?) {
        sujet = if (t.demande.ou == Ou.WIKIPEDIA) t.extraits[0].titre else Demandes.sujet(t.demande.quoi)
        derniere(Message(false, t.texte, pages = t.extraits, cherche = "Cherché sur ${t.demande.ou.nom} : « ${t.envoye} »",
            offre = if (t.demande.ou == Ou.WIKIPEDIA) t.demande.copy(ou = Ou.INTERNET) else null))
        if (bouche != null) dire(t.aVoix, bouche)
        noter(id, q, t.texte, pages = t.extraits)
        viewModelScope.launch(calcul) { f.ajouter(Echange(q, t.texte)) }
        preparer()
    }

    private fun dire(texte: String, bouche: Bouche) = Phrases().let { it.ajouter(texte) + it.finir() }.forEach(bouche::dire)

    /** La mémoire répond elle-même, mot pour mot. Le modèle lira l'échange avant la question suivante, pour garder le fil. */
    private fun repondreDeMemoire(f: Fil, id: Long, q: String, texte: String, bouche: Bouche?) {
        derniere(Message(false, texte))
        if (bouche != null) dire(texte, bouche)
        if (!noter(id, q, texte, parCode = true)) return
        viewModelScope.launch(calcul) { f.ajouter(Echange(q, texte)) }
        preparer()
    }

    /** [sur] : les passages que le modèle doit expliquer ; [souci] : pourquoi aucune page ne répond ; [d] : ce qu'on pourrait chercher. */
    private suspend fun repondre(f: Fil, m: MoteurLlama, id: Long, q: String, aide: Trouvaille.Aide?, envoi: Long, bouche: Bouche?, sur: List<Extrait>, souci: String?, d: Demande?) =
        withContext(calcul) {
            surveiller(true)
            val phrases = Phrases()
            var dit = 0
            try {
                if (!continuer) throw LectureArretee()
                m.reglerFils(if (bouche != null) processeur.enParlant(fils()) else fils())
                aide?.echange?.let(f::rappeler)
                val r = f.repondre(q, envoi, aide?.rappel) { texte ->
                    derniere(Message(false, texte))
                    if (bouche != null && texte.length > dit) { phrases.ajouter(texte.substring(dit)).forEach(bouche::dire); dit = texte.length }
                    continuer
                }
                if (r.fin != Fin.ARRETEE) { phrases.finir().forEach { bouche?.dire(it) }; aide?.prudence?.let { bouche?.dire(it) } }
                val verifie = if (sur.isEmpty()) null else Controle.mise(Controle.inconnus(r.texte, sur.joinToString(" ") { "${it.titre} ${it.texte}" }, q))
                // Une question de fait sans page pour y répondre : la personne peut chercher elle-même.
                val offre = d?.takeIf { it.ou !in _etat.value.savoir.permis }?.copy(explicite = true)
                derniere(Message(false, r.texte.ifEmpty { "Je n'ai pas de réponse." }, listOfNotNull(aide?.prudence, souci, verifie, when (r.fin) {
                    Fin.TERMINEE -> null
                    Fin.ARRETEE -> "Arrêtée à ta demande."
                    Fin.COUPEE -> "Réponse coupée : elle devenait trop longue. Dis « continue » pour la suite."
                    Fin.REPETEE -> "Arrêtée : le modèle se répétait."
                }).joinToString("\n").ifEmpty { null }, r.chrono, source = aide?.origine ?: sur.firstOrNull()?.let { "D'après l'extrait de ${it.site}" }, offre = offre))
                if (r.texte.isNotEmpty()) noter(id, q, r.texte)
            } finally {
                surveiller(false)
            }
        }

    /** Garde l'échange dans le téléphone. Un message qui donne un code ou un mot de passe ne l'est jamais, et l'écran le dit. */
    private fun noter(id: Long, q: String, r: String, parCode: Boolean = false, pages: List<Extrait> = emptyList()): Boolean {
        val garde = try { souvenirs.noter(id, q, r, parCode, pages) } catch (e: java.io.IOException) {
            dire("Cet échange n'a pas pu être gardé : ${e.message}")
            return true
        }
        if (!garde && souvenirs.active) _etat.update {
            val m = it.messages.last()
            it.copy(messages = it.messages.dropLast(1) + m.copy(note = listOfNotNull(m.note, "Cet échange contient un code ou un mot de passe : il ne sera pas gardé.").joinToString(" ")))
        }
        return garde
    }

    private fun montrerSouvenirs() {
        val s = Souvenirs(souvenirs.active, souvenirs.faits().asReversed(), souvenirs.discussions().map { Passee(it.id, it.titre, souvenirs.quand(it.derniere), it.tours.size) }, souvenirs.enCours)
        _etat.update { it.copy(souvenirs = s) }
    }

    /** Remet à l'écran, et dans la tête du modèle, une discussion gardée ; ou en commence une nouvelle. */
    private fun remettre(id: Long?) {
        if (id != null && id == souvenirs.enCours && _etat.value.messages.isNotEmpty()) return       // elle y est déjà
        val tours = id?.let(souvenirs::discussion)?.tours ?: emptyList()
        souvenirs.enCours = id.takeIf { tours.isNotEmpty() }
        sujet = tours.lastOrNull()?.pages?.firstOrNull()?.takeIf { it.site == Ou.WIKIPEDIA.nom }?.titre
        _etat.update { it.copy(messages = tours.flatMap { t -> listOf(Message(true, t.question), Message(false, t.reponse, pages = t.pages)) }, erreur = null) }
        viewModelScope.launch(calcul) { fil?.reprendre(tours.map { Echange(it.question, it.reponse) }) }
        viewModelScope.launch(Dispatchers.IO) { montrerSouvenirs() }
    }

    fun reprendre(id: Long) { if (!_etat.value.occupe) { interrompre(); ouvrir(Page.DISCUSSION, id) } }

    private fun changerSouvenirs(quoi: () -> Unit) {
        if (_etat.value.occupe) return
        viewModelScope.launch(Dispatchers.IO) {
            val souci = try { quoi(); null } catch (e: java.io.IOException) { "La mémoire n'a pas pu être enregistrée : ${e.message}" }
            montrerSouvenirs()
            _etat.update { it.copy(erreur = souci ?: it.erreur) }
        }
    }

    fun seSouvenir(oui: Boolean) = changerSouvenirs { souvenirs.active = oui }

    /** Oublie un souvenir ; [remettre] rend celui qu'il venait de remplacer. */
    fun oublier(id: Long, remettre: String? = null) = changerSouvenirs {
        souvenirs.oublier(id)
        if (remettre != null) souvenirs.retenir(remettre)
        _etat.update { e -> e.copy(messages = e.messages.map { m -> if (m.retenus.any { it.first.id == id }) m.copy(retenus = m.retenus.filter { it.first.id != id }) else m }) }
    }

    /** Corrige le souvenir [id], ou en ajoute un. */
    fun ecrireSouvenir(id: Long?, texte: String) = changerSouvenirs {
        val fait = if (id != null) souvenirs.corriger(id, texte) else souvenirs.retenir(texte) != null
        _etat.update { it.copy(erreur = if (fait) null else "Je n'ai pas retenu ce texte. Je ne garde ni mot de passe, ni code, ni numéro de carte ou de compte.") }
    }

    fun supprimerDiscussion(id: Long) = changerSouvenirs {
        souvenirs.supprimer(id)
        if (id == souvenirs.enCours) remettre(null)
    }

    fun toutOublier() = changerSouvenirs { souvenirs.toutOublier(); remettre(null) }

    private fun premierSon(envoi: Long) {
        val s = (System.nanoTime() / 1_000_000 - envoi) / 1000.0
        _etat.update { it.copy(voix = it.voix.copy(moment = Moment.PAROLE), messages = it.messages.dropLast(1) + it.messages.last().copy(voixS = s)) }
    }

    private fun derniere(m: Message) =
        _etat.update { it.copy(messages = it.messages.dropLast(1) + m.copy(voixS = it.messages.last().voixS), lecture = null) }

    fun arreter() {
        continuer = false
        recherche.annuler()
        moteur?.demanderArret()
        conversation.annuler()
        conversation.taire()
    }

    fun nouvelleDiscussion() {
        if (_etat.value.occupe) return
        remettre(null)
        preparer()
    }

    fun mesurer() {
        val m = moteur ?: return
        if (_etat.value.occupe) return
        interrompre()
        continuer = true
        _etat.update { it.copy(mesure = 0 to "Préparation", bilan = null, rapport = null, erreur = null) }
        viewModelScope.launch(calcul) {
            surveiller(true)
            try {
                val dialogue = _etat.value.pret!!.dialogue
                val avant = chaleur()
                val b = Mesure.lancer(m, dialogue, processeur.candidats, { continuer }, { n, quoi -> _etat.update { it.copy(mesure = n to quoi) } })
                val apres = chaleur()
                if (b != null) {
                    reglages.edit().putInt("fils", b.fils).apply()
                    val chaleur = if (avant != null && apres != null) "%.1f °C puis %.1f °C".format(Locale.FRANCE, avant, apres) else null
                    val e = _etat.value
                    _etat.update { it.copy(bilan = b, rapport = Mesure.rapport(b, telephone(), e.pret?.fichier ?: "", e.chargementS, chaleur, memoireAuDepart)) }
                } else if (continuer) {
                    _etat.update { it.copy(erreur = "La mesure n'a pas abouti : relance-la.") }
                }
            } catch (e: LectureArretee) {
                // Arrêt demandé : rien à dire.
            } catch (e: Exception) {
                _etat.update { it.copy(erreur = e.message) }
            } finally {
                surveiller(false)
                // La mesure a vidé la mémoire du modèle : le fil relira ce dont il a besoin.
                fil?.relire()
                _etat.update { it.copy(mesure = null) }
            }
        }
    }

    private fun telephone(): String {
        val puce = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        return "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, puce $puce, " +
            "${processeur.coeurs} cœurs, ${Telechargement.enGo(memoire().totalMem)} de mémoire"
    }

    private fun chaleur(): Double? =
        getApplication<Application>().registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.let { it / 10.0 }

    override fun onCleared() {
        continuer = false
        recevoir = false
        val m = moteur
        m?.demanderArret()
        calcul.executor.execute { fermer() }
        calcul.close()
        conversation.annuler()
        conversation.taire()
        parole.executor.execute { conversation.fermer() }
        parole.close()
        prise.rendre()
    }

    companion object {
        private const val EFFORT = "effort"
        private const val ECONOME = "econome"
        private const val MAINS_LIBRES = "mainsLibres"
        /** La voix a servi : il faut lui garder de la mémoire. */
        private const val PARLE = "parle"

        const val ENVOI_WIKIPEDIA = "Seul le sujet de ta question part chez Wikipédia, une encyclopédie sans publicité tenue par une association."
        const val ENVOI_INTERNET = "Ta question part chez Keenable, un moteur de recherche américain, avec l'adresse de ta connexion. Il la garde et peut s'en servir pour améliorer ses produits, dont son IA."
        private const val RESTE = "Ni tes souvenirs, ni le reste de la discussion ne partent. Tu pourras le couper à l'accueil. Tu es d'accord ?"
        private const val ACCORD_WIKIPEDIA = "Il me faut ton accord pour aller sur Wikipédia. $ENVOI_WIKIPEDIA $RESTE"
        private const val ACCORD_INTERNET = "Il me faut ton accord pour chercher sur Internet. $ENVOI_INTERNET $RESTE"

        /** La même règle que NEXUS sur PC : il ne prétend jamais avoir agi. Sans l'heure : le texte sert toute la journée. */
        fun consigne(maintenant: LocalDateTime = LocalDateTime.now(), internet: Boolean = false): String =
            "Tu es NEXUS, l'assistant de ce téléphone${if (internet) "" else ", sans Internet"}. Réponds en français, simplement et brièvement. " +
                "Tu sais discuter, expliquer et rédiger des textes, mais tu ne peux rien faire dans le téléphone : ni rappel, ni message, ni appel. " +
                "Si on te le demande, dis-le. Si tu ne sais pas, dis-le. " +
                "Nous sommes le ${maintenant.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE))}."
    }
}
