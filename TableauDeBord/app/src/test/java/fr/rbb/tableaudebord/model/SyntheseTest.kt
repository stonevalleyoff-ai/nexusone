package fr.rbb.tableaudebord.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Les synthèses sont écrites par Claude : l'appli doit tolérer les petites variations de format. */
class SyntheseTest {

    @Test
    fun lieAEnListeOuEnTexte() {
        val json = """
            {"version":1,"boite":"gmail","genere_le":"2026-11-29T06:46:00+01:00",
             "taches":[{"id":"gm-1","titre":"Payer","echeance":null,"priorite":"haute","statut":"a_faire",
                        "source":{"expediteur":"Google Play","objet":"Paiement refusé","date":"2026-11-28","fil":"1a2"}}],
             "conseils":[
               {"id":"c1","titre":"Deux tâches","texte":"…","lie_a":["gm-1","gm-2"]},
               {"id":"c2","titre":"Une tâche","texte":"…","lie_a":"gm-1"},
               {"id":"c3","titre":"Aucune","texte":"…","lie_a":null},
               {"id":"c4","titre":"Sans champ","texte":"…"}],
             "centres_interet":["assurance auto"],
             "expediteurs":[{"organisme":"Fortuneo","nb":"12","dernier":"2026-11-20","classe":"priorite"}],
             "champ_inconnu":{"a":1},
             "bilan":{"date_tri":"2026-11-29","recus":10,"libelles":{"Promos":3},"suspects":0}}
        """.trimIndent()
        val s = JsonTdb.decodeFromString(Synthese.serializer(), json)
        assertEquals("gm-1, gm-2", s.conseils[0].lieA)
        assertEquals("gm-1", s.conseils[1].lieA)
        assertNull(s.conseils[2].lieA)
        assertNull(s.conseils[3].lieA)
        assertEquals(12, s.expediteurs.single().nb)
    }
}
