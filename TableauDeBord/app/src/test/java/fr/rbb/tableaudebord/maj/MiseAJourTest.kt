package fr.rbb.tableaudebord.maj

import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiseAJourTest {

    private val json = """
        [{"tag_name":"tdb-31","draft":true,"assets":[{"name":"app-romain-release.apk","browser_download_url":"u31"}]},
         {"tag_name":"tdb-30","body":"Notes 30","assets":[
            {"name":"app-deux-release.apk","browser_download_url":"d30"},
            {"name":"app-romain-release.apk","size":5,"browser_download_url":"r30"},
            {"name":"app-romain-release.apk.sha256","browser_download_url":"r30s"}]},
         {"tag_name":"tdb-29","assets":[{"name":"app-romain-release.apk","browser_download_url":"r29"}]},
         {"tag_name":"autre-99","assets":[{"name":"app-romain-release.apk","browser_download_url":"x"}]}]
    """.trimIndent()

    private val versions = JsonTdb.decodeFromString(ListSerializer(VersionGithub.serializer()), json)

    @Test
    fun choisitLaPlusRecenteDeSaVariante() {
        val m = Versions.choisir(versions, actuelle = 26, profil = "romain")!!
        assertEquals(30, m.numero) // le brouillon 31 est ignoré, « autre-99 » n'est pas une version
        assertEquals("r30", m.apk.url)
        assertEquals("r30s", m.sha256?.url)
        assertEquals("Notes 30", m.notes)
        assertEquals("d30", Versions.choisir(versions, 26, "deux")!!.apk.url)
    }

    @Test
    fun rienSiDejaAJour() {
        assertNull(Versions.choisir(versions, actuelle = 30, profil = "romain"))
        assertNull(Versions.choisir(emptyList(), 1, "romain"))
    }

    @Test
    fun empreinteSha256() {
        val h = "a".repeat(64)
        assertEquals(h, Versions.lireSha256("$h  app-romain-release.apk\n"))
        assertNull(Versions.lireSha256("rien"))
    }
}
