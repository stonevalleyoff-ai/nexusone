package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Synthese
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Listes et notes sur la page Aujourd'hui : cartes à lignes cochables, hors du maximum. */
class ListesCartesTest {

    private val jour = LocalDate.of(2026, 12, 9)
    private val paris = ZoneId.of("Europe/Paris")
    private fun lire(json: String) = JsonTdb.decodeFromString(Synthese.serializer(), json)
    private fun extraire(vararg s: Synthese, termines: Set<String> = emptySet()) =
        Contenus.extraire(s.map { "claude" to it }, termines, jour, paris)

    @Test
    fun anciennesListesEtNotesDevenuesCartes() {
        val c = extraire(
            lire(
                """{"listes":[{"nom":"Idées cadeaux","elements":[{"id":"cl-l-1","texte":"Livre"},{"id":"cl-l-2","texte":"Écharpe"}]}],
                    "notes":[{"id":"cl-n-1","texte":"Code portail changé","carnet":"Maison","le":"2026-12-01"},
                             {"id":"cl-n-2","texte":"Rien à cocher","le":"2026-12-02"}]}""",
            ),
            termines = setOf("cl-l-2", "cl-n-2"),
        )
        val liste = c.cartes.first { it.id == "cl-k-liste-idees-cadeaux" }
        assertEquals("Idées cadeaux", liste.titre)
        assertEquals("liste", liste.icone)
        assertEquals(listOf(false, true), liste.lignes.map { it.fait })
        assertEquals("cl-l-1", liste.lignes.first().id)
        assertEquals("Maison", c.cartes.first { it.id == "cl-k-notes-maison" }.titre)
        // Carnet « Notes » dont toutes les lignes sont cochées : plus de carte.
        assertFalse(c.cartes.any { it.id == "cl-k-notes-notes" })
    }

    @Test
    fun carteDeClaudeEtAnciennesLignesFusionnees() {
        val c = extraire(
            lire("""{"listes":[{"nom":"Courses","elements":[{"id":"cl-l-1","texte":"Lait"},{"id":"cl-l-9","texte":"Pain"}]}]}"""),
            lire("""{"cartes":[{"id":"cl-k-liste-courses","titre":"Courses","icone":"liste","lignes":[{"id":"cl-l-1","texte":"Lait"},{"id":"cl-l-3","texte":"Œufs"}]}]}"""),
            termines = setOf("cl-l-3"),
        )
        val courses = c.cartes.single { it.id == "cl-k-liste-courses" }
        assertEquals(listOf("cl-l-1", "cl-l-3", "cl-l-9"), courses.lignes.map { it.id })
        assertTrue(courses.lignes.first { it.id == "cl-l-3" }.fait)
    }

    @Test
    fun listesHorsDuMaximum() {
        val libres = (1..15).joinToString(",") { """{"id":"cl-k-s$it","titre":"Sujet $it"}""" }
        val c = extraire(lire("""{"cartes":[$libres,{"id":"cl-k-liste-courses","titre":"Courses","lignes":[{"id":"cl-l-1","texte":"Lait"}]}]}"""))
        assertEquals(Contenus.CARTES_MAX + 1, c.cartes.size)
        assertTrue(c.cartes.any { it.id == "cl-k-liste-courses" })
    }

    @Test
    fun nomsDeCartes() {
        assertEquals("idees-cadeaux", Contenus.slug(" Idées cadeaux "))
        assertEquals("liste", Contenus.slug("!!"))
    }

    @Test
    fun consignesSansAnciensChamps() {
        val perso = Consignes.perso("x", "TDB")
        assertTrue("cl-k-liste-" in perso)
        assertTrue("🔔" in perso)
        assertFalse("\"rappels\":[" in perso)
    }
}
