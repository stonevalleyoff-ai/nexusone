package fr.rbb.tableaudebord.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** claude.ai refuse une skill dont la description dépasse 1024 caractères. */
class SkillFichierTest {
    @Test
    fun descriptionAccepteeParClaudeAi() {
        val texte = File("src/main/assets/skill/SKILL.md").readText()
        val description = texte.lineSequence().first { it.startsWith("description: ") }.removePrefix("description: ")
        assertTrue("description de ${description.length} caractères", description.length <= 1024)
        assertTrue(texte.lineSequence().any { it == "name: tableau-de-bord" })
    }
}
