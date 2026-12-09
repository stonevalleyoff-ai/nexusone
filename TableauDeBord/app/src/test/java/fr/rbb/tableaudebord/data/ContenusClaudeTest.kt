package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Synthese
import fr.rbb.tableaudebord.notif.Rappels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ContenusClaudeTest {

    private val paris = ZoneId.of("Europe/Paris")
    private val jour = LocalDate.of(2026, 12, 9)

    /** L'exemple de references/formats.md, tel que Claude l'écrit. */
    private val exemple = """
        {"version":1,"boite":"claude","genere_le":"2026-12-09T10:30:00+01:00","taches":[],
         "rappels":[{"id":"cl-r-1","texte":"Appeler le garage","le":"2026-12-10T09:00:00+01:00","skill":"rappel"},
                    {"id":"cl-r-2","texte":"Sortir les poubelles","le":"2026-12-09T19:00:00+01:00"}],
         "notes":[{"id":"cl-n-1","texte":"Code du portail changé","carnet":"Maison","le":"2026-12-09"},
                  {"id":"cl-n-2","texte":"Pointure : 43","le":"2026-12-01"}],
         "listes":[{"nom":"Courses","elements":[{"id":"cl-l-1","texte":"Lait","ajoute_le":"2026-12-09"},{"id":"cl-l-2","texte":"Œufs"}]}],
         "cartes":[{"id":"cl-k-cuisine","titre":"Travaux de la cuisine","texte":"Devis attendu.","sens":"surveiller","icone":"maison",
                    "lignes":[{"texte":"Devis électricien","fait":true},{"texte":"Devis plombier","fait":false}],"avancement":130,
                    "liens":[{"type":"tache","id":"cl-20261205-090000"}],"epinglee":false,"expire_le":null,"maj_le":"2026-12-09T10:25:00+01:00"},
                   {"id":"cl-k-vieille","titre":"Dossier clos","expire_le":"2026-12-01"},
                   {"id":"cl-k-epinglee","titre":"Achat voiture","sens":"bon","epinglee":true},
                   {"id":"cl-k-alerte","titre":"Impôts","sens":"alerte"},
                   {"id":"cl-k-sans-titre","titre":"  "}],
         "un_champ_inconnu":{"a":1}}
    """.trimIndent()

    private fun lire(json: String) = JsonTdb.decodeFromString(Synthese.serializer(), json)

    @Test
    fun formatDeLaSkillLisible() {
        val c = Contenus.extraire(listOf("claude" to lire(exemple)), emptySet(), jour, paris)
        assertEquals(listOf("cl-r-2", "cl-r-1"), c.rappels.map { it.rappel.id })
        assertEquals(LocalDateTime.of(2026, 12, 10, 9, 0), c.rappels[1].quand)
        assertEquals(listOf("cl-n-1", "cl-n-2"), c.notes.map { it.first.id })
        assertEquals(listOf("Lait", "Œufs"), c.listes.single().elements.map { it.texte })
        // Épinglée d'abord, puis alerte, puis surveiller ; expirée et sans titre écartées.
        assertEquals(listOf("cl-k-epinglee", "cl-k-alerte", "cl-k-cuisine"), c.cartes.filterNot { Contenus.estPratique(it.id) }.map { it.id })
        // Les anciennes listes et notes deviennent des cartes de la page Aujourd'hui.
        assertTrue(c.cartes.any { it.id == "cl-k-liste-courses" })
        val cuisine = c.cartes.first { it.id == "cl-k-cuisine" }
        assertEquals(100, cuisine.avancement)
        assertTrue(cuisine.lignes.first().fait)
        assertEquals("tache", cuisine.liens.single().type)
    }

    @Test
    fun termineRetireTout() {
        val c = Contenus.extraire(listOf("claude" to lire(exemple)), setOf("cl-r-1", "cl-n-2", "cl-l-1", "cl-k-alerte"), jour, paris)
        assertEquals(listOf("cl-r-2"), c.rappels.map { it.rappel.id })
        assertEquals(listOf("cl-n-1"), c.notes.map { it.first.id })
        assertEquals(listOf("Œufs"), c.listes.single().elements.map { it.texte })
        assertFalse(c.cartes.any { it.id == "cl-k-alerte" })
    }

    @Test
    fun laCarteLaPlusRecenteGagneEtLesListesSeFondent() {
        val matin = lire("""{"genere_le":"2026-12-09T07:00:00+01:00","cartes":[{"id":"cl-k-x","titre":"Ancien","maj_le":"2026-12-08T07:00:00+01:00"}],
            "listes":[{"nom":"courses","elements":[{"id":"a","texte":"Pain"}]}]}""")
        val conversation = lire("""{"genere_le":"2026-12-09T10:00:00+01:00","cartes":[{"id":"cl-k-x","titre":"Nouveau","maj_le":"2026-12-09T10:00:00+01:00"}],
            "listes":[{"nom":"Courses","elements":[{"id":"b","texte":"Lait"},{"id":"a","texte":"Pain"}]}]}""")
        val c = Contenus.extraire(listOf("gmail" to matin, "claude" to conversation), emptySet(), jour, paris)
        assertEquals("Nouveau", c.cartes.single { it.id == "cl-k-x" }.titre)
        assertEquals(listOf("a", "b"), c.listes.single().elements.map { it.id })
    }

    @Test
    fun auPlusDouzeCartes() {
        val cartes = (1..20).joinToString(",") { """{"id":"k$it","titre":"Carte $it"}""" }
        assertEquals(Contenus.CARTES_MAX, Contenus.extraire(listOf("claude" to lire("""{"cartes":[$cartes]}""")), emptySet(), jour, paris).cartes.size)
    }

    @Test
    fun heures() {
        assertEquals(LocalDateTime.of(2026, 12, 10, 9, 0), Contenus.heure("2026-12-10T09:00:00+01:00", paris))
        assertEquals(LocalDateTime.of(2026, 12, 10, 10, 0), Contenus.heure("2026-12-10T09:00:00Z", paris))
        assertEquals(LocalDateTime.of(2026, 12, 10, 14, 30), Contenus.heure("2026-12-10 14:30", paris))
        assertEquals(LocalDateTime.of(2026, 12, 10, 9, 0), Contenus.heure("2026-12-10", paris))
        assertNull(Contenus.heure("demain", paris))
    }

    @Test
    fun planDesRappels() {
        val maintenant = LocalDateTime.of(2026, 12, 9, 12, 0)
        fun r(id: String, quand: LocalDateTime) =
            RappelVue(fr.rbb.tableaudebord.model.Rappel(id, id, quand.toString()), quand, "claude")
        val liste = listOf(
            r("avenir", maintenant.plusHours(3)),
            r("loin", maintenant.plusDays(90)),
            r("retard", maintenant.minusHours(2)),
            r("deja", maintenant.minusHours(1)),
            r("trop-vieux", maintenant.minusDays(2)),
        )
        val p = Rappels.plan(liste, armes = setOf("avenir", "supprime"), sonnes = setOf("deja"), maintenant = maintenant)
        assertEquals(listOf("avenir"), p.aArmer.map { it.rappel.id })
        assertEquals(listOf("retard"), p.aSonnerTout.map { it.rappel.id })
        assertEquals(setOf("supprime"), p.aAnnuler)
    }

    @Test
    fun nettoyageDesSkills() {
        val s = Skills.nettoyer(
            Skill("x", "liste", "  ", declencheurs = listOf(" Ajoute AUX courses ", "ajoute aux courses", ""), heureParDefaut = "8h30",
                listes = listOf("Courses", "courses", " Cadeaux "), consigne = "   "),
        )
        assertEquals("Liste", s.nom)
        assertEquals(listOf("ajoute aux courses"), s.declencheurs)
        assertEquals(listOf("Courses", "Cadeaux"), s.listes)
        assertNull(s.consigne)
        assertEquals(listOf("a", "b c"), Skills.phrases("a\n b c ;\n\n"))
        assertEquals(setOf("rappel", "note", "liste"), SkillsParDefaut.liste().map { it.genre }.toSet())
    }

    @Test
    fun skillsJsonSuitLeFormatDocumente() {
        val json = JsonTdb.encodeToString(FichierSkills.serializer(), FichierSkills(skills = SkillsParDefaut.liste()))
        for (champ in listOf("\"skills\"", "\"cartes\"", "\"declencheurs\"", "\"heure_par_defaut\"", "\"sujets\"", "\"max\"")) {
            assertTrue(champ, champ in json)
        }
    }

    @Test
    fun paquetDeLaSkillSansIdentifiantsEnDur() {
        val modele = java.io.File("src/main/assets/skill/SKILL.md").readText()
        assertTrue("{{DOSSIER_TDB}}" in modele && "{{DOSSIER_PJ}}" in modele)
        val complet = PaquetSkill.completer(modele, "ID-TDB", "ID-PJ")
        assertFalse("{{" in complet)
        assertTrue("`ID-TDB`" in complet && "`ID-PJ`" in complet)
        assertTrue(complet.startsWith("---\nname: tableau-de-bord\n"))
    }
}
