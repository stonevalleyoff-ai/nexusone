package fr.rbb.tableaudebord.notif

import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.model.Conseil
import fr.rbb.tableaudebord.model.Echeance
import fr.rbb.tableaudebord.model.Tache
import fr.rbb.tableaudebord.tempo.Couleur
import fr.rbb.tableaudebord.tempo.EtatTempo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotifsTest {
    private val auj = LocalDate.now()

    @Test
    fun tempoRecaleSurLeJour() {
        // État relevé hier : « demain » d'hier devient « aujourd'hui ».
        val e = EtatTempo(auj.minusDays(1).toString(), 1, auj.toString(), 3)
        assertEquals(Couleur.ROUGE to Couleur.INCONNUE, e.pourAujourdhui())
        val f = EtatTempo(auj.toString(), 1, auj.plusDays(1).toString(), 2)
        assertEquals(Couleur.BLEU to Couleur.BLANC, f.pourAujourdhui())
    }

    @Test
    fun choixDeNotifierSelonLeReglage() {
        assertTrue(Notifs.tempoANotifier("rouge_blanc", Couleur.BLANC))
        assertFalse(Notifs.tempoANotifier("rouge_blanc", Couleur.BLEU))
        assertFalse(Notifs.tempoANotifier("rouge", Couleur.BLANC))
        assertTrue(Notifs.tempoANotifier("toujours", Couleur.BLEU))
        assertFalse(Notifs.tempoANotifier("toujours", Couleur.INCONNUE))
        assertFalse(Notifs.tempoANotifier("aucune", Couleur.ROUGE))
    }

    @Test
    fun texteJourRouge() {
        val e = EtatTempo(auj.toString(), 1, auj.plusDays(1).toString(), 3, rougesRestants = 21)
        val (titre, texte) = Notifs.texteTempo(Couleur.ROUGE, e)
        assertTrue(titre.contains("ROUGE"))
        assertTrue(texte.contains("6h à 22h"))
        assertTrue(texte.contains("21 jour"))
    }

    @Test
    fun lignesDuResume() {
        fun t(id: String, titre: String, ech: LocalDate?, prio: String = "moyenne") =
            TacheVue(Tache(id, titre, action = "faire", echeance = ech?.toString(), priorite = prio), "gmail", null)
        val vue = VueTableau(
            taches = listOf(
                t("1", "Payer EDF", auj.minusDays(2)),
                t("2", "Répondre GMF", auj),
                t("3", "Envoyer attestation", auj.plusDays(1)),
                t("4", "Plus tard", auj.plusDays(10)),
            ),
            echeances = listOf(Echeance("⏰ Taxe foncière", date = auj.plusDays(1).toString()) to "gmail"),
            conseils = listOf(Conseil(titre = "Regrouper les assurances") to "gmail"),
        )
        val tempo = EtatTempo(auj.toString(), 1, auj.plusDays(1).toString(), 3)
        val l = Notifs.lignesResume(vue, emptyList(), tempo)
        assertTrue(l.toString(), l.any { it.startsWith("🔴 En retard : Payer EDF") })
        assertTrue(l.any { it.startsWith("🟠 Aujourd'hui : Répondre GMF") })
        assertTrue(l.any { it == "⏰ Demain : Taxe foncière" })
        assertTrue(l.any { it == "⏰ Demain : Envoyer attestation" })
        assertTrue(l.any { it.contains("demain 🔴 Rouge") })
        assertTrue(l.any { it == "💡 Regrouper les assurances" })
        assertFalse(l.any { it.contains("Plus tard") })
    }

    @Test
    fun reveilAHeureFixeQuelleQueSoitLOuverture() {
        val h = java.time.LocalTime.of(7, 20)
        val soir = java.time.LocalDateTime.of(2026, 11, 29, 23, 5)
        assertEquals(java.time.LocalDateTime.of(2026, 11, 30, 7, 20), Reveils.prochain(h, soir))
        val matinTot = java.time.LocalDateTime.of(2026, 11, 30, 6, 0)
        assertEquals(java.time.LocalDateTime.of(2026, 11, 30, 7, 20), Reveils.prochain(h, matinTot))
        val pile = java.time.LocalDateTime.of(2026, 11, 30, 7, 20)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 1, 7, 20), Reveils.prochain(h, pile))
    }
}
