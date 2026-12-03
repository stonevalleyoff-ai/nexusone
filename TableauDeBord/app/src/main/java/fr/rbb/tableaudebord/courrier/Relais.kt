package fr.rbb.tableaudebord.courrier

import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.model.Synthese
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Là où l'appli dépose les lots (Google Drive en vrai, une liste en mémoire dans les tests). */
interface StockageRelais {
    /** Renvoie l'id du fichier créé. */
    suspend fun deposerJson(nom: String, contenu: String): String
    suspend fun deposerFichier(nom: String, mime: String, octets: ByteArray): String
    /** Suppression définitive (pas de corbeille, pour ne pas occuper l'espace Drive). */
    suspend fun supprimer(id: String)

    /** Fichiers déposés dont le nom commence par [prefixe] : (id, nom). */
    suspend fun lister(prefixe: String): List<Pair<String, String>>
}

/** Mémoire du relais (préférences Android en vrai, une Map dans les tests). */
interface MemoireRelais {
    fun lire(cle: String): String?
    fun ecrire(cle: String, valeur: String?)
}

data class EtatRelais(
    val enCours: Boolean = false,
    val message: String? = null,
)

/**
 * Relais d'une boîte IMAP vers Drive, pour que le tri Claude (dans le cloud) la traite.
 *
 * Un cycle :
 * 1. applique les consignes de la dernière synthèse de la boîte (supprimer les lots traités,
 *    envoyer les pièces jointes demandées, ranger les mails dans leurs dossiers) ;
 * 2. relève les nouveaux mails de la boîte de réception (texte + pièces utiles) ;
 * 3. avance le rattrapage (index de toute la boîte, une seule fois).
 */
class Relais(
    private val compte: CompteMail,
    private val motDePasse: () -> String?,
    private val memoire: MemoireRelais,
    private val connecter: (CompteMail, String) -> Imap = { c, mdp -> Imap(c, mdp) },
    private val _etat: MutableStateFlow<EtatRelais> = MutableStateFlow(EtatRelais()),
) {
    private val verrou = Mutex()
    val etat: StateFlow<EtatRelais> = _etat.asStateFlow()

    private val b = compte.boite

    /**
     * Un cycle à la fois. [rattrapage] = false : consignes + nouveaux mails seulement (rapide, pour Actualiser).
     * [attendre] = false : si un autre cycle tourne déjà (rattrapage en arrière-plan), on n'attend pas.
     */
    suspend fun cycle(
        stockage: StockageRelais,
        synthese: Synthese?,
        rattrapage: Boolean = true,
        attendre: Boolean = true,
    ): String {
        if (!attendre && verrou.isLocked) return "${nomBoite()} : rattrapage en cours en arrière-plan"
        return verrou.withLock { cycleVerrouille(stockage, synthese, rattrapage) }
    }

    /** Le rattrapage reste-t-il à faire (ou à finir) ? */
    val rattrapageAFaire: Boolean get() = memoire.lire("ratt_etat").let { it == null || it == "a_faire" || it == "en_cours" }

    /** Délai au-delà duquel le cycle s'arrête proprement (vérifié entre deux opérations). */
    private class DelaiDepasse(val etape: String) : Exception("délai dépassé pendant : $etape")

    @Volatile private var limite = Long.MAX_VALUE

    /** Vrai si le dernier cycle a laissé du travail (délai atteint, pièces ou mails en attente, rattrapage). */
    @Volatile var resteAFaire = false
        private set
    @Volatile private var etapeCourante = ""

    /** Étape en cours : affichée dans la ligne d'état et notée dans le journal (15 dernières lignes). */
    private fun etape(texte: String) {
        etapeCourante = texte
        _etat.value = EtatRelais(enCours = true, message = "${nomBoite()} : $texte")
        val heure = java.time.LocalTime.now().withNano(0).toString()
        val journal = (memoire.lire("journal")?.split('\n').orEmpty() + "$heure  $texte").takeLast(15)
        memoire.ecrire("journal", journal.joinToString("\n"))
        verifierDelai()
    }

    private fun verifierDelai() {
        if (System.currentTimeMillis() > limite) throw DelaiDepasse(etapeCourante)
    }

    private fun etapeJournal(texte: String) {
        val heure = java.time.LocalTime.now().withNano(0).toString()
        val journal = (memoire.lire("journal")?.split('\n').orEmpty() + "$heure  $texte").takeLast(15)
        memoire.ecrire("journal", journal.joinToString("\n"))
    }

    /** Journal des dernières étapes (pour l'écran de réglage). */
    val journal: List<String> get() = memoire.lire("journal")?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private suspend fun cycleVerrouille(stockage: StockageRelais, synthese: Synthese?, avecRattrapage: Boolean): String {
        val mdp = motDePasse() ?: run {
            // Mot de passe absent ou illisible (appli restaurée, coffre Android réinitialisé) : on le dit à l'écran et
            // dans le journal, sinon la relève s'arrêterait sans aucun signe.
            val msg = "${nomBoite()} : mot de passe absent ou illisible, à ressaisir (page Plus → Boîte La Poste)."
            runCatching { etapeJournal("fin : mot de passe absent ou illisible") }
            _etat.value = EtatRelais(enCours = false, message = msg)
            return msg
        }
        limite = System.currentTimeMillis() + if (avecRattrapage) 8 * 60_000L else 3 * 60_000L
        resteAFaire = false
        etape("connexion à ${compte.adresse}…")
        val bilan = try {
            withContext(Dispatchers.IO) {
                connecter(compte, mdp).use { imap ->
                    val parties = mutableListOf<String>()
                    if (avecRattrapage) nettoyerOrphelins(stockage)
                    etape("connecté, consignes de Claude…")
                    synthese?.let { appliquer(imap, stockage, it)?.let(parties::add) }
                    releverNouveaux(imap, stockage)?.let(parties::add)
                    if (avecRattrapage) rattraper(imap, stockage)?.let(parties::add)
                    memoire.ecrire("derniere_releve", OffsetDateTime.now().toString())
                    parties.joinToString(" · ").ifEmpty { "rien de nouveau" }
                }
            }
        } catch (e: javax.mail.AuthenticationFailedException) {
            "identifiant ou mot de passe refusé (ou accès IMAP désactivé sur la boîte)"
        } catch (e: DelaiDepasse) {
            resteAFaire = true
            "relève arrêtée (trop longue) pendant : ${e.etape} — elle reprendra au prochain passage"
        } catch (e: Exception) {
            "relève interrompue pendant « $etapeCourante » : " + (e.message ?: e.javaClass.simpleName)
        } finally {
            limite = Long.MAX_VALUE
        }
        val msg = "${nomBoite()} : $bilan"
        runCatching { etapeJournal("fin : $bilan") }
        _etat.value = EtatRelais(enCours = false, message = msg)
        return msg
    }

    /** Test de connexion depuis l'écran de réglage : nombre de dossiers et de mails. */
    suspend fun tester(mdp: String): String = withContext(Dispatchers.IO) {
        try {
            connecter(compte, mdp).use { imap ->
                val dossiers = imap.dossiers()
                val total = dossiers.sumOf { runCatching { imap.etat(it).second.coerceAtLeast(0) }.getOrDefault(0) }
                "Connexion réussie : ${dossiers.size} dossiers, environ $total mails à rattraper."
            }
        } catch (e: javax.mail.AuthenticationFailedException) {
            "Identifiant ou mot de passe refusé. Vérifie aussi que l'accès IMAP est activé dans les paramètres de la boîte."
        } catch (e: Exception) {
            "Connexion impossible : " + (e.message ?: e.javaClass.simpleName)
        }
    }

    val rattrapageFini: Boolean get() = memoire.lire("ratt_etat") == "fini"
    val derniereReleve: String? get() = memoire.lire("derniere_releve")
    val nbIndexes: Int get() = memoire.lire("ratt_nb")?.toIntOrNull() ?: 0

    // ---------------------------------------------------------------------------
    // 1. Consignes de Claude
    // ---------------------------------------------------------------------------

    private suspend fun appliquer(imap: Imap, stockage: StockageRelais, s: Synthese): String? {
        val parties = mutableListOf<String>()

        // Lots traités : suppression définitive du lot et de ses pièces jointes.
        val lots = lireLots().toMutableMap()
        var supprimes = 0
        for (id in s.relaisTraites) {
            val pieces = lots[id] ?: continue // déjà supprimé, ou pas un lot de cette boîte
            (pieces + id).forEach { runCatching { stockage.supprimer(it) } }
            lots.remove(id)
            supprimes++
        }
        if (supprimes > 0) ecrireLots(lots)

        // Pièces jointes demandées pendant le rattrapage : par paquets de 10 (même dossier, ouvert une fois),
        // l'avancement est enregistré après chaque paquet pour reprendre là où on s'est arrêté.
        val faites = lireEnsemble("pj_faites")
        val enAttente = s.piecesDemandees.filter { cle(it.dossier, it.uid, it.partie) !in faites }
        if (enAttente.size > MAX_PIECES_PAR_CYCLE) resteAFaire = true
        val demandes = enAttente.take(MAX_PIECES_PAR_CYCLE)
        var envoyees = 0
        var traitees = 0
        for ((dossier, duDossier) in demandes.groupBy { it.dossier }) {
            for (paquet in duDossier.chunked(PIECES_PAR_PAQUET)) {
                etape("pièces demandées par Claude ${traitees + 1}-${traitees + paquet.size}/${demandes.size}…")
                // Coupure réseau : l'erreur remonte et rien n'est marqué fait (repris au prochain passage).
                // Dossier disparu : ces pièces sont introuvables pour de bon.
                val lues = try {
                    imap.pieces(dossier, paquet.map { it.uid to it.partie })
                } catch (e: javax.mail.FolderNotFoundException) {
                    List(paquet.size) { null }
                }
                val mails = linkedMapOf<Long, MailRelais>()
                val ids = mutableListOf<String>()
                for ((d, r) in paquet.zip(lues)) {
                    if (r == null) continue
                    val (mail, octets) = r
                    val p = mail.pieces.firstOrNull()
                    val id = stockage.deposerFichier(nomPiece(d.uid, p?.nom ?: "piece-${d.partie}"), p?.type ?: "application/octet-stream", octets)
                    ids += id
                    val existant = mails[d.uid] ?: mail.versRelais(emptyList()).copy(texte = null)
                    mails[d.uid] = existant.copy(pieces = existant.pieces + PieceRelais(d.partie, p?.nom, p?.type, octets.size.toLong(), id))
                }
                if (mails.isNotEmpty()) {
                    val lot = LotRelais(boite = b, type = "pieces", creeLe = maintenant(), mails = mails.values.toList())
                    val idLot = stockage.deposerJson(nomLot("pieces"), JsonTdb.encodeToString(LotRelais.serializer(), lot))
                    lots[idLot] = ids
                    ecrireLots(lots)
                }
                paquet.forEach { faites += cle(it.dossier, it.uid, it.partie) }
                ecrireEnsemble("pj_faites", faites)
                envoyees += ids.size
                traitees += paquet.size
            }
        }
        if (envoyees > 0) parties += "$envoyees pièce(s) jointe(s) envoyée(s) pour le rattrapage"

        // Rangement dans les dossiers de la boîte d'origine.
        val ranges = lireEnsemble("rang_faits")
        var n = 0
        for ((i, r) in s.rangements.withIndex()) {
            val k = cle(r.dossier, r.uid, r.vers)
            if (k in ranges) continue
            if (i % 20 == 0) etape("rangement des mails ${i + 1}/${s.rangements.size}…")
            try {
                if (imap.deplacer(r.dossier, r.uid, r.vers)) n++
            } catch (e: Exception) {
                // Coupure réseau : on garde ce qui est fait et on s'arrête ; le reste au prochain passage.
                if (!imap.connecte) {
                    ecrireEnsemble("rang_faits", ranges.takeLastSet(5000))
                    throw e
                }
                // Erreur propre à ce mail (disparu, dossier refusé) : on ne réessaie pas indéfiniment.
            }
            ranges += k
        }
        if (s.rangements.isNotEmpty()) ecrireEnsemble("rang_faits", ranges.takeLastSet(5000))
        if (n > 0) parties += "$n mail(s) rangé(s)"
        if (supprimes > 0) parties += "$supprimes lot(s) traité(s) supprimé(s)"
        return parties.joinToString(" · ").ifEmpty { null }
    }

    /**
     * Supprime les pièces jointes déposées qu'aucun lot connu ne mentionne (envoi coupé avant
     * l'écriture de son lot) : elles n'auraient jamais été traitées ni supprimées.
     */
    private suspend fun nettoyerOrphelins(stockage: StockageRelais) {
        val connues = lireLots().values.flatten().toSet()
        val orphelines = runCatching { stockage.lister("$b-pj-") }.getOrDefault(emptyList()).filter { it.first !in connues }
        if (orphelines.isEmpty()) return
        etape("ménage : ${orphelines.size} pièce(s) jointe(s) en double dans Drive…")
        orphelines.forEach { runCatching { stockage.supprimer(it.first) } }
    }

    // ---------------------------------------------------------------------------
    // 2. Nouveaux mails
    // ---------------------------------------------------------------------------

    private suspend fun releverNouveaux(imap: Imap, stockage: StockageRelais): String? {
        val dossier = BOITE_RECEPTION
        etape("recherche de nouveaux mails…")
        val (validite, maxUid) = imap.etat(dossier)
        val validiteConnue = memoire.lire("uv_$dossier")?.toLongOrNull()
        // Point de départ invalide (ancienne version, serveur sans UIDNEXT) : on repart de maintenant.
        if ((memoire.lire("uid_$dossier")?.toLongOrNull() ?: 0L) < 0L) memoire.ecrire("uid_$dossier", maxUid.toString())
        if ((memoire.lire("ratt_base_$dossier")?.toLongOrNull() ?: 0L) < 0L) memoire.ecrire("ratt_base_$dossier", maxUid.toString())
        if (validiteConnue == null || validiteConnue != validite) {
            // Premier cycle (ou boîte réinitialisée) : on part de maintenant ; l'existant passe par le rattrapage.
            memoire.ecrire("uv_$dossier", validite.toString())
            memoire.ecrire("uid_$dossier", maxUid.toString())
            if (memoire.lire("ratt_etat") == null) {
                memoire.ecrire("ratt_etat", "a_faire")
                memoire.ecrire("ratt_base_$dossier", maxUid.toString())
            }
            return null
        }
        var apres = memoire.lire("uid_$dossier")?.toLongOrNull() ?: maxUid
        var total = 0
        val lots = lireLots().toMutableMap()
        while (total < MAX_NOUVEAUX_PAR_CYCLE) {
            etape("lecture des nouveaux mails (${total} déjà relevés)…")
            val lus = imap.lireNouveaux(dossier, apres, MAILS_PAR_LOT) { it.aEnvoyer() }
            if (lus.isEmpty()) break
            etape("envoi vers Drive de ${lus.size} mail(s) et de leurs pièces jointes…")
            val ids = mutableListOf<String>()
            val mails = lus.map { (mail, contenus) ->
                mail.versRelais(
                    mail.pieces.map { p ->
                        val id = contenus[p.partie]?.let {
                            stockage.deposerFichier(nomPiece(mail.uid, p.nom ?: "piece"), p.type ?: "application/octet-stream", it)
                        }
                        id?.let(ids::add)
                        PieceRelais(p.partie, p.nom, p.type, p.taille, id)
                    },
                )
            }
            val lot = LotRelais(boite = b, type = "mails", creeLe = maintenant(), mails = mails)
            val idLot = stockage.deposerJson(nomLot("mails"), JsonTdb.encodeToString(LotRelais.serializer(), lot))
            lots[idLot] = ids
            ecrireLots(lots)
            apres = lus.maxOf { it.first.uid }
            memoire.ecrire("uid_$dossier", apres.toString()) // seulement une fois le lot déposé
            total += mails.size
            if (lus.size < MAILS_PAR_LOT) break
        }
        if (total >= MAX_NOUVEAUX_PAR_CYCLE) resteAFaire = true
        return if (total > 0) "$total nouveau(x) mail(s) relevé(s)" else null
    }

    // ---------------------------------------------------------------------------
    // 3. Rattrapage : index de toute la boîte, une seule fois
    // ---------------------------------------------------------------------------

    private suspend fun rattraper(imap: Imap, stockage: StockageRelais): String? {
        if (memoire.lire("ratt_etat") != "a_faire" && memoire.lire("ratt_etat") != "en_cours") return null
        var dossiers = memoire.lire("ratt_dossiers")?.split('\n')?.filter { it.isNotBlank() }
        if (dossiers == null) {
            dossiers = imap.dossiers()
            memoire.ecrire("ratt_dossiers", dossiers.joinToString("\n"))
            memoire.ecrire("ratt_etat", "en_cours")
        }
        val lots = lireLots().toMutableMap()
        var envoyes = 0
        for (d in dossiers) {
            val fin = memoire.lire("ratt_base_$d")?.toLongOrNull()?.takeIf { it >= 0 } ?: imap.etat(d).second.also {
                memoire.ecrire("ratt_base_$d", it.toString())
            }
            var pos = memoire.lire("ratt_pos_$d")?.toLongOrNull() ?: 0L
            while (pos < fin && envoyes < MAX_INDEX_PAR_CYCLE) {
                etape("rattrapage : $nbIndexes mails indexés, dossier « ${d.substringAfterLast('/').substringAfterLast('.')} »…")
                val tranche = imap.indexer(d, pos, fin, MAILS_PAR_INDEX)
                if (tranche.isEmpty()) {
                    pos = fin
                } else {
                    val n = (memoire.lire("ratt_nb_lots")?.toIntOrNull() ?: 0) + 1
                    val lot = LotRelais(boite = b, type = "index", creeLe = maintenant(), partie = "$n", mails = tranche.map { it.versRelais() })
                    val id = stockage.deposerJson(nomLot("index-$n"), JsonTdb.encodeToString(LotRelais.serializer(), lot))
                    lots[id] = emptyList()
                    ecrireLots(lots)
                    memoire.ecrire("ratt_nb_lots", n.toString())
                    memoire.ecrire("ratt_nb", (nbIndexes + tranche.size).toString())
                    envoyes += tranche.size
                    pos = tranche.maxOf { it.uid }
                }
                memoire.ecrire("ratt_pos_$d", pos.toString())
            }
            if (envoyes >= MAX_INDEX_PAR_CYCLE) break
        }
        val fini = dossiers.all { d ->
            (memoire.lire("ratt_pos_$d")?.toLongOrNull() ?: 0L) >= (memoire.lire("ratt_base_$d")?.toLongOrNull() ?: Long.MAX_VALUE)
        }
        if (fini) memoire.ecrire("ratt_etat", "fini") else resteAFaire = true
        return when {
            envoyes == 0 && fini -> "rattrapage terminé"
            fini -> "rattrapage : index complet ($nbIndexes mails), Claude le trie sur les prochains matins"
            envoyes > 0 -> "rattrapage : $nbIndexes mails indexés, suite au prochain cycle"
            else -> null
        }
    }

    // ---------------------------------------------------------------------------

    private fun nomBoite() = if (b == "laposte") "La Poste" else compte.adresse

    private fun maintenant(): String = OffsetDateTime.now().toString()

    private fun horodatage(): String = OffsetDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HHmmss"))

    private fun nomLot(type: String) = "$b-$type-${horodatage()}-${System.nanoTime() % 100000}.json"

    private fun nomPiece(uid: Long, nom: String) = "$b-pj-$uid-" + nom.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)

    private fun cle(dossier: String, uid: Long, x: String) = "$dossier|$uid|$x"

    private val serLots = MapSerializer(String.serializer(), ListSerializer(String.serializer()))

    /** Lots déposés et pas encore supprimés : id du lot → ids de ses pièces jointes. */
    private fun lireLots(): Map<String, List<String>> =
        memoire.lire("lots")?.let { runCatching { JsonTdb.decodeFromString(serLots, it) }.getOrNull() } ?: emptyMap()

    private fun ecrireLots(l: Map<String, List<String>>) = memoire.ecrire("lots", JsonTdb.encodeToString(serLots, l))

    private fun lireEnsemble(cle: String): MutableSet<String> =
        memoire.lire(cle)?.split('\n')?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()

    private fun ecrireEnsemble(cle: String, e: Set<String>) = memoire.ecrire(cle, e.joinToString("\n"))

    private fun Set<String>.takeLastSet(n: Int): Set<String> = if (size <= n) this else toList().takeLast(n).toSet()

    companion object {
        const val BOITE_RECEPTION = "INBOX"
        const val MAILS_PAR_LOT = 25
        const val MAX_NOUVEAUX_PAR_CYCLE = 100
        const val MAILS_PAR_INDEX = 500
        const val MAX_INDEX_PAR_CYCLE = 20_000
        const val MAX_PIECES_PAR_CYCLE = 60
        const val PIECES_PAR_PAQUET = 10
    }
}
