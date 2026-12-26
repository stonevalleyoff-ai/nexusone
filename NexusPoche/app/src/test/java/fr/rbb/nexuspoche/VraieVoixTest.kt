package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.voix.Ecoute
import fr.rbb.nexuspoche.voix.Kroko
import fr.rbb.nexuspoche.modele.FichierVoix
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import fr.rbb.nexuspoche.moteur.Fil
import fr.rbb.nexuspoche.moteur.MoteurLlama
import fr.rbb.nexuspoche.voix.Conversation
import fr.rbb.nexuspoche.voix.HautParleur
import fr.rbb.nexuspoche.voix.Oreille
import fr.rbb.nexuspoche.voix.Phrases
import fr.rbb.nexuspoche.voix.Piper
import fr.rbb.nexuspoche.voix.Presence
import fr.rbb.nexuspoche.voix.Silero
import fr.rbb.nexuspoche.voix.Source
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Avec la vraie voix et la vraie oreille, sur un PC. Ignoré si on ne donne pas leur dossier (voir README.md). */
class VraieVoixTest {
    private fun reservee() = File("/proc/self/status").readLines().first { it.startsWith("RssAnon") }.filter { it.isDigit() }.toLong() / 1024
    /** Le dossier de la voix. Ce qui y manque est téléchargé, comme dans l'appli. */
    private fun voix() = File(System.getProperty("nexus.voix") ?: "").also { d ->
        assumeTrue(d.isDirectory)
        for (f in FichierVoix.entries) if (!f.installe(d)) { Telechargement(d).lancer(f, { true }, {}, {}); println("reçu et vérifié : ${f.fichier}") }
    }

    private fun <T> chrono(quoi: String, f: () -> T): T { val t = System.nanoTime(); return f().also { println("$quoi : ${(System.nanoTime() - t) / 1_000_000} ms, ${reservee()} Mo réservés") } }

    /** De 22 050 à 16 000 échantillons par seconde. */
    private fun ramener(son: FloatArray, hz: Int) = FloatArray((son.size.toLong() * Kroko.HZ / hz).toInt()) {
        val x = it.toDouble() * hz / Kroko.HZ
        val i = x.toInt()
        val f = (x - i).toFloat()
        son[i] * (1 - f) + son[minOf(i + 1, son.size - 1)] * f
    }

    @Test fun `ce que dit la voix, l'oreille le comprend`() {
        val dossier = voix()
        println("départ : ${reservee()} Mo")
        val piper = chrono("Piper s'ouvre") { Piper(dossier) }
        val oreille = chrono("Kroko s'ouvre") { Kroko(dossier) }
        val presence = chrono("Silero s'ouvre") { Silero(dossier) }
        var faux = 0
        val phrases = listOf("Quelle est la capitale de l'Italie ?", "Écris un message pour prévenir mon chef que je serai en retard ce matin.",
            "Explique-moi simplement comment marche une pompe à chaleur.", "Merci, c'est tout.")
        for (p in phrases) {
            val son = chrono("Piper dit") { piper.dire(p) }
            oreille.recommencer()
            presence.recommencer()
            val e = Ecoute(oreille, presence)
            val micro = FloatArray(8_000) + ramener(son, piper.hz) + FloatArray(Kroko.HZ * 5)
            var blocs = 0
            val texte = chrono("Kroko écoute") {
                for (b in micro.asList().chunked(1_600)) { blocs++; if (e.entendre(b.toFloatArray()) != Ecoute.Suite.CONTINUE) break }
                e.finir()
            }
            println("  ${"%.1f".format(son.size.toDouble() / piper.hz)} s de voix, question finie après ${blocs / 10.0} s : « $texte »")
            faux += ecart(mots(p), mots(texte))
        }
        assertTrue("$faux mots faux sur ${phrases.sumOf { mots(it).size }}", faux <= 6)        // Piper varie un peu à chaque fois
        oreille.close()
        piper.close()
        println("après fermeture : ${reservee()} Mo")
    }

    /** De vraies voix : un dossier de .wav à 16 000 Hz et un fichier « textes.tsv » (nom, texte). */
    @Test fun `de vraies personnes sont comprises et jamais coupees`() {
        val dossier = voix()
        val sons = File(System.getProperty("nexus.sons") ?: "").also { assumeTrue(it.isDirectory) }
        val oreille = Kroko(dossier)
        val presence = Silero(dossier)
        var faux = 0; var total = 0; var coupees = 0; var calcul = 0L; var duree = 0.0
        val lignes = File(sons, "textes.tsv").readLines().map { it.split('\t') }
        for ((nom, attendu) in lignes) {
            val octets = java.nio.ByteBuffer.wrap(File(sons, nom).readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val voix = FloatArray((octets.limit() - 44) / 2) { octets.getShort(44 + 2 * it) / 32768f }
            oreille.recommencer(); presence.recommencer()
            val e = Ecoute(oreille, presence)
            val son = voix + FloatArray(Kroko.HZ * 3)
            val t = System.nanoTime()
            var i = 0
            while (i < son.size && e.entendre(son.copyOfRange(i, minOf(i + 1_600, son.size))) == Ecoute.Suite.CONTINUE) i += 1_600
            val texte = e.finir()
            calcul += System.nanoTime() - t
            duree += minOf(i, son.size) / 16_000.0
            // Coupée : il restait plus de 0,3 s de voix après la décision.
            presence.recommencer()
            val oubliee = (i until voix.size - Presence.FENETRE step Presence.FENETRE).count { presence.voix(voix.copyOfRange(it, it + Presence.FENETRE)) }
            if (oubliee * Presence.FENETRE > Kroko.HZ * 3 / 10) { coupees++; println("coupée : « $texte » au lieu de « $attendu »") }
            val a = mots(attendu); val b = mots(texte)
            faux += ecart(a, b); total += a.size
        }
        println("${lignes.size} phrases : ${100 * faux / total} % de mots faux, $coupees coupées, ${"%.3f".format(calcul / 1e9 / duree)} s de calcul par seconde")
        assertTrue(coupees == 0 && 100 * faux / total < 20)
    }

    private fun mots(t: String) = t.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun ecart(a: List<String>, b: List<String>): Int {
        var d = IntArray(b.size + 1) { it }
        for (i in a.indices) { val n = IntArray(b.size + 1); n[0] = i + 1; for (j in b.indices) n[j + 1] = minOf(d[j + 1] + 1, n[j] + 1, d[j] + if (a[i] == b[j]) 0 else 1); d = n }
        return d.last()
    }

    /** Toute la chaîne : une question dite, comprise, posée à l'IA, et la réponse dite. */
    @Test fun `une question parlee recoit une reponse parlee`() {
        val dossier = voix()
        val modele = File(System.getProperty("nexus.modele") ?: "").also { assumeTrue(it.isFile) }
        assumeTrue(System.getProperty("nexus.moteur") != null)
        val m = Modele.entries.first { it.fichier == modele.name }
        val piper = Piper(dossier)
        var question = ""
        val sortie = mutableListOf<FloatArray>()
        val c = Conversation({ Oreille(Kroko(dossier), Silero(dossier)) }, { piper }, {
            val son = FloatArray(8_000) + ramener(piper.dire(question), piper.hz) + FloatArray(Kroko.HZ * 3)
            var i = 0
            object : Source {
                override fun suivant() = son.copyOfRange(minOf(i, son.size - 1_600), minOf(i + 1_600, son.size)).also { i += 1_600 }
                override fun close() = Unit
            }
        }, { object : HautParleur {
            override fun jouer(son: FloatArray) { sortie += son }
            override fun attendreLaFin() = Unit
            override fun couper() = Unit
            override fun close() = Unit
        } })
        val fils = System.getProperty("nexus.fils")?.toInt() ?: 4
        MoteurLlama.ouvrir(modele, fils, econome = true).use { moteur ->
            val fil = Fil(moteur, m.dialogue, { PocheViewModel.consigne() })
            fil.preparer()
            for (q in listOf("Quelle est la capitale de l'Italie ?", "Explique-moi comment marche une pompe à chaleur.", "Et combien ça coûte ?")) {
                question = q
                sortie.clear()
                c.autoriser()
                val entendu = c.ecouter(false, {}, {})!!
                val t = System.nanoTime()
                var premier = 0L
                val b = c.parler { premier = (System.nanoTime() - t) / 1_000_000 }
                val phrases = Phrases()
                var dit = 0
                val r = fil.repondre(entendu) { texte -> phrases.ajouter(texte.substring(dit)).forEach(b::dire); dit = texte.length; true }
                phrases.finir().forEach(b::dire)
                assertTrue(c.finirDeDire() == null)
                println("« $entendu » → voix après $premier ms, tout écrit après ${r.chrono.lectureMs + r.chrono.ecritureMs} ms, ${"%.1f".format(sortie.sumOf { it.size } / 22_050.0)} s de voix, ${r.chrono.mots} mots\n    ${r.texte.replace("\n", " / ")}")
                assertTrue(sortie.isNotEmpty())
            }
        }
        c.fermer()
    }
}
