package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.meteo.OpenMeteo
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Synthese
import fr.rbb.tableaudebord.tempo.Couleur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AnalyseConsoTest {

    private val debut = LocalDate.of(2026, 1, 5)

    /** Un jour Tempo complet avec un profil horaire donné (Wh par heure d'horloge). */
    private fun jour(d: LocalDate, heures: List<Double>, pointe: Double? = null): JourConso {
        val hc = listOf(22, 23, 0, 1, 2, 3, 4, 5).sumOf { heures[it] }
        return JourConso(d.toString(), heures.sum() - hc, hc, heures = heures, pointeW = pointe ?: heures.max())
    }

    /**
     * Foyer simulé : talon de 300 W, ballon d'eau chaude 2 kWh la nuit, chauffage de 2 kWh par degré-jour
     * réparti sur la journée ; températures de -2 à 20 °C.
     */
    private fun foyerSimule(nb: Int = 60): Pair<List<JourConso>, Map<String, Double>> {
        val temps = mutableMapOf<String, Double>()
        val jours = (0 until nb).map { i ->
            val d = debut.plusDays(i.toLong())
            val t = -2.0 + (i * 7 % 23)
            temps[d.toString()] = t
            val chauffageWh = AnalyseEnergie.dju(t) * 2000
            val h = (0 until 24).map { hh ->
                300.0 + (if (hh in 1..4) 500.0 else 0.0) + (if (hh in 7..22) 400.0 else 0.0) + chauffageWh / 24
            }
            jour(d, h)
        }
        return jours to temps
    }

    @Test
    fun importGardeLeDetailHoraireEtLaPointe() {
        val mesures = (0 until 48).map { i ->
            Mesure(LocalDate.of(2026, 2, 1).atTime(6, 0).plusMinutes(30L * i), 30, if (i == 25) 1500.0 else 250.0)
        }
        val j = Linky.parJourTempo(mesures).single()
        assertEquals(24, j.heures!!.size)
        // i = 25 : 18h30-19h ; heure d'horloge 18 = 250 + 1500.
        assertEquals(1750.0, j.heures!![18], 0.01)
        assertEquals(500.0, j.heures!![3], 0.01)
        assertEquals(3000.0, j.pointeW!!, 0.01)
        assertEquals(j.hpWh + j.hcWh, j.heures!!.sum(), 0.01)
    }

    @Test
    fun importJournalierSansDetail() {
        val j = Linky.parJourTempo(listOf(Mesure(LocalDate.of(2026, 2, 1).atStartOfDay(), 24 * 60, 12000.0))).single()
        assertNull(j.heures)
        assertNull(j.pointeW)
    }

    @Test
    fun deuxMorceauxDuMemeJourSAdditionnentHeureParHeure() {
        val matin = (0 until 12).map { Mesure(LocalDate.of(2026, 2, 1).atTime(6, 0).plusHours(it.toLong()), 60, 100.0) }
        val soir = (12 until 24).map { Mesure(LocalDate.of(2026, 2, 1).atTime(6, 0).plusHours(it.toLong()), 60, 200.0) }
        val f = Linky.fusionner(Linky.parJourTempo(matin).single(), Linky.parJourTempo(soir).single())
        assertEquals(24 * 60, f.minutes)
        assertEquals(100.0, f.heures!![6], 0.01)
        assertEquals(200.0, f.heures!![2], 0.01)
        assertEquals(200.0, f.pointeW!!, 0.01)
    }

    @Test
    fun talonEtChauffageRetrouves() {
        val (jours, temps) = foyerSimule()
        assertEquals(300.0, AnalyseEnergie.talon(jours, temps)!!, 0.5)
        // Sans météo, la médiane des minima garde un peu de chauffage.
        assertTrue(AnalyseEnergie.talon(jours)!! > 300.0)
        val th = AnalyseEnergie.thermo(jours, temps)!!
        assertEquals(2.0, th.kwhParDju, 0.01)
        assertEquals(0.3 * 24 + 2.0 + 6.4, th.baseKwhJour, 0.05)
        assertTrue(th.r2 > 0.99)
        assertTrue(AnalyseEnergie.chauffageVisible(th))
    }

    @Test
    fun pasDeMeteoPasDeConclusionSurLeChauffage() {
        val (jours, _) = foyerSimule()
        assertNull(AnalyseEnergie.thermo(jours, emptyMap()))
        val a = AnalyseEnergie.analyser(jours, emptyMap(), Tarifs(), emptyMap(), Foyer(), null)!!
        assertNull(a.repartition)
        assertNull(a.comparaison)
        // Avec un chauffage au gaz déclaré, toute la conso est hors chauffage.
        val gaz = AnalyseEnergie.analyser(jours, emptyMap(), Tarifs(), emptyMap(), Foyer(personnes = 2, chauffage = "gaz"), null)!!
        assertEquals(0.0, gaz.repartition!!.chauffage, 0.0)
    }

    @Test
    fun analyseCompleteRepartitionComparaisonConseils() {
        val (jours, temps) = foyerSimule()
        val couleurs = jours.associate { it.jour to Couleur.BLEU }
        val t = Tarifs()
        val foyer = Foyer(surface = 80, personnes = 2, logement = "maison", chauffage = "electrique", eauChaude = "electrique", puissanceKva = 12)
        val bilan = bilanEnergie(jours, couleurs, t)
        val a = AnalyseEnergie.analyser(jours, couleurs, t, temps, foyer, bilan, aujourdhui = debut.plusDays(70))!!
        val r = a.repartition!!
        assertEquals(2.0 * AnalyseEnergie.DJU_ANNEE_TYPE, r.chauffage, 50.0)
        assertEquals(300 * 8.76, r.talon, 1.0)
        // Eau chaude : 4 heures de 500 Wh la nuit = 2 kWh/jour, mesurés sur les nuits sans chauffage ; l'usage
        // de 22h à 23h (0,4 kWh, en heures creuses) y est compté aussi : c'est la limite de la méthode.
        assertEquals(2.4 * 365, r.eauChaude, 5.0)
        assertEquals(6.0 * 365, r.autres, 30.0)
        assertNotNull(a.profilSemaine)
        assertEquals(60, a.joursMeteo)
        val c = a.comparaison!!
        assertEquals(1200.0 + 1100 + 1600 + 80 * 80, c.reference, 0.1)
        val ids = a.conseils.map { it.id }
        assertTrue("talon" in ids)
        assertTrue("chauffage" in ids)
        assertTrue("eau_chaude" in ids)
        // Pointe 2,4 kW × 1,5 → 6 kVA suffiraient au lieu de 12.
        assertTrue("puissance" in ids)
        // Triés du plus rentable au moins rentable.
        val gains = a.conseils.map { it.gainEurAn ?: 0.0 }
        assertEquals(gains.sortedDescending(), gains)
    }

    @Test
    fun conseilJoursRouges() {
        val (jours, temps) = foyerSimule()
        val couleurs = jours.mapIndexed { i, j -> j.jour to if (i % 10 == 0) Couleur.ROUGE else Couleur.BLEU }.toMap()
        val bilan = bilanEnergie(jours, couleurs, Tarifs())
        val a = AnalyseEnergie.analyser(jours, couleurs, Tarifs(), temps, Foyer(), bilan)!!
        val rouge = a.conseils.first { it.id == "rouge" }
        assertEquals("tempo", rouge.categorie)
        assertTrue(rouge.gainEurAn!! > 10)
    }

    @Test
    fun tendanceCorrigeeDeLaMeteo() {
        // Deux mois au même froid moyen, puis un appareil en plus de 1,5 kWh/jour le second mois.
        val (jours, temps) = foyerSimule(60)
        val plus = jours.mapIndexed { i, j -> if (i >= 30) j.copy(hpWh = j.hpWh + 1500, heures = j.heures!!.mapIndexed { h, w -> if (h == 12) w + 1500 else w }) else j }
        val a = AnalyseEnergie.analyser(plus, emptyMap(), Tarifs(), temps, Foyer(), null)!!
        val td = a.tendances.first()
        assertTrue(td.corrigeMeteo)
        assertEquals(1.5, td.kwhJour - td.kwhJourAvant, 0.3)
    }

    @Test
    fun fichierPourClaudeSansCourbeBrute() {
        val (jours, temps) = foyerSimule()
        val couleurs = jours.associate { it.jour to Couleur.BLANC }
        val foyer = Foyer(personnes = 3, chauffage = "electrique")
        val bilan = bilanEnergie(jours, couleurs, Tarifs())
        val a = AnalyseEnergie.analyser(jours, couleurs, Tarifs(), temps, foyer, bilan)
        val f = FichierEnergie.depuis(jours, couleurs, temps, Tarifs(), foyer, bilan, a)!!
        val json = JsonTdb.encodeToString(FichierEnergie.serializer(), f)
        assertTrue("\"talon_w\":300.0" in json)
        assertTrue("\"profil_semaine_kwh\"" in json)
        assertTrue("\"eau_chaude\":\"inconnu\"" in json)
        assertTrue("\"couleur\":\"blanc\"" in json)
        assertEquals(60, f.joursRecents.size)
        assertFalse("heures" in json)
        assertEquals(f, JsonTdb.decodeFromString(FichierEnergie.serializer(), json))
    }

    @Test
    fun temperaturesOpenMeteo() {
        val t = OpenMeteo.lireTemperatures("""{"daily":{"time":["2026-01-01","2026-01-02","2026-01-03"],"temperature_2m_mean":[3.4,null,-1.2]}}""")
        assertEquals(mapOf("2026-01-01" to 3.4, "2026-01-03" to -1.2), t)
    }

    @Test
    fun avisDeClaudeLePlusRecentSansLesConseilsTraites() {
        fun lire(json: String) = JsonTdb.decodeFromString(Synthese.serializer(), json)
        val ancien = lire("""{"energie":{"maj_le":"2026-12-01T10:00:00+01:00","resume":"ancien","conseils":[{"id":"cl-en-a","titre":"A","texte":"a"}]}}""")
        val recent = lire(
            """{"genere_le":"2026-12-08T10:00:00+01:00","energie":{"resume":"récent","conseils":[
                {"id":"cl-en-talon","titre":"Talon","texte":"t","gain_eur_an":120,"priorite":"haute","categorie":"talon"},
                {"id":"cl-en-fait","titre":"Fait","texte":"f"}],
               "reponses":[{"id":"cl-er-1","question":"Ballon ?","reponse":"Oui."}]}}""",
        )
        val c = Contenus.extraire(listOf("gmail" to ancien, "claude" to recent), setOf("cl-en-fait"), LocalDate.of(2026, 12, 9), ZoneId.of("Europe/Paris"))
        val e = c.energie!!
        assertEquals("récent", e.resume)
        assertEquals(listOf("cl-en-talon"), e.conseils.map { it.id })
        assertEquals(120.0, e.conseils.single().gainEurAn!!, 0.0)
        assertEquals("Oui.", e.reponses.single().reponse)
    }

    @Test
    fun foyerReglableParClaude() {
        val actuel = Reglages(foyer = Foyer())
        val ok = ValidationReglages.valider(Reglages(foyer = Foyer(surface = 75, personnes = 3, chauffage = "pac", eauChaude = "thermodynamique", puissanceKva = 9)), actuel)
        assertEquals(9, ok.aAppliquer.foyer!!.puissanceKva)
        assertTrue(ok.changements.single().startsWith("Foyer : 75 m², 3 pers."))
        val non = ValidationReglages.valider(Reglages(foyer = Foyer(chauffage = "charbon")), actuel)
        assertNull(non.aAppliquer.foyer)
        assertTrue(non.refus.single().contains("charbon"))
        assertTrue(ValidationReglages.valider(Reglages(foyer = Foyer(puissanceKva = 7)), actuel).refus.isNotEmpty())
    }
}
