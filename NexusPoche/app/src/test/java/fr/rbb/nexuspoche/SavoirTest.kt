package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.memoire.Memoire
import fr.rbb.nexuspoche.savoir.Controle
import fr.rbb.nexuspoche.savoir.Demande
import fr.rbb.nexuspoche.savoir.Demandes
import fr.rbb.nexuspoche.savoir.Extrait
import fr.rbb.nexuspoche.savoir.Lue
import fr.rbb.nexuspoche.savoir.Ou
import fr.rbb.nexuspoche.savoir.Passages
import fr.rbb.nexuspoche.savoir.Recherche
import fr.rbb.nexuspoche.savoir.SansReponse
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class SavoirTest {
    @get:Rule val dossier = TemporaryFolder()

    // -- Reconnaître une question -------------------------------------------------------------------------------------

    @Test fun `une question de fait va chercher une page`() {
        for (q in listOf("Quelle est la hauteur du mont Blanc ?", "En quelle année est mort Victor Hugo ?", "C'est quoi la photosynthèse ?", "Qui était Marie Curie ?",
            "Combien d'habitants à Rennes ?", "Pourquoi le ciel est bleu ?", "Tu sais qui a inventé le téléphone ?", "Où se trouve le Machu Picchu ?", "Parle-moi de la Loire",
            "Explique-moi ce qu'est un disjoncteur différentiel", "À quoi sert un fusible ?", "Comment fonctionne une pompe à chaleur ?"))
            assertEquals(q, Demande(Ou.WIKIPEDIA, q, false), Demandes.lire(q))
        for (q in listOf("Quel est le plafond du livret A ?", "Quel est le numéro du centre antipoison ?", "Combien de temps cuire un œuf ?", "Prix du timbre vert en 2027", "Qui est le maire de Lyon ?", "Combien coûte un passeport ?", "Horaires de la bibliothèque de Rennes", "Quel est le taux du livret A ?",
            "Quand passe-t-on à l'heure d'été en 2027 ?", "Comment purger un radiateur ?", "Comment enlever une tache de vin rouge ?", "Quelle est la dernière version d'Android ?"))
            assertEquals(q, Demande(Ou.INTERNET, q, false), Demandes.lire(q))
    }

    @Test fun `ce qui concerne la personne ou ne demande aucun fait ne sort pas`() {
        for (q in listOf("Quel est mon plat préféré ?", "Où est-ce que j'habite ?", "Quand est-ce que je dois aller chez le dentiste ?", "Qui es-tu ?", "Comment tu t'appelles ?",
            "Écris un message pour souhaiter un bon anniversaire à un collègue", "Quelle heure est-il ?", "Quel temps fera-t-il demain à Rennes ?", "Bonjour, ça va ?", "Merci beaucoup",
            "Raconte-moi une blague", "Traduis en anglais : où est la gare ?", "Quelles sont les tâches à faire aujourd'hui ?", "Quel est le numéro de téléphone de ma sœur ?",
            "Résume ce texte : la réunion est reportée à lundi", "Comment écrire une lettre de motivation ?", "Retiens que j'aime le café", "De quoi on a parlé hier ?",
            "Pourquoi tu dis ça ?", "Continue", "Combien font 17 % de 2480 ?", "À qui est le 06 12 34 56 78 ?", "Qui est jean@exemple.fr ?", "Comment annoncer une mauvaise nouvelle ?"))
            assertNull(q, Demandes.lire(q))
    }

    @Test fun `la personne peut demander elle-meme de chercher, et choisir ou`() {
        fun lire(q: String) = Demandes.lire(q).also { assertTrue(q, it?.explicite == true) }!!
        assertEquals(Demande(Ou.INTERNET, "le prix du timbre", true), lire("Cherche sur Internet le prix du timbre"))
        assertEquals(Demande(Ou.INTERNET, "les horaires de la piscine", true), lire("Tu peux regarder sur internet les horaires de la piscine"))
        assertEquals(Demande(Ou.WIKIPEDIA, "Victor Hugo", true), lire("Cherche Victor Hugo sur Wikipédia"))
        assertEquals(Demande(Ou.WIKIPEDIA, "la tour Eiffel ?", true), lire("Que dit Wikipédia sur la tour Eiffel ?"))
        assertEquals(Demande(Ou.WIKIPEDIA, "Quelle est la hauteur du mont Blanc ?", true), lire("Cherche sur Wikipédia : Quelle est la hauteur du mont Blanc ?"))
        assertEquals(Ou.INTERNET, lire("Fais une recherche en ligne sur les pompes à chaleur").ou)
        assertNull(Demandes.lire("Ma connexion internet est lente, regarde sur Internet pourquoi")?.takeIf { it.explicite })
        assertNull(Demandes.lire("Internet ne marche plus chez moi"))
    }

    @Test fun `l'accord se donne en clair`() {
        for (q in listOf("Oui", "Oui, vas-y", "D'accord", "Ok merci", "Tu peux")) assertEquals(q, true, Demandes.accord(q))
        for (q in listOf("Non", "Non merci")) assertEquals(q, false, Demandes.accord(q))
        for (q in listOf("Oui mais c'est quoi Keenable ?", "Pourquoi ?", "Quelle heure est-il ?", "")) assertNull(q, Demandes.accord(q))
    }

    @Test fun `une suite se rapporte au sujet d'avant`() {
        assertNull(Demandes.lire("Et sa superficie ?"))
        val d = Demandes.lire("Et sa superficie ?", avant = "Corse")!!
        assertEquals("Corse, et sa superficie ?", d.quoi)
        assertEquals("Corse", Demandes.sujet(d.quoi))
        assertNull(Demandes.lire("Merci, elle est belle", avant = "Corse"))
    }

    @Test fun `seul le sujet part chez Wikipedia`() {
        assertEquals("mont Blanc", Demandes.sujet("Quelle est la hauteur du mont Blanc ?"))
        assertEquals("Victor Hugo", Demandes.sujet("En quelle année est mort Victor Hugo ?"))
        assertEquals("Australie", Demandes.sujet("Quelle est la capitale de l'Australie ?"))
        assertEquals("photosynthèse", Demandes.sujet("C'est quoi la photosynthèse ?"))
    }

    // -- Choisir les phrases ------------------------------------------------------------------------------------------

    @Test fun `les phrases ne sont pas coupees aux abreviations`() {
        assertEquals(listOf("La ville fut fondée en 52 av. J.-C. par des soldats.", "M. Dupuis l'a décrite.", "V. Petit aussi !"),
            Passages.phrases("La ville fut fondée en 52 av. J.-C. par des soldats. M. Dupuis l'a décrite. V. Petit aussi !"))
    }

    @Test fun `un tableau garde le nom de ses colonnes`() {
        val p = Passages.depuisMarkdown("""
            ## Les tarifs [1]
            | Poids | 2026 | 2027 |
            | --- | --- | --- |
            | 20 g | 1,52 € | **1,67 €** |
            * Le [tarif réduit](https://exemple.fr/reduit) reste à 1 €. Il est réservé aux associations.
        """.trimIndent())
        assertEquals(listOf(listOf("Les tarifs"), listOf("20 g — 2026 : 1,52 € ; 2027 : 1,67 €"), listOf("Le tarif réduit reste à 1 €.", "Il est réservé aux associations.")), p)
    }

    @Test fun `la prononciation n'est pas citee`() = assertEquals(listOf(listOf("La tour Truc est une tour.", "Le bourg de Machin est petit.")),
        Passages.depuisWikipedia("La tour Truc [tuʁtʁyk]  est une tour. Le bourg de Machin (prononcé [ma.ˈʃɛ̃]) est petit."))

    @Test fun `un passage a cote de la question n'est pas une reponse`() {
        val plus = "Quel est le plus long fleuve de France ?"
        assertFalse(Passages.repond("La Truque, 2 km de long, est le plus petit fleuve de France. Le plus long fleuve du monde est ailleurs.", plus))
        assertTrue(Passages.repond("Le Machin est le plus long fleuve de France.", plus))
        val qui = "Qui a découvert la trucilline ?"
        assertFalse(Passages.repond("La trucilline est un remède. Sa découverte fut lente. Le savant travailla avec Paul Machin.", qui))
        assertTrue(Passages.repond("La trucilline est redécouverte par le savant Paul Machin.", qui))
        val vite = "Quelle est la vitesse du trucodactyle ?"
        assertFalse(Passages.repond("Le trucodactyle parcourt 300 kilomètres par an.", vite))
        assertFalse(Passages.repond("La vitesse du trucodactyle baisse de 25 % sous la pluie.", vite))
        assertTrue(Passages.repond("Le trucodactyle court à 60 km/h.", vite))
        val livret = page("Le livret truc", "Le livret truc est une épargne pour tous. Son taux est de 1,7 % cette année. Il existe depuis longtemps en France.")
        assertEquals("Son taux est de 1,7 % cette année.", Passages.choisir("Quel est le taux du livret truc ?", listOf(livret), 40).single().cle)
    }

    @Test fun `des horaires montrent des heures`() {
        val p = page("Piscine de Machin", "Horaires de la piscine de Machin. Les horaires changent pendant les vacances. Lundi et mardi : 12h - 14h ; samedi : 9h30 - 18h.")
        assertTrue("12h" in Passages.choisir("Horaires de la piscine de Machin", listOf(p), 60).single().cle)
    }

    @Test fun `un lien retire ne laisse pas d'espace en trop`() = assertEquals(listOf(listOf("Le plus haut sommet d'Europe (en italien : Monte Truc), près de l'Union.")),
        Passages.depuisMarkdown("Le plus haut sommet d' [Europe](https://exemple.fr) ( en italien : Monte Truc ), près de l' [Union](https://exemple.fr) ."))

    private fun page(titre: String, texte: String, date: String? = null) = Lue(titre, "exemple.fr", "https://exemple.fr/$titre", Passages.depuisMarkdown(texte), date?.let(LocalDate::parse))

    @Test fun `la phrase qui repond est choisie, avec son voisinage`() {
        val p = page("Mont Truc", "Le mont Truc est une montagne des Alpes. Il est couvert de neige. Son altitude est de 3 210 mètres. La première ascension date de 1874.")
        val e = Passages.choisir("Quelle est la hauteur du mont Truc ?", listOf(p), 60).single()
        assertEquals("Son altitude est de 3 210 mètres.", e.cle)
        assertTrue(e.texte, e.texte.contains(e.cle) && e.texte.length <= 84)
        assertEquals("La première ascension date de 1874.", Passages.choisir("Quelle est la date de la première ascension du mont Truc ?", listOf(p), 40).single().cle)
    }

    @Test fun `la valeur actuelle passe avant celle d'origine`() {
        val p = page("Tour Truc", "La tour Truc est une tour de fer de 330 m de hauteur située au bord du fleuve. Elle est très visitée. D’une hauteur de 312 mètres à l’origine, la tour Truc est restée la plus haute pendant quarante ans.")
        assertTrue("330 m" in Passages.choisir("Quelle est la hauteur de la tour Truc ?", listOf(p), 100).single().cle)
    }

    @Test fun `un mode d'emploi montre les gestes`() {
        val p = page("Détartrer une bouilloire", "Une bouilloire doit être détartrée régulièrement pour durer. Versez du vinaigre blanc et laissez agir 30 minutes. Une bouilloire neuve coûte cher.")
        assertEquals("Versez du vinaigre blanc et laissez agir 30 minutes.", Passages.choisir("Comment détartrer une bouilloire ?", listOf(p), 60).single().cle)
    }

    @Test fun `une vieille page passe apres une recente, et l'anglais apres le francais`() {
        val vieille = page("Prix du pain", "Le prix du pain est de 0,90 € en moyenne.", "2019-02-01")
        val neuve = page("Prix du pain", "Le prix du pain est de 1,10 € en moyenne.", "2026-11-01")
        val anglaise = page("Prix du pain", "The prix du pain is 1,10 € and the average was the same for years.")
        val r = Passages.choisir("Quel est le prix du pain ?", listOf(vieille, anglaise, neuve), 200, recente = true, aujourdhui = LocalDate.of(2026, 12, 27))
        assertEquals("1,10 € en moyenne.", r[0].texte.takeLast(18))
        assertEquals(LocalDate.of(2026, 11, 1), r[0].date)
    }

    @Test fun `une page qui parle d'autre chose ne repond pas`() =
        assertEquals(emptyList<Extrait>(), Passages.choisir("Quelle est la hauteur du mont Truc ?", listOf(page("Recette", "Mélanger la farine et les œufs. Laisser reposer une nuit.")), 200))

    // -- Interroger les services --------------------------------------------------------------------------------------

    private fun wiki(vararg pages: Triple<String, String, Boolean>) = JSONObject().put("query", JSONObject().put("pages", JSONArray(pages.mapIndexed { i, (titre, texte, homonymes) ->
        JSONObject().put("index", i + 1).put("title", titre).put("extract", texte).put("fullurl", "https://fr.wikipedia.org/wiki/${titre.replace(' ', '_')}")
            .apply { if (homonymes) put("pageprops", JSONObject().put("disambiguation", "")) }
    }))).toString()

    @Test fun `le debut de la bonne page suffit, sans deuxieme demande`() {
        val demandes = mutableListOf<String>()
        val r = Recherche { u, corps, _ -> demandes += u; assertNull(corps); wiki(
            Triple("Truc", "Truc peut désigner plusieurs choses, dont une montagne et un village.", true),
            Triple("Tunnel du mont Truc", "Le tunnel du mont Truc mesure 11 kilomètres de long.", false),
            Triple("Mont Truc", "Le mont Truc est une montagne des Alpes. Son altitude est de 3 210 mètres.", false)) }
        val t = r.chercher(Demandes.lire("Quelle est la hauteur du mont Truc ?")!!)!!
        assertEquals("Mont Truc", t.extraits.single().titre)
        assertEquals("D'après Wikipédia, page « Mont Truc » : Le mont Truc est une montagne des Alpes. Son altitude est de 3 210 mètres.", t.texte)
        assertEquals("D'après Wikipédia. Son altitude est de 3 210 mètres.", t.aVoix)
        assertEquals("mont Truc", t.envoye)
        assertEquals(1, demandes.size)
        assertTrue(demandes[0].startsWith("https://fr.wikipedia.org/") && demandes[0].endsWith("gsrsearch=mont+Truc"))
    }

    @Test fun `la page entiere est lue quand son debut ne repond pas`() {
        val r = Recherche { u, _, _ ->
            if ("exintro" in u) wiki(Triple("Mont Truc", "Le mont Truc est une montagne des Alpes, dans le massif du Machin.", false))
            else wiki(Triple("Mont Truc", "Le mont Truc est une montagne des Alpes.\n\n== Géographie ==\nSon altitude est de 3 210 mètres.\n== Notes et références ==\nAltitude : 9 999 mètres.", false))
        }
        assertEquals("Son altitude est de 3 210 mètres.", r.chercher(Demandes.lire("Quelle est la hauteur du mont Truc ?")!!)!!.extraits[0].cle)
    }

    @Test fun `en parler n'est pas y repondre`() {
        val q = Demandes.lire("Quelle est la monnaie du Machinistan ?")!!
        assertNull(Recherche { _, _, _ -> wiki(Triple("Machinistan", "Le Machinistan est un pays de montagnes. Sa monnaie forte renchérit les exportations.", false)) }.chercher(q))
        assertEquals("La monnaie officielle est le truc.", Recherche { _, _, _ -> wiki(Triple("Machinistan", "Le Machinistan est un pays de montagnes. La monnaie officielle est le truc.", false)) }.chercher(q)!!.extraits[0].cle)
    }

    @Test fun `sans reponse dans la page, rien n'est cite`() =
        assertNull(Recherche { _, _, _ -> wiki(Triple("Mont Truc", "Le mont Truc est une montagne des Alpes, dans le massif du Machin.", false)) }.chercher(Demandes.lire("Quelle est la hauteur du mont Truc ?")!!))

    private fun web(vararg r: Pair<String, String>) = JSONObject().put("results", JSONArray(r.map { (u, s) -> JSONObject().put("url", u).put("title", "Titre").put("snippet", s).put("published_at", "2026-12-01T10:00:00Z") })).toString()

    @Test fun `une recherche sur Internet n'envoie que la question`() {
        var envoye = ""; var entetes = emptyMap<String, String>()
        val t = Recherche { u, corps, e -> assertTrue(u.startsWith("https://")); envoye = corps!!; entetes = e
            web("https://www.exemple.fr/pain" to "Le prix du pain est de 1,10 €.", "https://www.exemple.fr/autre" to "Le prix du pain a monté de 0,10 €.", "http://faux.fr" to "Le prix du pain est de 5 €.", "https://autre.fr/p" to "Le prix du pain est de 1,12 € à Rennes.") }
            .chercher(Demande(Ou.INTERNET, "prix du pain", false))!!
        assertEquals(setOf("query", "max_results", "snippet_max_length", "exclude_domains"), JSONObject(envoye).keySet())
        assertEquals("prix du pain", JSONObject(envoye).getString("query"))
        assertEquals(setOf("X-Keenable-Title"), entetes.keys)
        assertEquals(listOf("exemple.fr", "autre.fr"), t.extraits.map { it.site })
        assertEquals(LocalDate.of(2026, 12, 1), t.extraits[0].date)
    }

    @Test fun `une reponse illisible ou un service en panne s'explique`() {
        for (r in listOf(Recherche { _, _, _ -> "<html>" }, Recherche { _, _, _ -> throw SansReponse("Pas de connexion à Internet.") }))
            try { r.chercher(Demande(Ou.INTERNET, "prix du pain", false)); fail() } catch (e: SansReponse) { assertTrue(e.message!!.endsWith(".")) }
        assertNull(Recherche { _, _, _ -> "{}" }.chercher(Demande(Ou.WIKIPEDIA, "Qui était Machin ?", false)))
    }

    // -- Vérifier et garder -------------------------------------------------------------------------------------------

    @Test fun `un nombre ou un nom absent de l'extrait est signale`() {
        val extrait = "Le mont Truc culmine à 3 210 mètres dans les Alpes."
        assertEquals(emptyList<String>(), Controle.inconnus("Le mont Truc mesure 3\u202f210 mètres. Il est dans les Alpes.", extrait, ""))
        assertEquals(listOf("3 310", "Pyrénées"), Controle.inconnus("Le mont Truc mesure 3 310 mètres, dans les Pyrénées.", extrait, ""))
        // Chaque nombre compte pour lui-même, quel que soit ce qui le suit.
        assertEquals(emptyList<String>(), Controle.inconnus("La version 17 est sortie le 16 juin 2026. Elle coûte 8,5 €.", "Version 17, released June 16, 2026. 3 modèles, 8,50 €.", ""))
        assertEquals(listOf("152"), Controle.inconnus("Il coûte 152 €.", "Il coûte 1,52 €.", ""))
        assertNull(Controle.mise(emptyList()))
        assertEquals("À vérifier\u00a0: «\u00a03 310\u00a0» n'est pas dans l'extrait.", Controle.mise(listOf("3 310")))
    }

    @Test fun `une discussion gardee retrouve ses pages`() {
        val f = dossier.newFolder()
        val pages = listOf(Extrait("Mont Truc", "Wikipédia", "https://fr.wikipedia.org/wiki/Mont_Truc", "Il culmine à 3 210 mètres.", LocalDate.of(2026, 12, 1), "Il culmine à 3 210 mètres."), Extrait("Autre", "exemple.fr", "https://exemple.fr", "Texte."))
        Memoire(f).run { noter(1, "Hauteur du mont Truc ?", "3 210 mètres", pages = pages); noter(1, "Merci", "De rien") }
        val d = Memoire(f).discussion(1)!!
        assertEquals(pages, d.tours[0].pages)
        assertTrue(d.tours[1].pages.isEmpty())
    }

    @Test fun `la consigne ne ment pas sur Internet`() {
        assertTrue("sans Internet" in PocheViewModel.consigne())
        assertFalse("Internet" in PocheViewModel.consigne(internet = true))
    }
}
