package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.util.UUID

// ---------------------------------------------------------------------------
// Skills de Claude réglées dans l'appli : quand tu parles à Claude (« rappelle-moi… », « note… », « ajoute aux
// courses… »), la skill « tableau-de-bord » de ton compte Claude lit ces réglages dans Drive (skills.json) et
// applique la bonne. Le résultat revient dans synthese-claude-*.json, que l'appli affiche.
// ---------------------------------------------------------------------------

/** Les genres de skills que l'appli sait afficher. */
enum class GenreSkill(val cle: String, val nom: String, val description: String) {
    RAPPEL("rappel", "Rappel", "« Rappelle-moi de… » : un événement dans l'agenda avec une alerte à l'heure dite, ou une tâche s'il n'y a pas de moment précis."),
    NOTE("note", "Note", "« Note que… » : une ligne dans la carte du carnet, sur Aujourd'hui (ou une tâche si c'est à faire)."),
    LISTE("liste", "Liste", "« Ajoute… aux courses » : une ligne à cocher dans la carte de la liste, sur Aujourd'hui."),
    PERSO("perso", "Personnalisée", "Ta propre consigne : le résultat va dans Aujourd'hui (carte, conseil), les tâches ou l'agenda."),
    ;

    companion object {
        fun de(cle: String) = entries.firstOrNull { it.cle == cle } ?: PERSO
    }
}

@Serializable
data class Skill(
    val id: String,
    val genre: String,
    val nom: String,
    val actif: Boolean = true,
    /** Phrases qui la déclenchent dans une conversation, en minuscules (« rappelle-moi », « note »…). */
    val declencheurs: List<String> = emptyList(),
    /** Rappel : heure quand seul le jour est donné (« demain »). */
    @SerialName("heure_par_defaut") val heureParDefaut: String? = null,
    /** Note : carnet quand rien n'est précisé. */
    val carnet: String? = null,
    /** Liste : listes connues, la première est celle par défaut. */
    val listes: List<String> = emptyList(),
    /** Liste : Claude peut-il créer une liste qui n'existe pas encore ? */
    @SerialName("creer_liste") val creerListe: Boolean = true,
    /** Ce que Claude doit faire en plus (ou, pour une skill personnalisée, toute la consigne). */
    val consigne: String? = null,
    /** Claude demande-t-il confirmation avant d'écrire ? */
    val confirmer: Boolean = false,
)

/** Les cartes que Claude peut créer librement sur la page Aujourd'hui. */
@Serializable
data class ReglagesCartes(
    val actif: Boolean = true,
    /** Ce que Claude doit suivre en cartes (texte libre). */
    val sujets: String = "projets en cours, dossiers importants, démarches qui durent plusieurs jours",
    /** Nombre de cartes au plus sur la page Aujourd'hui. */
    val max: Int = 6,
)

/** Ce que l'appli écrit dans Drive (skills.json) et que la skill de Claude lit. */
@Serializable
data class FichierSkills(
    val version: Int = 1,
    @SerialName("maj_le") val majLe: String? = null,
    val skills: List<Skill> = emptyList(),
    val cartes: ReglagesCartes = ReglagesCartes(),
)

object SkillsParDefaut {
    fun liste(): List<Skill> = listOf(
        Skill(
            "rappel", GenreSkill.RAPPEL.cle, "Rappel",
            declencheurs = listOf("rappelle-moi", "fais-moi penser", "n'oublie pas de me dire", "préviens-moi"),
            heureParDefaut = "09:00",
        ),
        Skill(
            "note", GenreSkill.NOTE.cle, "Note",
            declencheurs = listOf("note", "prends note", "retiens", "garde en mémoire"),
            carnet = "Notes",
        ),
        Skill(
            "listes", GenreSkill.LISTE.cle, "Listes",
            declencheurs = listOf("ajoute à la liste", "ajoute aux courses", "mets sur la liste", "il faut acheter"),
            listes = listOf("Courses", "Cadeaux", "Bricolage"),
        ),
    )

    fun nouvelle(genre: GenreSkill): Skill = when (genre) {
        GenreSkill.RAPPEL -> Skill("s-" + court(), genre.cle, "Nouveau rappel", heureParDefaut = "09:00")
        GenreSkill.NOTE -> Skill("s-" + court(), genre.cle, "Nouveau carnet", carnet = "Idées")
        GenreSkill.LISTE -> Skill("s-" + court(), genre.cle, "Nouvelle liste", listes = listOf("Ma liste"))
        GenreSkill.PERSO -> Skill("s-" + court(), genre.cle, "Ma skill", consigne = "")
    }

    private fun court() = UUID.randomUUID().toString().take(8)
}

/**
 * Les réglages des skills : gardés sur le téléphone, envoyés dans Drive (skills.json) à chaque changement,
 * ou à la synchronisation suivante si l'envoi n'a pas pu se faire.
 */
class DepotSkills(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_skills", Context.MODE_PRIVATE)
    private val _etat = MutableStateFlow(lire())
    val etat: StateFlow<FichierSkills> = _etat.asStateFlow()

    val aEnvoyer: Boolean get() = prefs.getBoolean(CLE_SALE, true)

    private fun lire(): FichierSkills = prefs.getString(CLE, null)
        ?.let { runCatching { JsonTdb.decodeFromString(FichierSkills.serializer(), it) }.getOrNull() }
        ?: FichierSkills(skills = SkillsParDefaut.liste())

    private fun ecrire(f: FichierSkills) {
        prefs.edit().putString(CLE, JsonTdb.encodeToString(FichierSkills.serializer(), f)).putBoolean(CLE_SALE, true).apply()
        _etat.value = f
    }

    fun sauver(s: Skill) {
        val propre = Skills.nettoyer(s)
        val liste = _etat.value.skills
        ecrire(_etat.value.copy(skills = if (liste.any { it.id == propre.id }) liste.map { if (it.id == propre.id) propre else it } else liste + propre))
    }

    fun supprimer(id: String) = ecrire(_etat.value.copy(skills = _etat.value.skills.filterNot { it.id == id }))

    fun reglerCartes(c: ReglagesCartes) = ecrire(_etat.value.copy(cartes = c.copy(max = c.max.coerceIn(1, 12))))

    /** Skills et cartes d'un coup (réglages demandés par Claude dans Drive, déjà validés). */
    fun remplacer(skills: List<Skill>?, cartes: ReglagesCartes?) = ecrire(
        _etat.value.copy(
            skills = skills?.map { Skills.nettoyer(it) } ?: _etat.value.skills,
            cartes = cartes?.let { it.copy(max = it.max.coerceIn(1, 12)) } ?: _etat.value.cartes,
        ),
    )

    /** Envoie skills.json dans le dossier « Tableau de bord » (l'appli seule l'écrit ; Claude le lit). */
    suspend fun envoyer(api: GoogleApi) {
        if (!aEnvoyer) return
        prefs.edit().putBoolean(CLE_SALE, false).commit()
        try {
            val contenu = JsonTdb.encodeToString(FichierSkills.serializer(), _etat.value.copy(majLe = OffsetDateTime.now().toString()))
            val id = ecrireJsonAppli(api, Config.DOSSIER_TABLEAU_DE_BORD, FICHIER, prefs.getString(CLE_ID, null), contenu)
            prefs.edit().putString(CLE_ID, id).apply()
        } catch (e: Throwable) {
            prefs.edit().putBoolean(CLE_SALE, true).apply()
            throw e
        }
    }

    companion object {
        const val FICHIER = "skills.json"
        private const val CLE = "skills"
        private const val CLE_SALE = "skills_a_envoyer"
        private const val CLE_ID = "skills_id_drive"
    }
}

object Skills {
    /** Phrases en minuscules, sans doublon ni vide ; listes sans doublon ; consigne bornée. */
    fun nettoyer(s: Skill): Skill = s.copy(
        nom = s.nom.trim().take(40).ifEmpty { GenreSkill.de(s.genre).nom },
        declencheurs = s.declencheurs.map { it.trim().lowercase().take(60) }.filter { it.isNotEmpty() }.distinct().take(20),
        heureParDefaut = s.heureParDefaut?.let { Planning.heure(it)?.toString() },
        carnet = s.carnet?.trim()?.take(40)?.ifEmpty { null },
        listes = s.listes.map { it.trim().take(40) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(20),
        consigne = s.consigne?.trim()?.take(2000)?.ifEmpty { null },
    )

    /** « rappelle-moi, fais-moi penser » ↔ une phrase par ligne dans l'écran de réglage. */
    fun phrases(texte: String): List<String> = texte.split('\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * La skill « tableau-de-bord » à installer une fois dans le compte Claude : modèle embarqué dans l'appli
 * (assets/skill), complété avec les identifiants des dossiers Drive de ce téléphone. Rien de personnel dans le dépôt.
 */
object PaquetSkill {
    const val DOSSIER = "skill"
    const val NOM = "tableau-de-bord"

    /** Remplace les repères {{DOSSIER_TDB}} et {{DOSSIER_PJ}}. */
    fun completer(texte: String, tdb: String, pj: String): String =
        texte.replace("{{DOSSIER_TDB}}", tdb).replace("{{DOSSIER_PJ}}", pj)

    /** Écrit tableau-de-bord.zip (un dossier tableau-de-bord/ avec SKILL.md et references/) dans le cache partageable. */
    fun creer(context: Context, tdb: String = Dossiers.tdb, pj: String = Dossiers.pj): java.io.File {
        require(tdb.isNotEmpty() && pj.isNotEmpty()) { "Les dossiers Drive ne sont pas encore connus : synchronise d'abord." }
        val dossier = java.io.File(context.cacheDir, "docs").apply { mkdirs() }
        val zip = java.io.File(dossier, "$NOM.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            fun ajouter(chemin: String) {
                val enfants = context.assets.list(chemin).orEmpty()
                if (enfants.isNotEmpty()) { enfants.sorted().forEach { ajouter("$chemin/$it") }; return }
                val texte = context.assets.open(chemin).bufferedReader().use { it.readText() }
                out.putNextEntry(java.util.zip.ZipEntry(NOM + chemin.removePrefix(DOSSIER)))
                out.write(completer(texte, tdb, pj).toByteArray())
                out.closeEntry()
            }
            ajouter(DOSSIER)
        }
        return zip
    }
}
