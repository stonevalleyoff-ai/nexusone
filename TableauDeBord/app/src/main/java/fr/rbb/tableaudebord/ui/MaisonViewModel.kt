package fr.rbb.tableaudebord.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.nexus.Appareil
import fr.rbb.tableaudebord.nexus.EtatMaison
import fr.rbb.tableaudebord.nexus.Nexus
import fr.rbb.tableaudebord.nexus.NonAppaire
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Ce que l'onglet Maison affiche. */
data class VueMaison(
    val appaire: Boolean = false,
    val adresse: String? = null,
    val empreinte: String? = null,
    val etat: EtatMaison? = null,
    val chargement: Boolean = false,
    val message: String? = null,
    val enCours: Set<String> = emptySet(),          // appareils dont la commande part en ce moment
    /** Appairage en deux temps : l'empreinte à comparer avec celle du PC avant d'envoyer le code. */
    val aVerifier: Pair<String, ByteArray>? = null,
)

/** L'onglet Maison : NEXUS (le PC de la maison) et ce qu'il lit de Home Assistant. */
class MaisonViewModel(application: Application) : AndroidViewModel(application) {

    private val nexus = (application as TdbApp).nexus
    private val _vue = MutableStateFlow(VueMaison(nexus.appaire, nexus.adresse, nexus.empreinte))
    val vue: StateFlow<VueMaison> = _vue.asStateFlow()
    private var suivi: Job? = null

    /** Rafraîchit à l'ouverture de l'onglet, puis toutes les 20 secondes tant qu'il est affiché. */
    fun suivre(actif: Boolean) {
        suivi?.cancel()
        if (!actif || !nexus.appaire) return
        suivi = viewModelScope.launch {
            while (true) {
                actualiser()
                delay(20_000)
            }
        }
    }

    fun actualiser() {
        if (!nexus.appaire) return
        viewModelScope.launch {
            _vue.update { it.copy(chargement = true) }
            val resultat = runCatching { nexus.maison() }
            _vue.update { v ->
                resultat.fold(
                    { v.copy(etat = it, chargement = false) },
                    { e -> v.copy(chargement = false, message = e.message, appaire = e !is NonAppaire && v.appaire) },
                )
            }
        }
    }

    fun preparerAppairage(saisie: String) {
        val adresse = Nexus.adresse(saisie)
        if (adresse == null) {
            _vue.update { it.copy(message = "Adresse illisible : par exemple 192.168.1.20 ou 192.168.1.20:8765") }
            return
        }
        viewModelScope.launch {
            _vue.update { it.copy(chargement = true, message = null) }
            val r = runCatching { nexus.autoriteDe(adresse) }
            _vue.update { v ->
                r.fold({ v.copy(chargement = false, aVerifier = adresse to it) },
                    { e -> v.copy(chargement = false, message = "NEXUS injoignable à $adresse : ${e.message}") })
            }
        }
    }

    fun annulerAppairage() = _vue.update { it.copy(aVerifier = null) }

    fun appairer(code: String) {
        val (adresse, autorite) = _vue.value.aVerifier ?: return
        viewModelScope.launch {
            _vue.update { it.copy(chargement = true, message = null) }
            val r = runCatching { nexus.appairer(adresse, autorite, code, "Tableau de bord (${Build.MODEL})") }
            _vue.update { v ->
                r.fold({ VueMaison(true, nexus.adresse, nexus.empreinte, message = "Téléphone appairé à NEXUS.") },
                    { e -> v.copy(chargement = false, message = e.message) })
            }
            if (r.isSuccess) actualiser()
        }
    }

    fun oublier() {
        nexus.oublier()
        suivi?.cancel()
        _vue.value = VueMaison(message = "NEXUS oublié sur ce téléphone. Sur le PC : nexus serveur revoquer N.")
    }

    /** Un appui de la personne : NEXUS l'exécute tout de suite (hors serrures, alarmes, portails). */
    fun commander(a: Appareil, action: String, valeur: Double? = null) = agir(a.entite) { nexus.commander(a.entite, action, valeur) }

    fun basculer(a: Appareil) {
        Nexus.actionBascule(a)?.let { commander(a, it) }
    }

    /** Ce que NEXUS a le droit de commander de lui-même, sur demande dans la discussion. */
    fun autoriser(a: Appareil, autorise: Boolean) = agir(a.entite) { nexus.autoriser(a.entite, autorise) }

    fun repondre(id: Int, oui: Boolean) = agir("proposition-$id") { nexus.repondre(id, oui) }

    fun oublierMessage() = _vue.update { it.copy(message = null) }

    private fun agir(cle: String, bloc: suspend () -> String) {
        viewModelScope.launch {
            _vue.update { it.copy(enCours = it.enCours + cle) }
            val r = runCatching { bloc() }
            _vue.update { v ->
                v.copy(enCours = v.enCours - cle, message = r.fold({ it }, { it.message }),
                    appaire = r.exceptionOrNull() !is NonAppaire && v.appaire)
            }
            delay(800)          // le temps que Home Assistant change l'état de l'appareil
            actualiser()
        }
    }
}
