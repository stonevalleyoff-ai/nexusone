package fr.rbb.tableaudebord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargesTest {

    private fun bloc(id: String, categorie: String, fournisseur: String, mensuel: Double? = null, statut: String = "actif") =
        BlocFacture(id = id, categorie = categorie, fournisseur = fournisseur, montantMensuel = mensuel, statut = statut)

    private fun excel(categorie: String, organisme: String?, montant: Double) =
        SuiviPrelevement(categorie, organisme, listOf("2026-10" to montant, "2026-11" to montant))

    private fun banque(libelle: String, montant: Double) = Recurrent(libelle = libelle, montantActuel = montant)

    @Test
    fun parLeFournisseur() {
        val r = Charges.rapprocher(
            listOf(bloc("elec", "electricite", "EDF"), bloc("hab", "assurance_habitation", "MAIF")),
            listOf(excel("Électricité", "EDF", 92.0), excel("Assurance maison", "Maif", 21.5), excel("Netflix", null, 13.49)),
            listOf(banque("PRLV SEPA EDF CLIENTS PARTICULIERS", 92.0), banque("PRLV SEPA FREE MOBILE", 19.99)),
        )
        assertEquals("EDF", r.parBloc.getValue("elec").excel?.organisme)
        assertEquals(92.0, r.parBloc.getValue("elec").banque?.montantActuel)
        assertEquals("Maif", r.parBloc.getValue("hab").excel?.organisme)
        assertNull(r.parBloc.getValue("hab").banque)
        assertEquals(listOf("Netflix"), r.excelSeuls.map { it.categorie })
        assertEquals(listOf("PRLV SEPA FREE MOBILE"), r.banqueSeuls.map { it.libelle })
    }

    @Test
    fun autresPrelevementsReunis() {
        val r = Charges.rapprocher(
            emptyList(),
            listOf(excel("Streaming", "Netflix", 13.49), excel("Salle de sport", null, 30.0)),
            listOf(banque("PRLV SEPA NETFLIX.COM", 13.49), banque("PRLV SEPA FREE MOBILE", 19.99)),
        )
        assertEquals(listOf("Netflix", null, null), r.autres.map { it.excel?.organisme })
        assertEquals(listOf("PRLV SEPA NETFLIX.COM", null, "PRLV SEPA FREE MOBILE"), r.autres.map { it.banque?.libelle })
    }

    @Test
    fun lesMotsGeneriquesNeSuffisentPas() {
        // « Assurance » et « France » sont partout : ils ne rapprochent rien.
        val r = Charges.rapprocher(
            listOf(bloc("auto", "assurance_auto", "Assurance France Auto")),
            listOf(excel("Assurance", "Groupama France", 40.0)),
            emptyList(),
        )
        assertEquals(emptyMap<String, LienPrelevements>(), r.parBloc)
    }

    @Test
    fun parLaCategorieSeulementSansAmbiguite() {
        val un = Charges.rapprocher(listOf(bloc("eau", "eau", "")), listOf(excel("Eau", null, 30.0)), emptyList())
        assertEquals(30.0, un.parBloc.getValue("eau").excel?.dernier?.second)
        val deux = Charges.rapprocher(listOf(bloc("eau", "eau", "")), listOf(excel("Eau", null, 30.0), excel("Eau", "", 12.0)), emptyList())
        assertNull(deux.parBloc["eau"])
    }

    @Test
    fun unPrelevementPourUnSeulContratEtLeMontantDeparage() {
        val r = Charges.rapprocher(
            listOf(bloc("auto", "assurance_auto", "MACIF", mensuel = 48.0), bloc("hab", "assurance_habitation", "MACIF", mensuel = 17.0)),
            listOf(excel("Assurance", "MACIF", 17.2), excel("Assurance", "Macif", 47.9)),
            emptyList(),
        )
        assertEquals(47.9, r.parBloc.getValue("auto").excel?.dernier?.second)
        assertEquals(17.2, r.parBloc.getValue("hab").excel?.dernier?.second)
        assertEquals(0, r.excelSeuls.size)
    }

    @Test
    fun deuxCreditsNeSeMelangentPas() {
        // Le premier crédit traité ne doit pas prendre, par la seule catégorie, le prélèvement qui nomme l'autre prêteur.
        val r = Charges.rapprocher(
            listOf(bloc("credit-alpha", "credit", "Prêtalpha Finance", 300.0), bloc("credit-beta", "credit", "Bétacrédit", 120.0)),
            emptyList(),
            listOf(Recurrent(libelle = "Bétacrédit (crédit)", montantActuel = 120.0, categorie = "credit")),
        )
        assertNull(r.parBloc["credit-alpha"])
        assertEquals("Bétacrédit (crédit)", r.parBloc.getValue("credit-beta").banque?.libelle)
    }

    @Test
    fun parLeNomDuContratEnDernier() {
        val r = Charges.rapprocher(
            listOf(
                BlocFacture(id = "lectura", categorie = "logiciel", nom = "Lectura Pro", fournisseur = "Éditions Nova", montantMensuel = 20.0),
                BlocFacture(id = "musico", categorie = "streaming", nom = "Musico Premium", fournisseur = "Musico", montantMensuel = 10.0),
            ),
            emptyList(),
            listOf(Recurrent(libelle = "Lectura", montantActuel = 20.0), Recurrent(libelle = "Banko Premium (frais d'abonnement)", montantActuel = 9.0)),
        )
        assertEquals("Lectura", r.parBloc.getValue("lectura").banque?.libelle)
        // « Premium » ne désigne personne.
        assertNull(r.parBloc["musico"])
    }

    @Test
    fun deuxContratsDuMemeFournisseur() {
        // Deux contrats du même assureur : le prélèvement mensuel « auto » va au contrat auto, pas à l'habitation annuelle.
        val r = Charges.rapprocher(
            listOf(
                BlocFacture(id = "hab", categorie = "assurance_habitation", nom = "Assurance habitation", fournisseur = "Assurix", montantAnnuel = 240.0, frequence = "annuel"),
                BlocFacture(id = "auto", categorie = "assurance_auto", nom = "Assurance auto — citadine", fournisseur = "Assurix", montantMensuel = 30.0),
            ),
            emptyList(),
            listOf(Recurrent(libelle = "Assurix (auto)", montantActuel = 30.0, categorie = "assurance")),
        )
        assertNull(r.parBloc["hab"])
        assertEquals("Assurix (auto)", r.parBloc.getValue("auto").banque?.libelle)
    }

    @Test
    fun laCategorieNeSuffitPasQuandUnAutreFournisseurEstNomme() {
        val r = Charges.rapprocher(
            listOf(bloc("credit-alpha", "credit", "Prêtalpha Finance")),
            emptyList(),
            listOf(Recurrent(libelle = "Bétacrédit (crédit)", montantActuel = 120.0, categorie = "credit")),
        )
        assertNull(r.parBloc["credit-alpha"])
        assertEquals(1, r.banqueSeuls.size)
    }

    @Test
    fun contratResilieSansPrelevement() {
        val r = Charges.rapprocher(listOf(bloc("tel", "mobile", "Orange", statut = "resilie")), listOf(excel("Mobile", "Orange", 15.0)), emptyList())
        assertEquals(1, r.excelSeuls.size)
    }
}
