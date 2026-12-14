package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.Carte
import fr.rbb.tableaudebord.model.DocumentLie
import fr.rbb.tableaudebord.model.Echeance
import fr.rbb.tableaudebord.model.Tache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NouveautesTest {
    private fun vue(taches: List<Tache> = emptyList(), cartes: List<Carte> = emptyList(), echeances: List<Echeance> = emptyList(), docs: List<DocumentLie> = emptyList()) =
        VueTableau(
            taches = taches.map { TacheVue(it, "claude", null) },
            echeances = echeances.map { it to "claude" },
            documents = docs.map { it to "gmail" },
            contenus = ContenusClaude(cartes = cartes),
        )

    private fun elements(v: VueTableau, planning: FichierPlanningClaude = FichierPlanningClaude(), factures: List<BlocFacture> = emptyList()) =
        Nouveautes.elements(v, factures, emptyList(), null, planning, null, null)

    private fun photo(e: List<Element>) = e.associate { it.cle to it.signature }

    @Test
    fun ajoutEtModification() {
        val avant = elements(vue(taches = listOf(Tache("t1", "Payer la cantine", echeance = "2027-01-12"))))
        val apres = elements(
            vue(
                taches = listOf(Tache("t1", "Payer la cantine", echeance = "2027-01-15"), Tache("t2", "Appeler le garage")),
                cartes = listOf(Carte("k1", "Dossier Exemplor", texte = "En attente")),
            ),
        )
        val lignes = Nouveautes.difference(photo(avant), apres)
        assertEquals(3, lignes.size)
        assertTrue(lignes.any { it.startsWith("✅ Tâche modifiée : Payer la cantine") })
        assertTrue(lignes.any { it == "✅ Nouvelle tâche : Appeler le garage" })
        assertTrue(lignes.any { it == "🗂 Nouveau dossier suivi : Dossier Exemplor" })
    }

    @Test
    fun rienNeChangeRienANotifier() {
        val e = elements(vue(taches = listOf(Tache("t1", "X")), echeances = listOf(Echeance("Dentiste", debut = "2027-01-12T09:00:00+01:00"))))
        assertTrue(Nouveautes.difference(photo(e), e).isEmpty())
    }

    @Test
    fun carteCocheeParMoiNeCompteParPas() {
        val avant = elements(vue(cartes = listOf(Carte("k", "Courses", lignes = listOf(fr.rbb.tableaudebord.model.LigneCarte("Lait"))))))
        val apres = elements(vue(cartes = listOf(Carte("k", "Courses", lignes = listOf(fr.rbb.tableaudebord.model.LigneCarte("Lait", fait = true))))))
        assertTrue(Nouveautes.difference(photo(avant), apres).isEmpty())
        val ajout = elements(vue(cartes = listOf(Carte("k", "Courses", lignes = listOf(fr.rbb.tableaudebord.model.LigneCarte("Lait"), fr.rbb.tableaudebord.model.LigneCarte("Pain"))))))
        assertEquals(listOf("🗂 Mis à jour : Courses"), Nouveautes.difference(photo(avant), ajout))
    }

    @Test
    fun planningEtFactures() {
        val p1 = FichierPlanningClaude(evenements = listOf(PlaceParClaude("p1", "Courses", "2027-01-11T17:00:00+01:00", "2027-01-11T18:00:00+01:00")))
        val p2 = FichierPlanningClaude(evenements = listOf(PlaceParClaude("p1", "Courses", "2027-01-12T17:00:00+01:00", "2027-01-12T18:00:00+01:00")))
        val b1 = BlocFacture("b1", categorie = "electricite", fournisseur = "Voltex")
        val b2 = b1.copy(factures = listOf(Facture("f1", date = "2027-01-05", montant = 80.0, titre = "Facture janvier")))
        val avant = elements(vue(), p1, listOf(b1))
        val lignes = Nouveautes.difference(photo(avant), elements(vue(), p2, listOf(b2)))
        assertTrue(lignes.any { it.startsWith("🗓 Déplacé : Courses") })
        assertTrue(lignes.any { it.contains("Facture janvier") && it.contains("80,00 €") })
    }

    @Test
    fun archivesRegroupees() {
        val journal = JournalArchives(deplacements = (1..5).map { Deplacement("d$it", "Doc $it", vers = "Maison") })
        val e = Nouveautes.elements(vue(), emptyList(), emptyList(), null, FichierPlanningClaude(), journal, null)
        assertEquals(listOf("📂 5 documents archivés par thème"), Nouveautes.difference(emptyMap(), e))
    }

    @Test
    fun titre() {
        assertEquals("✦ Claude", Nouveautes.titre(listOf("a")))
        assertEquals("✦ Claude : 3 nouveautés", Nouveautes.titre(listOf("a", "b", "c")))
    }
}
