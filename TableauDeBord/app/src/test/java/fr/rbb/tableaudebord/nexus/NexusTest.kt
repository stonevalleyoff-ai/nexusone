package fr.rbb.tableaudebord.nexus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que l'appli lit de NEXUS : réponse réelle de GET /api/maison (NEXUS 0.30, faux Home Assistant des tests). */
class NexusTest {

    private val reponse = """
        {"branche": true, "nom": "Maison des tests",
         "appareils": [
          {"entite": "light.salon", "nom": "Lumière du salon", "type": "lumière", "domaine": "light", "etat": "on",
           "texte": "allumé", "actions": ["allumer", "eteindre"], "autorise": true, "interdit": false, "consigne": null},
          {"entite": "lock.entree", "nom": "Porte d'entrée", "type": "serrure", "domaine": "lock", "etat": "locked",
           "texte": "verrouillé", "actions": [], "autorise": false, "interdit": true, "consigne": null},
          {"entite": "climate.sejour", "nom": "Chauffage du séjour", "type": "chauffage", "domaine": "climate", "etat": "heat",
           "texte": "chauffe, 19.5 °C, consigne 20 °C", "actions": ["regler", "eteindre"], "autorise": false, "interdit": false,
           "consigne": 20},
          {"entite": "cover.volet_chambre", "nom": "Volet de la chambre", "type": "volet", "domaine": "cover", "etat": "open",
           "texte": "ouvert", "actions": ["ouvrir", "fermer"], "autorise": false, "interdit": false, "consigne": null, "nouveau": 1}],
         "resume": {"temperatures": ["Température chambre : 18.2 °C"], "allumes": ["Lumière du salon"], "ouverts": [],
                    "batteries": ["Pile détecteur de fumée : 9 %"], "injoignables": []},
         "propositions": [{"id": 3, "resume": "Éteindre « Lumière du salon »", "quand": "2026-12-08T22:41"}]}
    """.trimIndent()

    @Test
    fun laReponseDeNexusSeLit() {
        val etat = JsonNexus.decodeFromString(EtatMaison.serializer(), reponse)
        assertTrue(etat.branche)
        assertEquals(4, etat.appareils.size)
        val (salon, serrure, chauffage, volet) = etat.appareils
        assertTrue(salon.bascule && salon.allume)
        assertEquals("eteindre", Nexus.actionBascule(salon))
        assertTrue(serrure.interdit)
        assertNull(Nexus.actionBascule(serrure))            // une serrure ne se bascule jamais d'ici
        assertFalse(chauffage.bascule)
        assertEquals(20.0, chauffage.consigne!!, 0.0)
        assertEquals("fermer", Nexus.actionBascule(volet))
        assertEquals(listOf("Pile détecteur de fumée : 9 %"), etat.resume["batteries"])
        assertEquals(3, etat.propositions.single().id)
        // Un NEXUS pas encore branché à Home Assistant : la même forme, vide.
        val vide = JsonNexus.decodeFromString(EtatMaison.serializer(), """{"branche": false, "appareils": [], "resume": {}, "propositions": []}""")
        assertFalse(vide.branche)
    }

    @Test
    fun lAdresseDuPcEstNormalisee() {
        assertEquals("https://192.168.1.20:8765", Nexus.adresse("192.168.1.20"))
        assertEquals("https://192.168.1.20:9000", Nexus.adresse(" https://192.168.1.20:9000/ "))
        assertEquals("https://nexus.home.arpa:8765", Nexus.adresse("nexus.home.arpa"))
        assertEquals("https://[fd00::2]:8765", Nexus.adresse("[fd00::2]"))
        assertNull(Nexus.adresse("http://192.168.1.20"))           // jamais en clair
        assertNull(Nexus.adresse("192.168.1.20/api"))
        assertNull(Nexus.adresse("ma maison"))
        assertNull(Nexus.adresse(""))
    }

    @Test
    fun lEmpreinteSEcritCommeSurLePc() {
        // Même calcul que nexus/server.py fingerprint() : SHA-256 du certificat DER, en majuscules, séparé par « : ».
        assertEquals(
            "BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD",
            Nexus.empreinte("abc".toByteArray()),
        )
    }

    @Test
    fun laCleDAppareilVientDuCookie() {
        val cle = "Zk3_" + "a".repeat(40)
        assertEquals(cle, Nexus.cleDansCookie("nexus_appareil=$cle; Path=/; Max-Age=34560000; HttpOnly; SameSite=Strict; Secure"))
        assertNull(Nexus.cleDansCookie("autre=$cle; Path=/"))
        assertNull(Nexus.cleDansCookie("nexus_appareil=court"))
        assertNull(Nexus.cleDansCookie(null))
    }

    @Test
    fun unCertificatPemDevientDer() {
        val pem = "-----BEGIN CERTIFICATE-----\nAAEC\nAwQ=\n-----END CERTIFICATE-----\n"
        assertEquals(listOf<Byte>(0, 1, 2, 3, 4), Nexus.derDepuisPem(pem)!!.toList())
        assertNull(Nexus.derDepuisPem("pas un certificat"))
    }
}
