package fr.rbb.tableaudebord.reveil

import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.Tache
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.net.MomentAgenda
import fr.rbb.tableaudebord.tempo.EtatTempo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ReveilTest {
    private val jour = LocalDate.of(2026, 12, 2) // un mercredi

    @Test
    fun agendaNonLu() {
        val vue = VueTableau(taches = emptyList())
        val nonLu = RecapParle.texte(jour, LocalTime.of(7, 0), vue, null, null)
        assertTrue(nonLu, nonLu.contains("Je n'ai pas pu lire ton agenda ce matin."))
        assertFalse(nonLu, nonLu.contains("Aucun rendez-vous"))
    }

    @Test
    fun prochaineSonnerie() {
        val c = ConfigReveil(actif = true, heure = LocalTime.of(7, 0), jours = setOf(1, 2, 3, 4, 5))
        // Mercredi 6 h → aujourd'hui 7 h ; mercredi 8 h → jeudi ; vendredi 8 h → lundi.
        assertEquals(jour.atTime(7, 0), PlanReveil.prochain(c, jour.atTime(6, 0)))
        assertEquals(jour.plusDays(1).atTime(7, 0), PlanReveil.prochain(c, jour.atTime(8, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 7, 7, 0), PlanReveil.prochain(c, LocalDateTime.of(2026, 12, 4, 8, 0)))
        assertNull(PlanReveil.prochain(c.copy(actif = false), jour.atTime(6, 0)))
        assertNull(PlanReveil.prochain(c.copy(jours = emptySet()), jour.atTime(6, 0)))
        // Un seul jour, déjà passé : la semaine suivante.
        assertEquals(jour.plusDays(7).atTime(7, 0), PlanReveil.prochain(c.copy(jours = setOf(3)), jour.atTime(9, 0)))
    }

    private fun tache(titre: String, ech: LocalDate?, prio: String = "moyenne") =
        TacheVue(Tache(titre, titre, echeance = ech?.toString(), priorite = prio), "gmail", null)

    @Test
    fun recapSansClaude() {
        val vue = VueTableau(taches = listOf(tache("Payer la cantine 🍽️", jour.minusDays(2)), tache("Rappeler le garage", jour), tache("Envoyer le dossier", jour.plusDays(1))))
        val agenda = listOf(
            EvenementAgenda("1", summary = "Dentiste", start = MomentAgenda(dateHeure = "2026-12-02T09:30:00+01:00")),
            EvenementAgenda("2", summary = "Anniversaire", start = MomentAgenda(date = "2026-12-02")),
            EvenementAgenda("3", summary = "Demain", start = MomentAgenda(date = "2026-12-03")),
        )
        val tempo = EtatTempo(aujourdhui = "2026-12-02", couleurAujourdhui = 1, demain = "2026-12-03", couleurDemain = 3)
        val t = RecapParle.texte(jour, LocalTime.of(7, 5), vue, agenda, tempo)
        assertTrue(t, t.startsWith("Bonjour. Il est 7 heures 5, nous sommes mercredi 2 décembre."))
        assertTrue(t, t.contains("Jour Tempo bleu aujourd'hui, rouge demain."))
        assertTrue(t, t.contains("2 rendez-vous aujourd'hui"))
        assertTrue(t, t.contains("à 9 heures 30, Dentiste"))
        assertTrue(t, t.contains("toute la journée, Anniversaire"))
        assertFalse(t, t.contains("Demain."))
        assertTrue(t, t.contains("En retard : Payer la cantine."))
        assertTrue(t, t.contains("À faire aujourd'hui : Rappeler le garage."))
        assertTrue(t, t.contains("Pour demain : Envoyer le dossier."))
        assertFalse(t, t.contains("🍽"))
        assertTrue(t.endsWith("Bonne journée !"))
    }

    @Test
    fun recapAvecClaude() {
        val vue = VueTableau(taches = listOf(tache("Rappeler le garage", jour)))
        val claude = RecapClaude("2026-12-02", "Trois mails importants ce matin 📬. Pense à renvoyer le formulaire avant vendredi.")
        val t = RecapParle.texte(jour, LocalTime.of(12, 0), vue, emptyList(), null, claude = claude)
        assertTrue(t, t.startsWith("Bonjour. Il est midi"))
        assertTrue(t, t.contains("Aucun rendez-vous"))
        assertTrue(t, t.contains("Trois mails importants ce matin. Pense à renvoyer le formulaire avant vendredi."))
        assertFalse(t, t.contains("garage")) // le récap de Claude remplace les tâches
        // Récap d'un autre jour : ignoré.
        val ancien = RecapParle.texte(jour, LocalTime.of(7, 0), vue, emptyList(), null, claude = claude.copy(date = "2026-12-01"))
        assertTrue(ancien, ancien.contains("garage"))
    }

    @Test
    fun sectionsACocher() {
        val vue = VueTableau(taches = listOf(tache("Rappeler le garage", jour)))
        val tempo = EtatTempo(aujourdhui = "2026-12-02", couleurAujourdhui = 3, demain = "2026-12-03", couleurDemain = 1)
        val claude = RecapClaude("2026-12-02", "Un mail de la banque à regarder.")
        val sections = setOf(SectionRecap.TEMPO, SectionRecap.TACHES)
        val t = RecapParle.texte(jour, LocalTime.of(7, 0), vue, emptyList(), tempo, claude = claude, sections = sections)
        assertEquals("Bonjour. Jour Tempo rouge aujourd'hui, bleu demain. Évite les gros appareils entre 6 heures et 22 heures. " +
            "À faire aujourd'hui : Rappeler le garage. Bonne journée !", t)
        // Enregistrement des cases : ordre stable, valeur absente = tout coché.
        assertEquals(SectionRecap.entries.toSet(), SectionRecap.lire(null))
        assertEquals(setOf(SectionRecap.METEO, SectionRecap.CLAUDE), SectionRecap.lire("CLAUDE,METEO,INCONNUE"))
        assertTrue(SectionRecap.lire("").isEmpty())
    }

    @Test
    fun outils() {
        assertEquals("minuit", RecapParle.heureParlee(LocalTime.MIDNIGHT))
        assertEquals("1 heure 10", RecapParle.heureParlee(LocalTime.of(1, 10)))
        assertEquals("6 heures", RecapParle.heureParlee(LocalTime.of(6, 0)))
        assertEquals("2 135 euros", RecapParle.euros(2134.6))
        val m = RecapParle.morceaux("Une phrase. ".repeat(50).trim(), 100)
        assertTrue(m.all { it.length <= 100 })
        assertEquals("Une phrase. ".repeat(50).trim(), m.joinToString(" "))
    }
}
