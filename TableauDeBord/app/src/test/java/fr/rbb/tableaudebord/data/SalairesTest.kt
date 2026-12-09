package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SalairesTest {

    private val json = """
        {"schema_version":1,"genere_le":"2026-12-02T07:00:00+01:00","inconnu":"x",
         "bulletins":[
           {"mois":"2026-11","employeur":"BA 278","brut":2650.4,"net_imposable":2190.1,"prelevement_source":131.4,"taux_pas":6.0,
            "net_a_payer":2058.7,"primes":[{"libelle":"Prime de fin d'année","montant":300}],"conges":{"acquis":25,"pris":10,"solde":15},
            "commentaire":"Net en hausse grâce à la prime de fin d'année."},
           {"mois":"2026-10","employeur":"BA 278","brut":2350.4,"net_a_payer":1820.2}],
         "alertes":[{"id":"conges-2026","type":"conges","libelle":"15 jours de congés à poser","mois":"2026-11"}],
         "commentaires":[{"titre":"Taux de prélèvement","texte":"…"}],
         "annees":[{"annee":2026,"brut":28000,"net_a_payer":22000}]}
    """.trimIndent()

    @Test
    fun lectureEtOrdre() {
        val a = lireSalaires(json).getOrThrow()
        assertEquals(listOf("2026-10", "2026-11"), a.parMois.map { it.mois })
        assertEquals("2026-11", a.dernier!!.mois)
        assertEquals(15.0, a.dernier!!.conges!!.solde!!, 0.001)
        assertEquals(238.5, variationNet(a, a.dernier!!)!!, 0.001)
        assertNull(variationNet(a, a.parMois.first()))
        assertTrue(lireSalaires("{\"bulletins\":[{").isFailure)
    }

    @Test
    fun nouveauBulletinTantQuIlNAPasEteVu() {
        val a = lireSalaires(json).getOrThrow()
        assertEquals("2026-11", EtatSalaires(a, vuJusqua = null).nouveau?.mois)
        assertEquals("2026-11", EtatSalaires(a, vuJusqua = "2026-10").nouveau?.mois)
        assertNull(EtatSalaires(a, vuJusqua = "2026-11").nouveau)
    }

    @Test
    fun consignesClassementEtSalaires() {
        val tri = Consignes.triGmail("TDB", "PJ")
        assertTrue(tri.contains("4 bis. Classement par type"))
        assertTrue(tri.contains("7 quater. Bulletins de salaire"))
        assertTrue(tri.contains("Un relevé ou un bulletin ne va jamais dans « Pièces jointes Gmail »"))
        assertTrue(tri.contains("choisir le titre et le dossier selon son type (étape 4 bis)"))
        val arch = Consignes.archivage("TDB", "PJ")
        assertTrue(arch.contains("4 ter. Relevés et bulletins déjà archivés"))
        assertTrue(Consignes.releves("TDB").contains("salaires.json"))
        listOf(tri, arch).forEach { assertFalse(it.contains("\${")) }
    }

    @Test
    fun deuxEmployeursLeMemeMois() {
        val a = lireSalaires(
            """
            {"bulletins":[
              {"mois":"2026-10","employeur":"Société A","brut":2800,"net_a_payer":2040},
              {"mois":"2026-11","employeur":"Société A","brut":2810,"net_a_payer":2044},
              {"mois":"2026-11","employeur":"Ministère des Armées","brut":600,"net_a_payer":595}]}
            """.trimIndent(),
        ).getOrThrow()
        // Le bulletin principal (net le plus élevé) est le dernier du mois.
        assertEquals("Société A", a.dernier!!.employeur)
        assertEquals(listOf("Ministère des Armées"), a.memeMois(a.dernier!!).map { it.employeur })
        // Variation comparée au même employeur ; pas de précédent pour le ministère.
        assertEquals(4.0, variationNet(a, a.dernier!!)!!, 0.001)
        assertNull(variationNet(a, a.bulletins[2]))
        // Courbes : totaux par mois.
        val t = a.totauxParMois
        assertEquals(listOf("2026-10", "2026-11"), t.map { it.mois })
        assertEquals(2639.0, t[1].net!!, 0.001)
        assertEquals(2, t[1].nb)
        // Clés d'écran uniques malgré deux bulletins du même mois.
        val cles = fr.rbb.tableaudebord.ui.clesUniques(listOf("2026-11", "2026-11", "2026-10", "2026-11")) { it }
        assertEquals(listOf<Any>("2026-11", "2026-11#2", "2026-10", "2026-11#3"), cles)
    }
}
