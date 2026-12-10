package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Le gardien relance un programme dont l'alarme n'a pas sonné, jamais un programme déjà parti. */
class ManquesTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val tri = Programme("tri", Modele.TRI.cle, "Tri", actif = true, jours = Planning.TOUS, heures = listOf("05:00"))
    private val suivi = Programme("suivi", Modele.PERSO.cle, "Suivi", actif = true, jours = Planning.TOUS, heures = listOf("12:00", "18:00"), consigne = "x")
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private val matin = LocalDateTime.of(2026, 12, 10, 7, 30)

    @Test
    fun alarmeQuiNaPasSonne() {
        val hier = listOf(Lancement("tri", "Tri", ms(LocalDateTime.of(2026, 12, 9, 5, 0, 20)), false, "ok"))
        assertEquals(listOf("tri"), Planning.manques(listOf(tri, suivi), hier, matin.minusHours(3), matin.minusMinutes(5), zone).map { it.id })
    }

    @Test
    fun dejaPartiOuLanceALaMain() {
        val auto = listOf(Lancement("tri", "Tri", ms(LocalDateTime.of(2026, 12, 10, 5, 0, 30)), false, "ok"))
        assertEquals(emptyList<Programme>(), Planning.manques(listOf(tri), auto, matin.minusHours(3), matin.minusMinutes(5), zone))
        val main = listOf(Lancement("tri", "Tri", ms(LocalDateTime.of(2026, 12, 10, 7, 0)), true, "ok"))
        assertEquals(emptyList<Programme>(), Planning.manques(listOf(tri), main, matin.minusHours(3), matin.minusMinutes(5), zone))
    }

    @Test
    fun horsDeLaFenetreOuInactif() {
        // 18 h la veille : plus de 3 heures, on ne rattrape pas.
        assertEquals(emptyList<Programme>(), Planning.manques(listOf(suivi), emptyList(), matin.minusHours(3), matin.minusMinutes(5), zone))
        assertEquals(emptyList<Programme>(), Planning.manques(listOf(tri.copy(actif = false)), emptyList(), matin.minusHours(3), matin.minusMinutes(5), zone))
        // Pas encore l'heure (marge de 5 minutes).
        val juste = LocalDateTime.of(2026, 12, 10, 5, 3)
        assertEquals(emptyList<Programme>(), Planning.manques(listOf(tri), emptyList(), juste.minusHours(3), juste.minusMinutes(5), zone))
    }
}
