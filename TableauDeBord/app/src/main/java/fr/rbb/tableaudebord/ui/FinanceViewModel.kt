package fr.rbb.tableaudebord.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.data.DepotFinance
import fr.rbb.tableaudebord.data.EtatFinance
import fr.rbb.tableaudebord.data.LigneFinance
import fr.rbb.tableaudebord.net.JetonInvalide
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
                val n = depot.importerDepuisDrive(app.api)
                "Excel importé : $n lignes."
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
}
