package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.tempo.Couleur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SuiviEnergieTest {

    private val auj = LocalDate.of(2026, 12, 1)

    private val suivi = lireSuivi(
        """
        {"schema_version":1,"inconnu":1,
         "contrats":[
           {"id":"ct-leocare","organisme":"Leocare","objet":"Assurance maison","montant":21.5,"frequence":"mensuel",
            "date_echeance":"2026-12-18","tacite":true,"preavis_jours":0,"resiliation_avant":"2026-12-17","hausse":{"ancien":19.9,"nouveau":21.5}},
           {"id":"ct-loin","organisme":"EDF","resiliation_avant":"2027-06-01"},
           {"id":"ct-fini","organisme":"SFR","resiliation_avant":"2026-12-05","statut":"resilie"}],
         "papiers":[{"id":"pp-cni","type":"carte d'identité","titulaire":"Camille","expire_le":"2027-03-10","prevoir_le":"2026-12-10"},
                    {"id":"pp-permis","type":"permis de conduire","expire_le":"2027-01-15"}],
         "ordonnances":[{"id":"or-1","medecin":"Dr Martin","renouveler_le":"2026-12-05"}],
         "remboursements":[{"id":"rb-1","acte":"Consultation","statut":"en_retard"},{"id":"rb-2","acte":"Radio","statut":"attendu"}],
         "retours":[{"id":"rt-1","marchand":"Amazon","retour_avant":"2026-12-03","remboursement":{"montant":30,"statut":"en_retard"}}],
         "resiliations":[{"id":"rs-1","organisme":"Netflix","statut":"brouillon"}]}
        """.trimIndent(),
    ).getOrThrow()

    @Test
    fun rappelsSelonLesDates() {
        val r = rappels(suivi, emptySet(), auj)
        val ids = r.map { it.id }
        assertTrue("ct-leocare" in ids) // 16 jours avant la limite
        assertFalse("ct-loin" in ids)
        assertFalse("ct-fini" in ids) // résilié
        assertFalse("pp-cni" in ids) // démarche le 10/12, expiration dans plus de 60 jours
        assertTrue("pp-permis" in ids) // expire dans 45 jours
        assertTrue("or-1" in ids)
        assertTrue("rb-1" in ids)
        assertFalse("rb-2" in ids)
        assertTrue("rt-1" in ids && "rt-1-remb" in ids)
        assertTrue("rs-1" in ids)
        assertTrue(r.first { it.id == "ct-leocare" }.detail.contains("en hausse"))
        // Réglés dans l'appli : plus rappelés.
        assertFalse("or-1" in rappels(suivi, setOf("or-1"), auj).map { it.id })
        // La CNI arrive à sa date de démarche.
        assertTrue("pp-cni" in rappels(suivi, emptySet(), LocalDate.of(2026, 12, 10)).map { it.id })
    }

    @Test
    fun suiviMalFormeEtVide() {
        assertTrue(lireSuivi("{\"contrats\":[{").isFailure)
        assertTrue(rappels(lireSuivi("{}").getOrThrow(), emptySet(), auj).isEmpty())
        assertTrue(rappels(null, emptySet(), auj).isEmpty())
    }

    @Test
    fun linkyCourbeDeChargeEnedis() {
        val csv = """
            Identifiant PRM;Type de donnees;Date de debut;Date de fin;Grandeur physique;Grandeur metier;Etape metier;Unite;Pas en minutes
            12345678901234;Courbe de charge;2026-01-10;2026-01-11;Energie active;Consommation;Comptage Brut;W;30
            Horodate;Valeur
            2026-01-10T06:30:00+01:00;2000
            2026-01-10T07:00:00+01:00;1000
            2026-01-10T22:30:00+01:00;600
            2026-01-11T05:30:00+01:00;400
            2026-01-11T06:30:00+01:00;800
        """.trimIndent()
        val m = Linky.lire(csv).getOrThrow()
        assertEquals(5, m.size)
        assertEquals(LocalDateTime.of(2026, 1, 10, 6, 0), m[0].debut) // l'horodate marque la fin
        assertEquals(1000.0, m[0].wh, 0.01) // 2000 W pendant 30 min
        val jours = Linky.parJourTempo(m)
        // 6h → 6h : la mesure de 5h du 11 appartient au jour Tempo du 10 (heures creuses).
        val j10 = jours.first { it.jour == "2026-01-10" }
        assertEquals(1500.0, j10.hpWh, 0.01)
        assertEquals(500.0, j10.hcWh, 0.01)
        assertEquals(400.0, jours.first { it.jour == "2026-01-11" }.hpWh, 0.01)
        assertFalse(j10.estime)
    }

    @Test
    fun linkyJournalierEtFormatFrancais() {
        val csv = "Date;Consommation (Wh)\n10/01/2026;10000\n11/01/2026;12 000\n"
        val m = Linky.lire(csv).getOrThrow()
        assertEquals(2, m.size)
        val j = Linky.parJourTempo(m, partHcEstimee = 0.3)
        assertEquals(7000.0, j[0].hpWh, 0.01)
        assertEquals(3600.0, j[1].hcWh, 0.01)
        assertTrue(j[0].estime)
        assertTrue(Linky.lire("pas un export").isFailure)
        assertEquals("2025-2026", Linky.saison(LocalDate.of(2026, 1, 10)))
        assertEquals("2026-2027", Linky.saison(LocalDate.of(2026, 9, 1)))
    }

    @Test
    fun bilanTempoContreBase() {
        val t = Tarifs(bleuHc = 0.1, bleuHp = 0.2, blancHc = 0.1, blancHp = 0.3, rougeHc = 0.1, rougeHp = 1.0, base = 0.2)
        val jours = listOf(
            JourConso("2026-01-10", hpWh = 10000.0, hcWh = 10000.0), // bleu : 2 + 1 = 3 € ; base 4 €
            JourConso("2026-01-11", hpWh = 10000.0, hcWh = 0.0), // rouge : 10 € ; base 2 €
        )
        val b = bilanEnergie(jours, mapOf("2026-01-10" to Couleur.BLEU, "2026-01-11" to Couleur.ROUGE), t)!!
        assertEquals(13.0, b.coutTempo, 0.001)
        assertEquals(6.0, b.coutBase, 0.001)
        assertEquals(-7.0, b.economie, 0.001)
        assertEquals(30.0, b.totalKwh, 0.001)
        assertTrue(b.conseils.any { it.contains("jours rouges") })
        assertEquals(0, b.joursSansCouleur)
        // Couleur inconnue : comptée en bleu, et signalée.
        assertEquals(1, bilanEnergie(jours.take(1), emptyMap(), t)!!.joursSansCouleur)
    }

    @Test
    fun consignesDuSuivi() {
        val tri = Consignes.triGmail("TDB123", "PJ456")
        assertTrue(tri.contains("7 ter. Suivi administratif du jour"))
        assertTrue(tri.contains("create_draft") && tri.contains("sans jamais l'envoyer"))
        val arch = Consignes.archivage("TDB123", "PJ456")
        assertTrue(arch.contains("4 bis. Suivi administratif complet") && arch.contains("suivi.json"))
        assertFalse(tri.contains("\${") || arch.contains("\${"))
    }
}
