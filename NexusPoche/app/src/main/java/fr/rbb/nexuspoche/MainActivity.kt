package fr.rbb.nexuspoche

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.rbb.nexuspoche.ui.Actions
import fr.rbb.nexuspoche.ui.Appli

class MainActivity : ComponentActivity() {
    private val vm: PocheViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val barre = SystemBarStyle.dark(0xFF0D1520.toInt())
        enableEdgeToEdge(barre, barre)
        val actions = Actions(
            aller = vm::aller, choisir = vm::choisir, telecharger = ::telecharger, arreterTelechargement = vm::arreterTelechargement,
            supprimer = vm::supprimer, ouvrir = vm::ouvrir, demander = vm::demander, arreter = vm::arreter,
            nouvelle = vm::nouvelleDiscussion, mesurer = vm::mesurer, partager = ::partager,
        )
        setContent {
            val etat by vm.etat.collectAsStateWithLifecycle()
            val veille = remember(etat.reception != null, etat.occupe) { etat.reception != null || etat.occupe }
            // Écran éteint, Android ralentit l'appli ou coupe le téléchargement.
            LaunchedEffect(veille) {
                if (veille) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            BackHandler(enabled = etat.page != Page.ACCUEIL) { vm.aller(Page.ACCUEIL) }
            Appli(etat, actions)
        }
    }

    override fun onStart() { super.onStart(); vm.affichee(true) }
    override fun onStop() { vm.affichee(false); super.onStop() }

    private fun telecharger() {
        if (!vm.connexionComptee()) return vm.telecharger()
        AlertDialog.Builder(this)
            .setMessage("Tu n'es pas en Wi-Fi. Ce téléchargement prendra une grosse part de ton forfait. Continuer quand même ?")
            .setPositiveButton("Continuer") { _, _ -> vm.telecharger() }
            .setNegativeButton("Attendre le Wi-Fi", null)
            .show()
    }

    private fun partager(texte: String) = startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte), "Envoyer le résultat"))
}
