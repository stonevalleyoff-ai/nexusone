package fr.rbb.tableaudebord.data

import org.junit.Assert.assertTrue
import org.junit.Test

/** Le relais envoie la consigne au tri en un message de 64 Kio au plus : garder de la marge. */
class ConsignesTailleTest {
    @Test
    fun triDuMatinTientDansUnMessage() {
        val t = Consignes.triGmail("x".repeat(33), "y".repeat(33), relais = true)
        val octets = t.toByteArray(Charsets.UTF_8).size
        println("tri du matin : $octets octets")
        assertTrue("$octets octets", octets < 56_000)
        assertTrue(t.contains("7 sexies") && t.contains("#tdb-claude"))
        assertTrue(Consignes.question("q", "x").contains("planning-claude.json"))
    }
}
