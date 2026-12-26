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
import fr.rbb.nexuspoche.modele.Annule
import fr.rbb.nexuspoche.modele.Distant
import fr.rbb.nexuspoche.modele.FichierVoix
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import fr.rbb.nexuspoche.moteur.Chrono
import fr.rbb.nexuspoche.moteur.Fil
import fr.rbb.nexuspoche.moteur.Fin
import fr.rbb.nexuspoche.moteur.LectureArretee
import fr.rbb.nexuspoche.moteur.MoteurLlama
import fr.rbb.nexuspoche.moteur.Processeur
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

enum class Page { ACCUEIL, DISCUSSION, MESURE, APROPOS }

data class Message(val deMoi: Boolean, val texte: String, val note: String? = null, val chrono: Chrono? = null, val voixS: Double? = null)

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

    private fun depart(): Etat {
        val conseille = Modele.conseille(memoire().totalMem)
        val choisi = Modele.entries.firstOrNull { it.name == reglages.getString("modele", null) } ?: conseille
        val effort = reglages.getInt(EFFORT, 0)
        if (effort != 0) {
            surveiller(false)
            reglages.edit().putInt(ECONOME, BuildConfig.VERSION_CODE).apply()
        }
        return Etat(modele = choisi, conseille = conseille, incompatible = !processeur.compatible, erreur = when (effort) {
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
        _etat.update { it.copy(page = page, erreur = null) }
        if (page == Page.DISCUSSION) { preparer(); preparerVoix() }
    }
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

    /** Charge le modèle choisi s'il ne l'est pas déjà, puis ouvre [page]. */
    fun ouvrir(page: Page) {
        val m = _etat.value.modele
        if (_etat.value.chargement) return
        if (_etat.value.pret == m) { aller(page); return }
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
                fil = Fil(nouveau, m.dialogue, { consigne() }, reserve = getApplication<Application>().cacheDir.resolve("consignes"),
                    cle = "${m.sha256} $econome ${BuildConfig.VERSION_CODE}")
                surveiller(false)
                _etat.update {
                    it.copy(chargement = false, pret = m, page = page, messages = emptyList(), bilan = null, rapport = null,
                        chargementS = (System.nanoTime() - debut) / 1e9)
                }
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

    private fun demander(question: String, aVoixHaute: Boolean) {
        val q = question.trim()
        val f = fil ?: return
        val m = moteur ?: return
        if (q.isEmpty() || _etat.value.occupe) return
        continuer = true
        val envoi = System.nanoTime() / 1_000_000
        _etat.update { it.copy(messages = it.messages + Message(true, q) + Message(false, ""), repond = true, lecture = 0, erreur = null) }
        reglages.edit().putBoolean(PARLE, aVoixHaute).apply()
        val bouche = if (aVoixHaute) { voix(Moment.REPONSE); conversation.parler { premierSon(envoi) } } else null
        val suivi = viewModelScope.launch {
            while (true) { delay(200); _etat.update { if (it.lecture != null) it.copy(lecture = m.avancement) else it } }
        }
        val reponse = viewModelScope.launch(calcul) {
            surveiller(true)
            val phrases = Phrases()
            var dit = 0
            try {
                if (!continuer) throw LectureArretee()
                m.reglerFils(if (aVoixHaute) processeur.enParlant(fils()) else fils())
                val r = f.repondre(q, envoi) { texte ->
                    derniere(Message(false, texte))
                    if (bouche != null && texte.length > dit) { phrases.ajouter(texte.substring(dit)).forEach(bouche::dire); dit = texte.length }
                    continuer
                }
                if (r.fin != Fin.ARRETEE) phrases.finir().forEach { bouche?.dire(it) }
                derniere(Message(false, r.texte.ifEmpty { "Je n'ai pas de réponse." }, when (r.fin) {
                    Fin.TERMINEE -> null
                    Fin.ARRETEE -> "Arrêtée à ta demande."
                    Fin.COUPEE -> "Réponse coupée : elle devenait trop longue. Dis « continue » pour la suite."
                    Fin.REPETEE -> "Arrêtée : le modèle se répétait."
                }, r.chrono))
            } catch (e: LectureArretee) {
                _etat.update { it.copy(messages = it.messages.dropLast(2)) }
            } catch (e: Exception) {
                _etat.update { it.copy(messages = it.messages.dropLast(1), erreur = e.message) }
            } finally {
                suivi.cancel()
                surveiller(false)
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

    private fun premierSon(envoi: Long) {
        val s = (System.nanoTime() / 1_000_000 - envoi) / 1000.0
        _etat.update { it.copy(voix = it.voix.copy(moment = Moment.PAROLE), messages = it.messages.dropLast(1) + it.messages.last().copy(voixS = s)) }
    }

    private fun derniere(m: Message) =
        _etat.update { it.copy(messages = it.messages.dropLast(1) + m.copy(voixS = it.messages.last().voixS), lecture = null) }

    fun arreter() {
        continuer = false
        moteur?.demanderArret()
        conversation.annuler()
        conversation.taire()
    }

    fun nouvelleDiscussion() {
        if (_etat.value.occupe) return
        _etat.update { it.copy(messages = emptyList(), erreur = null) }
        viewModelScope.launch(calcul) { fil?.recommencer() }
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

        /** La même règle que NEXUS sur PC : il ne prétend jamais avoir agi. Sans l'heure : le texte sert toute la journée. */
        fun consigne(maintenant: LocalDateTime = LocalDateTime.now()): String =
            "Tu es NEXUS, l'assistant de ce téléphone, sans Internet. Réponds en français, simplement et brièvement. " +
                "Tu sais discuter, expliquer et rédiger des textes, mais tu ne peux rien faire dans le téléphone : ni rappel, ni message, ni appel. " +
                "Si on te le demande, dis-le. Si tu ne sais pas, dis-le. " +
                "Nous sommes le ${maintenant.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE))}."
    }
}
