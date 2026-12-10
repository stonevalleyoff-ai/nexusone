package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.EnvoiMail
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.PieceEnvoi
import fr.rbb.tableaudebord.model.Synthese
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

class EnvoisTest {

    private val mail = EnvoiMail(
        id = "cl-e-1", boite = "laposte", a = listOf("Garage Martin <contact@garage-martin.fr>"), cc = listOf("moi@example.org"),
        objet = "Devis pour les plaquettes — réponse", corps = "Bonjour,\nJe vous confirme le rendez-vous de jeudi.\nCordialement",
    )

    @Test
    fun formatEcritParClaude() {
        val s = JsonTdb.decodeFromString(
            Synthese.serializer(),
            """{"genere_le":"2026-12-09T10:00:00+01:00","envois":[
                {"id":"cl-e-20261209-100000","boite":"gmail","a":["a@example.org"],"objet":"Attestation","corps":"Voici l'attestation.",
                 "pieces_jointes":[{"drive_id":"1AbC","titre":"Attestation.pdf","mime":"application/pdf"}],
                 "raison":"Demandée par la mutuelle","statut":"a_confirmer","en_reponse_a":"18c0ffee"},
                {"id":"cl-e-2","boite":"laposte","a":["b@example.org"],"objet":"Déjà parti","corps":"x","statut":"envoye"},
                {"id":"cl-e-3","boite":"laposte","a":["c@example.org"],"objet":"Coché","corps":"x"}]}""",
        )
        val c = Contenus.extraire(listOf("claude" to s), setOf("cl-e-3"), LocalDate.of(2026, 12, 9), ZoneId.of("Europe/Paris"))
        assertEquals(listOf("cl-e-20261209-100000"), c.envois.map { it.id })
        assertEquals("Attestation.pdf", c.envois.single().piecesJointes.single().titre)
    }

    @Test
    fun laVersionLaPlusRecenteGagne() {
        val avant = JsonTdb.decodeFromString(Synthese.serializer(),
            """{"genere_le":"2026-12-09T10:00:00+01:00","envois":[{"id":"e","a":["a@example.org"],"objet":"O","corps":"c"}]}""")
        val confirme = JsonTdb.decodeFromString(Synthese.serializer(),
            """{"genere_le":"2026-12-09T10:05:00+01:00","envois":[{"id":"e","a":["a@example.org"],"objet":"O","corps":"c","statut":"confirme","confirme_le":"2026-12-09T10:05:00+01:00"}]}""")
        val envoye = JsonTdb.decodeFromString(Synthese.serializer(),
            """{"genere_le":"2026-12-09T10:06:00+01:00","envois":[{"id":"e","a":["a@example.org"],"objet":"O","corps":"c","statut":"envoye"}]}""")
        val z = ZoneId.of("Europe/Paris")
        assertEquals("confirme", Contenus.extraire(listOf("claude" to avant, "gmail" to confirme), emptySet(), LocalDate.of(2026, 12, 9), z).envois.single().statut)
        assertTrue(Contenus.extraire(listOf("claude" to avant, "x" to confirme, "y" to envoye), emptySet(), LocalDate.of(2026, 12, 9), z).envois.isEmpty())
    }

    @Test
    fun verifications() {
        assertNull(VerifEnvoi.probleme(mail))
        assertEquals("Aucun destinataire", VerifEnvoi.probleme(mail.copy(a = emptyList(), cc = emptyList())))
        assertTrue(VerifEnvoi.probleme(mail.copy(a = listOf("pas une adresse")))!!.startsWith("Adresse invalide"))
        assertTrue(VerifEnvoi.probleme(mail.copy(a = listOf("x@localhost")))!!.startsWith("Adresse invalide"))
        assertEquals("Objet vide", VerifEnvoi.probleme(mail.copy(objet = " ")))
        assertEquals("Boîte inconnue : outlook", VerifEnvoi.probleme(mail.copy(boite = "outlook")))
        assertEquals("Mail déjà envoyé", VerifEnvoi.probleme(mail.copy(statut = "envoye")))
        assertTrue(VerifEnvoi.probleme(mail.copy(piecesJointes = (1..11).map { PieceEnvoi("$it", "$it.pdf") }))!!.contains("pièces jointes"))
    }

    @Test
    fun confirmationDeViveVoix() {
        val maintenant = OffsetDateTime.parse("2026-12-09T12:00:00+01:00")
        fun confirme(le: String?) = mail.copy(statut = "confirme", confirmeLe = le)
        assertTrue(VerifEnvoi.confirmationValable(confirme("2026-12-09T11:30:00+01:00"), maintenant))
        assertFalse("trop vieille", VerifEnvoi.confirmationValable(confirme("2026-12-06T11:30:00+01:00"), maintenant))
        assertFalse("dans le futur", VerifEnvoi.confirmationValable(confirme("2026-12-10T11:30:00+01:00"), maintenant))
        assertFalse("sans date", VerifEnvoi.confirmationValable(confirme(null), maintenant))
        assertFalse("pas confirmé", VerifEnvoi.confirmationValable(mail.copy(confirmeLe = "2026-12-09T11:30:00+01:00"), maintenant))
    }

    @Test
    fun mimeComposeAvecPieceJointeEtAccents() {
        val m = VerifEnvoi.composer(
            mail.copy(enReponseA = "<abc@laposte.net>"),
            "moi@laposte.net",
            listOf(Triple("Facture d'été.pdf", "application/pdf", byteArrayOf(37, 80, 68, 70))),
        )
        val relu = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(VerifEnvoi.octets(m)))
        assertEquals("Devis pour les plaquettes — réponse", relu.subject)
        assertEquals("moi@laposte.net", relu.from.single().toString())
        assertEquals(2, relu.allRecipients.size)
        assertEquals("<abc@laposte.net>", relu.getHeader("In-Reply-To").single())
        val parts = relu.content as MimeMultipart
        assertEquals(2, parts.count)
        assertTrue((parts.getBodyPart(0).content as String).contains("rendez-vous de jeudi"))
        assertEquals("Facture d'été.pdf", javax.mail.internet.MimeUtility.decodeText(parts.getBodyPart(1).fileName))
    }

    @Test
    fun mimeGmailSansExpediteurNiPiece() {
        val m = VerifEnvoi.composer(mail.copy(boite = "gmail", cc = emptyList()), null, emptyList())
        val relu = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(VerifEnvoi.octets(m)))
        assertNull(relu.from)
        assertTrue((relu.content as String).startsWith("Bonjour"))
        assertNull(relu.getHeader("In-Reply-To"))
    }

    @Test
    fun maModificationLEmporteSaufSiClaudeReecritApres() {
        val claude = mail.copy(majLe = "2026-12-10T18:00:00+01:00")
        val moi = ModifsEnvoi.preparer(claude.copy(corps = "Nouveau texte", statut = "confirme", confirmeLe = "2026-12-10T18:01:00+01:00"), OffsetDateTime.parse("2026-12-10T18:10:00+01:00"))
        assertEquals("a_confirmer", moi.statut)
        assertNull(moi.confirmeLe)
        assertEquals("Nouveau texte", ModifsEnvoi.fusionner(listOf(claude), mapOf(claude.id to moi)).single().corps)
        // Claude a repris le mail après ta modification : sa version l'emporte.
        val reprise = claude.copy(corps = "Reprise par Claude", majLe = "2026-12-10T18:20:00+01:00")
        assertEquals("Reprise par Claude", ModifsEnvoi.fusionner(listOf(reprise), mapOf(claude.id to moi)).single().corps)
        // Mail déjà annulé : rien à faire de la modification.
        assertEquals("annule", ModifsEnvoi.fusionner(listOf(claude.copy(statut = "annule")), mapOf(claude.id to moi)).single().statut)
    }

    @Test
    fun listeDAdresses() {
        assertEquals(listOf("a@b.fr", "c@d.fr", "e@f.fr"), ModifsEnvoi.liste(" a@b.fr, c@d.fr ;e@f.fr\n"))
    }

    @Test
    fun mimePlusieursPiecesAvecApostrophesEtErreurLisible() {
        val m = VerifEnvoi.composer(
            mail.copy(corps = "Bonjour,\nRemboursement de ma part sociale (20 €).\nCordialement"),
            "moi@laposte.net",
            listOf(
                Triple("Carte d'identité.pdf", "application/pdf", byteArrayOf(37, 80, 68, 70)),
                Triple("Justificatif de domicile - attestation.pdf", "application/pdf", ByteArray(3000) { it.toByte() }),
            ),
        )
        val relu = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(VerifEnvoi.octets(m)))
        val parts = relu.content as MimeMultipart
        assertEquals(3, parts.count)
        assertEquals("attachment", parts.getBodyPart(1).disposition)
        assertTrue((parts.getBodyPart(0).content as String).contains("20 €"))
        assertEquals(3000, (parts.getBodyPart(2).inputStream.readBytes()).size)
        assertTrue(VerifEnvoi.decrire(NullPointerException()).startsWith("NullPointerException ("))
        assertEquals("IOException : disque plein", VerifEnvoi.decrire(RuntimeException(null as String?, java.io.IOException("disque plein"))))
    }
}
