package fr.rbb.tableaudebord.meteo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class MeteoTest {
    private val ville = Ville("Lyon", "Rhône", 45.75, 4.85)
    private val jour = LocalDate.of(2026, 12, 2)

    /** Réponse Open-Meteo réduite : 12 h à 23 h le 2, et deux jours. */
    private fun json(codeAprem: Int = 61, pluieAprem: Int = 70, min: Double = -1.4, rafales: Double = 35.0): String {
        val heures = (0..23).map { "\"2026-12-02T%02d:00\"".format(it) }
        val codes = (0..23).map { if (it >= 15) codeAprem else 3 }
        val pluies = (0..23).map { if (it >= 15) pluieAprem else 10 }
        val temps = (0..23).map { 2.0 + it / 3.0 }
        return """
            {"latitude":45.75,"longitude":4.85,"timezone":"Europe/Paris",
             "current":{"time":"2026-12-02T07:00","temperature_2m":1.6,"apparent_temperature":-1.2,"weather_code":3,"wind_speed_10m":8.0,"is_day":1},
             "hourly":{"time":[${heures.joinToString(",")}],"temperature_2m":[${temps.joinToString(",")}],
                       "weather_code":[${codes.joinToString(",")}],"precipitation_probability":[${pluies.joinToString(",")}]},
             "daily":{"time":["2026-12-02","2026-12-03"],"weather_code":[$codeAprem,0],"temperature_2m_max":[9.6,11.2],
                      "temperature_2m_min":[$min,4.0],"precipitation_probability_max":[$pluieAprem,null],"precipitation_sum":[3.2,0.0],
                      "wind_gusts_10m_max":[$rafales,20.0]}}
        """.trimIndent()
    }

    @Test
    fun lecturePrevision() {
        val p = OpenMeteo.lirePrevision(json(), ville, 0)
        assertEquals(24, p.heures.size)
        assertEquals(2, p.jours.size)
        assertEquals(1.6, p.actuel!!.temp, 0.01)
        assertEquals(61, p.jour(jour)!!.code)
        assertNull(p.jour(jour.plusDays(1))!!.pluie)
        assertTrue(OpenMeteo.urlPrevision(ville).contains("latitude=45.7500&longitude=4.8500"))
    }

    @Test
    fun phrases() {
        val p = OpenMeteo.lirePrevision(json(), ville, System.currentTimeMillis())
        assertEquals("Pluie faible, de moins 1 à 10 degrés.", PhraseMeteo.resume(p, jour))
        val points = PhraseMeteo.points(p, jour, LocalTime.of(7, 0))
        assertEquals("Pluie probable à partir de 15 heures, prends un parapluie.", points[0])
        assertTrue(points[1].startsWith("Gel possible"))
        val parlee = PhraseMeteo.parlee(p, jour, LocalTime.of(7, 0))!!
        assertTrue(parlee, parlee.startsWith("Météo à Lyon : pluie faible, de moins 1 à 10 degrés. Il fait 2 degrés en ce moment. Pluie probable"))
        // Pluie déjà en cours à 16 h.
        assertTrue(PhraseMeteo.points(p, jour, LocalTime.of(16, 0))[0].contains("dès maintenant"))
        // Temps sec, vent fort, chaleur.
        val sec = OpenMeteo.lirePrevision(json(codeAprem = 1, pluieAprem = 5, min = 18.0, rafales = 72.0), ville, 0)
        val ps = PhraseMeteo.points(sec, jour, LocalTime.of(7, 0))
        assertEquals(listOf("Vent fort, rafales jusqu'à 72 kilomètres heure."), ps)
        assertFalse(PhraseMeteo.parlee(sec, jour, LocalTime.of(7, 0))!!.contains("en ce moment")) // prévision ancienne
        assertNull(PhraseMeteo.parlee(sec, jour.plusDays(5), LocalTime.of(7, 0)))
        // Orage prioritaire sur la pluie.
        val orage = OpenMeteo.lirePrevision(json(codeAprem = 95), ville, 0)
        assertEquals("Orages possibles à partir de 15 heures.", PhraseMeteo.points(orage, jour, LocalTime.of(7, 0))[0])
    }

    @Test
    fun villesEtCodes() {
        val v = OpenMeteo.lireVilles(
            """{"results":[{"name":"Lyon","latitude":45.75,"longitude":4.85,"country":"France","admin1":"Auvergne-Rhône-Alpes","admin2":"Rhône","postcodes":["69001","69002"]},{"name":"Sans coordonnées"}]}""",
        )
        assertEquals(1, v.size)
        assertEquals("69001, Rhône, Auvergne-Rhône-Alpes, France", v[0].detail)
        assertTrue(OpenMeteo.lireVilles("""{"generationtime_ms":0.2}""").isEmpty())
        assertTrue(OpenMeteo.urlRecherche("Saint-Étienne").contains("name=Saint-%C3%89tienne"))
        assertEquals("ciel dégagé", Wmo.libelle(0))
        assertEquals("🌙", Wmo.emoji(0, jour = false))
        assertTrue(Wmo.pluie(81) && Wmo.neige(73) && Wmo.orage(99) && !Wmo.pluie(3))
    }
}
