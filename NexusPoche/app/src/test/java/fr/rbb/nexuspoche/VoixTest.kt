package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.modele.FichierVoix
import fr.rbb.nexuspoche.voix.Bouche
import fr.rbb.nexuspoche.voix.Conversation
import fr.rbb.nexuspoche.voix.Dire
import fr.rbb.nexuspoche.voix.Ecoute
import fr.rbb.nexuspoche.voix.HautParleur
import fr.rbb.nexuspoche.voix.Kroko
import fr.rbb.nexuspoche.voix.Oreille
import fr.rbb.nexuspoche.voix.Phrases
import fr.rbb.nexuspoche.voix.Presence
import fr.rbb.nexuspoche.voix.Source
import fr.rbb.nexuspoche.voix.Synthese
import fr.rbb.nexuspoche.voix.Transcripteur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class VoixTest {
    @Test fun `le texte ecrit devient du texte dit`() {
        for ((ecrit, dit) in listOf(
            "Je suis NEXUS. Nexus est prêt." to "Je suis Nexusse. Nexusse est prêt.",
            "Il reste **12 500 Mo** (3.5 Go) sur `/home`." to "Il reste 12500 mégaoctets (3,5 gigaoctets) sur /home.",
            "- Le CPU est à 45 °C, à 3,2 GHz." to "Le CPU est à 45 degrés, à 3,2 gigahertz.",
            "252,0 Go utilisés" to "252 gigaoctets utilisés",
            "Rendez-vous à 14h05 le 2026-12-25" to "Rendez-vous à 14 heures 5 le 25 décembre 2026",
            "Le 01/02/2027 à 9h" to "Le premier février 2027 à 9 heures",
            "Voir [la notice](https://exemple.fr/a?b=c) ou https://exemple.fr" to "Voir la notice ou le lien affiché",
            "« C'est prêt » 🎮 → vas-y" to "C'est prêt, vas-y",
            "2026-13-45" to "2026-13-45", "⚠️" to "", "***" to "",
        )) assertEquals(ecrit, dit, Dire.tel(ecrit))
    }

    @Test fun `les phrases sortent des qu'elles sont completes`() {
        val p = Phrases()
        assertEquals(listOf("Il fait beau."), p.ajouter("Il fait beau. Il fer"))
        assertEquals(emptyList<String>(), p.ajouter("a froid demain."))
        assertEquals(listOf("Il fera froid demain."), p.finir())
        val q = Phrases()
        val sorties = "M. Durand arrive à 9.5 km. Il est en retard.\n1. Premier point.\n".flatMap { q.ajouter(it.toString()) }
        assertEquals(listOf("M. Durand arrive à 9,5 kilomètres.", "Il est en retard.", "Premier point."), sorties)
        assertEquals(listOf("Le ciel est bleu parce que la lumière du soleil est diffusée,"),
            Phrases().ajouter("Le ciel est bleu parce que la lumière du soleil est diffusée, et le bleu"))
    }

    @Test fun `le code et les tableaux restent a l'ecran, une longue reponse aussi`() {
        val p = Phrases()
        val texte = "Voici.\n```python\nprint(\"a. b\")\n# fin. vraiment\n```\n| a | b |\n|---|---|\nVoilà.\n```\nx\n```\n"
        assertEquals(listOf("Voici.", "Le code est à l'écran.", "Voilà."), p.ajouter(texte) + p.finir())
        val longue = Phrases(60).let { it.ajouter("Une phrase de trente caractères. ".repeat(6)) + it.finir() }
        assertEquals(2, longue.size)
        assertEquals("La suite est à l'écran.", longue.last())
    }

    @Test fun `dire au revoir arrete la conversation, pas un mot au milieu d'une question`() {
        for (t in listOf("Merci, c'est tout.", "Stop !", "Merci Nexus", "Au revoir", "C’est bon, merci", "RC, c’est tout.")) assertTrue(t, Dire.adieu(t))
        for (t in listOf("Merci de m'expliquer la lune", "Arrête la lumière", "Pourquoi c'est tout noir ?", "Non merci", "Bon", "Tout", "")) assertFalse(t, Dire.adieu(t))
    }

    private object Sourd : Transcripteur {
        override fun recommencer() = Unit
        override fun entendre(son: FloatArray) = Unit
        override val texte = "quelle heure est-il"
        override fun finir() = texte
        override fun close() = Unit
    }

    /** Une voix pendant les intervalles donnés, en secondes ; rend la décision et son instant. */
    private fun duree(vararg voix: ClosedFloatingPointRange<Double>): Pair<Ecoute.Suite, Double> {
        var t = 0.0
        val e = Ecoute(Sourd, object : Presence {
            override fun recommencer() = Unit
            override fun voix(fenetre: FloatArray): Boolean { t += fenetre.size / 16_000.0; return voix.any { t in it } }
            override fun close() = Unit
        })
        while (true) { val s = e.entendre(FloatArray(1_600)); if (s != Ecoute.Suite.CONTINUE) return s to t }
    }

    @Test fun `l'ecoute s'arrete quand la personne se tait, et laisse le temps d'hesiter`() {
        fun verifier(suite: Ecoute.Suite, a: Double, trouve: Pair<Ecoute.Suite, Double>) { assertEquals(suite, trouve.first); assertEquals(a, trouve.second, 0.15) }
        verifier(Ecoute.Suite.FINIE, 4.2, duree(1.0..3.0))
        verifier(Ecoute.Suite.FINIE, 7.2, duree(1.0..3.0, 4.0..6.0))              // une pause d'une seconde ne coupe pas
        verifier(Ecoute.Suite.FINIE, 6.2, duree(1.0..1.3, 3.0..5.0))              // « Euh… » laisse plus de temps
        verifier(Ecoute.Suite.FINIE, 3.3, duree(1.0..1.3))
        verifier(Ecoute.Suite.RIEN, 8.0, duree())
        verifier(Ecoute.Suite.RIEN, 8.0, duree(2.0..2.05))                        // un choc sur le téléphone
        verifier(Ecoute.Suite.FINIE, 45.0, duree(1.0..100.0))
    }

    private class FauxHautParleur : HautParleur {
        val joues = CopyOnWriteArrayList<Int>()
        @Volatile var coupe = false
        @Volatile var ferme = false
        var lent = 0L
        override fun jouer(son: FloatArray) { joues += son.size; if (lent > 0) Thread.sleep(lent) }
        override fun attendreLaFin() = Unit
        override fun couper() { coupe = true }
        override fun close() { ferme = true }
    }

    private class FausseVoix(val panne: Boolean = false) : Synthese {
        override val hz = 1000
        override fun dire(phrase: String): FloatArray { if (panne) throw IllegalStateException("voix abîmée"); return FloatArray(phrase.length) }
        override fun close() = Unit
    }

    @Test fun `les phrases se disent dans l'ordre, puis tout se ferme`() {
        val h = FauxHautParleur()
        var premier = 0
        val b = Bouche({ FausseVoix() }, { h }, { premier++ })
        listOf("un", "deux", "trois").forEach(b::dire)
        b.finir()
        assertEquals(listOf(162, 164, 165), h.joues)          // avec 160 ms de silence derrière chaque phrase
        assertEquals(1, premier)
        assertTrue(h.ferme && b.echec == null)
    }

    @Test fun `couper arrete tout de suite, une voix en panne ne bloque rien`() {
        val h = FauxHautParleur().apply { lent = 10_000 }
        val b = Bouche({ FausseVoix() }, { h })
        repeat(20) { b.dire("phrase") }
        while (h.joues.isEmpty()) Thread.sleep(5)
        val t = System.nanoTime()
        b.couper(); b.finir()
        assertTrue((System.nanoTime() - t) / 1e9 < 2)
        assertTrue(h.coupe && h.ferme && h.joues.size == 1)

        val muette = Bouche({ FausseVoix(panne = true) }, { FauxHautParleur() })
        muette.dire("rien"); muette.finir()
        assertEquals("voix abîmée", muette.echec?.message)
        Bouche({ FausseVoix() }, { FauxHautParleur() }).finir()          // rien à dire
    }

    private fun conversation(blocs: Int, texteEntendu: String, h: HautParleur, surBloc: (Int) -> Unit = {}, fermetures: MutableList<String> = mutableListOf()): Conversation {
        val o = object : Transcripteur {
            override fun recommencer() = Unit
            override fun entendre(son: FloatArray) = Unit
            override val texte = texteEntendu
            override fun finir() = texte
            override fun close() { fermetures += "oreille" }
        }
        val p = object : Presence {
            override fun recommencer() = Unit
            override fun voix(fenetre: FloatArray) = fenetre[0] > 0
            override fun close() = Unit
        }
        return Conversation({ fermetures += "ouverte"; Oreille(o, p) }, { FausseVoix() }, {
            var n = 0
            object : Source {
                override fun suivant(): FloatArray { surBloc(n); return FloatArray(1_600) { if (n < blocs) 1f else 0f }.also { n++ } }
                override fun close() { fermetures += "micro" }
            }
        }, { h })
    }

    @Test fun `la conversation ecoute, repond, puis rend tout`() {
        val h = FauxHautParleur()
        val journal = mutableListOf<String>()
        val c = conversation(20, "bonjour toi", h, fermetures = journal)
        c.autoriser()
        val vus = mutableListOf<String>()
        assertEquals("bonjour toi", c.ecouter(false, { vus += "prêt" }, { vus += it }))
        assertEquals(listOf("prêt", "bonjour toi"), vus)
        c.parler {}.apply { dire("salut") }
        assertEquals(null, c.finirDeDire())
        assertEquals(listOf(165), h.joues)
        c.autoriser()
        c.ecouter(true, {}, {})
        assertEquals("un bip avant de réécouter", 2, h.joues.size)
        c.fermer()
        assertEquals("l'oreille ne s'ouvre qu'une fois", listOf("ouverte", "micro", "micro", "oreille"), journal)
    }

    @Test fun `annuler, conclure, et personne ne parle`() {
        lateinit var c: Conversation
        val journal = mutableListOf<String>()
        c = conversation(1000, "une très longue question", FauxHautParleur(), { if (it == 5) c.annuler() }, journal)
        c.autoriser()
        assertEquals(null, c.ecouter(false, {}, {}))
        assertEquals("micro", journal.last())
        c.autoriser(); c.annuler()                              // annulé avant même d'avoir commencé
        assertEquals(null, c.ecouter(false, {}, {}))
        assertEquals("le micro ne s'est pas rouvert", 1, journal.count { it == "micro" })
        c = conversation(1000, "question", FauxHautParleur(), { if (it == 5) c.conclure() })
        c.autoriser()
        assertEquals("question", c.ecouter(false, {}, {}))
        c = conversation(0, "", FauxHautParleur())
        c.autoriser()
        assertEquals("", c.ecouter(false, {}, {}))
    }

    @Test fun `les fichiers de la voix sont complets et ranges a part`() {
        assertEquals(FichierVoix.entries.size, FichierVoix.entries.map { it.fichier }.toSet().size)
        for (f in FichierVoix.entries) {
            assertEquals(64, f.sha256.length)
            assertTrue(f.adresse, Regex("https://huggingface.co/csukuangfj/[\\w.-]+/resolve/[0-9a-f]{40}/.+").matches(f.adresse))
        }
        assertEquals(136, FichierVoix.TOTAL / 1_000_000)
    }
}
