package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class EauTest {
    private val auj = LocalDate.parse("2027-03-01")
    private fun r(date: String, index: Double, nouveau: Boolean = false) = ReleveEau("m-$date", date, index, nouveauCompteur = nouveau)

    private val bloc = BlocFacture(
        id = "eau-sourcex", categorie = "eau", fournisseur = "Sourcex", frequence = "semestriel",
        prixUnitaire = 4.0, abonnementAnnuel = 60.0,
        factures = listOf(Facture("f1", date = "2027-01-10", montant = 250.0, indexCompteur = 1000.0, dateReleve = "2027-01-05", quantite = 50.0)),
    )

    @Test
    fun consommationAnnuelleEtProchaineFacture() {
        // 1000 m³ le 5 janvier (facture), 1009 le 4 février : 300 L par jour.
        val b = Eau.bilan(listOf(r("2027-02-04", 1009.0)), TarifEau(), bloc, personnes = 2, aujourdhui = auj)
        assertEquals(300.0, b.litresJour!!, 0.01)
        assertEquals(109.575, b.m3An!!, 0.01)
        assertEquals(109.575 * 4 + 60, b.coutAn!!, 0.01)
        assertEquals(2 * Eau.M3_PAR_PERSONNE_AN, b.repereM3An!!, 0.01)
        val p = b.prochaine!!
        // Semestriel : dernière facture le 10 janvier → prochaine le 10 juillet.
        assertEquals(LocalDate.parse("2027-07-10"), p.date)
        assertEquals(LocalDate.parse("2027-01-05"), p.depuis)
        val jours = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse("2027-02-04"), p.date)
        assertEquals(9 + 0.3 * jours, p.m3, 0.01)
        assertNull(p.regularisation)
        assertEquals("facture", b.sourcePrix)
        assertNull(b.manque)
        assertEquals(250.0, b.facture12Mois!!, 0.01)
    }

    @Test
    fun regularisationAvecMensualites() {
        val b = Eau.bilan(
            listOf(r("2027-02-04", 1009.0)),
            TarifEau(mensualite = 30.0, prochaineFacture = "2027-07-05"),
            bloc, 2, auj,
        )
        val p = b.prochaine!!
        assertEquals(30.0 * 6, p.dejaPaye!!, 0.01)
        assertEquals(p.montant!! - 180.0, p.regularisation!!, 0.01)
    }

    @Test
    fun prixDeduitDeLaFactureSansPrixUnitaire() {
        val sansPrix = bloc.copy(prixUnitaire = null, abonnementAnnuel = null)
        val prix = Eau.prix(TarifEau(), sansPrix)!!
        assertEquals(5.0, prix.first, 0.001)
        assertTrue(prix.second.contains("abonnement compris"))
        // Avec l'abonnement connu : (250 − 30 par semestre) / 50 m³.
        assertEquals(4.4, Eau.prix(TarifEau(), sansPrix.copy(abonnementAnnuel = 60.0))!!.first, 0.001)
        assertEquals(3.5 to "toi", Eau.prix(TarifEau(prixM3 = 3.5), sansPrix))
    }

    @Test
    fun fuiteQuandLeRythmeRecentDoubleLHabitude() {
        val miens = listOf(r("2026-11-01", 970.0), r("2027-02-20", 1011.0), r("2027-02-27", 1018.0))
        val b = Eau.bilan(miens, TarifEau(), bloc, 2, auj)
        assertTrue(b.fuite)
        val normal = Eau.bilan(listOf(r("2026-11-01", 970.0), r("2027-02-20", 1011.0), r("2027-02-27", 1013.0)), TarifEau(), bloc, 2, auj)
        assertFalse(normal.fuite)
    }

    @Test
    fun nouveauCompteurRepartDeZero() {
        val releves = listOf(r("2026-10-01", 900.0), r("2026-12-01", 920.0), r("2027-01-01", 2.0, nouveau = true), r("2027-02-01", 11.0))
        assertEquals(2, Eau.serie(releves).size)
        val b = Eau.bilan(releves, TarifEau(prixM3 = 4.0), null, 2, auj)
        assertEquals(9000.0 / 31, b.litresJour!!, 0.01)
    }

    @Test
    fun verificationDesRelevés() {
        val existants = listOf(r("2027-01-05", 1000.0), r("2027-02-04", 1009.0))
        assertNotNull(Eau.verifier(r("2027-02-10", 1005.0), existants, auj))
        assertNull(Eau.verifier(r("2027-02-10", 2.0, nouveau = true), existants, auj))
        assertNotNull(Eau.verifier(r("2027-01-20", 1010.0), existants, auj))
        assertNotNull(Eau.verifier(r("2027-03-05", 1010.0), existants, auj))
        assertNull(Eau.verifier(r("2027-02-20", 1012.5), existants, auj))
    }

    @Test
    fun lectureDeLIndex() {
        assertEquals(1234.567, Eau.lireIndex("1 234,567")!!, 1e-9)
        assertEquals(1234.0, Eau.lireIndex("1234 m³")!!, 1e-9)
        assertNull(Eau.lireIndex("abc"))
        assertEquals("1234,5", Eau.m3(1234.5))
        assertEquals("12", Eau.m3(12.0))
    }

    @Test
    fun relevesDesFacturesEtFusion() {
        val tous = Eau.tous(listOf(r("2027-01-05", 999.0), r("2027-02-04", 1009.0)), bloc)
        assertEquals(2, tous.size)
        assertEquals("facture", tous.first().source)
        val vide = Eau.bilan(emptyList(), TarifEau(), null, null, auj)
        assertNotNull(vide.manque)
        assertNull(vide.prochaine)
        assertEquals(bloc, Eau.contrat(listOf(bloc, bloc.copy(id = "x", statut = "resilie", factures = emptyList()))))
    }

    @Test
    fun champsEauLusDansFacturesJson() {
        val json = """{"schema_version":1,"blocs":[{"id":"eau-x","categorie":"eau","fournisseur":"X","prix_unitaire":4.2,"abonnement_annuel":55.0,
            "factures":[{"id":"a","date":"2027-01-10","montant":200.0,"index_compteur":1500.5,"date_releve":"2027-01-04","quantite":40.0}]}]}"""
        val b = Factures.lire(json).getOrThrow().blocs.single()
        assertEquals(4.2, b.prixUnitaire!!, 0.0)
        assertEquals(1500.5, b.factures.single().indexCompteur!!, 0.0)
        assertEquals("2027-01-04", Eau.relevesFactures(b).single().date)
    }
}
