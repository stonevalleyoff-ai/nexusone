package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.auth.GoogleAuth
import fr.rbb.tableaudebord.courrier.CompteMail
import fr.rbb.tableaudebord.model.EnvoiMail
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Date
import java.util.Properties
import javax.activation.DataHandler
import javax.mail.Message
import javax.mail.Session
import javax.mail.internet.AddressException
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

// ---------------------------------------------------------------------------
// Envoi des mails préparés par Claude. Claude écrit le mail dans synthese-claude (« envois ») ; l'appli l'affiche
// en carte sur Aujourd'hui et l'envoie quand tu touches « Envoyer », depuis Gmail (API Gmail, droit gmail.send
// demandé au premier envoi) ou depuis la boîte La Poste (serveur SMTP, mot de passe du coffre).
// Un mail confirmé de vive voix à Claude (statut « confirme ») part tout seul à la synchronisation suivante, si
// tu l'as permis. Un mail ne part jamais deux fois : son id est retenu avant l'envoi.
// ---------------------------------------------------------------------------

/** Ce qui empêche un envoi, vérifié avant tout appel réseau (testable). */
object VerifEnvoi {
    const val TAILLE_MAX = 20L * 1024 * 1024
    const val PIECES_MAX = 10

    /** Une confirmation de vive voix plus vieille que ça ne vaut plus : il faut reconfirmer. */
    val CONFIRMATION_VALABLE: Duration = Duration.ofHours(48)

    fun adresses(liste: List<String>): List<InternetAddress> = liste.map { it.trim() }.filter { it.isNotEmpty() }.map {
        InternetAddress(it, true).also { a -> if (!a.address.contains('@') || a.address.substringAfter('@').count { c -> c == '.' } == 0) throw AddressException("adresse invalide", it) }
    }

    /** null si l'envoi peut partir, sinon la raison, en français. */
    fun probleme(e: EnvoiMail): String? {
        if (e.boite != "gmail" && e.boite != "laposte") return "Boîte inconnue : ${e.boite}"
        val tous = try {
            adresses(e.a) + adresses(e.cc) + adresses(e.cci)
        } catch (x: AddressException) {
            return "Adresse invalide : ${x.ref ?: x.message}"
        }
        if (tous.isEmpty()) return "Aucun destinataire"
        if (tous.size > 20) return "Plus de 20 destinataires"
        if (e.objet.isBlank()) return "Objet vide"
        if (e.corps.isBlank() && e.piecesJointes.isEmpty()) return "Mail vide"
        if (e.piecesJointes.size > PIECES_MAX) return "Plus de $PIECES_MAX pièces jointes"
        if (e.statut == "envoye" || e.statut == "annule") return "Mail déjà ${if (e.statut == "envoye") "envoyé" else "annulé"}"
        return null
    }

    /** Un envoi confirmé de vive voix peut-il partir sans que tu touches « Envoyer » ? */
    fun confirmationValable(e: EnvoiMail, maintenant: OffsetDateTime = OffsetDateTime.now()): Boolean {
        if (e.statut != "confirme") return false
        val le = e.confirmeLe?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return false
        return !le.isAfter(maintenant.plusMinutes(5)) && Duration.between(le, maintenant) <= CONFIRMATION_VALABLE
    }

    /**
     * Sur Android, la bibliothèque mail ne trouve pas toujours ses gestionnaires (texte, multipart) : on les déclare
     * nous-mêmes, une fois, avec le chargeur de classes de l'appli.
     */
    private val gestionnaires by lazy {
        val mc = (javax.activation.CommandMap.getDefaultCommandMap() as? javax.activation.MailcapCommandMap) ?: javax.activation.MailcapCommandMap()
        mc.addMailcap("text/html;; x-java-content-handler=com.sun.mail.handlers.text_html")
        mc.addMailcap("text/xml;; x-java-content-handler=com.sun.mail.handlers.text_xml")
        mc.addMailcap("text/plain;; x-java-content-handler=com.sun.mail.handlers.text_plain")
        mc.addMailcap("multipart/*;; x-java-content-handler=com.sun.mail.handlers.multipart_mixed; x-java-fallback-entry=true")
        mc.addMailcap("message/rfc822;; x-java-content-handler=com.sun.mail.handlers.message_rfc822")
        javax.activation.CommandMap.setDefaultCommandMap(mc)
        true
    }

    /** Exécute [bloc] avec le chargeur de classes de l'appli (la bibliothèque mail y cherche ses fichiers). */
    fun <T> avecMail(bloc: () -> T): T {
        gestionnaires
        val fil = Thread.currentThread()
        val avant = fil.contextClassLoader
        fil.contextClassLoader = VerifEnvoi::class.java.classLoader
        return try { bloc() } finally { fil.contextClassLoader = avant }
    }

    /** L'erreur en clair, même quand elle n'a pas de message (cause comprise). */
    fun decrire(x: Throwable): String {
        val chaine = generateSequence(x) { it.cause }.take(4).toList()
        val avecMessage = chaine.firstOrNull { !it.message.isNullOrBlank() }
        if (avecMessage != null) return avecMessage.javaClass.simpleName + " : " + avecMessage.message
        // Pas de message : l'endroit où ça a cassé, pour pouvoir corriger.
        val ou = x.stackTrace.firstOrNull()?.let { " (" + it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber + ")" }.orEmpty()
        return x.javaClass.simpleName + ou
    }

    /** Compose le mail (texte brut + pièces jointes) ; [de] vide pour Gmail (l'adresse du compte est mise par Google). */
    fun composer(e: EnvoiMail, de: String?, pieces: List<Triple<String, String, ByteArray>>): MimeMessage = avecMail { composerBrut(e, de, pieces) }

    private fun composerBrut(e: EnvoiMail, de: String?, pieces: List<Triple<String, String, ByteArray>>): MimeMessage {
        val m = MimeMessage(Session.getInstance(Properties()))
        if (!de.isNullOrBlank()) m.setFrom(InternetAddress(de))
        m.setRecipients(Message.RecipientType.TO, adresses(e.a).toTypedArray())
        if (e.cc.isNotEmpty()) m.setRecipients(Message.RecipientType.CC, adresses(e.cc).toTypedArray())
        if (e.cci.isNotEmpty()) m.setRecipients(Message.RecipientType.BCC, adresses(e.cci).toTypedArray())
        m.setSubject(e.objet.trim(), "UTF-8")
        m.sentDate = Date()
        if (e.boite == "laposte" && !e.enReponseA.isNullOrBlank() && e.enReponseA.startsWith("<")) {
            m.setHeader("In-Reply-To", e.enReponseA)
            m.setHeader("References", e.enReponseA)
        }
        if (pieces.isEmpty()) {
            m.setText(e.corps, "UTF-8")
        } else {
            val tout = MimeMultipart()
            tout.addBodyPart(MimeBodyPart().apply { setText(e.corps, "UTF-8") })
            pieces.forEach { (nom, type, octets) ->
                tout.addBodyPart(MimeBodyPart().apply {
                    dataHandler = DataHandler(ByteArrayDataSource(octets, type))
                    setFileName(javax.mail.internet.MimeUtility.encodeText(nom, "UTF-8", null))
                    disposition = javax.mail.Part.ATTACHMENT
                    setHeader("Content-Transfer-Encoding", "base64")
                })
            }
            m.setContent(tout)
        }
        m.saveChanges()
        return m
    }

    fun octets(m: MimeMessage): ByteArray = avecMail { ByteArrayOutputStream().also { m.writeTo(it) }.toByteArray() }
}

/**
 * Mails modifiés dans l'appli. Ta version l'emporte sur celle de Claude, sauf si Claude a réécrit le mail après
 * (son `maj_le` est plus récent) ou s'il est déjà envoyé ou annulé. Une modification remet le mail « à confirmer » :
 * il ne part qu'en touchant « Envoyer ».
 */
object ModifsEnvoi {
    private fun date(s: String?) = s?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }

    /** La version de Claude est-elle plus récente que ta modification ? */
    fun claudeAPlusRecent(claude: EnvoiMail, moi: EnvoiMail): Boolean {
        val c = date(claude.majLe) ?: return false
        val m = date(moi.majLe) ?: return true
        return c.isAfter(m)
    }

    fun fusionner(claude: List<EnvoiMail>, locales: Map<String, EnvoiMail>): List<EnvoiMail> = claude.map { e ->
        val m = locales[e.id]
        when {
            m == null -> e
            e.statut == "envoye" || e.statut == "annule" -> e
            claudeAPlusRecent(e, m) -> e
            else -> m
        }
    }

    /** Ta modification, prête à être gardée : remise à confirmer, datée de maintenant. */
    fun preparer(e: EnvoiMail, maintenant: OffsetDateTime = OffsetDateTime.now()): EnvoiMail = e.copy(
        a = e.a.map { it.trim() }.filter { it.isNotEmpty() },
        cc = e.cc.map { it.trim() }.filter { it.isNotEmpty() },
        cci = e.cci.map { it.trim() }.filter { it.isNotEmpty() },
        objet = e.objet.trim(),
        corps = e.corps.trimEnd(),
        statut = "a_confirmer",
        confirmeLe = null,
        majLe = maintenant.withNano(0).toString(),
    )

    /** « a@b.fr, c@d.fr ; e@f.fr » → liste d'adresses. */
    fun liste(s: String): List<String> = s.split(',', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
}

@kotlinx.serialization.Serializable
data class FichierEnvoisModifies(
    val version: Int = 1,
    @kotlinx.serialization.SerialName("maj_le") val majLe: String? = null,
    /** Tes versions des mails préparés par Claude ; Claude les reprend telles quelles. */
    val envois: List<EnvoiMail> = emptyList(),
)

class Expediteur(private val app: TdbApp) {
    private val prefs = app.getSharedPreferences("tdb_envois", Context.MODE_PRIVATE)
    private val verrou = Mutex()

    private val _modifs = kotlinx.coroutines.flow.MutableStateFlow(lireModifs())
    /** id → ta version du mail. */
    val modifs: kotlinx.coroutines.flow.StateFlow<Map<String, EnvoiMail>> = _modifs

    private fun lireModifs(): Map<String, EnvoiMail> = prefs.getString(CLE_MODIFS, null)?.let {
        runCatching { fr.rbb.tableaudebord.model.JsonTdb.decodeFromString(FichierEnvoisModifies.serializer(), it).envois.associateBy { e -> e.id } }.getOrNull()
    }.orEmpty()

    private fun ecrireModifs(m: Map<String, EnvoiMail>) {
        val f = FichierEnvoisModifies(envois = m.values.toList())
        prefs.edit().putString(CLE_MODIFS, fr.rbb.tableaudebord.model.JsonTdb.encodeToString(FichierEnvoisModifies.serializer(), f)).apply()
        _modifs.value = m
    }

    /** Garde ta version du mail (elle remplace celle de Claude dans l'appli). */
    fun modifier(e: EnvoiMail) {
        if (dejaEnvoye(e.id)) return
        ecrireModifs(_modifs.value + (e.id to ModifsEnvoi.preparer(e)))
    }

    /** Revient à la version de Claude. */
    fun retablir(id: String) = ecrireModifs(_modifs.value - id)

    /** Les mails de Claude, avec tes modifications. */
    fun appliquer(envois: List<EnvoiMail>): List<EnvoiMail> = ModifsEnvoi.fusionner(envois, _modifs.value)

    /** Publie tes modifications dans Drive (envois-modifies.json) pour que Claude reparte de ta version. */
    suspend fun publier(api: GoogleApi, envoisClaude: List<EnvoiMail>) {
        // Plus besoin de garder une modification que Claude a reprise, ou d'un mail parti, annulé ou disparu.
        val utiles = _modifs.value.filter { (id, m) ->
            val c = envoisClaude.firstOrNull { it.id == id }
            c != null && !dejaEnvoye(id) && c.statut != "envoye" && c.statut != "annule" && !ModifsEnvoi.claudeAPlusRecent(c, m)
        }
        if (utiles.size != _modifs.value.size) ecrireModifs(utiles)
        val f = FichierEnvoisModifies(envois = utiles.values.sortedBy { it.id })
        val brut = fr.rbb.tableaudebord.model.JsonTdb.encodeToString(FichierEnvoisModifies.serializer(), f)
        val empreinte = java.security.MessageDigest.getInstance("SHA-256").digest(brut.toByteArray()).joinToString("") { "%02x".format(it) }
        val idConnu = prefs.getString(CLE_MODIFS_ID, null)
        if (empreinte == prefs.getString(CLE_MODIFS_EMPREINTE, null) && idConnu != null) return
        if (utiles.isEmpty() && idConnu == null) return
        val contenu = fr.rbb.tableaudebord.model.JsonTdb.encodeToString(FichierEnvoisModifies.serializer(), f.copy(majLe = OffsetDateTime.now().withNano(0).toString()))
        val id = ecrireJsonAppli(api, Config.DOSSIER_TABLEAU_DE_BORD, FICHIER_MODIFS, idConnu, contenu)
        prefs.edit().putString(CLE_MODIFS_ID, id).putString(CLE_MODIFS_EMPREINTE, empreinte).apply()
    }

    sealed interface Issue {
        data object Envoye : Issue
        data class Refuse(val raison: String) : Issue
        /** Gmail : il faut d'abord autoriser l'envoi (écran Google). */
        data class Autoriser(val pendingIntent: android.app.PendingIntent) : Issue
    }

    /** Un mail confirmé de vive voix à Claude part-il tout seul ? Réglé seulement sur le téléphone, jamais par Drive. */
    var confirmationParClaude: Boolean
        get() = prefs.getBoolean(CLE_PAR_CLAUDE, true)
        set(v) = prefs.edit().putBoolean(CLE_PAR_CLAUDE, v).apply()

    fun dejaEnvoye(id: String): Boolean = id in prefs.getStringSet(CLE_ENVOYES, emptySet()).orEmpty()

    private fun retenir(id: String, oui: Boolean) {
        val s = prefs.getStringSet(CLE_ENVOYES, emptySet()).orEmpty()
        // commit : écrit avant de toucher au réseau, pour qu'un plantage ne puisse pas faire partir le mail deux fois.
        prefs.edit().putStringSet(CLE_ENVOYES, if (oui) s + id else s - id).commit()
    }

    /** Envoie un mail préparé. Ne lève pas d'exception : renvoie ce qui s'est passé. */
    suspend fun envoyer(e: EnvoiMail, api: GoogleApi, auth: GoogleAuth): Issue = verrou.withLock {
        VerifEnvoi.probleme(e)?.let { return@withLock Issue.Refuse(it) }
        if (dejaEnvoye(e.id)) return@withLock Issue.Refuse("Ce mail est déjà parti")
        // Gmail : le droit d'envoyer est demandé avant de retenir l'id (sinon un refus d'autorisation le bloquerait).
        val jetonGmail = if (e.boite == "gmail") {
            when (val r = auth.autoriserEnvoi(app)) {
                is GoogleAuth.Resultat.Ok -> r.jeton
                is GoogleAuth.Resultat.ConsentementRequis -> return@withLock Issue.Autoriser(r.pendingIntent)
                is GoogleAuth.Resultat.Erreur -> return@withLock Issue.Refuse("Google : ${r.message}")
            }
        } else {
            null
        }
        val laposte = if (e.boite == "laposte") {
            app.boites.identifiantsEnvoi() ?: return@withLock Issue.Refuse("Boîte La Poste non configurée (page Plus → Boîte La Poste)")
        } else {
            null
        }
        val pieces = try {
            telechargerPieces(e, api)
        } catch (x: Exception) {
            return@withLock Issue.Refuse("Pièce jointe introuvable dans Drive (${x.message?.take(80)})")
        }
        val mime = try {
            VerifEnvoi.composer(e, laposte?.first?.adresse, pieces)
        } catch (x: Exception) {
            return@withLock Issue.Refuse("Mail impossible à composer : " + VerifEnvoi.decrire(x).take(160))
        }
        retenir(e.id, true)
        val erreur = try {
            if (jetonGmail != null) {
                api.envoyerGmail(jetonGmail, VerifEnvoi.octets(mime), e.enReponseA?.takeIf { !it.startsWith("<") })
            } else {
                envoyerSmtp(laposte!!.first, laposte.second, mime)
            }
            null
        } catch (x: fr.rbb.tableaudebord.net.ErreurApi) {
            if (x.code == 403) "Gmail refuse l'envoi : active « Gmail API » dans ton projet Google Cloud (voir le README)" else x.message
        } catch (x: Exception) {
            VerifEnvoi.decrire(x)
        }
        if (erreur != null) {
            retenir(e.id, false)
            return@withLock Issue.Refuse(erreur.take(200))
        }
        // Copie dans « Envoyés » pour La Poste (Gmail le fait tout seul) : au mieux, sans bloquer.
        if (laposte != null) runCatching { copierDansEnvoyes(laposte.first, laposte.second, mime) }
        app.depot.marquer(e.id, "fait", null, "envoyé le " + OffsetDateTime.now().withNano(0))
        fr.rbb.tableaudebord.notif.Notifs.envoyerMailEnvoye(app, e)
        Issue.Envoye
    }

    /** À la synchronisation : prévient des nouveaux mails à confirmer, envoie ceux confirmés de vive voix. */
    suspend fun traiter(envoisClaude: List<EnvoiMail>, api: GoogleApi, auth: GoogleAuth) {
        runCatching { publier(api, envoisClaude) }
        val envois = appliquer(envoisClaude)
        val vus = prefs.getStringSet(CLE_NOTIFIES, emptySet()).orEmpty()
        envois.filter { it.statut == "a_confirmer" && it.id !in vus && !dejaEnvoye(it.id) }.forEach {
            fr.rbb.tableaudebord.notif.Notifs.envoyerMailAConfirmer(app, it)
        }
        prefs.edit().putStringSet(CLE_NOTIFIES, (vus + envois.map { it.id }).toList().takeLast(200).toSet()).apply()
        if (!confirmationParClaude) return
        envois.filter { VerifEnvoi.confirmationValable(it) && !dejaEnvoye(it.id) }.forEach { e ->
            val issue = envoyer(e, api, auth)
            if (issue is Issue.Refuse) fr.rbb.tableaudebord.notif.Notifs.envoyerMailRate(app, e, issue.raison)
            if (issue is Issue.Autoriser) fr.rbb.tableaudebord.notif.Notifs.envoyerMailRate(app, e, "ouvre l'appli et touche « Envoyer » pour autoriser Gmail")
        }
    }

    private suspend fun telechargerPieces(e: EnvoiMail, api: GoogleApi): List<Triple<String, String, ByteArray>> {
        if (e.piecesJointes.isEmpty()) return emptyList()
        val dossier = File(app.cacheDir, "envois/${e.id.replace(Regex("[^A-Za-z0-9_-]"), "_")}").apply { mkdirs() }
        var total = 0L
        return e.piecesJointes.mapIndexed { i, p ->
            val f = File(dossier, "$i-" + p.driveId.replace(Regex("[^A-Za-z0-9_-]"), "_"))
            if (!f.exists()) api.telechargerVers(p.driveId, f)
            total += f.length()
            if (total > VerifEnvoi.TAILLE_MAX) throw IllegalStateException("plus de 20 Mo de pièces jointes")
            val type = p.mime ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(p.titre.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            Triple(p.titre, type, f.readBytes())
        }.also { dossier.deleteRecursively() }
    }

    private suspend fun envoyerSmtp(c: CompteMail, mdp: String, m: MimeMessage) = withContext(Dispatchers.IO) {
        val props = Properties().apply {
            put("mail.transport.protocol", "smtps")
            put("mail.smtps.host", Config.SMTP_LAPOSTE)
            put("mail.smtps.port", "465")
            put("mail.smtps.auth", "true")
            put("mail.smtps.ssl.checkserveridentity", "true")
            put("mail.smtps.connectiontimeout", "20000")
            put("mail.smtps.timeout", "60000")
            put("mail.smtps.writetimeout", "120000")
        }
        val session = Session.getInstance(props)
        val t = session.getTransport("smtps")
        try {
            t.connect(Config.SMTP_LAPOSTE, 465, c.adresse, mdp)
            VerifEnvoi.avecMail { t.sendMessage(m, m.allRecipients) }
        } finally {
            runCatching { t.close() }
        }
    }

    private suspend fun copierDansEnvoyes(c: CompteMail, mdp: String, m: MimeMessage) = withContext(Dispatchers.IO) {
        val session = Session.getInstance(Properties().apply {
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "20000")
            put("mail.imaps.timeout", "60000")
        })
        val store = session.getStore("imaps") as com.sun.mail.imap.IMAPStore
        store.connect(c.serveur, c.port, c.adresse, mdp)
        try {
            val envoyes = store.defaultFolder.list("*").map { it as com.sun.mail.imap.IMAPFolder }
                .firstOrNull { f -> f.attributes.any { it.equals("\\Sent", ignoreCase = true) } }
                ?: return@withContext
            m.setFlag(javax.mail.Flags.Flag.SEEN, true)
            VerifEnvoi.avecMail { envoyes.appendMessages(arrayOf(m)) }
        } finally {
            store.close()
        }
    }

    companion object {
        private const val CLE_ENVOYES = "envoyes"
        private const val CLE_NOTIFIES = "notifies"
        private const val CLE_PAR_CLAUDE = "confirmation_par_claude"
        private const val CLE_MODIFS = "modifs"
        private const val CLE_MODIFS_ID = "modifs_id"
        private const val CLE_MODIFS_EMPREINTE = "modifs_empreinte"
        const val FICHIER_MODIFS = "envois-modifies.json"
    }
}
