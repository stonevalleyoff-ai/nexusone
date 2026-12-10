package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.net.MomentAgenda
import fr.rbb.tableaudebord.net.ProprietesAgenda
import fr.rbb.tableaudebord.ui.screens.heureSaisie
import fr.rbb.tableaudebord.ui.screens.lirePlages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PlanningTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun ev(id: String, d: String, f: String, titre: String = id, description: String? = null, transparent: Boolean = false, moi: Boolean = false) =
        EvenementAgenda(
            id, summary = titre, description = description,
            start = MomentAgenda(dateHeure = "2027-01-11T$d:00+01:00"), end = MomentAgenda(dateHeure = "2027-01-11T$f:00+01:00"),
            transparency = if (transparent) "transparent" else null,
            extendedProperties = if (moi) ProprietesAgenda(mapOf("tdb_moi" to "1")) else null,
        )

    private val r = ReglagesPlanning(
        semaineType = listOf(
            JourType(1, listOf(Plage("08:30", "12:00"), Plage("13:30", "17:30"))),
            JourType(4, listOf(Plage("09:00", "17:00")), lieu = "teletravail"),
        ),
        exceptions = listOf(
            ExceptionPlanning("a", "2027-01-18", "2027-01-20", "deplacement", lieu = "Lyon"),
            ExceptionPlanning("b", "2027-01-25", null, "conge"),
            ExceptionPlanning("c", "2027-02-01", null, "horaires", plages = listOf(Plage("10:00", "15:00"))),
        ),
    )

    @Test
    fun horairesDuJourAvecExceptions() {
        val lundi = Semainier.travail(r, LocalDate.parse("2027-01-11"))
        assertEquals(2, lundi.plages.size)
        assertEquals("bureau", lundi.lieu)
        assertTrue(Semainier.travail(r, LocalDate.parse("2027-01-12")).plages.isEmpty())
        assertEquals("télétravail", Semainier.travail(r, LocalDate.parse("2027-01-14")).lieu)
        val deplacement = Semainier.travail(r, LocalDate.parse("2027-01-18"))
        assertEquals("Lyon", deplacement.lieu)
        assertEquals(2, deplacement.plages.size)
        assertTrue(Semainier.travail(r, LocalDate.parse("2027-01-25")).plages.isEmpty())
        assertEquals(LocalTime.of(10, 0) to LocalTime.of(15, 0), Semainier.travail(r, LocalDate.parse("2027-02-01")).plages.single())
    }

    @Test
    fun validationDesReglages() {
        val auj = LocalDate.parse("2027-01-10")
        val ok = Semainier.valider(r.copy(exceptions = r.exceptions + ExceptionPlanning("", "2026-12-01", null, "conge")), auj).getOrThrow()
        assertEquals(3, ok.exceptions.size) // l'exception passée depuis plus d'une semaine est retirée
        assertTrue(Semainier.valider(r.copy(semaineType = listOf(JourType(8))), auj).isFailure)
        assertTrue(Semainier.valider(r.copy(semaineType = listOf(JourType(1, listOf(Plage("12:00", "08:00"))))), auj).isFailure)
        assertTrue(Semainier.valider(r.copy(exceptions = listOf(ExceptionPlanning("x", "2027-01-20", "2027-01-18", "conge"))), auj).isFailure)
        assertTrue(Semainier.valider(r.copy(exceptions = listOf(ExceptionPlanning("x", "2027-01-20", null, "vacances"))), auj).isFailure)
        assertEquals("08:30", Semainier.valider(r.copy(semaineType = listOf(JourType(1, listOf(Plage("8:30", "12:00"))))), auj).getOrThrow().semaineType[0].plages[0].debut)
    }

    @Test
    fun conflitsEtDisposition() {
        val evs = listOf(
            ev("a", "09:00", "10:00"), ev("b", "09:30", "10:30"), ev("c", "10:30", "11:00"),
            ev("libre", "09:00", "11:00", transparent = true),
        )
        val blocs = Semainier.blocs(evs, emptySet(), emptySet(), zone)
        val conflits = Semainier.conflits(blocs)
        assertEquals(1, conflits.size)
        assertEquals(setOf("a", "b"), setOf(conflits[0].a.id, conflits[0].b.id))
        val places = Semainier.disposer(blocs).associateBy { it.bloc.id }
        assertEquals(3, places["a"]!!.colonnes) // a, b et « libre » se chevauchent
        assertTrue(places["c"]!!.colonne != places["libre"]!!.colonne)
        assertTrue(places["a"]!!.colonne != places["b"]!!.colonne)
        assertTrue(places.values.map { it.colonne }.all { it >= 0 })
    }

    @Test
    fun marquesDeClaudeEtDeLUtilisateur() {
        val claude = ev("x", "12:00", "12:15", description = "Appeler pour le devis.\ntache:gm-123\n#tdb-claude")
        val b = Semainier.blocs(listOf(claude, ev("y", "13:00", "14:00", moi = true)), emptySet(), emptySet(), zone)
        assertTrue(b.first { it.id == "x" }.deClaude)
        assertEquals("gm-123", b.first { it.id == "x" }.tache)
        assertEquals("Appeler pour le devis.", Semainier.descriptionPropre(claude))
        assertFalse(b.first { it.id == "y" }.deClaude)
        assertTrue(b.first { it.id == "y" }.parMoi)
        assertTrue(Semainier.blocs(listOf(ev("z", "08:00", "09:00")), setOf("z"), emptySet(), zone).single().deClaude)
    }

    @Test
    fun evenementSurDeuxJours() {
        val nuit = EvenementAgenda("n", summary = "Train de nuit",
            start = MomentAgenda(dateHeure = "2027-01-11T22:00:00+01:00"), end = MomentAgenda(dateHeure = "2027-01-12T06:00:00+01:00"))
        val b = Semainier.blocs(listOf(nuit), emptySet(), emptySet(), zone)
        assertEquals(2, b.size)
        assertEquals(LocalTime.MAX, b[0].fin)
        assertEquals(LocalTime.MIDNIGHT, b[1].debut)
        val journee = EvenementAgenda("j", summary = "🚆 Déplacement", start = MomentAgenda(date = "2027-01-18"), end = MomentAgenda(date = "2027-01-21"))
        assertEquals(3, Semainier.journees(listOf(journee), emptySet()).single().jours.size)
    }

    @Test
    fun saisieDesHeures() {
        assertEquals(LocalTime.of(9, 0), heureSaisie("9"))
        assertEquals(LocalTime.of(9, 30), heureSaisie("9h30"))
        assertEquals(LocalTime.of(9, 30), heureSaisie("930"))
        assertEquals(LocalTime.of(14, 5), heureSaisie("14:05"))
        assertNull(heureSaisie("25:00"))
        assertEquals(2, lirePlages("08:30-12:00 13h30-17h30")!!.size)
        assertNull(lirePlages("8-7"))
        assertTrue(lirePlages("")!!.isEmpty())
    }
}
