package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.memoire.Memoire
import fr.rbb.nexuspoche.memoire.Trouvaille
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import fr.rbb.nexuspoche.moteur.Echange
import fr.rbb.nexuspoche.moteur.Fil
import fr.rbb.nexuspoche.moteur.Fin
import fr.rbb.nexuspoche.moteur.MoteurLlama
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Avec le vrai moteur et un vrai modèle, sur un PC. Ignoré si on ne donne pas leurs chemins (voir README.md). */
class VraiModeleTest {
    /** La vraie adresse, le vrai renvoi, la reprise et l'empreinte, sans retélécharger des gigaoctets. */
    @Test fun `la fin du fichier arrive de Hugging Face`() {
        val modele = File(System.getProperty("nexus.modele") ?: "").also { assumeTrue(it.isFile) }
        val choisi = Modele.entries.first { it.fichier == modele.name }
        val dossier = File(modele.parentFile, "reprise").also { it.mkdirs() }
        try {
            val t = Telechargement(dossier)
            val deja = choisi.taille - 20_000_000
            modele.inputStream().use { e ->
                t.provisoire(choisi).outputStream().use { s ->
                    val bloc = ByteArray(1 shl 20)
                    var reste = deja
                    while (reste > 0) { val n = e.read(bloc, 0, minOf(reste, bloc.size.toLong()).toInt()); s.write(bloc, 0, n); reste -= n }
                }
            }
            var premier = 0L
            t.lancer(choisi, { true }, { if (premier == 0L) premier = it }, { })
            assertTrue("reprend au lieu de recommencer : $premier", premier >= deja)
            assertTrue(choisi.installe(dossier))
            println("${choisi.fichier} : reprise à $deja octets, empreinte vérifiée")
        } finally {
            dossier.deleteRecursively()
        }
    }

    /** Le mode employé quand le téléphone a peu de mémoire libre : il doit répondre, et vraiment en réserver moins. */
    @Test fun `le mode econome`() {
        val modele = File(System.getProperty("nexus.modele") ?: "").also { assumeTrue(it.isFile && System.getProperty("nexus.moteur") != null) }
        val choisi = Modele.entries.first { it.fichier == modele.name }
        fun reservee() = File("/proc/self/status").readLines().first { it.startsWith("RssAnon") }.filter { it.isDigit() }.toLong() * 1024
        val avant = reservee()
        MoteurLlama.ouvrir(modele, 4, econome = true).use { m ->
            val r = Fil(m, choisi.dialogue, { PocheViewModel.consigne() }).repondre("Quelle est la capitale de la France ?") { true }
            val prise = reservee() - avant
            println("${choisi.fichier}, économe : ${r.texte} (${prise / 1_000_000} Mo réservés, contexte ${m.contexte})")
            assertTrue(r.texte, "Paris" in r.texte)
            assertTrue("trop de mémoire : $prise", prise < 600_000_000)
        }
    }

    /** La mémoire et le modèle ensemble : ce qui est rappelé doit servir à la réponse. */
    @Test fun `la memoire eclaire le modele`() {
        val modele = File(System.getProperty("nexus.modele") ?: "").also { assumeTrue(it.isFile && System.getProperty("nexus.moteur") != null) }
        val choisi = Modele.entries.first { it.fichier == modele.name }
        val dossier = java.nio.file.Files.createTempDirectory("memoire").toFile()
        try {
            val s = Memoire(dossier)
            s.nouvelle().let { s.noter(it, "Propose un menu simple pour samedi soir", "Entrée : salade de tomates. Plat : poulet rôti et haricots verts.") }
            MoteurLlama.ouvrir(modele, 4, econome = false).use { m ->
                val f = Fil(m, choisi.dialogue, { PocheViewModel.consigne() })
                fun dire(q: String): String {
                    s.reperer(q)
                    val trouve = s.chercher(q)
                    val r = if (trouve is Trouvaille.Reponse) trouve.texte.also { f.ajouter(Echange(q, it)) } else {
                        val aide = trouve as Trouvaille.Aide?
                        aide?.echange?.let(f::rappeler)
                        f.repondre(q, rappel = aide?.rappel) { true }.texte
                    }
                    println("${choisi.fichier} · $q → $r")
                    return r
                }
                dire("Je m'appelle Camille. Mon chat s'appelle Pixel. Je suis allergique aux noix.")
                assertEquals(3, s.faits().size)
                f.recommencer()
                assertEquals("Tu m'as dit : « Mon chat s'appelle Pixel ».", dire("Comment s'appelle mon chat ?"))
                assertTrue("Pixel" in dire("Écris une phrase gentille pour lui, avec son nom."))
                f.recommencer()
                assertTrue("Camille" in dire("Écris un court mail pour annuler un rendez-vous, signé de mon prénom."))
                f.recommencer()
                assertTrue(Regex("poulet|tomate").containsMatchIn(dire("Reprends le menu de la dernière fois et ajoute un dessert").lowercase()))
                f.reprendre(listOf(Echange("Quel animal est le plus rapide ?", "Le guépard, à plus de 100 km/h.")))
                f.preparer()
                assertTrue("guépard" in dire("Redonne-moi seulement son nom.").lowercase())
                f.recommencer()
                dire("Propose-moi un goûter rapide pour cet après-midi.")
            }
        } finally {
            dossier.deleteRecursively()
        }
    }

    /** Les consignes lues hier soir servent encore après une fermeture, dans les deux modes, et la réponse reste juste. */
    @Test fun `les consignes retenues`() {
        val modele = File(System.getProperty("nexus.modele") ?: "").also { assumeTrue(it.isFile && System.getProperty("nexus.moteur") != null) }
        val choisi = Modele.entries.first { it.fichier == modele.name }
        val dossier = java.nio.file.Files.createTempDirectory("consignes").toFile()
        try {
            for (econome in listOf(true, false)) {
                var pleine = 0
                for (fois in 1..2) MoteurLlama.ouvrir(modele, 4, econome = econome).use { m ->
                    val f = Fil(m, choisi.dialogue, { PocheViewModel.consigne() }, 60, dossier, "$econome")
                    val t = System.nanoTime()
                    f.preparer()
                    val ms = (System.nanoTime() - t) / 1_000_000
                    if (fois == 1) pleine = m.occupe else assertEquals("le modèle retrouve sa place", pleine, m.occupe)
                    val r = f.repondre("Quelle est la capitale de la France ?") { true }
                    println("${choisi.fichier}, économe $econome, ouverture $fois : consignes en $ms ms (${m.occupe} jetons, " +
                        "${dossier.listFiles()!!.sumOf { it.length() } / 1000} ko), ${r.chrono.jetonsLus} lus en ${r.chrono.lectureMs} ms : ${r.texte}")
                    assertTrue(r.texte, "Paris" in r.texte)
                    assertTrue("les consignes ne sont pas relues : ${r.chrono.jetonsLus}", r.chrono.jetonsLus < 40)
                    if (fois == 2) {
                        f.recommencer()
                        f.preparer()
                        assertEquals(pleine, m.occupe)
                        val s = f.repondre("Quelle est la capitale de l'Italie ?") { true }.texte
                        assertTrue(s, "Rome" in s)
                    }
                }
            }
        } finally {
            dossier.deleteRecursively()
        }
    }

    @Test fun discussion() {
        val modele = System.getProperty("nexus.modele")
        assumeTrue(modele != null && System.getProperty("nexus.moteur") != null)
        val choisi = Modele.entries.first { it.fichier == File(modele!!).name }
        MoteurLlama.ouvrir(File(modele!!), 4, contexte = 900).use { m ->
            println(m.description)
            val f = Fil(m, choisi.dialogue, { PocheViewModel.consigne() }, 250)
            fun dire(q: String) = f.repondre(q) { true }.also {
                println("> $q\n${it.texte}\n  [${it.fin}, ${it.chrono.jetonsLus} lus en ${it.chrono.lectureMs} ms, ${it.chrono.jetonsEcrits} écrits en ${it.chrono.ecritureMs} ms, mémoire ${m.occupe}]")
            }
            assertTrue(dire("Je m'appelle Camille et j'ai un chat nommé Pixel 🐈. Réponds en une phrase.").texte.isNotBlank())
            val r = dire("Comment s'appelle mon chat ?")
            assertTrue("se souvient : ${r.texte}", "Pixel" in r.texte)
            assertTrue("ne relit pas tout : ${r.chrono.jetonsLus}", r.chrono.jetonsLus < 40)
            assertEquals(Fin.ARRETEE, f.repondre("Écris un long poème sur la mer.") { it.length < 60 }.fin)
            // Assez d'échanges pour dépasser la mémoire : le fil doit repartir sans erreur.
            for (sujet in listOf("le pain", "la pluie", "les trains", "le café", "la lune", "le vélo")) dire("Explique en cinq phrases : $sujet.")
            assertTrue(m.occupe < m.contexte)
            val b = Mesure.lancer(m, choisi.dialogue, listOf(4, 2), { true }, { _, _ -> })!!
            println(Mesure.rapport(b, "ce PC", m.description, 0.0, null))
            f.relire()
            assertTrue(dire("Dis bonjour.").texte.isNotBlank())
        }
    }
}
