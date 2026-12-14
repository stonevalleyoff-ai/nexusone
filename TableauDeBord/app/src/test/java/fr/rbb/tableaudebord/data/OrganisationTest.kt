package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Attente
import fr.rbb.tableaudebord.model.Carte
import fr.rbb.tableaudebord.model.LigneCarte
import fr.rbb.tableaudebord.model.Synthese
import fr.rbb.tableaudebord.model.Tache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OrganisationTest {
    private val travaux = Carte(
        id = "cl-k-travaux", titre = "Travaux", texte = "Devis attendu", majLe = "2026-12-10T09:00:00+01:00",
        attentes = listOf(Attente("cl-a-1", "Devis du plombier", depuis = "2026-12-05", relance = "2026-12-12")),
    )
    private val courses = Carte(
        id = "cl-k-liste-courses", titre = "Courses",
        lignes = listOf(LigneCarte("Lait", false, "l1"), LigneCarte("Œufs", true, "l2"), LigneCarte("Pain", false, "l3")),
    )

    private fun vue(taches: List<Tache>, cartes: List<Carte>) =
        VueTableau(taches = taches.map { TacheVue(it, "claude", null) }, contenus = ContenusClaude(cartes = cartes))

    @Test
    fun tachesRangeesParDossier() {
        val org = Organisation.organiser(
            vue(
                listOf(
                    Tache("t1", "Appeler le plombier", dossier = "cl-k-travaux"),
                    Tache("t2", "Payer la cantine"),
                    Tache("t3", "Tâche d'un dossier disparu", dossier = "cl-k-ancien"),
                ),
                listOf(travaux, courses),
            ),
        )
        assertEquals(listOf("cl-k-travaux"), org.dossiers.map { it.first.id })
        assertEquals(listOf("t1"), org.dossiers.single().second.map { it.tache.id })
        assertEquals(listOf("t2", "t3"), org.petites.map { it.tache.id })
        assertEquals(listOf("cl-k-liste-courses"), org.listes.map { it.id })
    }

    @Test
    fun premierLancementSeulementLesRelances() {
        val avant = Organisation.alertes(listOf(travaux), null, "2026-12-11")
        assertTrue(avant.isEmpty())
        val jour = Organisation.alertes(listOf(travaux), null, "2026-12-12")
        assertEquals(1, jour.size)
        assertTrue(jour.single().relance)
        assertEquals("cl-k-travaux#relance", jour.single().cle)
    }

    @Test
    fun dossierNouveauModifieOuDejaVu() {
        val vus = mapOf("cl-k-travaux" to Organisation.signature(travaux))
        assertTrue(Organisation.alertes(listOf(travaux), vus, "2026-12-11").isEmpty())

        val modifie = travaux.copy(texte = "Devis reçu", majLe = "2026-12-11T08:00:00+01:00")
        val a = Organisation.alertes(listOf(modifie), vus, "2026-12-11").single()
        assertTrue(a.texte.startsWith("Mis à jour"))

        val nouveau = Carte(id = "cl-k-voiture", titre = "Contrôle technique", majLe = "2026-12-11T08:00:00+01:00")
        assertTrue(Organisation.alertes(listOf(nouveau), vus, "2026-12-11").single().texte.startsWith("Nouveau dossier"))

        // Une liste n'est pas un dossier.
        assertTrue(Organisation.alertes(listOf(courses), emptyMap(), "2026-12-11").isEmpty())
    }

    @Test
    fun relanceEnPremierEtMonDossierSansAlerte() {
        val mien = Carte(id = Ajouts.id(commun = false, dossier = true, quand = LocalDateTime.of(2026, 12, 11, 9, 0)), titre = "Mon dossier")
        val autre = Carte(id = "cl-k-voiture", titre = "Contrôle technique", majLe = "2026-12-11T08:00:00+01:00")
        val l = Organisation.alertes(listOf(autre, mien, travaux), emptyMap(), "2026-12-13")
        assertTrue(l.first().relance)
        assertFalse(l.any { it.carte.id == mien.id })
    }

    @Test
    fun uneSeuleAlerteParDossier() {
        val l = Organisation.alertes(listOf(travaux), emptyMap(), "2026-12-13")
        val a = l.single()
        assertTrue(a.relance)
        assertEquals(mapOf("cl-k-travaux" to Organisation.signature(travaux)), a.aussi)
        // Une fois vue (relance + mise à jour), plus rien.
        assertTrue(Organisation.alertes(listOf(travaux), mapOf(a.cle to a.signature) + a.aussi, "2026-12-13").isEmpty())
    }

    @Test
    fun resteAAcheter() {
        val l = Organisation.aAcheter(listOf(courses, Carte(id = "cl-k-notes-maison", titre = "Maison", lignes = listOf(LigneCarte("Code", false, "n1")))))
        assertEquals(1, l.size)
        assertEquals(2, l.single().second)
        assertTrue(Organisation.aAcheter(listOf(courses.copy(lignes = courses.lignes.map { it.copy(fait = true) }))).isEmpty())
    }

    @Test
    fun idsDesAjouts() {
        val quand = LocalDateTime.of(2026, 12, 14, 8, 30, 5)
        assertEquals("mo-20261214-083005", Ajouts.id(false, false, quand, "romain"))
        assertEquals("mo-k-20261214-083005", Ajouts.id(false, true, quand, "romain"))
        val commun = Ajouts.id(true, true, quand, "deux")
        assertEquals("cm-mo-deux-k-20261214-083005", commun)
        assertTrue(Commun.estCommun(commun))
        assertTrue(Ajouts.estMonId(commun, "deux"))
        assertFalse(Ajouts.estMonId(commun, "romain"))
    }

    @Test
    fun nettoyageDesAjouts() {
        val maintenant = 10 * 86_400_000L
        var s = Synthese(boite = "moi")
        s = Ajouts.ajouterDossier(s, "mo-k-1", "Dossier", null, "2026-12-01T10:00:00+01:00")
        s = Ajouts.ajouterTache(s, "mo-1", "Tâche du dossier", "2026-12-20", "mo-k-1", "2026-12-01T10:00:00+01:00")
        s = Ajouts.ajouterTache(s, "mo-2", "Faite hier", null, null, "2026-12-01T10:00:00+01:00")
        s = Ajouts.ajouterTache(s, "mo-3", "Faite il y a longtemps", null, null, "2026-12-01T10:00:00+01:00")
        val etats = mapOf(
            "mo-k-1" to EtatTacheEntite("mo-k-1", "ignore", null, null, maintenant - 5 * 86_400_000L),
            "mo-2" to EtatTacheEntite("mo-2", "fait", null, null, maintenant - 86_400_000L),
            "mo-3" to EtatTacheEntite("mo-3", "fait", null, null, maintenant - 4 * 86_400_000L),
        )
        val n = Ajouts.nettoyer(s, etats, maintenant)
        assertTrue(n.cartes.isEmpty())
        assertEquals(listOf("mo-2"), n.taches.map { it.id })
        // Un dossier ajouté n'a pas de maj_le : il n'alerte pas tant que Claude ne l'a pas repris.
        assertEquals(null, s.cartes.single().majLe)
    }

    @Test
    fun relanceDueEstUneActionVersLeDossier() {
        val v = VueTableau(contenus = ContenusClaude(cartes = listOf(travaux.copy(attentes = listOf(Attente("cl-a-1", "Devis", relance = "2000-01-01"))))))
        val apres = Nouveautes.elements(v, emptyList(), emptyList(), null, FichierPlanningClaude(), null, null)
        val l = Nouveautes.lignes(emptyMap(), apres)
        val relance = l.single { it.texte.startsWith("⏰") }
        assertTrue(relance.action)
        assertEquals("dossier:cl-k-travaux", relance.cible)
    }
}
