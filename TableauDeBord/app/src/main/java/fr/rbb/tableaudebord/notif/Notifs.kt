package fr.rbb.tableaudebord.notif

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import fr.rbb.tableaudebord.R
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.tempo.Couleur
import fr.rbb.tableaudebord.tempo.EtatTempo
import fr.rbb.tableaudebord.ui.MainActivity
import fr.rbb.tableaudebord.ui.heureLisible
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ce que l'utilisateur veut recevoir (page Plus → Notifications). */
class ReglagesNotifs(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_notifs", Context.MODE_PRIVATE)

    var resume: Boolean
        get() = prefs.getBoolean("resume", true)
        set(v) = prefs.edit().putBoolean("resume", v).apply()

    /** "rouge_blanc" (par défaut), "rouge", "toujours" ou "aucune". */
    var tempo: String
        get() = prefs.getString("tempo", "rouge_blanc") ?: "rouge_blanc"
        set(v) = prefs.edit().putString("tempo", v).apply()

    var releve: Boolean
        get() = prefs.getBoolean("releve", true)
        set(v) = prefs.edit().putBoolean("releve", v).apply()

    /** Date (AAAA-MM-JJ) du dernier résumé du matin envoyé : un seul par jour. */
    var resumeEnvoyeLe: String?
        get() = prefs.getString("resume_envoye_le", null)
        set(v) = prefs.edit().putString("resume_envoye_le", v).apply()

    /** Rappels du suivi administratif (contrats, papiers, santé, colis). */
    var suivi: Boolean
        get() = prefs.getBoolean("suivi", true)
        set(v) = prefs.edit().putBoolean("suivi", v).apply()

    /** « Ce que fait Claude » : une notification quand Claude ajoute ou modifie quelque chose. */
    var claude: Boolean
        get() = prefs.getBoolean("claude", true)
        set(v) = prefs.edit().putBoolean("claude", v).apply()

    var permissionDemandee: Boolean
        get() = prefs.getBoolean("permission_demandee", false)
        set(v) = prefs.edit().putBoolean("permission_demandee", v).apply()
}

object Notifs {
    const val CANAL_RESUME = "resume_du_matin"
    const val CANAL_TEMPO = "tempo"
    const val CANAL_RELEVE = "releve"
    const val CANAL_SUIVI = "suivi"
    const val CANAL_MAJ = "maj"
    const val CANAL_ENVOIS = "envois"
    const val CANAL_PLANNING = "planning"
    /** Ancien canal unique, remplacé par les deux suivants (l'importance d'un canal ne peut plus changer). */
    private const val CANAL_CLAUDE_ANCIEN = "ce_que_fait_claude"
    /** Ce que fait Claude, pour info : discret, sans son. */
    const val CANAL_CLAUDE = "claude_infos"
    /** Ce que fait Claude et qui demande d'agir : visible, avec son. */
    const val CANAL_CLAUDE_ACTION = "claude_a_faire"

    private const val ID_RESUME = 1
    private const val ID_TEMPO = 2
    private const val ID_RELEVE = 3
    private const val ID_SUIVI = 4
    private const val ID_MAJ = 5
    private const val ID_REGLAGES_CLAUDE = 6
    private const val ID_PLANNING = 41
    private const val ID_CLAUDE = 42
    private const val ID_CLAUDE_ACTION = 43

    private val formatJour = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)

    /** Catégories visibles dans les paramètres Android de l'appli. */
    fun creerCanaux(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CANAL_RESUME, "Résumé du matin", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tâches, rendez-vous, échéances et Tempo du jour, après le tri de Claude."
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_TEMPO, "Jours Tempo EDF", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Couleur Tempo du lendemain, dès sa publication (vers 11h)."
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_MAJ, "Mises à jour de l'appli", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Nouvelle version publiée par GitHub, installation à confirmer, version installée."
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_ENVOIS, "Mails préparés par Claude", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Mail prêt à envoyer (à confirmer dans l'appli), mail envoyé, envoi raté."
            },
        )
        nm.deleteNotificationChannel(CANAL_CLAUDE_ANCIEN)
        nm.createNotificationChannel(
            NotificationChannel(CANAL_CLAUDE, "Claude : pour info", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Tâches, rendez-vous, dossiers, factures, planning… ajoutés ou modifiés par Claude (sans son)"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_CLAUDE_ACTION, "Claude : à faire", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Ce que Claude a fait et qui demande ta réaction : tâche pour aujourd'hui ou demain, relance, alerte bancaire"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_PLANNING, "Planning : conflits", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Deux choses prévues en même temps dans le planning"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_SUIVI, "À anticiper", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Contrat à résilier avant reconduction, papier à renouveler, ordonnance, retour de colis, remboursement en retard."
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_RELEVE, "Relève La Poste", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Problème lors de la relève de la boîte laposte.net."
            },
        )
    }

    fun autorisees(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ouvrirAppli(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @android.annotation.SuppressLint("MissingPermission")
    private fun envoyer(context: Context, id: Int, n: NotificationCompat.Builder) {
        if (!autorisees(context)) return
        NotificationManagerCompat.from(context).notify(id, n.build())
    }

    // ---------------------------------------------------------------------------
    // Résumé du matin
    // ---------------------------------------------------------------------------

    /** Lignes du résumé : retards, tâches du jour, rendez-vous, échéances de demain, Tempo, conseil. */
    fun lignesResume(
        vue: VueTableau,
        agenda: List<EvenementAgenda>,
        tempo: EtatTempo?,
        alertesFinance: List<fr.rbb.tableaudebord.data.AlerteFinance> = emptyList(),
        rappels: List<fr.rbb.tableaudebord.data.RappelSuivi> = emptyList(),
        meteo: fr.rbb.tableaudebord.meteo.PrevisionMeteo? = null,
    ): List<String> {
        val l = mutableListOf<String>()
        meteo?.let { p ->
            val j = p.jour(LocalDate.now()) ?: return@let
            val point = fr.rbb.tableaudebord.meteo.PhraseMeteo.points(p, LocalDate.now(), java.time.LocalTime.now()).firstOrNull()
            l += "${fr.rbb.tableaudebord.meteo.Wmo.emoji(j.code)} ${p.ville.nom} : ${fr.rbb.tableaudebord.meteo.Wmo.libelle(j.code)}, " +
                "${Math.round(j.min)}° à ${Math.round(j.max)}°" + (point?.let { " — " + it.removeSuffix(".") } ?: "")
        }
        val aTraiter = vue.aTraiter
        aTraiter.filter { (joursRestants(it.echeanceEffective) ?: 1) < 0 }.take(3).forEach {
            l += "🔴 En retard : ${it.tache.titre} (${jourLisible(it.echeanceEffective)})"
        }
        aTraiter.filter { joursRestants(it.echeanceEffective) == 0L || (it.tache.priorite == "haute" && it.echeanceEffective == null) }
            .take(3).forEach { l += "🟠 Aujourd'hui : ${it.tache.titre}" + (it.tache.action?.let { a -> " — $a" } ?: "") }
        val aujourdhui = LocalDate.now().toString()
        agenda.filter { (it.start?.dateHeure?.take(10) ?: it.start?.date) == aujourdhui }.take(3).forEach {
            l += "📅 " + (heureLisible(it.start?.dateHeure) ?: "Journée") + " — " + (it.summary ?: "(sans titre)")
        }
        val demain = vue.echeances.filter { joursRestants(it.first.jour) == 1L }.map { it.first.titre.removePrefix("⏰").trim() } +
            aTraiter.filter { joursRestants(it.echeanceEffective) == 1L }.map { it.tache.titre }
        demain.distinct().take(2).forEach { l += "⏰ Demain : $it" }
        tempo?.pourAujourdhui()?.let { (auj, dem) ->
            if (auj != Couleur.INCONNUE) {
                l += "⚡ Tempo : aujourd'hui ${auj.pastille} ${auj.nom}" + if (dem != Couleur.INCONNUE) ", demain ${dem.pastille} ${dem.nom}" else ""
            }
        }
        alertesFinance.firstOrNull()?.let { a ->
            l += "💶 " + (if (alertesFinance.size > 1) "${alertesFinance.size} alertes finance, dont : " else "Finance : ") + a.libelle +
                (a.message?.let { " — $it" } ?: "")
        }
        rappels.firstOrNull()?.let { r ->
            l += "📋 " + (if (rappels.size > 1) "${rappels.size} choses à anticiper, dont : " else "") + r.titre
        }
        vue.conseils.firstOrNull()?.let { (c, _) -> l += "💡 ${c.titre}" }
        return l
    }

    fun envoyerResume(
        context: Context,
        vue: VueTableau,
        agenda: List<EvenementAgenda>,
        tempo: EtatTempo?,
        alertesFinance: List<fr.rbb.tableaudebord.data.AlerteFinance> = emptyList(),
        rappels: List<fr.rbb.tableaudebord.data.RappelSuivi> = emptyList(),
        meteo: fr.rbb.tableaudebord.meteo.PrevisionMeteo? = null,
        /** false : la synchronisation du matin a échoué, le résumé repose sur les données déjà dans l'appli. */
        aJour: Boolean = true,
    ) {
        val lignes = (if (aJour) emptyList() else listOf("⚠️ Synchronisation impossible ce matin : voici les données déjà dans l'appli")) +
            lignesResume(vue, agenda, tempo, alertesFinance, rappels, meteo)
        val nbTaches = vue.aTraiter.count { (joursRestants(it.echeanceEffective) ?: 1) <= 0 }
        val nbRdv = agenda.count { (it.start?.dateHeure?.take(10) ?: it.start?.date) == LocalDate.now().toString() }
        val titre = "Ta journée · " + formatJour.format(LocalDate.now())
        val resume = listOfNotNull(
            nbTaches.takeIf { it > 0 }?.let { "$it à faire" },
            nbRdv.takeIf { it > 0 }?.let { "$it rendez-vous" },
            tempo?.pourAujourdhui()?.first?.takeIf { it != Couleur.INCONNUE }?.let { "Tempo ${it.nom.lowercase()}" },
        ).joinToString(" · ").ifEmpty { "Rien d'urgent aujourd'hui" }
        val style = NotificationCompat.InboxStyle().setBigContentTitle(titre).setSummaryText(resume)
        (lignes.ifEmpty { listOf("Rien d'urgent aujourd'hui. Bonne journée !") }).take(7).forEach { style.addLine(it) }
        if (lignes.size > 7) style.addLine("… et ${lignes.size - 7} autre(s) dans l'appli")
        envoyer(
            context,
            ID_RESUME,
            NotificationCompat.Builder(context, CANAL_RESUME)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(lignes.firstOrNull() ?: resume)
                .setSubText(resume)
                .setStyle(style)
                .setContentIntent(Cible.intent(context, "aujourdhui"))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER),
        )
    }

    // ---------------------------------------------------------------------------
    // Tempo
    // ---------------------------------------------------------------------------

    /** Faut-il prévenir pour cette couleur de demain, selon le réglage ? */
    fun tempoANotifier(mode: String, demain: Couleur): Boolean = when (mode) {
        "toujours" -> demain != Couleur.INCONNUE
        "rouge" -> demain == Couleur.ROUGE
        "aucune" -> false
        else -> demain == Couleur.ROUGE || demain == Couleur.BLANC
    }

    /** (titre, texte détaillé) de l'alerte Tempo pour demain. */
    fun texteTempo(demain: Couleur, etat: EtatTempo): Pair<String, String> {
        val jour = runCatching { formatJour.format(LocalDate.parse(etat.demain)) }.getOrDefault("demain")
        val restants = etat.restants(demain)?.let { " Il reste $it jour(s) ${demain.nom.lowercase()}(s) dans la saison." } ?: ""
        return when (demain) {
            Couleur.ROUGE -> "🔴 Demain jour ROUGE Tempo" to
                "$jour : heures pleines de 6h à 22h au tarif le plus cher de l'année. " +
                "Lance lave-linge, lave-vaisselle et sèche-linge avant 6h ou après 22h, " +
                "baisse le chauffage électrique d'1 à 2 °C et évite le four aux heures pleines.$restants"
            Couleur.BLANC -> "⚪ Demain jour BLANC Tempo" to
                "$jour : heures pleines de 6h à 22h plus chères qu'un jour bleu. " +
                "Décale si possible les gros appareils après 22h.$restants"
            Couleur.BLEU -> "🔵 Demain jour BLEU Tempo" to
                "$jour : tarif le plus bas, bon moment pour les lessives et le gros électroménager.$restants"
            Couleur.INCONNUE -> "Tempo" to "Couleur de demain pas encore publiée."
        }
    }

    fun envoyerTempo(context: Context, demain: Couleur, etat: EtatTempo) {
        val (titre, texte) = texteTempo(demain, etat)
        envoyer(
            context,
            ID_TEMPO,
            NotificationCompat.Builder(context, CANAL_TEMPO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(texte)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
                .setColor(
                    when (demain) {
                        Couleur.ROUGE -> 0xFFC62828.toInt()
                        Couleur.BLANC -> 0xFF757575.toInt()
                        else -> 0xFF1565C0.toInt()
                    },
                )
                .setContentIntent(Cible.intent(context, "aujourdhui"))
                .setAutoCancel(true)
                .setPriority(if (demain == Couleur.ROUGE) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT),
        )
    }

    // ---------------------------------------------------------------------------
    // Suivi administratif
    // ---------------------------------------------------------------------------

    /** Conflits du planning (chevauchements, ou signalés par Claude) : une notification pour tous les nouveaux. */
    /**
     * Ce que Claude vient d'ajouter ou de modifier, en deux niveaux :
     * - ce qui demande d'agir : une notification visible par chose (3 au plus, sinon regroupées), qui ouvre l'endroit concerné ;
     * - le reste : une seule notification discrète, remplacée à chaque fois.
     */
    fun envoyerNouveautes(context: Context, lignes: List<fr.rbb.tableaudebord.data.LigneNouveaute>) {
        val (actions, infos) = lignes.partition { it.action }
        if (actions.size in 1..3) {
            actions.forEach { l ->
                envoyer(
                    context,
                    ("claude:" + l.texte).hashCode(),
                    NotificationCompat.Builder(context, CANAL_CLAUDE_ACTION)
                        .setSmallIcon(R.drawable.ic_notif)
                        .setContentTitle("✦ Claude : à faire")
                        .setContentText(l.texte)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(l.texte))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setContentIntent(Cible.intent(context, l.cible ?: "aujourdhui"))
                        .setAutoCancel(true),
                )
            }
        } else if (actions.isNotEmpty()) {
            envoyerGroupe(context, ID_CLAUDE_ACTION, CANAL_CLAUDE_ACTION, "✦ Claude : ${actions.size} choses à faire", actions)
        }
        if (infos.isNotEmpty()) {
            envoyerGroupe(context, ID_CLAUDE, CANAL_CLAUDE, fr.rbb.tableaudebord.data.Nouveautes.titre(infos.map { it.texte }), infos)
        }
    }

    private fun envoyerGroupe(context: Context, id: Int, canal: String, titre: String, lignes: List<fr.rbb.tableaudebord.data.LigneNouveaute>) {
        val style = NotificationCompat.InboxStyle().setBigContentTitle(titre)
        lignes.take(6).forEach { style.addLine(it.texte) }
        if (lignes.size > 6) style.addLine("… et ${lignes.size - 6} autre(s)")
        envoyer(
            context,
            id,
            NotificationCompat.Builder(context, canal)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(lignes.first().texte)
                .setStyle(if (lignes.size == 1) NotificationCompat.BigTextStyle().bigText(lignes[0].texte) else style)
                .setContentIntent(Cible.intent(context, Cible.commune(lignes.map { it.cible }, "aujourdhui")))
                .setAutoCancel(true),
        )
    }

    fun envoyerConflits(context: Context, textes: List<String>) {
        if (textes.isEmpty()) return
        val titre = if (textes.size == 1) "⚠️ Conflit dans ton planning" else "⚠️ ${textes.size} conflits dans ton planning"
        val style = NotificationCompat.InboxStyle().setBigContentTitle(titre)
        textes.take(6).forEach { style.addLine(it) }
        envoyer(
            context,
            ID_PLANNING,
            NotificationCompat.Builder(context, CANAL_PLANNING)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(textes.first())
                .setStyle(if (textes.size == 1) NotificationCompat.BigTextStyle().bigText(textes[0]) else style)
                .setContentIntent(Cible.intent(context, "agenda"))
                .setAutoCancel(true),
        )
    }

    fun envoyerRappelsSuivi(context: Context, rappels: List<fr.rbb.tableaudebord.data.RappelSuivi>) {
        val titre = if (rappels.size == 1) rappels[0].categorie.icone + " " + rappels[0].titre else "📋 ${rappels.size} choses à anticiper"
        val style = NotificationCompat.InboxStyle().setBigContentTitle(titre)
        rappels.take(6).forEach { style.addLine(it.categorie.icone + " " + it.titre + (it.date?.let { d -> " · " + jourLisible(d) } ?: "")) }
        if (rappels.size > 6) style.addLine("… et ${rappels.size - 6} autre(s) : page Plus → Suivi administratif")
        envoyer(
            context,
            ID_SUIVI,
            NotificationCompat.Builder(context, CANAL_SUIVI)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(if (rappels.size == 1) rappels[0].detail else rappels.joinToString(" · ") { it.titre })
                .setStyle(if (rappels.size == 1) NotificationCompat.BigTextStyle().bigText(rappels[0].detail) else style)
                .setContentIntent(Cible.intent(context, "suivi"))
                .setAutoCancel(true),
        )
    }

    // ---------------------------------------------------------------------------
    // Mises à jour
    // ---------------------------------------------------------------------------

    /** Nouvelle version disponible ([numero]) ou installation à confirmer ([confirmer]). */
    fun envoyerMaj(context: Context, numero: Int?, notes: String?, confirmer: Intent?) {
        val titre = if (confirmer != null) "Mise à jour prête : touche pour installer" else "Nouvelle version n°$numero disponible"
        val texte = if (confirmer != null) "Android demande ta confirmation pour installer la nouvelle version."
        else (notes?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: "Page Plus → Mises à jour pour l'installer.")
        val action = if (confirmer != null) {
            PendingIntent.getActivity(context, 7, confirmer, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } else {
            ouvrirAppli(context)
        }
        envoyer(
            context,
            ID_MAJ,
            NotificationCompat.Builder(context, CANAL_MAJ)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(titre)
                .setContentText(texte)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
                .setContentIntent(action)
                .setAutoCancel(true),
        )
    }

    private fun idEnvoi(e: fr.rbb.tableaudebord.model.EnvoiMail) = ("envoi:" + e.id).hashCode()

    private fun destinataires(e: fr.rbb.tableaudebord.model.EnvoiMail) =
        (e.a + e.cc).take(2).joinToString(", ") + if (e.a.size + e.cc.size > 2) "…" else ""

    fun envoyerMailAConfirmer(context: Context, e: fr.rbb.tableaudebord.model.EnvoiMail) = envoyer(
        context, idEnvoi(e),
        NotificationCompat.Builder(context, CANAL_ENVOIS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Mail à confirmer : " + e.objet)
            .setContentText("À ${destinataires(e)} · ${if (e.boite == "laposte") "La Poste" else "Gmail"}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("À ${destinataires(e)}\n" + e.corps.take(300)))
            .setContentIntent(Cible.intent(context, "mails"))
            .setAutoCancel(true),
    )

    fun envoyerMailEnvoye(context: Context, e: fr.rbb.tableaudebord.model.EnvoiMail) = envoyer(
        context, idEnvoi(e),
        NotificationCompat.Builder(context, CANAL_ENVOIS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Mail envoyé : " + e.objet)
            .setContentText("À ${destinataires(e)}, depuis ${if (e.boite == "laposte") "La Poste" else "Gmail"}")
            .setContentIntent(Cible.intent(context, "mails"))
            .setAutoCancel(true),
    )

    fun envoyerMailRate(context: Context, e: fr.rbb.tableaudebord.model.EnvoiMail, raison: String) = envoyer(
        context, idEnvoi(e),
        NotificationCompat.Builder(context, CANAL_ENVOIS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Mail pas envoyé : " + e.objet)
            .setContentText(raison)
            .setStyle(NotificationCompat.BigTextStyle().bigText(raison))
            .setContentIntent(Cible.intent(context, "mails"))
            .setAutoCancel(true),
    )

    /** Claude a changé des réglages de l'appli à ta demande (fichier reglages-claude-*.json dans Drive). */
    fun envoyerReglagesClaude(context: Context, texte: String) {
        envoyer(
            context,
            ID_REGLAGES_CLAUDE,
            NotificationCompat.Builder(context, CANAL_MAJ)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Claude a changé tes réglages")
                .setContentText(texte)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texte + "\nPlus → Réglages par Claude pour revenir en arrière."))
                .setContentIntent(Cible.intent(context, "reglages_claude"))
                .setAutoCancel(true),
        )
    }

    fun envoyerMajInstallee(context: Context, numero: Int) {
        envoyer(
            context,
            ID_MAJ,
            NotificationCompat.Builder(context, CANAL_MAJ)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Tableau de bord mis à jour")
                .setContentText("Version n°$numero installée.")
                .setContentIntent(ouvrirAppli(context))
                .setAutoCancel(true),
        )
    }

    // ---------------------------------------------------------------------------
    // Relève La Poste
    // ---------------------------------------------------------------------------

    fun envoyerProblemeReleve(context: Context, detail: String) {
        val texte = "$detail\nOuvre l'appli : page Plus → Boîte La Poste pour vérifier (journal de la relève)."
        envoyer(
            context,
            ID_RELEVE,
            NotificationCompat.Builder(context, CANAL_RELEVE)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Relève La Poste : problème")
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
                .setContentIntent(ouvrirAppli(context))
                .setAutoCancel(true),
        )
    }
}
