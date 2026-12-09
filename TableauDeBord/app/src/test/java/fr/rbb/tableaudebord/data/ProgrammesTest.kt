package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ProgrammesTest {

    // Mardi 1er décembre 2026.
    private val mardi10h = LocalDateTime.of(2026, 12, 1, 10, 0)

    private val tri = Programme("tri", "tri", "Tri boîte mail", jours = Planning.TOUS, heures = listOf("12:00"))
    private val lunVen = Programme("lv", "tri", "Tri", jours = listOf(1, 5), heures = listOf("12:00", "07:30"))
    private val ouvres = Programme("ar", "archivage", "Archive drive", jours = Planning.JOURS_OUVRES, heures = listOf("18:00"))

    @Test
    fun prochaineOccurrence() {
        assertEquals(LocalDateTime.of(2026, 12, 1, 12, 0), Planning.prochaine(tri, mardi10h))
        assertEquals(LocalDateTime.of(2026, 12, 2, 12, 0), Planning.prochaine(tri, LocalDateTime.of(2026, 12, 1, 12, 0)))
        // Lundi et vendredi : vendredi 4 à 7h30.
        assertEquals(LocalDateTime.of(2026, 12, 4, 7, 30), Planning.prochaine(lunVen, mardi10h))
        // Vendredi soir → lundi 7h30.
        assertEquals(LocalDateTime.of(2026, 12, 7, 7, 30), Planning.prochaine(lunVen, LocalDateTime.of(2026, 12, 4, 20, 0)))
        // Jours ouvrés : samedi → lundi.
        assertEquals(LocalDateTime.of(2026, 12, 7, 18, 0), Planning.prochaine(ouvres, LocalDateTime.of(2026, 12, 5, 9, 0)))
        assertNull(Planning.prochaine(tri.copy(actif = false), mardi10h))
        assertNull(Planning.prochaine(tri.copy(heures = emptyList()), mardi10h))
    }

    @Test
    fun passageEtEchus() {
        val (quand, qui) = Planning.prochainPassage(listOf(tri, lunVen, ouvres), mardi10h)!!
        assertEquals(LocalDateTime.of(2026, 12, 1, 12, 0), quand)
        assertEquals(listOf("tri"), qui.map { it.id })
        val echus = Planning.echus(listOf(tri, ouvres), LocalDateTime.of(2026, 12, 1, 11, 50), LocalDateTime.of(2026, 12, 1, 12, 1))
        assertEquals(listOf("tri"), echus.map { it.id })
        assertTrue(Planning.echus(listOf(tri), LocalDateTime.of(2026, 12, 1, 12, 0), LocalDateTime.of(2026, 12, 1, 12, 5)).isEmpty())
    }

    @Test
    fun texteDuPlanning() {
        assertEquals("Tous les jours à 12:00", Planning.texte(tri))
        assertEquals("Jours ouvrés à 18:00", Planning.texte(ouvres))
        assertEquals("Lun., ven. à 07:30 et 12:00", Planning.texte(lunVen))
        assertEquals("Le week-end à 09:00", Planning.texte(tri.copy(jours = listOf(7, 6), heures = listOf("09:00"))))
        assertEquals(null, Planning.heure("25:00"))
        assertEquals("06:42", Planning.heure("6:42").toString())
        // Pavé numérique sans « : » : on accepte aussi les autres façons d'écrire une heure.
        listOf("0730", "730", "7h30", "7.30", "7,30", "7 30", "07:30", " 7H30 ").forEach { assertEquals(it, "07:30", Planning.heure(it).toString()) }
        assertEquals("07:00", Planning.heure("7h").toString())
        assertEquals("07:00", Planning.heure("7").toString())
        assertNull(Planning.heure("7:5"))
        assertNull(Planning.heure("2460"))
        assertNull(Planning.heure("12345"))
        assertNull(Planning.heure(""))
    }

    @Test
    fun consignesDuRelais() {
        val relais = Consignes.relais()
        assertTrue(relais.contains(Consignes.ENTETE) && relais.contains("Aucune consigne reçue"))
        val avec = Consignes.triGmail("TDB", "PJ", relais = true)
        val sans = Consignes.triGmail("TDB", "PJ")
        assertTrue(avec.contains("6 bis. Boîte relayée") && avec.contains("8 bis. Synthèse de la boîte relayée") && avec.contains("📮"))
        assertFalse(sans.contains("6 bis.") || sans.contains("Relais mails »,") || sans.contains("📮"))
        val perso = Consignes.perso("Liste les factures impayées", "TDB")
        assertTrue(perso.contains("« Liste les factures impayées »") && perso.contains("synthese-claude-") && perso.contains("Ne jamais envoyer de mail"))
        val q = Consignes.question("Quand expire mon assurance ?", "TDB")
        assertTrue(q.contains("Réponse :") && q.contains("TDB"))
        val env = Consignes.enveloppe("Tri", "programmé", "01/12/2026 12:00", "corps")
        assertTrue(env.startsWith(Consignes.ENTETE + " — Tri (programmé, 01/12/2026 12:00)\n\ncorps"))
        listOf(avec, perso, q, Consignes.releves("TDB"), Consignes.suivi("TDB", "PJ")).forEach { assertFalse(it.contains("\${")) }
    }
}
