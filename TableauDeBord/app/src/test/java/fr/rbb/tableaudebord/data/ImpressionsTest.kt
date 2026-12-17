package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Synthese
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ImpressionsTest {

    /** L'exemple de references/formats.md, tel que Claude l'écrit (noms et adresses fictifs). */
    private val exemple = """
        {"version":1,"boite":"claude","genere_le":"2026-12-17T10:00:00+01:00","taches":[],
         "a_imprimer":[
          {"id":"cl-i-20261217-100000","titre":"Résiliation box internet","modele":"recommande",
           "motif":"À poster en recommandé avec AR avant le 20 décembre","echeance":"2026-12-19","lie_a":"cl-20261215-090000",
           "lettre":{"expediteur":["Camille Martin","12 rue des Lilas","69000 Lyon"],
                     "destinataire":["Opérateur Exemple","Service résiliation","BP 100","75000 Paris"],
                     "lieu_date":"Lyon, le 17 décembre 2026","objet":"Résiliation de mon abonnement",
                     "references":["N° client : 123456"],"recommande":true,
                     "corps":"Je vous demande de **résilier** mon abonnement.\n\nVeuillez agréer…","signature":"Camille Martin",
                     "pieces_jointes":["Copie de la pièce d'identité"]},
           "maj_le":"2026-12-17T10:00:00+01:00"},
          {"id":"cl-i-20261217-100500","titre":"Planning des repas","modele":"planning","paysage":true,
           "contenu":"# Semaine du 21 décembre\n\n| Jour | Midi | Soir |\n|---|---|---|\n| Lundi | Gratin | Soupe |\n\n## Courses\n- [ ] Poireaux\n- [x] Pâtes",
           "maj_le":"2026-12-17T10:05:00+01:00"},
          {"id":"cl-i-vide","titre":"Sans rien"},
          {"id":"cl-i-pdf","titre":"Formulaire CAF","modele":"formulaire","drive_id":"abc","pour":"deux"}
         ]}
    """.trimIndent()

    private fun synthese() = JsonTdb.decodeFromString(Synthese.serializer(), exemple)

    @Test
    fun les_documents_sont_lus_tries_et_filtres() {
        val c = Contenus.extraire(listOf("claude" to synthese()), emptySet(), LocalDate.of(2026, 12, 17), ZoneId.of("Europe/Paris"), profil = "romain")
        // Le document vide est ignoré, celui de l'autre téléphone aussi ; le plus pressé d'abord.
        assertEquals(listOf("cl-i-20261217-100000", "cl-i-20261217-100500"), c.impressions.map { it.id })
        val deux = Contenus.extraire(listOf("claude" to synthese()), setOf("cl-i-20261217-100000"), profil = "deux")
        assertEquals(listOf("cl-i-20261217-100500", "cl-i-pdf"), deux.impressions.map { it.id })
    }

    @Test
    fun la_lettre_recommandee_est_mise_en_page() {
        val lettre = synthese().aImprimer.first()
        assertTrue(Impressions.estRecommande(lettre))
        val html = Impressions.html(lettre)
        assertTrue(html.contains("Lettre recommandée avec accusé de réception"))
        assertTrue(html.contains("Objet : Résiliation de mon abonnement"))
        assertTrue(html.contains("<b>résilier</b>"))
        assertTrue(html.contains("Pièce jointe"))
        assertTrue(html.contains("size: A4;"))
        assertTrue(html.indexOf("Camille Martin") < html.indexOf("Opérateur Exemple"))
    }

    @Test
    fun un_courrier_s_envoie_par_la_poste_avec_ses_pieces() {
        val lettre = synthese().aImprimer.first()
        assertEquals("https://www.laposte.fr/lettre-recommandee-en-ligne", Impressions.lienLaPoste(lettre))
        val simple = lettre.copy(modele = "lettre", lettre = lettre.lettre?.copy(recommande = false))
        assertEquals("https://www.laposte.fr/envoi-courrier-en-ligne", Impressions.lienLaPoste(simple))
        val piece = lettre.copy(id = "piece", modele = "formulaire", lettre = null, driveId = "abc")
        val autre = piece.copy(id = "autre", lieA = "cl-autre")
        // Seuls les PDF de la même démarche partent avec la lettre ; sans démarche liée, aucun.
        assertEquals(listOf("piece"), Impressions.piecesAvec(lettre, listOf(lettre, piece, autre)).map { it.id })
        assertTrue(Impressions.piecesAvec(lettre.copy(lieA = null), listOf(piece.copy(lieA = null))).isEmpty())
    }

    @Test
    fun le_planning_donne_un_tableau_et_des_cases() {
        val planning = synthese().aImprimer[1]
        val html = Impressions.html(planning)
        assertTrue(html.contains("size: A4 landscape"))
        assertTrue(html.contains("<th>Jour</th><th>Midi</th><th>Soir</th>"))
        assertTrue(html.contains("<td>Lundi</td><td>Gratin</td><td>Soupe</td>"))
        assertTrue(html.contains("<span class=\"case\"></span>Poireaux"))
        assertTrue(html.contains("<span class=\"case\">✓</span>Pâtes"))
        assertFalse(html.contains("|---"))
        // Le contenu a déjà son titre : pas de doublon ; une liste de cases n'a pas de puces.
        assertFalse(html.contains("<h1>Planning des repas</h1>"))
        assertTrue(html.contains("<ul class=\"cases\">"))
    }

    @Test
    fun rien_de_ce_qu_ecrit_claude_ne_devient_du_code() {
        val md = Impressions.markdown("<script>alert(1)</script> & <img src=x onerror=y>\n- <b>gras</b>")
        assertFalse(md.contains("<script"))
        assertFalse(md.contains("<img"))
        assertTrue(md.contains("&lt;script&gt;"))
        assertTrue(md.contains("&amp;"))
        assertTrue(md.contains("<li>&lt;b&gt;gras&lt;/b&gt;</li>"))
    }

    @Test
    fun markdown_simple() {
        assertEquals("<h2>Titre</h2><p>Ligne 1<br>Ligne <i>2</i></p>", Impressions.markdown("## Titre\nLigne 1\nLigne *2*"))
        assertEquals("<ol><li>un</li><li>deux</li></ol>", Impressions.markdown("1. un\n2. deux"))
        assertEquals("<hr>", Impressions.markdown("---"))
        // Un astérisque isolé (prix, note) reste tel quel.
        assertEquals("<p>2 * 3 = 6</p>", Impressions.markdown("2 * 3 = 6"))
        assertEquals("Resiliation box internet", Impressions.nomFichier(synthese().aImprimer.first()))
    }
}
