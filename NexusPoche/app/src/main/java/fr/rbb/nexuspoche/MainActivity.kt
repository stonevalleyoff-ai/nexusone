package fr.rbb.nexuspoche

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
        volumeControlStream = AudioManager.STREAM_MUSIC         // les boutons du téléphone règlent la voix, même entre deux phrases
        val barre = SystemBarStyle.dark(0xFF0D1520.toInt())
        enableEdgeToEdge(barre, barre)
        val actions = Actions(
            aller = vm::aller, choisir = vm::choisir, telecharger = { enWifi(vm::telecharger) }, arreterTelechargement = vm::arreterTelechargement,
            supprimer = vm::supprimer, ouvrir = vm::ouvrir, demander = vm::demander, arreter = vm::arreter,
            nouvelle = vm::nouvelleDiscussion, retour = vm::retour, mesurer = vm::mesurer, partager = ::partager,
            parler = ::parler, conclure = vm::conclure, mainsLibres = vm::mainsLibres, proposerVoix = vm::proposerVoix,
            telechargerVoix = { enWifi(vm::telechargerVoix) }, supprimerVoix = vm::supprimerVoix,
            reprendre = vm::reprendre, supprimerDiscussion = vm::supprimerDiscussion, seSouvenir = vm::seSouvenir,
            oublier = vm::oublier, ecrireSouvenir = vm::ecrireSouvenir, toutOublier = vm::toutOublier,
            permettre = vm::permettre, chercher = vm::chercher, expliquer = vm::expliquer, ouvrirPage = ::ouvrirPage,
        )
        setContent {
            val etat by vm.etat.collectAsStateWithLifecycle()
            val veille = remember(etat.reception != null, etat.occupe) { etat.reception != null || etat.occupe }
            // Écran éteint, Android ralentit l'appli ou coupe le téléchargement.
            LaunchedEffect(veille) {
                if (veille) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            BackHandler(enabled = etat.page != Page.ACCUEIL) { vm.retour() }
            Appli(etat, actions)
        }
    }

    override fun onStart() { super.onStart(); vm.affichee(true) }
    override fun onStop() { vm.affichee(false); super.onStop() }

    private val micro = registerForActivityResult(ActivityResultContracts.RequestPermission()) { accorde ->
        if (accorde) vm.parler()
        else vm.dire("Sans le micro, je ne peux pas t'entendre. Tu peux l'autoriser dans les paramètres du téléphone : Applications, NEXUS de poche, Autorisations.")
    }

    private fun parler() {
        if (!vm.etat.value.voix.installee || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.parler()
        else micro.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun enWifi(telecharger: () -> Unit) {
        if (!vm.connexionComptee()) return telecharger()
        AlertDialog.Builder(this)
            .setMessage("Tu n'es pas en Wi-Fi. Ce téléchargement prendra une grosse part de ton forfait. Continuer quand même ?")
            .setPositiveButton("Continuer") { _, _ -> telecharger() }
            .setNegativeButton("Attendre le Wi-Fi", null)
            .show()
    }

    private fun ouvrirPage(adresse: String) {
        if (!adresse.startsWith("https://")) return
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(adresse))) } catch (e: ActivityNotFoundException) { vm.dire("Aucun navigateur pour ouvrir cette page.") }
    }

    private fun partager(texte: String) = startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte), "Envoyer le résultat"))
}
