package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.moteur.Processeur
import fr.rbb.nexuspoche.ui.misEnForme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class DiversTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun processeur(vitesses: List<Int>, traits: String = "fp asimd fphp asimdhp asimddp"): Processeur {
        val racine = tmp.newFolder()
        vitesses.forEachIndexed { i, v ->
            racine.resolve("sys/devices/system/cpu/cpu$i/cpufreq").mkdirs()
            racine.resolve("sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").writeText("$v\n")
        }
        racine.resolve("proc").mkdirs()
        racine.resolve("proc/cpuinfo").writeText(vitesses.indices.joinToString("\n") { "processor\t: $it\nFeatures\t: $traits\n" })
        return Processeur(racine)
    }

    @Test fun `les coeurs rapides sont reconnus`() {
        val a36 = processeur(List(4) { 1_804_800 } + List(4) { 2_400_000 })
        assertEquals(8, a36.coeurs)
        assertEquals(4, a36.rapides)
        assertEquals(listOf(2, 4, 6, 8), a36.candidats)
        assertEquals("deux gros et six petits à fréquences proches", listOf(2, 4, 6, 8), processeur(List(6) { 2_000_000 } + List(2) { 2_200_000 }).candidats)
        assertEquals(listOf(1), processeur(listOf(2_000_000)).candidats)
        assertEquals("deux cœurs libres pour la voix", listOf(6, 6, 2), listOf(8, 6, 2).map { a36.enParlant(it) })
        assertEquals("pas sur un petit processeur", 4, processeur(List(4) { 2_000_000 }).enParlant(4))
        assertEquals("deux cœurs rapides seulement", 2, processeur(List(6) { 2_000_000 } + List(2) { 2_400_000 }).rapides)
        assertEquals("un très rapide et trois rapides", 4, processeur(List(4) { 1_800_000 } + List(3) { 2_400_000 } + 2_900_000).rapides)
        assertEquals("tous pareils", 4, processeur(List(8) { 2_000_000 }).rapides)
    }

    @Test fun `un vieux processeur est refuse avant de charger le moteur`() {
        assertTrue(processeur(List(8) { 2_000_000 }).compatible)
        assertFalse(processeur(List(8) { 2_000_000 }, "fp asimd evtstrm aes crc32").compatible)
    }

    @Test fun `le modele conseille depend de la memoire`() {
        assertEquals(Modele.MALIN, Modele.conseille(5_600_000_000))
        assertEquals(Modele.LEGER, Modele.conseille(3_700_000_000))
        for (m in Modele.entries) {
            assertTrue(m.econome(m.memoire))
            assertFalse(m.econome(m.memoire * 2))
        }
        assertFalse("le plus petit tient en rapide avec 0,9 Go libres", Modele.VIF.econome(900_000_000))
        assertTrue(Modele.LEGER.econome(900_000_000))
        for (m in Modele.entries) assertTrue(m.sha256.length == 64 && m.version.length == 40)
    }

    @Test fun `la mise en forme retire les signes`() {
        assertEquals("Étapes\n•  Coupe l'eau\n•  Dévisse doucement\n3 * 4 = 12", misEnForme("## Étapes\n- **Coupe** l'eau\n* Dévisse `doucement`\n3 * 4 = 12").text)
    }

    @Test fun `la consigne donne la date`() {
        val c = PocheViewModel.consigne(LocalDateTime.of(2026, 12, 26, 9, 5))
        assertTrue(c, "samedi 26 décembre 2026." in c)
    }

    @Test fun `la mesure garde le meilleur reglage et voit le ralentissement`() {
        var maintenant = 0L
        var fils = 0
        var ecrits = 0
        val m = object : fr.rbb.nexuspoche.moteur.Moteur {
            override val contexte = 4096
            override val occupe = 0
            override val avancement = 0
            override fun compter(texte: String) = texte.length
            override fun lire(texte: String): Int { maintenant += 10L * texte.length / 5; return texte.length / 5 }
            override fun suivant(): ByteArray { ecrits++; maintenant += if (fils == 4) (if (ecrits > 140) 200 else 100) else 150; return "mot ".toByteArray() }
            override fun vider() = Unit
            override fun garder(fichier: java.io.File?) = true
            override fun revenir(fichier: java.io.File?) = false
            override fun reglerFils(fils2: Int) { fils = fils2 }
            override fun demanderArret() = Unit
            override fun close() = Unit
        }
        val b = Mesure.lancer(m, fr.rbb.nexuspoche.moteur.Dialogue.QWEN, listOf(4, 6), { true }, { _, _ -> }, { maintenant })!!
        assertEquals(4, b.fils)
        assertEquals(10.0, b.parFils[4]!!, 0.1)
        assertEquals(100.0, b.lectureJetonsS, 1.0)
        assertEquals(50, b.tenue)
        val r = Mesure.rapport(b, "Samsung", "x.gguf", 4.25, null)
        assertTrue(r, "Fils : 4 → 10,0, 6 → 6,7 (gardé : 4)" in r)
    }
}
