package fr.rbb.tableaudebord.courrier

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.time.ZoneId
import java.util.Properties
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility

/** Réglages d'une boîte IMAP (le mot de passe est à part, dans le coffre). */
data class CompteMail(
    val boite: String,
    val adresse: String,
    val serveur: String,
    val port: Int = 993,
    /** false seulement pour les tests (serveur local sans TLS). */
    val ssl: Boolean = true,
)

/** Une pièce jointe repérée dans un mail ; [partie] = chemin dans le mail (« 2 », « 1.3 »). */
data class Piece(val partie: String, val nom: String?, val type: String?, val taille: Long)

/** Un mail lu en entier (relève des nouveaux mails). */
data class MailLu(
    val uid: Long,
    val dossier: String,
    val messageId: String?,
    val de: String?,
    val deNom: String?,
    val a: String?,
    val objet: String?,
    val date: String?,
    val texte: String,
    val pieces: List<Piece>,
)

/** Un mail résumé (index du rattrapage : sans le texte). */
data class MailIndexe(
    val uid: Long,
    val dossier: String,
    val de: String?,
    val deNom: String?,
    val objet: String?,
    val date: String?,
    val pieces: List<Piece>,
)

/**
 * Accès IMAP en lecture, plus le déplacement d'un mail vers un dossier.
 * Rien n'est jamais marqué comme lu (lecture en BODY.PEEK) ni supprimé.
 */
class Imap(
    private val compte: CompteMail,
    motDePasse: String,
    /** Pour les tests : journal des échanges IMAP. */
    trace: java.io.PrintStream? = null,
) : Closeable {

    private val protocole = if (compte.ssl) "imaps" else "imap"

    private val session: Session = Session.getInstance(
        Properties().apply {
            put("mail.store.protocol", protocole)
            put("mail.$protocole.host", compte.serveur)
            put("mail.$protocole.port", compte.port.toString())
            put("mail.$protocole.connectiontimeout", "20000")
            put("mail.$protocole.timeout", "60000")
            put("mail.$protocole.writetimeout", "60000")
            put("mail.$protocole.peek", "true")
            if (compte.ssl) {
                put("mail.imaps.ssl.enable", "true")
                put("mail.imaps.ssl.checkserveridentity", "true")
            }
            put("mail.mime.decodefilename", "true")
        },
    )

    init {
        if (trace != null) {
            session.debug = true
            session.debugOut = trace
        }
    }

    private val store: IMAPStore = (session.getStore(protocole) as IMAPStore).apply {
        connect(compte.serveur, compte.port, compte.adresse, motDePasse)
    }

    override fun close() {
        runCatching { store.close() }
    }

    /** La connexion répond-elle encore ? Sinon, une erreur vient du réseau et pas du mail lui-même. */
    val connecte: Boolean get() = runCatching { store.isConnected }.getOrDefault(false)

    /** Dossiers à relever : tout sauf corbeille, indésirables, envoyés, brouillons et quarantaine. */
    fun dossiers(): List<String> =
        store.defaultFolder.list("*")
            .filter { (it.type and Folder.HOLDS_MESSAGES) != 0 }
            .map { it.fullName }
            .filterNot { exclu(it) }

    /** (UIDVALIDITY, plus grand UID actuel) d'un dossier. */
    fun etat(dossier: String): Pair<Long, Long> = ouvrir(dossier, Folder.READ_ONLY).useDossier { f ->
        // Certains serveurs ne donnent pas UIDNEXT : on prend alors l'UID du dernier mail.
        val parUidNext = f.uidNext - 1
        val maxUid = if (parUidNext >= 0) {
            parUidNext
        } else if (f.messageCount > 0) {
            f.getUID(f.getMessage(f.messageCount))
        } else {
            0L
        }
        f.uidValidity to maxUid
    }

    /**
     * Les mails d'UID > [apresUid] (au plus [max]), lus en entier, avec le contenu des pièces
     * que [garder] retient (les autres sont seulement listées).
     */
    fun lireNouveaux(
        dossier: String,
        apresUid: Long,
        max: Int,
        garder: (Piece) -> Boolean,
    ): List<Pair<MailLu, Map<String, ByteArray>>> = ouvrir(dossier, Folder.READ_ONLY).useDossier { f ->
        val messages = f.getMessagesByUID(apresUid + 1, UIDFolder.LASTUID).filterNotNull()
            .filter { f.getUID(it) > apresUid } // « n:* » renvoie le dernier mail même s'il est plus ancien
            .sortedBy { f.getUID(it) }
            .take(max)
        val resultat = mutableListOf<Pair<MailLu, Map<String, ByteArray>>>()
        var octets = 0L
        for (m in messages) {
            // Lot coupé quand les pièces jointes pèsent trop lourd pour la mémoire : la suite au lot suivant.
            if (resultat.isNotEmpty() && octets > MAX_OCTETS_PAR_LOT) break
            val uid = f.getUID(m)
            resultat += try {
                val pieces = mutableListOf<Piece>()
                val texte = StringBuilder()
                parcourir(m, "", pieces, texte)
                // En-têtes lus avant les pièces : une coupure pendant un téléchargement ne doit pas donner
                // un mail sans expéditeur ni objet.
                val mail = lu(m, uid, dossier, texte.toString(), pieces)
                val contenus = linkedMapOf<String, ByteArray>()
                for (p in pieces.filter(garder)) {
                    try {
                        contenu(m, p.partie)?.let { contenus[p.partie] = it }
                    } catch (e: Exception) {
                        // Coupure : le lot est refait. Pièce abîmée : elle reste listée, sans contenu.
                        if (!f.isOpen || !connecte) throw e
                    }
                }
                octets += contenus.values.sumOf { it.size.toLong() }
                mail to contenus
            } catch (e: Exception) {
                // Coupure réseau : on remonte, le lot sera refait. Mail au format cassé (souvent un spam) : relayé
                // réduit à ses en-têtes, sinon il bloquerait la relève de tous les mails suivants.
                if (!f.isOpen || !connecte) throw e
                lu(m, uid, dossier, "[mail illisible par l'appli : ${e.message ?: e.javaClass.simpleName}]", emptyList()) to emptyMap()
            }
        }
        resultat
    }

    /** Index d'un dossier par tranche : mails d'UID dans ]apresUid, jusquA]. */
    fun indexer(dossier: String, apresUid: Long, jusqua: Long, max: Int): List<MailIndexe> =
        ouvrir(dossier, Folder.READ_ONLY).useDossier { f ->
            if (jusqua <= apresUid) return@useDossier emptyList()
            val msgs = f.getMessagesByUID(apresUid + 1, jusqua).filterNotNull()
                .filter { f.getUID(it) in (apresUid + 1)..jusqua }
                .sortedBy { f.getUID(it) }
                .take(max)
                .toTypedArray()
            f.fetch(
                msgs,
                FetchProfile().apply {
                    add(FetchProfile.Item.ENVELOPE)
                    add(FetchProfile.Item.CONTENT_INFO)
                    add(UIDFolder.FetchProfileItem.UID)
                },
            )
            msgs.map { m ->
                val pieces = mutableListOf<Piece>()
                runCatching { parcourir(m, "", pieces, null) }
                val (de, nom) = expediteur(m)
                MailIndexe(f.getUID(m), dossier, de, nom, runCatching { m.subject }.getOrNull(), date(m), pieces)
            }
        }

    /** Contenu d'une pièce jointe (null si le mail ou la pièce n'existe plus). */
    fun piece(dossier: String, uid: Long, partie: String): Pair<MailLu, ByteArray>? =
        ouvrir(dossier, Folder.READ_ONLY).useDossier { f ->
            val m = f.getMessageByUID(uid) ?: return@useDossier null
            val pieces = mutableListOf<Piece>()
            parcourir(m, "", pieces, null)
            val octets = contenu(m, partie) ?: return@useDossier null
            lu(m, uid, dossier, "", pieces.filter { it.partie == partie }) to octets
        }

    /**
     * Plusieurs pièces jointes d'un même dossier, en ouvrant le dossier une seule fois.
     * Pour chaque demande (uid, partie) : le mail résumé et le contenu, ou null si introuvable.
     */
    fun pieces(dossier: String, demandes: List<Pair<Long, String>>): List<Pair<MailLu, ByteArray>?> =
        ouvrir(dossier, Folder.READ_ONLY).useDossier { f ->
            demandes.map { (uid, partie) ->
                try {
                    val m = f.getMessageByUID(uid) ?: return@map null
                    val pieces = mutableListOf<Piece>()
                    parcourir(m, "", pieces, null)
                    val retenues = pieces.filter { it.partie == partie }
                    // Trop grosse pour la mémoire du téléphone : pas envoyée.
                    if (retenues.any { it.taille > MAX_PIECE_DEMANDEE }) return@map null
                    val octets = contenu(m, partie) ?: return@map null
                    lu(m, uid, dossier, "", retenues) to octets
                } catch (e: Exception) {
                    // Coupure réseau : on remonte, rien n'est marqué fait. Mail ou pièce abîmé : introuvable.
                    if (!f.isOpen || !connecte) throw e
                    null
                }
            }
        }

    /** Déplace un mail ; crée le dossier de destination s'il n'existe pas. Renvoie false si le mail n'est plus là. */
    fun deplacer(dossier: String, uid: Long, vers: String): Boolean {
        if (dossier == vers) return true
        // Jamais vers la corbeille, les indésirables, les envoyés ou les brouillons : seule la quarantaine passe.
        if (exclu(vers) && !vers.contains("QUARANTAINE", ignoreCase = true)) return false
        val dest = store.getFolder(vers)
        if (!dest.exists() && !dest.create(Folder.HOLDS_MESSAGES)) throw MessagingException("dossier « $vers » impossible à créer")
        return ouvrir(dossier, Folder.READ_WRITE).useDossier { f ->
            val m = f.getMessageByUID(uid) ?: return@useDossier false
            if (store.hasCapability("MOVE")) {
                f.moveMessages(arrayOf(m), dest)
            } else {
                // Sans MOVE : copie, puis retrait de CE mail seulement (UID EXPUNGE si possible).
                f.copyMessages(arrayOf(m), dest)
                m.setFlag(Flags.Flag.DELETED, true)
                if (store.hasCapability("UIDPLUS")) f.expunge(arrayOf(m))
            }
            true
        }
    }

    // ---------------------------------------------------------------------------

    private fun ouvrir(nom: String, mode: Int): IMAPFolder =
        (store.getFolder(nom) as IMAPFolder).apply { open(mode) }

    private inline fun <T> IMAPFolder.useDossier(bloc: (IMAPFolder) -> T): T =
        try {
            bloc(this)
        } finally {
            runCatching { close(false) }
        }

    private fun lu(m: Message, uid: Long, dossier: String, texte: String, pieces: List<Piece>): MailLu {
        val (de, nom) = expediteur(m)
        return MailLu(
            uid = uid,
            dossier = dossier,
            messageId = runCatching { m.getHeader("Message-ID")?.firstOrNull() }.getOrNull(),
            de = de,
            deNom = nom,
            a = runCatching { m.getRecipients(Message.RecipientType.TO)?.joinToString(", ") { (it as? InternetAddress)?.address ?: it.toString() } }.getOrNull(),
            objet = runCatching { m.subject }.getOrNull(),
            date = date(m),
            texte = texte.take(MAX_TEXTE),
            pieces = pieces,
        )
    }

    private fun expediteur(m: Message): Pair<String?, String?> {
        val a = runCatching { m.from?.firstOrNull() as? InternetAddress }.getOrNull()
        return a?.address to a?.personal
    }

    private fun date(m: Message): String? =
        runCatching { (m.sentDate ?: m.receivedDate)?.toInstant()?.atZone(ZoneId.of("Europe/Paris"))?.toOffsetDateTime()?.toString() }
            .getOrNull()

    /**
     * Parcourt le mail : remplit [pieces] (vraies pièces jointes, pas les images insérées dans le texte)
     * et, si [texte] n'est pas null, le texte lisible (text/plain de préférence, sinon HTML nettoyé).
     */
    private fun parcourir(p: Part, chemin: String, pieces: MutableList<Piece>, texte: StringBuilder?) {
        // On ne lit le contenu (téléchargement) que pour les conteneurs et, en relève complète, le texte :
        // jamais pour une pièce jointe, ni rien du tout pour l'index (structure seule, déjà chargée).
        if (p.isMimeType("multipart/*")) {
            val contenu = runCatching { p.content }.getOrNull() as? Multipart ?: return
            val alternative = p.isMimeType("multipart/alternative")
            var texteTrouve = false
            for (i in 0 until contenu.count) {
                val sous = contenu.getBodyPart(i)
                val c = if (chemin.isEmpty()) "${i + 1}" else "$chemin.${i + 1}"
                // Dans une alternative, on garde la première version texte. Des suivantes, seules les pièces jointes
                // comptent (Apple Mail : texte brut, puis un ensemble HTML + PDF).
                if (alternative && texteTrouve) {
                    if (sous.isMimeType("text/*")) continue
                    if (sous.isMimeType("multipart/*")) {
                        parcourir(sous, c, pieces, null)
                        continue
                    }
                }
                val avant = texte?.length ?: 0
                parcourir(sous, c, pieces, texte)
                if (texte != null && texte.length > avant) {
                    // Une version texte vide ou illisible ne compte pas : on prendra la suivante (HTML).
                    if (texte.substring(avant).isNotBlank()) texteTrouve = true else texte.setLength(avant)
                }
            }
            return
        }
        if (p.isMimeType("message/rfc822")) {
            // Mail transféré en pièce jointe : on l'ouvre seulement en relève complète.
            val interne = if (texte != null) runCatching { p.content }.getOrNull() as? Part else null
            if (interne != null) {
                parcourir(interne, chemin.ifEmpty { "1" }, pieces, texte)
            } else {
                pieces += Piece(chemin.ifEmpty { "1" }, runCatching { p.fileName }.getOrNull() ?: "message.eml", "message/rfc822", p.size.toLong().coerceAtLeast(0))
            }
            return
        }
        val nom = runCatching { p.fileName?.let { MimeUtility.decodeText(it) } }.getOrNull()
        val disposition = runCatching { p.disposition }.getOrNull()
        val estPiece = Part.ATTACHMENT.equals(disposition, true) ||
            (nom != null && !p.isMimeType("text/plain") && !p.isMimeType("text/html"))
        if (estPiece) {
            val inline = Part.INLINE.equals(disposition, true) && p.isMimeType("image/*")
            if (!inline) pieces += Piece(chemin.ifEmpty { "1" }, nom, p.contentType?.substringBefore(';')?.lowercase(), p.size.toLong().coerceAtLeast(0))
            return
        }
        if (texte == null || texte.length >= MAX_TEXTE) return
        when {
            p.isMimeType("text/plain") -> texte.append((runCatching { p.content }.getOrNull() as? String).orEmpty()).append('\n')
            p.isMimeType("text/html") -> texte.append(htmlEnTexte((runCatching { p.content }.getOrNull() as? String).orEmpty())).append('\n')
        }
    }

    private fun contenu(m: Message, partie: String): ByteArray? {
        var p: Part = m
        for (n in partie.split('.')) {
            val c = p.content
            p = when {
                c is Multipart -> c.getBodyPart(n.toInt() - 1)
                c is Part && p.isMimeType("message/rfc822") -> {
                    val cc = c.content
                    if (cc is Multipart) cc.getBodyPart(n.toInt() - 1) else c
                }
                n == "1" -> p
                else -> return null
            }
        }
        val sortie = ByteArrayOutputStream()
        p.inputStream.use { it.copyTo(sortie) }
        return sortie.toByteArray()
    }

    companion object {
        const val MAX_TEXTE = 20_000
        private const val MAX_OCTETS_PAR_LOT = 30_000_000L
        private const val MAX_PIECE_DEMANDEE = 25_000_000L

        private val EXCLUS = Regex(
            "(?iu)(^|[/.])(trash|corbeille|[ée]l[ée]ments supprim[ée]s|deleted|spam|junk|ind[ée]sirables?|sent|envoy[ée]s?|" +
                "messages envoy[ée]s|drafts?|brouillons?|quarantaine|outbox|bo[iî]te d'envoi)$",
        )

        fun exclu(dossier: String): Boolean = EXCLUS.containsMatchIn(dossier)

        /** HTML → texte lisible, sans dépendre d'Android (testable sur la JVM). */
        fun htmlEnTexte(html: String): String =
            html
                .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>|</li>|</h[1-6]>"), "\n")
                .replace(Regex("(?s)<[^>]+>"), " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&eacute;", "é").replace("&egrave;", "è")
                .replace("&agrave;", "à").replace("&ccedil;", "ç").replace("&euro;", "€")
                .replace(Regex("&#(\\d+);")) { r -> r.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }
                .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
                .replace(Regex(" *\\n[ \\n]*"), "\n")
                .trim()
    }
}
