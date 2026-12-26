package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.modele.Annule
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Refuse
import fr.rbb.nexuspoche.modele.Telechargement
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

class TelechargementTest {
    @get:Rule val tmp = TemporaryFolder()
    private val contenu = ByteArray(700_000) { (it * 31 + it / 251).toByte() }
    private val bonne = MessageDigest.getInstance("SHA-256").digest(contenu).joinToString("") { "%02x".format(it) }
    private val m = Modele.LEGER

    /** Un petit serveur : renvoie d'abord ailleurs (comme Hugging Face), puis sert le fichier, en coupant au besoin. */
    private lateinit var serveur: ServerSocket
    private val demandes = mutableListOf<String>()
    @Volatile private var couperApres = Int.MAX_VALUE
    @Volatile private var coupures = 0
    @Volatile private var reprise = true
    @Volatile private var servi = contenu

    @Before fun ouvrir() {
        serveur = ServerSocket(0)
        thread(isDaemon = true) {
            while (true) {
                val s = try { serveur.accept() } catch (e: IOException) { break }
                s.use {
                    val lignes = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile { l -> l.isNotEmpty() }.toList()
                    val o = it.getOutputStream()
                    if (lignes[0].startsWith("GET /depart")) {
                        o.write("HTTP/1.1 302 Found\r\nLocation: /fichier\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    } else {
                        val debut = lignes.firstOrNull { l -> l.startsWith("Range:") }?.substringAfter("bytes=")?.substringBefore("-")?.toInt() ?: 0
                        synchronized(demandes) { demandes += "$debut" }
                        val d = if (reprise) debut else 0
                        val code = if (d > 0) "206 Partial Content" else "200 OK"
                        o.write("HTTP/1.1 $code\r\nContent-Length: ${servi.size - d}\r\nConnection: close\r\n\r\n".toByteArray())
                        val fin = if (coupures > 0) { coupures--; minOf(servi.size, d + couperApres) } else servi.size
                        runCatching { o.write(servi, d, fin - d); o.flush() }
                    }
                }
            }
        }
    }

    @After fun fermer() = serveur.close()

    private fun t(place: Long = Long.MAX_VALUE) =
        Telechargement(tmp.root, { place }, {}, { "http://127.0.0.1:${serveur.localPort}/depart" })

    private fun Telechargement.va(continuer: () -> Boolean = { true }) =
        lancer(m, contenu.size.toLong(), bonne, continuer, {}, {})

    @Test fun `fichier complet, verifie puis renomme`() {
        t().va()
        assertArrayEquals(contenu, m.dans(tmp.root).readBytes())
        assertFalse(t().provisoire(m).exists())
    }

    @Test fun `apres une coupure, reprend ou il en etait`() {
        couperApres = 300_000; coupures = 1
        t().va()
        assertArrayEquals(contenu, m.dans(tmp.root).readBytes())
        assertEquals(listOf("0", "300000"), demandes)
    }

    @Test fun `serveur sans reprise, repart du debut sans melanger`() {
        couperApres = 300_000; coupures = 1; reprise = false
        t().va()
        assertArrayEquals(contenu, m.dans(tmp.root).readBytes())
    }

    @Test fun `mis en pause, garde ce qui est deja la`() {
        var appels = 0
        assertThrows(Annule::class.java) { t().va { ++appels < 4 } }
        val garde = t().provisoire(m).length()
        assertTrue("$garde", garde > 0 && garde < contenu.size)
        t().va()
        assertArrayEquals(contenu, m.dans(tmp.root).readBytes())
    }

    @Test fun `un fichier different est refuse et supprime`() {
        servi = contenu.copyOf().also { it[1234]++ }
        assertThrows(Refuse::class.java) { t().va() }
        assertFalse(m.dans(tmp.root).exists() || t().provisoire(m).exists())
    }

    @Test fun `pas assez de place, rien n'est telecharge`() {
        val e = assertThrows(Refuse::class.java) { t(place = 1_000_000).va() }
        assertTrue(e.message!!, "place" in e.message!!)
        assertTrue(demandes.isEmpty())
    }

    @Test fun `reseau absent, s'arrete en gardant le debut`() {
        couperApres = 0; coupures = Int.MAX_VALUE
        t().provisoire(m).writeBytes(contenu.copyOf(1000))
        val e = assertThrows(IOException::class.java) { t().va() }
        assertTrue(e.message!!, "Reprendre" in e.message!!)
        assertEquals(1000, t().provisoire(m).length())
    }
}
