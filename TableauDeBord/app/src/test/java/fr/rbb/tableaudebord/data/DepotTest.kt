package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Source
import fr.rbb.tableaudebord.model.Tache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DepotTest {
    private val paris = ZoneId.of("Europe/Paris")
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(paris).toInstant().toEpochMilli()
    private fun tache(date: String?) = Tache("gm-123", "Répondre au garage", source = date?.let { Source(date = it) })

    @Test
    fun cocheAnterieureAuNouveauMail() {
        val coche = EtatTacheEntite("gm-123", "fait", null, null, ms("2026-12-01T09:00"))
        // Nouveau mail dans le même fil après la coche : la tâche revient.
        assertTrue(Depot.etatDepasse(tache("2026-12-02"), coche, paris))
        assertTrue(Depot.etatDepasse(tache("2026-12-01T10:30:00+01:00"), coche, paris))
        // Mail d'avant (ou du même jour sans heure) : la coche vaut toujours.
        assertFalse(Depot.etatDepasse(tache("2026-12-01"), coche, paris))
        assertFalse(Depot.etatDepasse(tache("2026-11-28"), coche, paris))
        assertFalse(Depot.etatDepasse(tache("2026-12-01T08:00:00+01:00"), coche, paris))
        // Sans date, date illisible, ou simple report : rien ne change.
        assertFalse(Depot.etatDepasse(tache(null), coche, paris))
        assertFalse(Depot.etatDepasse(tache("3 déc."), coche, paris))
        assertFalse(Depot.etatDepasse(tache("2026-12-02"), coche.copy(statut = "reporte"), paris))
    }

    @Test
    fun dateDeGenerationAvecOuSansFuseau() {
        assertEquals("2026-12-03T06:50+01:00", Depot.lireDateHeure("2026-12-03T06:50:00+01:00", paris).toString())
        assertEquals("2026-12-03T06:50+01:00", Depot.lireDateHeure("2026-12-03T06:50:00", paris).toString())
        assertEquals("2026-12-03T06:50+01:00", Depot.lireDateHeure("2026-12-03T05:50:00Z", paris)!!.atZoneSameInstant(paris).toOffsetDateTime().toString())
        assertNull(Depot.lireDateHeure("hier", paris))
    }

    @Test
    fun nomCourtGardeLExtension() {
        assertEquals("Facture.pdf", Depot.nomCourt("Facture.pdf"))
        val long = "Assurance habitation - avis d'echeance et conditions particulieres du contrat 2027 tres long.pdf"
        val court = Depot.nomCourt(long)
        assertEquals(80, court.length)
        assertTrue(court, court.endsWith(".pdf"))
        assertEquals(80, Depot.nomCourt("x".repeat(120)).length)
    }

    @Test
    fun evenementDePlusieursJours() {
        val auj = java.time.LocalDate.of(2026, 12, 2)
        fun ev(debut: String, fin: String?) = fr.rbb.tableaudebord.net.EvenementAgenda(
            "1",
            start = fr.rbb.tableaudebord.net.MomentAgenda(date = debut),
            end = fin?.let { fr.rbb.tableaudebord.net.MomentAgenda(date = it) },
        )
        assertEquals("2026-12-02", fr.rbb.tableaudebord.ui.jourEvenement(ev("2026-11-28", "2026-12-07"), auj))
        assertEquals("2026-12-05", fr.rbb.tableaudebord.ui.jourEvenement(ev("2026-12-05", "2026-12-06"), auj))
        // Fin exclusive : fini hier soir.
        assertNull(fr.rbb.tableaudebord.ui.jourEvenement(ev("2026-11-28", "2026-12-02"), auj))
        assertNull(fr.rbb.tableaudebord.ui.jourEvenement(ev("2026-11-28", null), auj))
    }
}
