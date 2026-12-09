package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FacturesTest {

    /** Tel que Claude l'écrit (champs en trop ignorés). */
    private val exemple = Factures.lire(
        """
        {"schema_version":1,"genere_le":"2026-12-09T07:10:00+01:00","inventaire_fait":true,"inconnu":1,
         "blocs":[
          {"id":"assurance_auto-maif-clio","categorie":"assurance_auto","nom":"Assurance auto — Clio","fournisseur":"MAIF",
           "contrat":{"suivi_id":"ct-maif-clio","titre":"Conditions particulières 2026","drive_id":"d-cp"},
           "montant_mensuel":null,"montant_annuel":540.0,"frequence":"annuel","mode_paiement":"prelevement",
           "factures":[{"id":"d-avis","date":"2026-01-05","montant":540.0,"type":"avis_echeance","drive_id":"d-avis"}],
           "hausse":{"ancien":510.0,"nouveau":540.0,"depuis":"2026-01-05","pourcentage":5.9},"statut":"actif"},
          {"id":"electricite-edf","categorie":"electricite","fournisseur":"EDF","montant_mensuel":98.0,"montant_annuel":1176.0,
           "frequence":"mensuel","factures":[
             {"id":"d-f2","date":"2026-11-20","montant":98.0,"type":"echeancier","drive_id":"d-f2"},
             {"id":"d-f1","date":"2026-10-20","montant":91.0,"type":"facture"}]},
          {"id":"eau-veolia","categorie":"eau","fournisseur":"Veolia","frequence":"semestriel",
           "factures":[{"id":"d-eau","date":"2026-07-01","montant":120.0,"type":"facture"}]},
          {"id":"mobile-free","categorie":"mobile","fournisseur":"Free","montant_mensuel":19.99},
          {"id":"streaming-ancien","categorie":"streaming","fournisseur":"Vieux service","montant_mensuel":9.99,"statut":"resilie"},
          {"id":"bizarre","categorie":"inconnue","fournisseur":"X"}
         ],
         "documents_traites":[{"id":"d-f2","bloc":"electricite-edf"}]}
        """.trimIndent(),
    ).getOrThrow()

    @Test
    fun montantsRamenesAuMoisEtALAnnee() {
        val auto = exemple.blocs.first { it.id == "assurance_auto-maif-clio" }
        assertEquals(MontantsBloc(45.0, 540.0, true), Factures.montants(auto))
        val edf = exemple.blocs.first { it.id == "electricite-edf" }
        assertEquals(MontantsBloc(98.0, 1176.0, false), Factures.montants(edf))
        // Pas de montant : dernière facture × 2 (semestriel).
        val eau = exemple.blocs.first { it.id == "eau-veolia" }
        assertEquals(MontantsBloc(20.0, 240.0, true), Factures.montants(eau))
        assertEquals(MontantsBloc(null, null, false), Factures.montants(exemple.blocs.first { it.id == "bizarre" }))
    }

    @Test
    fun ordreParFamilleEtTotal() {
        val v = Factures.visibles(exemple, emptySet(), emptyMap())
        assertEquals(listOf("electricite-edf", "eau-veolia", "mobile-free", "assurance_auto-maif-clio", "bizarre", "streaming-ancien"), v.map { it.id })
        val t = Factures.total(v)
        assertEquals(98.0 + 20.0 + 19.99 + 45.0, t.mensuel, 0.001)
        assertEquals(1176.0 + 240.0 + 19.99 * 12 + 540.0, t.annuel, 0.001)
        assertEquals(5, t.contrats)
        assertEquals(1, t.hausses)
        assertEquals(1, t.sansMontant)
        assertEquals("Autre contrat", Factures.nom(v.first { it.id == "bizarre" }))
        assertEquals("Assurance auto — Clio", Factures.nom(v.first { it.id == "assurance_auto-maif-clio" }))
    }

    @Test
    fun masquesEtCorrectionsDeLUtilisateur() {
        val v = Factures.visibles(exemple, setOf("mobile-free"), mapOf("d-f1" to "eau-veolia", "d-x" to "eau-veolia", "d-eau" to "nulle-part"))
        assertFalse(v.any { it.id == "mobile-free" })
        assertEquals(listOf("d-f2"), v.first { it.id == "electricite-edf" }.factures.map { it.id })
        // La facture déplacée arrive dans le bloc choisi, triée par date ; une correction vers un bloc inconnu est ignorée.
        assertEquals(listOf("d-f1", "d-eau"), v.first { it.id == "eau-veolia" }.factures.map { it.id })
    }

    @Test
    fun resiliationProcheDuBlocOuDuSuivi() {
        val auj = LocalDate.of(2026, 12, 9)
        val auto = exemple.blocs.first { it.id == "assurance_auto-maif-clio" }
        val suivi = listOf(Contrat("ct-maif-clio", "MAIF", resiliationAvant = "2027-01-04"))
        assertEquals("2027-01-04", Factures.resiliationProche(auto, suivi, auj))
        assertNull(Factures.resiliationProche(auto, listOf(Contrat("ct-maif-clio", "MAIF", resiliationAvant = "2027-03-01")), auj))
        assertNull(Factures.resiliationProche(auto.copy(resiliationAvant = "2026-12-01"), suivi, auj))
    }

    @Test
    fun reglagesDuVoletParClaude() {
        val actuel = Reglages(factures = ReglagesFactures())
        val v = ValidationReglages.valider(Reglages(factures = ReglagesFactures(replie = true, blocsMasques = listOf("mobile-free"))), actuel)
        assertEquals(listOf("mobile-free"), v.aAppliquer.factures!!.blocsMasques)
        assertTrue(v.changements.single().startsWith("Factures : volet affiché, replié"))
        assertTrue(ValidationReglages.valider(Reglages(factures = ReglagesFactures(blocsMasques = listOf(""))), actuel).refus.isNotEmpty())
        assertTrue(ValidationReglages.valider(actuel, actuel).changements.isEmpty())
    }

    @Test
    fun consignesDuTriEtDeLInventaire() {
        val tri = Consignes.triGmail("TDB", "PJ")
        assertTrue("factures.json" in tri)
        CategorieFacture.entries.forEach { assertTrue(it.cle, it.cle in tri) }
        assertTrue(DepotFactures.PREFIXE_CORRECTION.trim() in tri)
        val archivage = Consignes.archivage("TDB", "PJ")
        assertTrue("inventaire_fait" in archivage)
        assertTrue("maintenant" in Consignes.inventaireFactures("TDB", "PJ", force = true))
        assertFalse("maintenant" in Consignes.inventaireFactures("TDB", "PJ"))
    }
}
