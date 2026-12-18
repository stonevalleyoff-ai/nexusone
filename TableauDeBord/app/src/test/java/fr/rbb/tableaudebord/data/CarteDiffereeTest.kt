package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarteDiffereeTest {

    private fun ligne(mois: String, type: String, montant: Double, categorie: String = "x") =
        LigneFinance(mois = mois, type = type, categorie = categorie, organisme = "Carte affaire", montant = montant)

    private val etat = EtatFinance(
        mois = mapOf(
            "2026-10" to MoisFinance("2026-10", salaire = 3000.0),
            "2026-12" to MoisFinance("2026-12", salaire = 3000.0),
            "2026-11" to MoisFinance("2026-11", salaire = 3000.0, resumePrelevement = 900.0, resumeCourant = 400.0, resumeEpargne = 300.0),
        ),
        lignes = listOf(
            ligne("2026-10", TypeLigne.CARTE_DIFFEREE, 250.0, "Hôtel"),
            ligne("2026-10", TypeLigne.CARTE_DIFFEREE, 62.5, "Train"),
            ligne("2026-10", TypeLigne.PRELEVEMENT, 100.0),
            ligne("2026-11", TypeLigne.CARTE_DIFFEREE, 80.0),
            ligne("2026-12", TypeLigne.PRELEVEMENT, 700.0),
            ligne("2026-12", TypeLigne.CARTE_DIFFEREE, 40.0),
        ).groupBy { it.mois },
    )

    @Test
    fun les_depenses_d_octobre_sont_prelevees_fin_decembre() {
        val dec = etat.bilan("2026-12")!!
        assertEquals(312.5, dec.carteDifferee, 0.001)
        assertEquals(700.0 + 312.5, dec.prelevement, 0.001)
        // Les dépenses de décembre ne pèsent pas sur décembre.
        assertEquals(40.0, dec.carteDepensee, 0.001)
        assertEquals(3000.0 - 1012.5, dec.argentDePoche!!, 0.001)
        // En octobre, la carte dépensée ne compte pas dans les prélèvements du mois.
        assertEquals(100.0, etat.bilan("2026-10")!!.prelevement, 0.001)
    }

    @Test
    fun un_mois_repris_de_l_excel_garde_ses_totaux() {
        val nov = etat.bilan("2026-11")!!
        assertEquals(900.0, nov.prelevement, 0.001)
        assertEquals(0.0, nov.carteDifferee, 0.001)
    }

    @Test
    fun les_trois_prochaines_fins_de_mois() {
        val e = etat.echeancesCarte("2026-12", aujourdhui = "2026-12")
        assertEquals(listOf("2026-12", "2027-01", "2027-02"), e.map { it.moisPrelevement })
        assertEquals(listOf("2026-10", "2026-11", "2026-12"), e.map { it.moisDepenses })
        assertEquals(listOf(312.5, 80.0, 40.0), e.map { it.montant })
        assertEquals(listOf(false, false, true), e.map { it.enCours })
        assertEquals(2, e.first().nbDepenses)
        assertTrue(etat.aUneCarteDifferee)
        assertFalse(EtatFinance().aUneCarteDifferee)
    }
}
