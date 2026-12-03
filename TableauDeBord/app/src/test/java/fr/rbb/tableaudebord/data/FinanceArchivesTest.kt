package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class FinanceArchivesTest {

    private val exemple = """
        {"schema_version":1,"genere_le":"2026-11-30T06:50:00+01:00","champ_inconnu":true,
         "releves_traites":[{"id":"a1","nom":"boursorama_2026-10.csv","banque":"Boursorama","periode":"2026-10"}],
         "prelevements_recurrents":[{"libelle":"Ass Astra","montant_actuel":42.5,"montant_precedent":39.9,"variation":2.6,
            "frequence":"mensuel","dernier_debit":"2026-10-05","historique":[{"mois":"2026-09","montant":39.9},{"mois":"2026-10","montant":42.5}]}],
         "alertes":[{"id":"hausse-astra-2026-10","type":"hausse","libelle":"Ass Astra","montant":42.5,"date":"2026-10-05","message":"+2,60 €"},
                    {"type":"nouveau","libelle":"Netflix","date":"2026-10-12"}],
         "conseils":[{"titre":"Renégocier l'assurance","detail":"…","economie_estimee":120}],
         "synthese_mensuelle":{"mois":"2026-10","total_depenses":1850.2,"total_prelevements":640,"par_categorie":{"Logement":800}}}
    """.trimIndent()

    @Test
    fun analyseLueAvecSyntheseUniqueEtChampsInconnus() {
        val a = lireAnalyse(exemple).getOrThrow()
        assertEquals(1, a.syntheses.size)
        assertEquals("2026-10", a.syntheses[0].mois)
        assertEquals(800.0, a.syntheses[0].parCategorie["Logement"]!!, 0.001)
        assertEquals(2, a.recurrents[0].historique.size)
        assertEquals(120.0, a.conseils[0].economieEstimee!!, 0.001)
    }

    @Test
    fun analyseMalFormeeOuVide() {
        assertTrue(lireAnalyse("{\"alertes\": [").isFailure)
        assertTrue(lireAnalyse("pas du json").isFailure)
        val vide = lireAnalyse("{}").getOrThrow()
        assertTrue(vide.alertes.isEmpty() && vide.syntheses.isEmpty())
    }

    @Test
    fun alertesNonLuesEtCleStable() {
        val a = lireAnalyse(exemple).getOrThrow()
        val sansId = a.alertes[1]
        assertEquals("nouveau|Netflix|2026-10-12", sansId.cle)
        val etat = EtatAnalyse(a, mapOf("hausse-astra-2026-10" to StatutsAlerte.IGNOREE))
        assertEquals(listOf("Netflix"), etat.nonLues.map { it.libelle })
        assertFalse(etat.versionTropRecente)
        assertTrue(EtatAnalyse(a.copy(schemaVersion = 2)).versionTropRecente)
    }

    @Test
    fun relevesBanqueEtMoisDevines() {
        val auj = LocalDate.of(2026, 11, 30)
        assertEquals("Boursorama", Releves.devinerBanque("Export_Boursorama_2026-10.csv"))
        assertEquals("Crédit Agricole", Releves.devinerBanque("releve credit-agricole oct.pdf"))
        assertEquals("ING", Releves.devinerBanque("ing_releve.ofx"))
        assertEquals("Banque", Releves.devinerBanque("releve_ingenieur.pdf"))
        assertEquals("2026-10", Releves.devinerPeriode("bnp_202610.pdf", auj))
        assertEquals("2026-09", Releves.devinerPeriode("releve 09-2026.csv", auj))
        assertEquals("2026-08", Releves.devinerPeriode("Relevé août 2026.pdf", auj))
        assertEquals("2026-10", Releves.devinerPeriode("export.csv", auj)) // mois précédent
    }

    @Test
    fun relevesNomEtControle() {
        val r = Releves.preparer(File("x"), "Export Boursorama 2026-10.CSV", "text/csv", LocalDate.of(2026, 11, 30))
        assertEquals("CSV", r.format)
        assertEquals("boursorama_2026-10.csv", Releves.nomDrive(r))
        assertEquals("credit-agricole-compte-joint_2026-10.csv", Releves.nomDrive(r.copy(banque = "Crédit Agricole", compte = "Compte joint")))
        assertEquals("boursorama_2026-10_2.csv", Releves.nomLibre("boursorama_2026-10.csv", setOf("boursorama_2026-10.csv")))
        assertNull(Releves.refus("a.qif", 10))
        assertNotNull(Releves.refus("a.exe", 10))
        assertNotNull(Releves.refus("a.pdf", 0))
        assertNotNull(Releves.refus("a.pdf", Releves.TAILLE_MAX + 1))
        assertTrue(Releves.metadonnees(r, "boursorama_2026-10.csv").contains("\"periode\":\"2026-10\""))
    }

    @Test
    fun archivesThemesEtCorrections() {
        val chemins = cheminsThemes("""{"version":1,"themes":{"Assurance":["Voiture","Habitation"],"Banque":[]}}""")
        assertEquals(listOf("Archives/Assurance", "Archives/Assurance/Voiture", "Archives/Assurance/Habitation", "Archives/Banque"), chemins)
        assertTrue(cheminsThemes("cassé").isEmpty())

        val c = Correction("f1", "Facture.pdf", "Archives/Factures/Énergie", le = "2026-11-30")
        val avant = JournalArchives(deplacements = listOf(Deplacement("f1", vers = "Archives/Banque", le = "2026-11-29")))
        assertFalse(correctionAppliquee(c, avant))
        val apres = JournalArchives(deplacements = listOf(Deplacement("f1", vers = c.vers, le = "2026-12-06", correction = true)))
        assertTrue(correctionAppliquee(c, apres))
    }

    @Test
    fun secondeCorrectionLeJourDeLaPremiere() {
        // Claude a appliqué une première correction le 30 ; une nouvelle, faite le même jour vers ailleurs, reste à faire.
        val journal = JournalArchives(deplacements = listOf(Deplacement("f1", vers = "Archives/Banque", le = "2026-11-30", correction = true)))
        assertFalse(correctionAppliquee(Correction("f1", "Facture.pdf", "Archives/Énergie", le = "2026-11-30"), journal))
        assertTrue(correctionAppliquee(Correction("f1", "Facture.pdf", "Archives/Banque/", le = "2026-11-30"), journal))
    }

    @Test
    fun consignesRempliesAvecLesDossiers() {
        val tri = Consignes.triGmail("TDB123", "PJ456")
        assertTrue(tri.contains("TDB123") && tri.contains("PJ456"))
        assertTrue(tri.contains("7 bis. Relevés bancaires"))
        assertFalse(tri.contains("\${"))
        val arch = Consignes.archivage("TDB123", "PJ456")
        assertTrue(arch.contains("archives_corrections.json") && arch.contains("PJ456"))
    }

    @Test
    fun prelevementsEnDoubleSAdditionnentCommeLeTotal() {
        val e = EtatFinance(
            lignes = mapOf(
                "2026-10" to listOf(
                    LigneFinance(mois = "2026-10", type = TypeLigne.PRELEVEMENT, categorie = "Assurance", organisme = "Exemple", montant = 20.0),
                    LigneFinance(mois = "2026-10", type = TypeLigne.PRELEVEMENT, categorie = "assurance ", organisme = "exemple", montant = 15.0),
                ),
                "2026-11" to listOf(
                    LigneFinance(mois = "2026-11", type = TypeLigne.PRELEVEMENT, categorie = "Assurance", organisme = "Exemple", montant = 36.0),
                ),
            ),
        )
        val p = e.prelevements.single()
        assertEquals(listOf("2026-10" to 35.0, "2026-11" to 36.0), p.points)
        assertEquals(35.0, e.bilan("2026-10")!!.prelevement, 0.001)
        assertEquals(listOf("2026-10", "2026-11"), e.bilansAnnee(2026).map { it.mois })
    }
}
