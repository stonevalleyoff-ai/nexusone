package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// « Ce que fait Claude » : après chaque synchronisation (appli ouverte ou veille de 15 minutes), l'appli compare
// tout ce que Claude a écrit (tâches, échéances, documents, conseils, cartes, avis énergie, contrats et factures,
// alertes bancaires, bulletins, planning, archivage, suivi administratif) avec la fois précédente, et envoie une
// notification qui dit ce qui est nouveau ou a changé. Les mails préparés, les réglages changés et les conflits
// du planning ont déjà leur propre notification.

/** Une chose écrite par Claude : [cle] stable, [signature] qui change quand Claude la modifie. */
data class Element(val cle: String, val signature: String, val ajout: String, val maj: String? = null)

object Nouveautes {
    private val jourCourt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRANCE)
    private val jourHeure = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.FRANCE)

    private fun jour(s: String?): String? = s?.let { runCatching { jourCourt.format(LocalDate.parse(it.take(10))) }.getOrNull() }
    private fun quand(s: String?): String? = s?.let {
        runCatching { jourHeure.format(OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault())) }.getOrNull() ?: jour(it)
    }

    fun elements(
        vue: VueTableau,
        factures: List<BlocFacture>,
        alertes: List<AlerteFinance>,
        bulletin: String?,
        planning: FichierPlanningClaude,
        archives: JournalArchives?,
        suivi: SuiviAdmin?,
    ): List<Element> {
        val l = mutableListOf<Element>()
        vue.taches.filterNot { it.terminee }.forEach { t ->
            val x = t.tache
            l += Element(
                "t:" + x.id, (x.titre + "|" + x.echeance + "|" + x.priorite),
                (if (Commun.estCommun(x.id)) "👫 Nouvelle tâche commune : " else "✅ Nouvelle tâche : ") + x.titre + (jour(x.echeance)?.let { " (pour $it)" } ?: ""),
                (if (Commun.estCommun(x.id)) "👫 Tâche commune modifiée : " else "✅ Tâche modifiée : ") + x.titre + (jour(x.echeance)?.let { " (pour $it)" } ?: ""),
            )
        }
        vue.echeances.map { it.first }.forEach { e ->
            l += Element("e:" + e.titre + "@" + e.jour, e.debut + "|" + e.fin, "📅 Ajouté à l'agenda : " + e.titre + (quand(e.debut ?: e.date)?.let { ", $it" } ?: ""))
        }
        vue.documents.map { it.first }.forEach { d ->
            l += Element("d:" + (d.driveId ?: d.titre), d.titre, "📁 Document rangé : " + d.titre)
        }
        vue.conseils.map { it.first }.forEach { c ->
            l += Element("c:" + (c.id ?: c.titre), c.titre + "|" + c.texte.orEmpty().length, "💡 Conseil : " + c.titre)
        }
        vue.contenus.cartes.forEach { k ->
            val sig = k.majLe ?: (k.titre + "|" + k.texte + "|" + k.lignes.joinToString { it.texte } + "|" + k.avancement)
            val nom = (if (Commun.estCommun(k.id)) "👫 " else "") + k.titre
            l += Element("k:" + k.id, sig, "🗂 Nouveau suivi : " + nom, "🗂 Mis à jour : " + nom + (k.avancement?.let { " ($it %)" } ?: ""))
        }
        vue.contenus.energie?.let { a ->
            l += Element("en", a.majLe ?: a.resume.orEmpty(), "⚡ Avis de Claude sur ta consommation", "⚡ Nouvel avis de Claude sur ta consommation")
        }
        factures.filter { it.statut != "resilie" }.forEach { b ->
            val nom = Factures.nom(b)
            val derniere = b.factures.maxByOrNull { it.date.orEmpty() }
            l += Element(
                "f:" + b.id,
                b.factures.size.toString() + "|" + b.montantMensuel + "|" + b.montantAnnuel + "|" + b.hausse + "|" + b.prochaineEcheance,
                "💶 Nouveau contrat : $nom",
                "💶 $nom : " + (derniere?.let { f -> (f.titre ?: "facture") + (f.montant?.let { " · %.2f €".format(Locale.FRANCE, it) } ?: "") } ?: "mis à jour"),
            )
        }
        alertes.forEach { a ->
            l += Element("a:" + (a.id ?: a.libelle), a.libelle, "🏦 " + a.libelle + (a.montant?.let { " · %.2f €".format(Locale.FRANCE, it) } ?: ""))
        }
        bulletin?.let { l += Element("s:$it", it, "💼 Bulletin de salaire analysé : " + (runCatching { java.time.YearMonth.parse(it).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRANCE)) }.getOrNull() ?: it)) }
        planning.evenements.forEach { p ->
            l += Element(
                "p:" + p.id, p.debut + "|" + p.fin + "|" + p.titre,
                "🗓 Placé dans ton planning : " + (p.titre ?: "créneau") + (quand(p.debut)?.let { ", $it" } ?: ""),
                "🗓 Déplacé : " + (p.titre ?: "créneau") + (quand(p.debut)?.let { ", $it" } ?: ""),
            )
        }
        archives?.deplacements?.forEach { d ->
            l += Element("ar:" + d.id, d.vers, "📂 Archivé : " + d.titre.ifBlank { "document" } + " → " + d.vers)
        }
        suivi?.contrats?.forEach { c -> l += Element("sc:" + c.id, c.organisme, "📋 Contrat suivi : " + c.organisme + (c.objet?.let { " ($it)" } ?: "")) }
        suivi?.resiliations?.forEach { r -> l += Element("sr:" + r.id, r.organisme, "✉️ Lettre de résiliation prête : " + r.organisme) }
        return l
    }

    /** Lignes à notifier : ce qui est apparu, et ce qui a changé quand ça a un sens de le dire. */
    fun difference(avant: Map<String, String>, apres: List<Element>): List<String> {
        val lignes = apres.mapNotNull { e ->
            val s = avant[e.cle]
            when {
                s == null -> e.ajout
                s != e.signature -> e.maj
                else -> null
            }
        }.distinct()
        // Beaucoup de documents archivés d'un coup : une seule ligne.
        val (archives, autres) = lignes.partition { it.startsWith("📂 Archivé") }
        return autres + if (archives.size > 3) listOf("📂 ${archives.size} documents archivés par thème") else archives
    }

    /** Titre de la notification. */
    fun titre(lignes: List<String>): String = if (lignes.size == 1) "✦ Claude" else "✦ Claude : ${lignes.size} nouveautés"
}

class DepotNouveautes(private val app: TdbApp) {
    private val prefs = app.getSharedPreferences("tdb_nouveautes", Context.MODE_PRIVATE)
    private val verrou = Mutex()
    private val carte = MapSerializer(String.serializer(), String.serializer())

    /** Compare à la fois précédente et notifie ce que Claude a fait. La toute première fois : retient sans notifier. */
    suspend fun verifier() = verrou.withLock {
        val elements = Nouveautes.elements(
            vue = app.depot.vueMaintenant(),
            factures = app.factures.etat.value.fichier?.blocs.orEmpty(),
            alertes = app.analyse.etat.value.nonLues,
            bulletin = app.salaires.etat.value.analyse?.dernier?.mois,
            planning = app.planning.claude.value,
            archives = app.archives.etat.value.journal,
            suivi = app.suivi.etat.value.suivi,
        )
        val avant = prefs.getString("photo", null)?.let { runCatching { JsonTdb.decodeFromString(carte, it) }.getOrNull() }
        val apres = elements.associate { it.cle to it.signature }
        if (avant != null && app.reglagesNotifs.claude) {
            val lignes = Nouveautes.difference(avant, elements)
            if (lignes.isNotEmpty()) fr.rbb.tableaudebord.notif.Notifs.envoyerNouveautes(app, Nouveautes.titre(lignes), lignes)
        }
        // On garde aussi ce qui a disparu depuis peu (tâche cochée puis rétablie, carte qui revient) : pas de fausse nouveauté.
        val garde = (avant.orEmpty() + apres).entries.toList().takeLast(1500).associate { it.key to it.value }
        prefs.edit().putString("photo", JsonTdb.encodeToString(carte, garde)).apply()
    }
}
