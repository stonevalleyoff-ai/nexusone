package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.JsonTdb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReglagesDriveTest {

    private val actuel = Reglages(
        programmes = Planning.parDefaut(),
        skills = SkillsParDefaut.liste(),
        cartes = ReglagesCartes(),
        reveil = ReveilDrive(actif = true, heure = "07:00"),
        meteo = VilleDrive("Annecy", 45.9, 6.12),
        notifications = NotifsDrive(),
        misesAJour = MajDrive(true),
        tarifs = Tarifs(),
    )

    private fun demande(json: String) = JsonTdb.decodeFromString(DemandeReglages.serializer(), json)

    @Test
    fun demandeTelleQueClaudeLEcrit() {
        val d = demande(
            """{"id":"reg-1","raison":"Réveil à 7 h 30 en semaine","reglages":{
                "reveil":{"actif":true,"heure":"7:30","jours":[5,1,2,3,4],"parler_seul":true,"vitesse":1.0,"repetition_minutes":10,
                          "sections":["meteo","AGENDA"]},
                "un_reglage_inconnu":true}}""",
        )
        val v = ValidationReglages.valider(d.reglages, actuel)
        assertEquals("applique", v.resultat)
        assertEquals("07:30", v.aAppliquer.reveil!!.heure)
        assertEquals(listOf(1, 2, 3, 4, 5), v.aAppliquer.reveil!!.jours)
        assertEquals(listOf("METEO", "AGENDA"), v.aAppliquer.reveil!!.sections)
        assertEquals(listOf("Réveil : 07:30, en semaine"), v.changements)
        // Les sections absentes ne sont pas touchées.
        assertNull(v.aAppliquer.programmes)
        assertNull(v.aAppliquer.notifications)
    }

    @Test
    fun rienNeChangeRienNEstEcrit() {
        val v = ValidationReglages.valider(actuel, actuel)
        assertTrue(v.changements.isEmpty())
        assertTrue(v.refus.isEmpty())
        assertEquals(Reglages(), v.aAppliquer)
    }

    @Test
    fun programmesValidesUnParUn() {
        val ps = listOf(
            Programme("tri", "tri", "Tri boîte mail", jours = listOf(1, 2, 3, 4, 5), heures = listOf("12:00")),
            Programme("x", "inconnu", "Bizarre"),
            Programme("p", "perso", "Sans consigne"),
            Programme("h", "suivi", "Mauvaise heure", heures = listOf("25:00")),
            Programme("", "perso", "Veille prix", heures = listOf("8:00"), consigne = "Surveille le prix du fioul"),
        )
        val v = ValidationReglages.valider(Reglages(programmes = ps), actuel)
        assertEquals("partiel", v.resultat)
        assertEquals(listOf("tri", "Veille prix"), v.aAppliquer.programmes!!.map { if (it.id == "tri") it.id else it.nom })
        assertTrue(v.aAppliquer.programmes!![1].id.isNotEmpty())
        assertEquals(3, v.refus.size)
        assertTrue(v.changements.single().startsWith("Tâches planifiées : "))
    }

    @Test
    fun aucunProgrammeValableNeVidePasLaListe() {
        val v = ValidationReglages.valider(Reglages(programmes = listOf(Programme("x", "inconnu", "Bizarre"))), actuel)
        assertEquals("refuse", v.resultat)
        assertNull(v.aAppliquer.programmes)
    }

    @Test
    fun lesSkillsDeBaseSeCoupentMaisRestent() {
        val seulement = listOf(SkillsParDefaut.liste().first { it.id == "note" }.copy(actif = false))
        val v = ValidationReglages.valider(Reglages(skills = seulement), actuel)
        val ids = v.aAppliquer.skills!!.map { it.id }.toSet()
        assertEquals(setOf("rappel", "note", "listes"), ids)
        assertFalse(v.aAppliquer.skills!!.first { it.id == "note" }.actif)
        assertTrue(v.refus.single().contains("ne se suppriment pas"))
    }

    @Test
    fun refusClairs() {
        val v = ValidationReglages.valider(
            Reglages(
                notifications = NotifsDrive(tempo = "parfois"),
                reveil = ReveilDrive(heure = "midi"),
                meteo = VilleDrive("Nulle part", lat = 120.0, lon = 3.0),
                tarifs = Tarifs(rougeHp = 12.0),
            ),
            actuel,
        )
        assertEquals("refuse", v.resultat)
        assertEquals(4, v.refus.size)
        assertEquals(Reglages(), v.aAppliquer)
    }

    @Test
    fun meteoParNomEtCartes() {
        val v = ValidationReglages.valider(Reglages(meteo = VilleDrive(" Lyon "), cartes = ReglagesCartes(max = 40, sujets = "  ")), actuel)
        assertEquals("Lyon", v.aAppliquer.meteo!!.nom)
        assertNull(v.aAppliquer.meteo!!.lat)
        assertEquals(12, v.aAppliquer.cartes!!.max)
        assertEquals(ReglagesCartes().sujets, v.aAppliquer.cartes!!.sujets)
    }

    @Test
    fun fichierPublieSansSecret() {
        val json = JsonTdb.encodeToString(FichierReglages.serializer(), FichierReglages(appli = "romain", versionAppli = 52, reglages = actuel))
        for (champ in listOf("\"programmes\"", "\"skills\"", "\"reveil\"", "\"notifications\"", "\"mises_a_jour\"", "\"tarifs\"", "\"sur_le_telephone_seulement\"")) {
            assertTrue(champ, champ in json)
        }
        for (secret in listOf("mdp", "jeton\"", "token", "password", "cle_appareil")) assertFalse(secret, secret in json)
        // Ce que l'appli publie, Claude peut le renvoyer tel quel : aucune différence, rien d'appliqué.
        val relu = JsonTdb.decodeFromString(FichierReglages.serializer(), json)
        assertTrue(ValidationReglages.valider(relu.reglages, actuel).changements.isEmpty())
    }

    @Test
    fun joursLisibles() {
        assertEquals("tous les jours", ValidationReglages.jours((1..7).toList()))
        assertEquals("le week-end", ValidationReglages.jours(listOf(7, 6)))
        assertEquals("lun mer", ValidationReglages.jours(listOf(3, 1)))
    }
}
