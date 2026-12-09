package fr.rbb.tableaudebord.courrier

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.PieceDemandee
import fr.rbb.tableaudebord.model.Rangement
import fr.rbb.tableaudebord.model.Synthese
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Properties
import javax.activation.DataHandler
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

class RelaisTest {

    private val adresse = "romain@laposte.net"
    private val mdp = "secret"
    private lateinit var serveur: GreenMail
    private lateinit var compte: CompteMail

    /** Drive simulé : id → (nom, contenu). */
    private class FauxDrive : StockageRelais {
        val fichiers = linkedMapOf<String, Pair<String, ByteArray>>()
        private var n = 0
        override suspend fun deposerJson(nom: String, contenu: String) = depot(nom, contenu.toByteArray())
        override suspend fun deposerFichier(nom: String, mime: String, octets: ByteArray) = depot(nom, octets)
        override suspend fun supprimer(id: String) {
            fichiers.remove(id)
        }
        override suspend fun lister(prefixe: String) = fichiers.filter { it.value.first.startsWith(prefixe) }.map { it.key to it.value.first }
        private fun depot(nom: String, o: ByteArray): String = "id${++n}".also { fichiers[it] = nom to o }
        fun lots(type: String) = fichiers.filter { it.value.first.contains("-$type-") }
            .mapValues { JsonTdb.decodeFromString(LotRelais.serializer(), String(it.value.second)) }
    }

    private class FausseMemoire : MemoireRelais {
        val m = mutableMapOf<String, String>()
        override fun lire(cle: String) = m[cle]
        override fun ecrire(cle: String, valeur: String?) {
            if (valeur == null) m.remove(cle) else m[cle] = valeur
        }
    }

    @Before
    fun demarrer() {
        serveur = GreenMail(ServerSetupTest.SMTP_IMAP)
        serveur.start()
        serveur.setUser(adresse, adresse, mdp)
        compte = CompteMail("laposte", adresse, "127.0.0.1", ServerSetupTest.IMAP.port, ssl = false)
    }

    @After
    fun arreter() = serveur.stop()

    private fun session() = Session.getInstance(Properties())

    private fun mail(objet: String, texte: String, html: Boolean = false, pdf: String? = null, de: String = "factures@edf.fr"): MimeMessage {
        val m = MimeMessage(session())
        m.setFrom(InternetAddress(de, "EDF"))
        m.setRecipient(Message.RecipientType.TO, InternetAddress(adresse))
        m.subject = objet
        val corps = MimeBodyPart().apply { if (html) setContent(texte, "text/html; charset=UTF-8") else setText(texte, "UTF-8") }
        if (pdf == null) {
            m.setContent(MimeMultipart(corps))
        } else {
            val piece = MimeBodyPart().apply {
                dataHandler = DataHandler(ByteArrayDataSource(("%PDF-1.4 " + "x".repeat(20_000)).toByteArray(), "application/pdf"))
                fileName = pdf
                disposition = MimeBodyPart.ATTACHMENT
            }
            m.setContent(MimeMultipart(corps, piece))
        }
        m.saveChanges()
        return m
    }

    /** Dépose directement un mail dans un dossier (comme un tri déjà fait). */
    private fun deposer(dossier: String, m: MimeMessage) {
        val store = session().getStore("imap")
        store.connect("127.0.0.1", ServerSetupTest.IMAP.port, adresse, mdp)
        val f = store.getFolder(dossier)
        if (!f.exists()) f.create(Folder.HOLDS_MESSAGES)
        f.open(Folder.READ_WRITE)
        f.appendMessages(arrayOf(m))
        f.close(false)
        store.close()
    }

    private fun compter(dossier: String, nonLus: Boolean = false): Int {
        val store = session().getStore("imap")
        store.connect("127.0.0.1", ServerSetupTest.IMAP.port, adresse, mdp)
        val f = store.getFolder(dossier)
        if (!f.exists()) return -1
        f.open(Folder.READ_ONLY)
        val n = if (nonLus) f.messages.count { !it.isSet(Flags.Flag.SEEN) } else f.messageCount
        f.close(false)
        store.close()
        return n
    }

    @Test
    fun rattrapageReleveConsignesEtRangement() = runBlocking {
        deposer("INBOX", mail("Facture octobre", "Votre facture de 54,20 €", pdf = "facture-octobre.pdf"))
        deposer("INBOX", mail("Promo", "<html><body><p>Profitez&nbsp;de <b>-20&nbsp;%</b></p><style>.x{}</style></body></html>", html = true, de = "promo@shop.fr"))
        deposer("Admin & Factures", mail("Attestation", "Attestation jointe", pdf = "attestation.pdf", de = "contact@gmf.fr"))
        deposer("Admin & Factures", mail("Échéancier", "Échéancier 2027"))
        deposer("Trash", mail("Vieux", "à ignorer"))

        val drive = FauxDrive()
        val memoire = FausseMemoire()
        val relais = Relais(compte, { mdp }, memoire)

        // Test de connexion.
        assertTrue(relais.tester(mdp), relais.tester(mdp).startsWith("Connexion réussie"))
        assertTrue(relais.tester("faux").contains("refusé"))

        // Cycle 1 : point de départ + rattrapage (index de tout sauf la corbeille).
        val c1 = relais.cycle(drive, null)
        val index = drive.lots("index").values.flatMap { it.mails }
        assertEquals(c1, 4, index.size)
        assertTrue(index.none { it.dossier.contains("Trash") })
        assertTrue(index.any { it.dossier == "Admin & Factures" && it.pieces.any { p -> p.nom == "attestation.pdf" } })
        assertNull(index.first().texte) // l'index ne contient pas le texte
        assertTrue(relais.rattrapageFini)
        assertTrue(drive.lots("mails").isEmpty())

        // Deux nouveaux mails arrivent.
        serveur.getManagers().userManager.getUser(adresse).deliver(mail("Avis d'échéance", "Payer avant le 15/12", pdf = "avis.pdf", de = "noreply@leocare.eu"))
        serveur.getManagers().userManager.getUser(adresse).deliver(mail("Newsletter", "<p>Bonjour&nbsp;Camille</p>", html = true, de = "news@site.fr"))

        val c2 = relais.cycle(drive, null)
        val lotsMails = drive.lots("mails")
        assertEquals(c2, 1, lotsMails.size)
        val (idLot, lot) = lotsMails.entries.first()
        assertEquals(2, lot.mails.size)
        val avis = lot.mails.first { it.objet == "Avis d'échéance" }
        assertEquals("noreply@leocare.eu", avis.de)
        assertTrue(avis.texte!!.contains("Payer avant le 15/12"))
        val pj = avis.pieces.single()
        assertNotNull(pj.driveId)
        assertTrue(drive.fichiers.getValue(pj.driveId!!).first.contains("avis.pdf"))
        assertEquals("Bonjour Camille", lot.mails.first { it.objet == "Newsletter" }.texte!!.trim())

        // Cycle 3 sans rien de neuf : pas de nouveau lot.
        relais.cycle(drive, null)
        assertEquals(1, drive.lots("mails").size)

        // Consignes de Claude : lot traité, pièce demandée (rattrapage), rangements.
        val attestation = index.first { it.objet == "Attestation" }
        val newsletter = lot.mails.first { it.objet == "Newsletter" }
        val synthese = Synthese(
            boite = "laposte",
            relaisTraites = listOf(idLot),
            piecesDemandees = listOf(PieceDemandee(attestation.dossier, attestation.uid, attestation.pieces.single().partie)),
            rangements = listOf(Rangement("INBOX", newsletter.uid, "Promos & Newsletters")),
        )
        relais.cycle(drive, synthese)
        assertFalse(drive.fichiers.containsKey(idLot))
        assertFalse(drive.fichiers.containsKey(pj.driveId))
        val pieces = drive.lots("pieces").values.single().mails.single()
        assertEquals("Attestation", pieces.objet)
        assertTrue(drive.fichiers.getValue(pieces.pieces.single().driveId!!).second.size > 20_000)
        assertEquals(1, compter("Promos & Newsletters"))
        assertEquals(3, compter("INBOX")) // 2 anciens + l'avis ; la newsletter est rangée

        // Les mêmes consignes ne sont pas rejouées.
        relais.cycle(drive, synthese)
        assertEquals(1, drive.lots("pieces").size)

        // Une pièce orpheline (envoi coupé avant son lot) est supprimée au passage suivant.
        val orpheline = drive.deposerFichier("laposte-pj-999-orpheline.pdf", "application/pdf", ByteArray(10))
        relais.cycle(drive, synthese)
        assertFalse(drive.fichiers.containsKey(orpheline))
        assertTrue(drive.fichiers.getValue(pieces.pieces.single().driveId!!).second.size > 20_000) // pièce d'un lot connu gardée

        // Rien n'a été marqué comme lu.
        assertEquals(3, compter("INBOX", nonLus = true))
        assertEquals(2, compter("Admin & Factures", nonLus = true))
    }

    /** L'index ne doit télécharger ni le texte ni les pièces jointes : seulement enveloppe et structure. */
    @Test
    fun indexSansTelechargerLesContenus() {
        repeat(3) { deposer("INBOX", mail("Facture $it", "Texte $it", pdf = "facture-$it.pdf")) }
        val journal = java.io.ByteArrayOutputStream()
        Imap(compte, mdp, java.io.PrintStream(journal, true)).use { imap ->
            journal.reset()
            val index = imap.indexer("INBOX", 0, imap.etat("INBOX").second, 500)
            assertEquals(3, index.size)
            assertTrue(index.all { it.pieces.single().nom!!.startsWith("facture-") })
        }
        val commandes = journal.toString().lines().filter { Regex("^A\\d+ ").containsMatchIn(it) }
        assertTrue(commandes.joinToString("\n"), commandes.none { it.contains("BODY[") || it.contains("BODY.PEEK[") || it.contains("RFC822") && !it.contains("RFC822.SIZE") })
        assertTrue(commandes.joinToString("\n"), commandes.count { it.contains("FETCH") } <= 2)
    }

    /** Apple Mail : alternative[texte brut, mixed[HTML, PDF]] ; et texte brut vide → on prend le HTML. */
    @Test
    fun structuresDeMailParticulieres() {
        val apple = MimeMessage(session()).apply {
            setFrom(InternetAddress("factures@edf.fr", "EDF"))
            subject = "Facture Apple Mail"
            val html = MimeBodyPart().apply { setContent("<p>Votre facture</p>", "text/html; charset=UTF-8") }
            val pdf = MimeBodyPart().apply {
                dataHandler = DataHandler(ByteArrayDataSource(("%PDF-1.4 " + "x".repeat(20_000)).toByteArray(), "application/pdf"))
                fileName = "facture.pdf"
                disposition = MimeBodyPart.ATTACHMENT
            }
            val riche = MimeBodyPart().apply { setContent(MimeMultipart("mixed", html, pdf)) }
            val brut = MimeBodyPart().apply { setText("Votre facture", "UTF-8") }
            setContent(MimeMultipart("alternative", brut, riche))
            saveChanges()
        }
        val videPuisHtml = MimeMessage(session()).apply {
            setFrom(InternetAddress("info@banque.fr"))
            subject = "Texte vide"
            val brut = MimeBodyPart().apply { setText("", "UTF-8") }
            val html = MimeBodyPart().apply { setContent("<p>Nouveau relevé disponible</p>", "text/html; charset=UTF-8") }
            setContent(MimeMultipart("alternative", brut, html))
            saveChanges()
        }
        deposer("INBOX", apple)
        deposer("INBOX", videPuisHtml)
        Imap(compte, mdp).use { imap ->
            val lus = imap.lireNouveaux("INBOX", 0, 10) { it.aEnvoyer() }
            assertEquals(2, lus.size)
            val (mailApple, contenus) = lus[0]
            assertEquals("facture.pdf", mailApple.pieces.single().nom)
            assertTrue(contenus.isNotEmpty())
            assertTrue(mailApple.texte, mailApple.texte.contains("Votre facture"))
            assertTrue(lus[1].first.texte, lus[1].first.texte.contains("Nouveau relevé disponible"))
        }
    }

    @Test
    fun htmlEnTexte() {
        assertEquals("Bonjour Camille\nFacture : 54,20 €", Imap.htmlEnTexte("<html><head><style>p{}</style></head><body><p>Bonjour&nbsp;Camille</p><div>Facture : 54,20&nbsp;&euro;</div></body></html>"))
    }

    @Test
    fun dossiersExclus() {
        assertTrue(Imap.exclu("INBOX/QUARANTAINE"))
        assertTrue(Imap.exclu("Trash"))
        assertTrue(Imap.exclu("Éléments supprimés"))
        assertFalse(Imap.exclu("INBOX/Admin & Factures"))
        assertFalse(Imap.exclu("INBOX"))
    }
}
