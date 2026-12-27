package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.memoire.Faits
import fr.rbb.nexuspoche.memoire.Memoire
import fr.rbb.nexuspoche.memoire.Trouvaille
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class MemoireTest {
    private val dossier = java.nio.file.Files.createTempDirectory("memoire").toFile()
    private var maintenant = le(26, 10)
    private fun le(jour: Int, heure: Int = 18) = LocalDateTime.of(2026, 12, jour, heure, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun memoire() = Memoire(dossier, ZoneOffset.UTC) { maintenant }
    @After fun ranger() { dossier.deleteRecursively() }

    private val vie = listOf("Je m'appelle Camille", "Mon chat s'appelle Pixel", "Je suis allergique aux noix", "J'habite à Rennes", "Je suis électricien dans une petite boîte",
        "L'anniversaire de ma sœur Léa est le 14 mars", "J'ai une Clio diesel de 2012", "Ma fille Zoé a 6 ans", "Je travaille de nuit", "J'ai 36 ans")

    private fun Memoire.dit(q: String) = (chercher(q) as? Trouvaille.Reponse)?.texte
    private fun Memoire.aide(q: String) = (chercher(q) as? Trouvaille.Aide)?.rappel

    @Test fun `ce qu'on dit de soi est retenu, pas le reste`() {
        val durables = vie + listOf("Bonjour, je m'appelle Camille.", "Mon chien Rex a 4 ans.", "Ma femme s'appelle Inès et mon fils s'appelle Hugo.", "Je suis végétarienne.", "Je ne mange pas de porc.", "J'ai deux enfants.",
            "J'adore le jazz.", "Je fais du vélo tous les dimanches.", "Je joue de la guitare.", "Je vis en appartement avec ma copine.", "Mon anniversaire est le 3 mai.", "Je suis diabétique.", "J'ai un chien.",
            "Au fait, j'habite à Lyon maintenant.", "Je me lève à 5 h.", "Je travaille chez un ascensoriste.", "Je fais du yoga.", "Je prends le train tous les matins.", "Je joue du piano depuis dix ans.", "Ma mère habite à Nantes.", "Ma voiture est une Zoé électrique.", "Mon père aime beaucoup les longues promenades.")
        val passagers = listOf("Comment je m'appelle ?", "Je suis fatigué.", "J'ai faim", "Je voudrais une recette de crêpes.", "Mon chat est malade.", "Ma voiture est en panne.", "J'ai un problème avec ma box.",
            "Je préfère la deuxième.", "J'aime bien ton idée.", "Écris un mail : je suis malade et je ne viendrai pas demain.", "Traduis « mon chat s'appelle Pixel » en anglais.", "Je vais au cinéma ce soir.",
            "Quel âge j'ai ?", "Est-ce que je suis allergique aux noix ?", "Je n'ai pas compris.", "J'ai une question.", "Ma fille a de la fièvre.", "J'ai une voiture qui fait un bruit bizarre.", "Mon mot de passe est azerty12.",
            "Je travaille demain ?", "J'aimerais que tu m'aides.", "Je suis d'accord.", "Je suis en retard.", "Je suis perdu.", "Je fais de la fièvre depuis deux jours.", "J'ai 30 ans de métier.", "Je travaille à la maison aujourd'hui.", "Je me lève tout de suite.", "J'ai un ami qui cherche un cadeau.", "Raconte l'histoire d'un enfant. Mon chat s'appelle Pixel.", "Merci beaucoup")
        assertEquals("oubliés", emptyList<String>(), durables.filter { Faits.reperer(it).isEmpty() })
        assertEquals("retenus à tort", emptyList<String>(), passagers.filter { Faits.reperer(it).isNotEmpty() })
        assertEquals(listOf("Ma femme s'appelle Inès", "Mon fils s'appelle Hugo"), Faits.reperer("Ma femme s'appelle Inès et mon fils s'appelle Hugo.").map { it.texte })
    }

    @Test fun `une question sur soi recoit ses propres mots, sans passer par le modele`() {
        val m = memoire()
        vie.forEach { m.retenir(it) }
        for ((q, attendu) in listOf("Comment s'appelle mon chat ?" to "Pixel", "C'est quoi le nom de mon chat déjà ?" to "Pixel", "Tu te souviens de mon prénom ?" to "Camille", "Comment je m'appelle ?" to "Camille",
            "Quel est mon prénom ?" to "Camille", "J'habite où ?" to "Rennes", "Où est-ce que j'habite ?" to "Rennes", "C'est quand l'anniversaire de ma sœur ?" to "14 mars", "Quelle voiture j'ai ?" to "Clio",
            "C'est quoi mon métier ?" to "électricien", "Je fais quoi comme métier ?" to "électricien", "Quel âge j'ai ?" to "36 ans", "Quel âge a ma fille ?" to "6 ans", "Je suis allergique à quoi ?" to "noix")) {
            val r = m.dit(q)
            assertTrue("$q → $r", r != null && r.startsWith("Tu m'as dit : ") && attendu in r)
            assertEquals("$q → $r", 1, Regex("«").findAll(r!!).count())
        }
        for (q in listOf("Comment s'appelle ma mère ?", "Comment s'appelle mon chien ?", "C'est quand mon anniversaire ?", "Quel est mon groupe sanguin ?", "Quel âge a mon fils ?"))
            assertTrue("$q → ${m.dit(q)}", m.dit(q)!!.startsWith("Tu ne me l'as pas encore dit"))
        assertEquals("Je n'en sais pas plus que ça : « J'ai une Clio diesel de 2012 ».", m.dit("Quelle est la couleur de ma voiture ?"))
    }

    @Test fun `le modele recoit les faits utiles, et eux seuls`() {
        val m = memoire()
        vie.forEach { m.retenir(it) }
        for ((q, attendu) in listOf("Propose-moi un goûter rapide" to "noix", "Une idée de repas pour ce soir ?" to "noix", "Quel carburant je dois mettre dans ma voiture ?" to "diesel", "Écris un message à ma sœur pour son anniversaire" to "Léa",
            "Mon chat ne mange plus, que faire ?" to "Pixel", "Écris un mail signé de mon prénom" to "Camille", "Raconte une histoire pour ma fille" to "Zoé"))
            assertTrue("$q → ${m.aide(q)}", m.aide(q)?.contains(attendu) == true)
        assertTrue("Vérifie" in (m.chercher("Propose-moi un goûter rapide") as Trouvaille.Aide).prudence!!)
        assertNull((m.chercher("Écris un mail signé de mon prénom") as Trouvaille.Aide).prudence)
        for (q in listOf("Quelle est la capitale de l'Italie ?", "Explique en deux phrases comment se forme la pluie", "Traduis « bonne nuit » en anglais", "Combien font 12 fois 8 ?", "Quels sont mes droits si un colis n'arrive pas ?",
            "Écris un poème sur la mer", "Comment marche une pompe à chaleur ?", "Qui a gagné le match hier ?", "Quelle est ma meilleure option pour voyager léger ?", "Merci, c'est gentil", "Dis-moi l'adresse d'une pharmacie à Marseille", "Comment on règle le prix d'entrée d'un parc ?", "Une idée de cadeau pour mon père ?",
            "Traduis en anglais : tu te souviens de mon prénom ?", "Traduis « comment s'appelle mon chat ? » en espagnol", "Corrige : de quoi on a parler hier ?", "De quoi on parle dans ce livre ?", "Efface tout le texte entre parenthèses"))
            assertNull("$q → ${m.chercher(q)}", m.chercher(q))
    }

    private fun conversations(): Memoire {
        val m = memoire()
        fun dire(jour: Int, vararg t: Pair<String, String>) { maintenant = le(jour); val id = m.nouvelle(); t.forEach { m.noter(id, it.first, it.second) } }
        dire(12, "Comment préparer un gâteau au yaourt ?" to "Mélange un yaourt, trois pots de farine, deux de sucre et trois œufs, puis 35 minutes à 180 °C.")
        dire(20, "Une idée de cadeau pour ma mère ?" to "Un livre de cuisine, un foulard ou un bon pour un massage.")
        dire(24, "Ma chaudière fait du bruit, que faire ?" to "Purge d'abord les radiateurs, puis vérifie la pression : elle doit être entre 1 et 1,5 bar.", "Et si ça continue ?" to "Appelle un chauffagiste.")
        dire(25, "Propose un menu simple pour samedi soir" to "Entrée : salade de tomates. Plat : poulet rôti et haricots verts.")
        maintenant = le(26, 10)
        return m
    }

    @Test fun `les anciennes conversations sont citees`() {
        val m = conversations()
        for ((q, attendu) in listOf("La dernière fois, tu m'avais dit quelle pression pour la chaudière ?" to "1,5 bar", "Tu te souviens de tes idées de cadeau pour ma mère ?" to "foulard", "On avait parlé d'un gâteau, c'était combien de temps au four ?" to "35 minutes",
            "Tu peux me rappeler la recette du gâteau ?" to "yaourt", "Retrouve ce que tu m'as dit sur les radiateurs" to "Purge"))
            assertTrue("$q → ${m.chercher(q)}", m.dit(q)?.contains(attendu) == true)
        assertEquals("Jeudi, tu m'as demandé : « Ma chaudière fait du bruit, que faire ? » Je t'ai répondu : « Purge d'abord les radiateurs, puis vérifie la pression : elle doit être entre 1 et 1,5 bar. »",
            m.dit("Tu te souviens de ma chaudière ?"))
        assertTrue(m.dit("On en était où ?")!!.startsWith("Hier, tu m'as demandé : « Propose un menu"))
        assertEquals("Je n'ai rien retrouvé là-dessus dans nos conversations.", m.dit("Tu te souviens de ce que tu m'as dit sur les impôts ?"))
        assertTrue(m.dit("Retrouve la recette du gâteau aux carottes")!!.startsWith("Le plus proche que j'ai retrouvé : le 12 décembre, tu m'as demandé"))
        for (q in listOf("Rappelle-moi d'acheter un gâteau demain", "Rappelle-moi la capitale du Pérou")) assertNull("$q → ${m.chercher(q)}", m.chercher(q))
        // Un travail à refaire : l'ancien échange est rendu au modèle.
        val a = m.chercher("Reprends le menu de la dernière fois et ajoute un dessert") as Trouvaille.Aide
        assertTrue("poulet" in a.echange!!.reponse)
        assertEquals("Notre conversation d'hier", a.origine)
    }

    @Test fun `au milieu d'une discussion, c'est d'elle qu'on parle`() {
        val m = conversations()
        m.enCours = m.nouvelle().also { m.noter(it, "Mon radiateur est froid en haut", "Purge le radiateur, puis remets de l'eau.") }
        for (q in listOf("Tu m'as dit de purger le radiateur, mais comment ?", "On a dit quoi pour l'eau ?", "Je t'ai dit que je n'ai pas de clé", "Tu m'as donné trop de détails"))
            assertNull("$q → ${m.chercher(q)}", m.chercher(q))
        assertTrue("poulet" in m.dit("Tu m'avais proposé quel menu ?")!!)
        assertTrue("yaourt" in m.dit("Rappelle-moi la recette du gâteau")!!)
        val a = m.chercher("Résume ce que tu m'avais dit sur la chaudière") as Trouvaille.Aide
        assertTrue("pression" in a.echange!!.reponse)
    }

    @Test fun `de quoi on a parle`() {
        val m = conversations()
        assertEquals("Jeudi, tu m'as demandé :\n- « Ma chaudière fait du bruit, que faire ? »\n- « Et si ça continue ? »", m.dit("De quoi on a parlé jeudi ?"))
        assertTrue(m.dit("De quoi est-ce qu'on avait parlé la dernière fois ?")!!.startsWith("Hier, tu m'as demandé :\n- « Propose un menu"))
        assertTrue(m.dit("On a parlé de quoi avant-hier ?")!!.contains("chaudière"))
        assertTrue(m.dit("De quoi on a parlé lundi ?")!!.startsWith("Je n'ai gardé aucune conversation de ce jour-là."))
        m.enCours = m.discussions()[0].id
        assertFalse("la discussion en cours n'est pas une ancienne", "menu" in m.dit("De quoi on avait parlé la dernière fois ?")!!)
    }

    @Test fun `retiens et oublie`() {
        val m = memoire()
        assertEquals("C'est retenu : « Mon médecin est le docteur Martin ».", m.dit("Retiens que mon médecin est le docteur Martin."))
        assertEquals("C'est retenu : « J'habite à Lyon ».", m.dit("N'oublie pas que j'habite à Lyon"))
        assertEquals("C'est retenu : « J'habite à Rennes ». Ça remplace : « J'habite à Lyon ».", m.dit("retiens que j'habite à Rennes"))
        assertEquals(listOf("Mon médecin est le docteur Martin", "J'habite à Rennes"), m.faits().map { it.texte })
        assertTrue(m.dit("Retiens que mon mot de passe est azerty12")!!.startsWith("Je ne retiens ni mot de passe"))
        assertTrue(m.dit("Oublie que j'habite à Rennes")!!.startsWith("C'est oublié : « J'habite à Rennes »."))
        assertEquals(1, m.faits().size)
        assertTrue(m.dit("Oublie que j'ai un cheval")!!.startsWith("Je n'ai pas trouvé"))
        assertTrue("Tout oublier" in m.dit("Oublie tout ce que tu sais sur moi")!!)
        assertNull("une demande de style n'efface rien", m.chercher("Oublie de me répondre en anglais"))
        assertTrue(m.dit("Qu'est-ce que tu sais de moi ?")!!.endsWith("- Mon médecin est le docteur Martin."))
    }

    @Test fun `tout survit a une fermeture, et s'efface vraiment`() {
        conversations().retenir("Je m'appelle Camille")
        dossier.resolve("conversations/77.json").writeText("[{\"q\":")     // un fichier abîmé ne gêne pas les autres
        val m = memoire()
        assertEquals(4, m.discussions().size)
        assertEquals("Propose un menu simple pour samedi soir", m.discussions()[0].titre)
        assertEquals(2, m.discussions()[1].tours.size)
        assertEquals("Camille", m.faits()[0].texte.substringAfterLast(' '))
        assertFalse(m.corriger(m.faits()[0].id, "  "))
        assertTrue(m.corriger(m.faits()[0].id, "Je m'appelle Dominique."))
        m.supprimer(m.discussions()[0].id)
        assertEquals(3, memoire().discussions().size)
        assertEquals("Je m'appelle Dominique", memoire().faits()[0].texte)
        m.toutOublier()
        assertTrue(memoire().discussions().isEmpty() && memoire().faits().isEmpty())
        assertTrue(dossier.walk().none { it.isFile })
    }

    @Test fun `en pause, rien n'est garde ni rappele`() {
        val m = conversations()
        m.retenir("Je m'appelle Camille")
        m.active = false
        assertFalse(m.noter(5, "Une question", "Une réponse"))
        assertTrue(m.reperer("J'habite à Rennes.").isEmpty())
        assertNull(m.chercher("Comment je m'appelle ?"))
        assertTrue("en pause" in m.dit("Retiens que j'aime le jazz")!!)
        assertFalse(memoire().active)
        m.active = true
        assertEquals("Tu m'as dit : « Je m'appelle Camille ».", m.dit("Comment je m'appelle ?"))
        assertEquals(4, m.discussions().size)
    }

    @Test fun `un secret n'est jamais ecrit`() {
        val m = memoire()
        for (q in listOf("Mon mot de passe est azerty12", "Le code de ma carte, c'est 4821", "Mon IBAN : FR76 3000 6000 0112 3456 7890 189", "Ma carte 4970 1012 3456 7890"))
            assertFalse(q, m.noter(1, q, "D'accord."))
        for (q in listOf("Explique-moi le code de la route", "Comment choisir un bon mot de passe ?", "Écris un code en Python", "Mon code postal est 21000")) assertTrue(q, m.noter(1, q, "Voici."))
        assertTrue(dossier.walk().filter { it.isFile }.none { "azerty12" in it.readText() || "4821" in it.readText() })
    }
}
