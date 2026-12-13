package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.LigneCarte
import fr.rbb.tableaudebord.model.RetourTache
import fr.rbb.tableaudebord.model.Synthese
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class CommunTest {

    private fun ms(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    @Test
    fun lesCochesDeLAutreNeValentQuePourLesElementsCommunsEtPlusRecents() {
        val locaux = listOf(
            EtatTacheEntite("cm-t-1", "fait", null, null, ms("2026-12-13T10:00:00+01:00")),
            EtatTacheEntite("cm-l-2", "fait", null, null, ms("2026-12-13T12:00:00+01:00")),
        )
        val autres = listOf(
            // Plus récent : l'autre a rouvert la tâche.
            RetourTache("cm-t-1", Depot.STATUT_ROUVERT, le = "2026-12-13T11:00:00+01:00"),
            // Plus ancien que ma coche : ignoré.
            RetourTache("cm-l-2", Depot.STATUT_ROUVERT, le = "2026-12-13T09:00:00+01:00"),
            // Nouveau : l'autre a coché « lait » dans les courses communes.
            RetourTache("cm-l-3", "fait", le = "2026-12-13T09:30:00+01:00"),
            // Tâche perso de l'autre : jamais reprise.
            RetourTache("gm-9", "fait", le = "2026-12-13T09:30:00+01:00"),
            // Date illisible : ignorée.
            RetourTache("cm-l-4", "fait", le = "hier"),
        )
        val importes = Commun.aImporter(locaux, autres).associateBy { it.id }
        assertEquals(setOf("cm-t-1", "cm-l-3"), importes.keys)
        assertEquals(Depot.STATUT_ROUVERT, importes["cm-t-1"]!!.statut)
        assertEquals(ms("2026-12-13T11:00:00+01:00"), importes["cm-t-1"]!!.le)
        // Réimporter la même chose ne change plus rien.
        assertTrue(Commun.aImporter(locaux + importes.values, autres).isEmpty())
    }

    @Test
    fun seulsMesEtatsCommunsSontPublies() {
        val locaux = listOf(
            EtatTacheEntite("cm-t-1", "fait", null, null, 0L),
            EtatTacheEntite("gm-9", "fait", null, null, 0L),
        )
        assertEquals(listOf("cm-t-1"), Commun.etatsAPublier(locaux) { "2026-12-13T10:00:00+01:00" }.taches.map { it.id })
    }

    @Test
    fun uneListeDeCoursesCommuneSAfficheAvecSesCoches() {
        val s = JsonTdb.decodeFromString(
            Synthese.serializer(),
            """{"version":1,"boite":"commun","taches":[{"id":"cm-20261213-1","titre":"Réserver le restaurant"}],
                "cartes":[{"id":"cm-k-liste-courses","titre":"Courses","icone":"liste","lignes":[
                  {"texte":"Lait","id":"cm-l-1"},{"texte":"Pain","id":"cm-l-2"}]}]}""",
        )
        val c = Contenus.extraire(listOf(Commun.boite("deux") to s), termines = setOf("cm-l-1")).cartes.single()
        assertTrue(Contenus.estPratique(c.id))
        assertEquals(listOf(LigneCarte("Lait", true, "cm-l-1"), LigneCarte("Pain", false, "cm-l-2")), c.lignes)
        assertTrue(Commun.estCommun(s.taches.single().id))
        assertTrue(Commun.estBoiteCommune(Commun.boite("romain")))
    }

    @Test
    fun claudeBrancheLAgendaDuCouple() {
        val actuel = Reglages(commun = ReglagesCommun(dossier = "1AbCdEfGhIjKlMn"))
        val v = ValidationReglages.valider(
            Reglages(commun = ReglagesCommun(dossier = "1AbCdEfGhIjKlMn", agenda = "abc123@group.calendar.google.com")), actuel,
        )
        assertEquals("abc123@group.calendar.google.com", v.aAppliquer.commun!!.agenda)
        assertEquals(listOf("Couple : dossier réglé, agenda du couple réglé"), v.changements)
        val refus = ValidationReglages.valider(Reglages(commun = ReglagesCommun(dossier = "pas un id !")), actuel)
        assertEquals(listOf("Couple : id de dossier invalide"), refus.refus)
    }

    @Test
    fun agendaDuDossierCommun() {
        assertEquals("abc123@group.calendar.google.com", Commun.agendaPartage("""{"agenda": " abc123@group.calendar.google.com "}"""))
        assertEquals(null, Commun.agendaPartage("""{"agenda": "pas un id !"}"""))
        assertEquals(null, Commun.agendaPartage("""{"agenda": 12}"""))
        assertEquals(null, Commun.agendaPartage("illisible"))
        assertEquals(null, Commun.agendaPartage("{}"))
    }

    @Test
    fun carteReserveeAUnTelephone() {
        val json = """{"version":1,"boite":"commun-romain","genere_le":"2026-12-13T09:00:00+01:00","cartes":[
            {"id":"cm-k-a","titre":"Pour l'autre","pour":"deux","liens":[{"type":"web","id":"https://exemple.org/a.apk","titre":"Télécharger"}]},
            {"id":"cm-k-b","titre":"Pour les deux"}]}"""
        val s = JsonTdb.decodeFromString(Synthese.serializer(), json)
        val chezRomain = Contenus.extraire(listOf("commun-romain" to s), emptySet(), profil = "romain").cartes.map { it.id }
        val chezDeux = Contenus.extraire(listOf("commun-romain" to s), emptySet(), profil = "deux").cartes.map { it.id }
        assertEquals(listOf("cm-k-b"), chezRomain)
        assertEquals(setOf("cm-k-a", "cm-k-b"), chezDeux.toSet())
        assertEquals("web", s.cartes.first().liens.first().type)
    }
}
