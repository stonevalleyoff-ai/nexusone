package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.net.ErreurTache
import fr.rbb.tableaudebord.net.TachesClaude
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

/**
 * Lancement à la demande des tris de Claude (déclencheur API des tâches planifiées).
 * Partagé par l'écran et la relève en arrière-plan.
 */
class LanceurTris(context: Context, private val coffre: Coffre, private val taches: TachesClaude) {

    private val prefs = context.getSharedPreferences("tdb_tris", Context.MODE_PRIVATE)

    private fun cleJeton(boite: String) = "jeton_tri_$boite"

    private val _jetons = MutableStateFlow(emptySet<String>())
    /** Tris dont le jeton est enregistré. */
    val jetons: StateFlow<Set<String>> = _jetons.asStateFlow()

    init {
        _jetons.value = lireJetons()
    }

    /** Dernier état des lancements (ligne d'état sous la barre du haut). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Tris lancés (ou déjà en cours) dont on attend la synthèse. */
    private val _lances = MutableSharedFlow<List<String>>(extraBufferCapacity = 4)
    val lances: SharedFlow<List<String>> = _lances.asSharedFlow()

    /** Id de la tâche : celui tiré de l'adresse de lancement collée dans l'appli, sinon celui de la compilation. */
    fun idTache(boite: String): String =
        prefs.getString("trig_$boite", null).orEmpty().ifEmpty { Config.TRIS[boite].orEmpty() }

    private fun lireJetons() = Config.TRIS.keys.filter { coffre.lire(cleJeton(it)) != null && idTache(it).isNotEmpty() }.toSet()

    /**
     * Adresse de lancement collée (…/routines/trig_…/fire) ou id seul : on garde l'id. Renvoie false si
     * le texte n'en contient pas.
     */
    fun enregistrerAdresse(boite: String, adresse: String): Boolean {
        val id = Regex("trig_[A-Za-z0-9]+").find(adresse)?.value ?: return false
        prefs.edit().putString("trig_$boite", id).apply()
        _jetons.value = lireJetons()
        return true
    }

    fun enregistrerJeton(boite: String, jeton: String?) {
        coffre.ecrire(cleJeton(boite), jeton)
        _jetons.value = lireJetons()
    }

    /** Consigne complète du tri, fournie par l'appli (null : ancien texte, la tâche Claude porte sa consigne). */
    var consigneTri: (() -> String?)? = null

    /** Le relais (tâche Claude du tri Gmail) est-il prêt : id et jeton ? */
    val relaisPret: Boolean get() = idTache(RELAIS).isNotEmpty() && coffre.lire(cleJeton(RELAIS)) != null

    /**
     * Envoie une consigne au relais Claude. [cle] évite un double envoi à moins de 2 minutes ;
     * [attendus] = synthèses que l'appli guettera ensuite. Renvoie le message à afficher.
     */
    suspend fun envoyer(cle: String, texte: String, attendus: List<String>): String {
        val id = idTache(RELAIS)
        val jeton = coffre.lire(cleJeton(RELAIS))
        if (id.isEmpty() || jeton == null) return "Relais Claude non configuré (page Plus → Tris de Claude)"
        val maintenant = System.currentTimeMillis()
        if (maintenant - prefs.getLong("envoi_$cle", 0L) < 2 * 60_000L) return "Déjà envoyé il y a moins de 2 minutes"
        return try {
            taches.lancer(id, jeton, texte)
            prefs.edit().putLong("envoi_$cle", maintenant).apply()
            if (attendus.isNotEmpty()) _lances.tryEmit(attendus)
            "Envoyé à Claude"
        } catch (e: ErreurTache) {
            "Refusé : ${e.message}"
        } catch (e: IOException) {
            PAS_DE_CONNEXION
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Jeton mal collé (saut de ligne, caractère spécial) : l'en-tête HTTP est refusé avant tout envoi.
            "Refusé : jeton de la tâche invalide, recolle-le (page Plus → Tris de Claude)"
        }
    }

    /** Quand le tri de cette boîte a été lancé pour la dernière fois (0 : jamais, ou pas un tri à jeton). */
    fun lanceLe(boite: String): Long = prefs.getLong("lance_$boite", 0L)

    fun definirMessage(m: String?) {
        _message.value = m
    }

    /** Lance les tris qui ont un jeton (pas de relance à moins de 10 min). */
    suspend fun lancer(nomBoite: (String) -> String) {
        val aLancer = Config.TRIS.keys.mapNotNull { b ->
            val id = idTache(b)
            if (id.isEmpty()) null else coffre.lire(cleJeton(b))?.let { Triple(b, id, it) }
        }
        if (aLancer.isEmpty()) return
        val maintenant = System.currentTimeMillis()
        val lances = mutableListOf<String>()
        val dejaEnCours = mutableListOf<String>()
        val erreurs = mutableListOf<String>()
        for ((b, id, jeton) in aLancer) {
            if (maintenant - prefs.getLong("lance_$b", 0L) < Config.TRI_RELANCE_MIN_MS) {
                dejaEnCours += b
                continue
            }
            try {
                val consigne = if (b == RELAIS) runCatching { consigneTri?.invoke() }.getOrNull() else null
                taches.lancer(id, jeton, consigne ?: "Lancé à la demande depuis l'appli Tableau de bord (bouton Actualiser).")
                prefs.edit().putLong("lance_$b", maintenant).apply()
                lances += b
            } catch (e: ErreurTache) {
                erreurs += nomBoite(b) + " : " + e.message
            } catch (e: IOException) {
                erreurs += nomBoite(b) + " : pas de connexion"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                erreurs += nomBoite(b) + " : jeton de la tâche invalide, recolle-le (page Plus → Tris de Claude)"
            }
        }
        val parties = mutableListOf<String>()
        if (lances.isNotEmpty()) parties += "Tri ${lances.joinToString(" et ") { nomBoite(it) }} lancé"
        if (dejaEnCours.isNotEmpty()) parties += "${dejaEnCours.joinToString(" et ") { nomBoite(it) }} déjà lancé il y a moins de 10 min"
        parties += erreurs
        _message.value = parties.joinToString(" · ")
        val attendus = lances + dejaEnCours
        if (attendus.isNotEmpty()) _lances.tryEmit(attendus)
    }

    companion object {
        /** La tâche Claude qui sert de relais : celle du tri Gmail. */
        const val RELAIS = "gmail"

        /** Message d'un envoi raté faute de réseau : une tâche planifiée sera alors relancée plus tard. */
        const val PAS_DE_CONNEXION = "Pas de connexion"
    }
}
