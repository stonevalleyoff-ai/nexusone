package fr.rbb.tableaudebord.captures

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import fr.rbb.tableaudebord.ui.BarreBas
import fr.rbb.tableaudebord.ui.BarreHaut
import fr.rbb.tableaudebord.ui.theme.TdbTheme
import org.junit.Rule
import org.junit.Test

/**
 * Captures d'écran des écrans avec des données inventées, sans téléphone :
 * `./gradlew recordPaparazziRomainDebug -Pcaptures` (images dans app/src/test/snapshots/images).
 * Sert à vérifier la mise en page en clair et en sombre avant de publier.
 */
/** Les écrans qui ouvrent un sélecteur de fichiers en ont besoin pour s'afficher ; rien n'est lancé ici. */
private object SansActivite : androidx.activity.result.ActivityResultRegistryOwner {
    override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
            input: I,
            options: androidx.core.app.ActivityOptionsCompat?,
        ) = Unit
    }
}

class CapturesTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.Material.Light.NoActionBar")

    private fun ecran(nom: String, route: String, bandeau: String? = null, contenu: @Composable () -> Unit) {
        listOf(false, true).forEach { sombre ->
            paparazzi.snapshot(nom + if (sombre) "-sombre" else "") {
                TdbTheme(sombre = sombre) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.activity.compose.LocalActivityResultRegistryOwner provides SansActivite,
                    ) {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        topBar = { BarreHaut(route, false, route == "accueil", bandeau, {}, {}, {}, {}) },
                        bottomBar = { BarreBas(route, Exemples.vue.aTraiter.size) {} },
                    ) { marges -> Box(Modifier.padding(marges).fillMaxSize()) { contenu() } }
                    }
                }
            }
        }
    }

    @Test
    fun aujourdhui() = ecran("aujourdhui", "accueil") { Exemples.Aujourdhui() }

    @Test
    fun aujourdhuiVide() = ecran("aujourdhui-vide", "accueil", bandeau = "Tri Gmail lancé : résultat dans quelques minutes") { Exemples.AujourdhuiVide() }

    @Test
    fun plus() = ecran("plus", "plus") { Exemples.Plus() }

    @Test
    fun taches() = ecran("taches", "taches") { Exemples.Taches() }

    @Test
    fun agenda() = ecran("agenda", "agenda") { Exemples.Agenda() }

    @Test
    fun documents() = ecran("documents", "documents") { Exemples2.Documents() }

    @Test
    fun financeMois() = ecran("finance-mois", "finance") {
        androidx.compose.foundation.layout.Column {
            fr.rbb.tableaudebord.ui.OngletsPilules(listOf("Mois", "Année", "Prélèvements", "Analyse · 2", "Énergie", "Salaire"), 0) {}
            Exemples2.FinanceMois()
        }
    }

    private fun finance(nom: String, onglet: Int, contenu: @Composable () -> Unit) = ecran(nom, "finance") {
        androidx.compose.foundation.layout.Column {
            fr.rbb.tableaudebord.ui.OngletsPilules(listOf("Mois", "Année", "Prélèvements", "Analyse · 2", "Énergie", "Salaire"), onglet) {}
            contenu()
        }
    }

    @Test
    fun financeSalaire() = finance("finance-salaire", 5) { Exemples2.Salaire() }

    @Test
    fun financeAnalyse() = finance("finance-analyse", 3) { Exemples2.Analyse() }

    @Test
    fun financeAnnee() = finance("finance-annee", 1) { Exemples2.FinanceAnnee() }

    @Test
    fun financePrelevements() = finance("finance-prelevements", 2) { Exemples2.FinancePrelevements() }

    @Test
    fun financeEnergie() = finance("finance-energie", 4) { Exemples2.Energie() }

    @Test
    fun expediteurs() = ecran("expediteurs", "expediteurs") { Exemples2.Expediteurs() }

    @Test
    fun suivi() = ecran("suivi", "suivi") { Exemples2.Suivi() }

    @Test
    fun programmes() = ecran("programmes", "programmes") { Exemples2.Programmes() }

    private fun pleinEcran(nom: String, contenu: @Composable () -> Unit) {
        listOf(false, true).forEach { sombre ->
            paparazzi.snapshot(nom + if (sombre) "-sombre" else "") { TdbTheme(sombre = sombre) { contenu() } }
        }
    }

    @Test
    fun verrou() = pleinEcran("verrou") { fr.rbb.tableaudebord.ui.EcranVerrouille {} }

    @Test
    fun reveil() = pleinEcran("reveil") {
        fr.rbb.tableaudebord.reveil.EcranReveil(
            phase = fr.rbb.tableaudebord.reveil.ServiceReveil.Phase.SONNE,
            texte = "Bonjour. Il est 6 heures 50. À Lyon, 8 degrés et un ciel couvert, des averses en fin de matinée. " +
                "Jour bleu Tempo. Deux rendez-vous aujourd'hui : dentiste à 17 heures 30. Une tâche est en retard : payer la facture d'eau.",
            repetition = 10, ecouter = {}, repeter = {}, arreter = {},
        )
    }
}
