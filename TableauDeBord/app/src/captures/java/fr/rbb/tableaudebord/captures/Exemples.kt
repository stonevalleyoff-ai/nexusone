package fr.rbb.tableaudebord.captures

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import fr.rbb.tableaudebord.data.AlerteFinance
import fr.rbb.tableaudebord.data.BilanMois
import fr.rbb.tableaudebord.data.Categorie
import fr.rbb.tableaudebord.data.EtatTacheEntite
import fr.rbb.tableaudebord.data.PassageClaude
import fr.rbb.tableaudebord.data.RappelSuivi
import fr.rbb.tableaudebord.data.TacheVue
import fr.rbb.tableaudebord.data.VueTableau
import fr.rbb.tableaudebord.meteo.EtatMeteo
import fr.rbb.tableaudebord.meteo.MeteoActuelle
import fr.rbb.tableaudebord.meteo.MeteoHeure
import fr.rbb.tableaudebord.meteo.MeteoJour
import fr.rbb.tableaudebord.meteo.PrevisionMeteo
import fr.rbb.tableaudebord.meteo.Ville
import fr.rbb.tableaudebord.model.Conseil
import fr.rbb.tableaudebord.model.DocumentLie
import fr.rbb.tableaudebord.model.Echeance
import fr.rbb.tableaudebord.model.Source
import fr.rbb.tableaudebord.model.Tache
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.net.MomentAgenda
import fr.rbb.tableaudebord.tempo.EtatTempo
import fr.rbb.tableaudebord.ui.screens.EcranAujourdhui
import fr.rbb.tableaudebord.ui.screens.EcranPlus
import fr.rbb.tableaudebord.ui.screens.EcranTaches
import fr.rbb.tableaudebord.ui.screens.EntreePlus
import fr.rbb.tableaudebord.ui.screens.FilFinance
import fr.rbb.tableaudebord.ui.screens.RubriquePlus
import fr.rbb.tableaudebord.ui.theme.Sens
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** Données inventées pour les captures : aucune information réelle. */
object Exemples {
    private val auj: LocalDate = LocalDate.now()
    private fun j(n: Long) = auj.plusDays(n).toString()
    private fun h(n: Long, heure: String) = j(n) + "T" + heure + ":00+01:00"

    private fun tache(id: String, titre: String, action: String?, dans: Long?, priorite: String? = null, exp: String? = null, objet: String? = null) =
        TacheVue(Tache(id, titre, action, dans?.let(::j), priorite, source = exp?.let { Source(it, objet, j(-1)) }), "gmail", null)

    val vue = VueTableau(
        taches = listOf(
            tache("1", "Payer la facture d'eau", "Payer 48,20 € en ligne", -1, exp = "Service des eaux", objet = "Votre facture est disponible"),
            tache("2", "Renvoyer l'attestation d'assurance à l'école", "Répondre au mail avec le PDF", 1, "haute", "École", "Dossier d'inscription"),
            tache("3", "Prendre rendez-vous pour le contrôle technique", "Avant la date limite du certificat", 5),
            tache("4", "Comparer les offres de box internet", null, null, exp = "Opérateur", objet = "Fin de votre promotion"),
            tache("5", "Mettre à jour le RIB de la mutuelle", "Espace adhérent → Mes coordonnées", 20),
            TacheVue(Tache("6", "Confirmer la réservation du gîte", "Fait par téléphone"), "gmail", EtatTacheEntite("6", "fait", null, "appelé lundi", 0L)),
            TacheVue(Tache("7", "Choisir le carrelage", "Passer au magasin avec les mesures", j(0), dossier = "cl-k-travaux"), "claude", null),
            TacheVue(Tache("8", "Relire le devis de l'électricien", null, null, dossier = "cl-k-travaux"), "claude", null),
        ),
        contenus = fr.rbb.tableaudebord.data.ContenusClaude(
            cartes = listOf(
                fr.rbb.tableaudebord.model.Carte(
                    id = "cl-k-travaux", titre = "Travaux de la cuisine", texte = "Devis de l'électricien reçu, celui du plombier attendu. Début prévu fin janvier.",
                    sens = "surveiller", icone = "maison", avancement = 30, majLe = h(0, "06:50"),
                    lignes = listOf(fr.rbb.tableaudebord.model.LigneCarte("Devis électricien", true), fr.rbb.tableaudebord.model.LigneCarte("Devis plombier", false)),
                    attentes = listOf(fr.rbb.tableaudebord.model.Attente("a1", "Devis du plombier", depuis = j(-6), relance = j(0))),
                    liens = listOf(fr.rbb.tableaudebord.model.LienCarte("document", "doc1", "Devis électricien.pdf")),
                ),
                fr.rbb.tableaudebord.model.Carte(id = "cl-k-voiture", titre = "Changement de voiture", texte = "Deux offres de reprise reçues ; essai prévu samedi.", sens = "info", icone = "voiture", majLe = h(-1, "07:00")),
                fr.rbb.tableaudebord.model.Carte(
                    id = "cl-k-liste-courses", titre = "Courses", icone = "liste",
                    lignes = listOf(fr.rbb.tableaudebord.model.LigneCarte("Lait", false, "l1"), fr.rbb.tableaudebord.model.LigneCarte("Pain", false, "l2"), fr.rbb.tableaudebord.model.LigneCarte("Café", false, "l3")),
                ),
            ),
        ),
        actualites = listOf(
            fr.rbb.tableaudebord.model.ArticleClaude("Les tarifs de l'électricité baissent en février", "La part fixe de l'abonnement reste stable, le prix du kWh recule légèrement.", "https://example.org/a", "Lettre de l'énergie"),
            fr.rbb.tableaudebord.model.ArticleClaude("Nouveau service de covoiturage en ville", null, null, "Infos de la métropole"),
        ),
        echeances = listOf(Echeance("⏰ Fin de la période d'essai du contrat d'énergie", date = j(3)) to "gmail"),
        documents = listOf(DocumentLie("Facture d'eau novembre.pdf", "abc", "Facture", j(0)) to "gmail"),
        conseils = listOf(
            Conseil("c1", "La promotion de ta box se termine le mois prochain", "Appelle le service client avant la fin du mois : la remise est souvent reconduite sur simple demande.") to "gmail",
        ),
        passages = listOf(PassageClaude("gmail", OffsetDateTime.now().withHour(6).withMinute(45), "ok")),
    )

    val agenda = listOf(
        EvenementAgenda("e1", "Dentiste", "Cabinet dentaire, 12 rue des Lilas", start = MomentAgenda(h(0, "17:30"))),
        EvenementAgenda("e2", "Réunion parents d'élèves", start = MomentAgenda(h(1, "18:00"))),
        EvenementAgenda("e3", "Anniversaire de Camille", start = MomentAgenda(date = j(1))),
        EvenementAgenda("e4", "⏰ Fin de la période d'essai du contrat d'énergie", start = MomentAgenda(date = j(3))),
        EvenementAgenda("e5", "Contrôle technique", "Garage du centre", start = MomentAgenda(h(6, "09:15"))),
        EvenementAgenda("e6", "Déjeuner avec l'équipe", start = MomentAgenda(h(9, "12:30"))),
    )

    private val finance = BilanMois(auj.toString().take(7), 2450.0, 1180.0, 640.5, 300.0, archive = false, importe = false)

    private val tempo = EtatTempo(j(0), 1, j(1), 2, bleusRestants = 212, blancsRestants = 38, rougesRestants = 22)

    private val ville = Ville("Lyon", "Rhône", 45.75, 4.85)
    private val meteo = EtatMeteo(
        ville,
        PrevisionMeteo(
            ville,
            System.currentTimeMillis(),
            MeteoActuelle(8.4, 6.0, 3, 14.0, true),
            (0..23).map { MeteoHeure(LocalDateTime.now().withMinute(0).withSecond(0).withNano(0).plusHours(it.toLong()), 8.0 + (it % 6), if (it in 6..9) 61 else 2, if (it in 6..9) 70 else 10) },
            listOf(MeteoJour(auj, 61, 4.0, 11.0, 70, 3.2, 35.0), MeteoJour(auj.plusDays(1), 2, 3.0, 9.0, 10, 0.0, 20.0)),
        ),
    )

    private val extra = FilFinance(
        alertes = listOf(AlerteFinance("a1", "hausse", "Abonnement téléphone", 24.99, j(-2), "+5 € par rapport au mois dernier")),
        rappels = listOf(RappelSuivi("r1", Categorie.ORDONNANCE, "Renouveler l'ordonnance", "Valable encore 10 jours", j(2))),
    )

    @Composable
    fun Aujourdhui() = EcranAujourdhui(
        vue = vue, agenda = agenda, finance = finance, tempo = tempo, questions = emptyList(), retoursEnAttente = false,
        versTaches = {}, versFinance = {}, ouvrirDocument = { _, _ -> }, poser = { _, _ -> }, extra = extra, meteo = meteo,
        alertesDossiers = fr.rbb.tableaudebord.data.Organisation.alertes(vue.contenus.cartes, emptyMap(), auj.toString()),
        cocherTache = {}, reporterTache = {},
    )

    @Composable
    fun AujourdhuiVide() = EcranAujourdhui(
        vue = VueTableau(passages = vue.passages), agenda = emptyList(), finance = null, tempo = null, questions = emptyList(),
        retoursEnAttente = false, versTaches = {}, versFinance = {}, ouvrirDocument = { _, _ -> }, poser = { _, _ -> }, meteo = EtatMeteo(),
    )

    @Composable
    fun Taches() = EcranTaches(vue, marquer = { _, _, _, _ -> }, annuler = {}, focus = "dossier:cl-k-travaux")

    @Composable
    fun Plus() {
        val terre = MaterialTheme.colorScheme.tertiary
        val caramel = MaterialTheme.colorScheme.secondary
        EcranPlus(
            listOf(
                RubriquePlus(
                    "Suivre",
                    listOf(
                        EntreePlus(Icons.AutoMirrored.Outlined.FactCheck, "Suivi administratif", "Contrats, papiers, santé, colis et résiliations", etiquette = "2") {},
                        EntreePlus(Icons.Outlined.Schedule, "Tâches planifiées", "Prochaine : tri de la boîte mail demain à 6h45") {},
                    ),
                ),
                RubriquePlus(
                    "Mon quotidien",
                    listOf(
                        EntreePlus(Icons.Outlined.Alarm, "Réveil parlant", "6h50 · du lundi au vendredi", caramel) {},
                        EntreePlus(Icons.Outlined.WbSunny, "Météo", "Lyon", caramel) {},
                        EntreePlus(Icons.Outlined.Notifications, "Notifications", "Résumé du matin, Tempo, relève, suivi", caramel) {},
                    ),
                ),
                RubriquePlus(
                    "Claude",
                    listOf(
                        EntreePlus(Icons.Outlined.AutoAwesome, "Tris de Claude", "Relais prêt : Actualiser lance aussi le tri", terre) {},
                        EntreePlus(Icons.Outlined.ContentPaste, "Consignes pour Claude", "Le texte à coller dans la tâche Claude", terre) {},
                    ),
                ),
                RubriquePlus(
                    "Application",
                    listOf(EntreePlus(Icons.Outlined.SystemUpdate, "Mises à jour", "La version n°41 est prête à installer", Sens.info, "Nouveau") {}),
                ),
            ),
            "Tableau de bord · version n°40\nTes données restent sur ton téléphone et dans ton Google Drive.",
        )
    }
}

/** Deuxième série : Documents, Finance, Suivi, Tâches planifiées. */
object Exemples2 {
    private val auj: java.time.LocalDate = java.time.LocalDate.now()
    private fun j(n: Long) = auj.plusDays(n).toString()
    private const val DOSSIER = "application/vnd.google-apps.folder"

    @Composable
    fun Documents() = fr.rbb.tableaudebord.ui.screens.EcranDocuments(
        etat = fr.rbb.tableaudebord.ui.EtatDocuments(
            contenu = listOf(
                fr.rbb.tableaudebord.net.DriveFichier("d1", "2026-12", DOSSIER, j(0)),
                fr.rbb.tableaudebord.net.DriveFichier("d2", "2026-11", DOSSIER, j(-3)),
                fr.rbb.tableaudebord.net.DriveFichier("d3", "2026-10", DOSSIER, j(-35)),
                fr.rbb.tableaudebord.net.DriveFichier("f1", "Attestation d'assurance habitation 2026.pdf", "application/pdf", j(-1)),
                fr.rbb.tableaudebord.net.DriveFichier("f2", "Photo du compteur.jpg", "image/jpeg", j(-2)),
            ),
            aTrier = listOf(fr.rbb.tableaudebord.net.DriveFichier("t1", "Scan 2026-12-02 18.31.pdf", "application/pdf", j(0))),
        ),
        ouvrirDossier = {}, remonter = {}, chercher = {}, telecharger = { _, _ -> }, ouvrirPdf = { _, _ -> },
        aDeposer = emptyList(), preparerDepot = {}, deposer = {}, retirerDuDepot = {}, annulerDepot = {},
    )

    @Composable
    fun FinanceMois() {
        val mois = auj.toString().take(7)
        fun l(id: Long, type: String, cat: String, org: String?, montant: Double?) =
            fr.rbb.tableaudebord.data.LigneFinance(id, mois, type, cat, org, montant, "Banque")
        val p = fr.rbb.tableaudebord.data.TypeLigne.PRELEVEMENT
        val c = fr.rbb.tableaudebord.data.TypeLigne.COURANT
        val e = fr.rbb.tableaudebord.data.TypeLigne.EPARGNE
        val k = fr.rbb.tableaudebord.data.TypeLigne.CARTE_DIFFEREE
        fun avant(n: Long) = java.time.YearMonth.parse(mois).minusMonths(n).toString()
        fr.rbb.tableaudebord.ui.screens.VueMois(
            fr.rbb.tableaudebord.data.EtatFinance(
                mois = mapOf(mois to fr.rbb.tableaudebord.data.MoisFinance(mois, 2450.0)),
                lignes = mapOf(
                    mois to listOf(
                        l(1, p, "Loyer", "Agence immobilière", 780.0), l(2, p, "Électricité", "Fournisseur d'énergie", 96.4),
                        l(3, p, "Internet et mobile", "Opérateur", 49.98), l(4, p, "Assurances", "Assureur", 71.2),
                        l(5, c, "Courses", null, 412.3), l(6, c, "Essence", null, 118.0), l(7, c, "Loisirs", null, null),
                        l(8, e, "Livret", null, 300.0),
                        l(9, k, "Train Lyon-Paris", "Carte affaire", 96.0),
                    ),
                    // Carte à débit différé : les dépenses d'il y a deux mois sont prélevées à la fin de ce mois.
                    avant(2) to listOf(
                        fr.rbb.tableaudebord.data.LigneFinance(10, avant(2), k, "Hôtel", "Carte affaire", 248.0),
                        fr.rbb.tableaudebord.data.LigneFinance(11, avant(2), k, "Restaurant client", "Carte affaire", 64.5),
                    ),
                    avant(1) to listOf(fr.rbb.tableaudebord.data.LigneFinance(12, avant(1), k, "Location de voiture", "Carte affaire", 183.0)),
                ),
            ),
            mois,
            fr.rbb.tableaudebord.ui.screens.ActionsMois(),
        )
    }

    /** Quatorze mois inventés : de quoi remplir l'année, les comparaisons et le suivi des prélèvements. */
    private fun historique(): fr.rbb.tableaudebord.data.EtatFinance {
        val p = fr.rbb.tableaudebord.data.TypeLigne.PRELEVEMENT
        val c = fr.rbb.tableaudebord.data.TypeLigne.COURANT
        val e = fr.rbb.tableaudebord.data.TypeLigne.EPARGNE
        val premier = java.time.YearMonth.from(auj).minusMonths(13)
        var id = 0L
        val lignes = (0..13L).associate { n ->
            val ym = premier.plusMonths(n)
            val m = ym.toString()
            fun l(type: String, cat: String, org: String?, montant: Double) =
                fr.rbb.tableaudebord.data.LigneFinance(++id, m, type, cat, org, montant, "Banque")
            m to listOfNotNull(
                l(p, "Loyer", "Agence immobilière", if (n < 6) 760.0 else 780.0),
                l(p, "Électricité", "Fournisseur d'énergie", if (n < 9) 88.0 else 96.4),
                l(p, "Internet et mobile", "Opérateur", if (n < 4) 59.98 else 49.98),
                l(p, "Assurances", "Assureur", 71.2),
                if (n < 8) l(p, "Salle de sport", "Club", 29.9) else null,
                l(c, "Courses", null, 380.0 + (n * 37 % 90)),
                l(c, "Essence", null, 95.0 + (n * 13 % 40)),
                l(c, "Loisirs", null, 60.0 + (n * 29 % 110)),
                l(e, "Livret", null, if (n % 5 == 3L) 150.0 else 300.0),
            )
        }
        val mois = lignes.keys.associateWith { m ->
            fr.rbb.tableaudebord.data.MoisFinance(m, if (m.endsWith("-12")) 2980.0 else 2450.0, archive = m != auj.toString().take(7))
        }
        return fr.rbb.tableaudebord.data.EtatFinance(mois = mois, lignes = lignes)
    }

    @Composable
    fun FinanceAnnee() = fr.rbb.tableaudebord.ui.screens.VueAnnee(historique(), auj.year)

    @Composable
    fun Energie() {
        val an = auj.year
        fun m(mois: Int, kwh: Double, tempo: Double, base: Double) =
            fr.rbb.tableaudebord.data.MoisEnergie("%04d-%02d".format(an, mois), kwh, tempo, base)
        fr.rbb.tableaudebord.ui.screens.VueEnergie(
            etat = fr.rbb.tableaudebord.data.EtatEnergie(
                jours = listOf(fr.rbb.tableaudebord.data.JourConso("$an-01-01", 4200.0, 3100.0)),
                tarifs = fr.rbb.tableaudebord.data.Tarifs(aboTempo = 15.5, aboBase = 15.6),
                bilan = fr.rbb.tableaudebord.data.BilanEnergie(
                    debut = "$an-07-01",
                    fin = "$an-11-30",
                    parCouleur = mapOf(
                        fr.rbb.tableaudebord.tempo.Couleur.BLEU to fr.rbb.tableaudebord.data.ConsoCouleur(121, 640.0, 512.0, 186.4),
                        fr.rbb.tableaudebord.tempo.Couleur.BLANC to fr.rbb.tableaudebord.data.ConsoCouleur(21, 148.0, 122.0, 51.3),
                        fr.rbb.tableaudebord.tempo.Couleur.ROUGE to fr.rbb.tableaudebord.data.ConsoCouleur(11, 38.0, 96.0, 44.8),
                    ),
                    coutTempo = 282.5,
                    coutBase = 331.9,
                    mois = listOf(m(7, 248.0, 38.2, 49.6), m(8, 231.0, 35.9, 46.2), m(9, 262.0, 41.6, 52.4), m(10, 351.0, 64.3, 70.2), m(11, 464.0, 102.5, 92.8)),
                    joursSansCouleur = 0,
                    estime = false,
                    conseils = listOf(
                        "Les jours rouges, lance lave-linge et lave-vaisselle après 22 h : c'est là que le kWh coûte le plus cher en journée.",
                        "Tes heures creuses couvrent 47 % de ta consommation : le chauffe-eau programmé la nuit ferait monter cette part.",
                    ),
                ),
            ),
            importer = {}, recalculer = {}, changerTarifs = {}, effacer = {},
        )
    }

    @Composable
    fun Expediteurs() {
        fun x(org: String, classe: String, cat: String, nb: Int, dans: Long, domaine: String) =
            fr.rbb.tableaudebord.model.Expediteur(organisme = org, categorie = cat, classe = classe, nb = nb, dernier = j(-dans), domaine = domaine)
        fr.rbb.tableaudebord.ui.screens.EcranExpediteurs(
            expediteurs = listOf(
                x("Impôts", "priorite", "Administration", 6, 3, "exemple-impots.fr"),
                x("Banque", "priorite", "Banque", 14, 1, "exemple-banque.fr"),
                x("Mutuelle", "priorite", "Santé", 4, 9, "exemple-mutuelle.fr"),
                x("Fournisseur d'énergie", "a_changer", "Logement", 5, 12, "exemple-energie.fr"),
                x("Opérateur mobile", "a_changer", "Abonnement", 3, 20, "exemple-mobile.fr"),
                x("Club de sport", "a_changer", "Loisirs", 2, 31, "exemple-sport.fr"),
                x("Tante Jeanne", "personne", "Famille", 2, 15, "exemple.fr"),
                x("Lettre d'info voyages", "inutile", "Publicité", 41, 2, "exemple-voyages.fr"),
            ),
            faits = setOf("Banque", "Opérateur mobile"),
            cocher = { _, _ -> },
        )
    }

    @Composable
    fun Suivi() = fr.rbb.tableaudebord.ui.screens.EcranSuivi(
        etat = fr.rbb.tableaudebord.data.EtatSuiviVue(
            suivi = fr.rbb.tableaudebord.data.SuiviAdmin(
                genereLe = j(0),
                contrats = listOf(
                    fr.rbb.tableaudebord.data.Contrat("c1", "Opérateur", "Télécom", "Box internet", 39.99, "par mois", j(40), resiliationAvant = j(9), preavisJours = 10),
                    fr.rbb.tableaudebord.data.Contrat("c2", "Assureur", "Assurance", "Assurance auto", 52.1, "par mois", j(120)),
                ),
                papiers = listOf(fr.rbb.tableaudebord.data.Papier("p1", "Passeport", expireLe = j(150), prevoirLe = j(20), conseil = "Prévoir 6 à 8 semaines de délai en mairie")),
                ordonnances = listOf(fr.rbb.tableaudebord.data.Ordonnance("o1", "Médecin traitant", j(-80), j(8), "Traitement de fond")),
            ),
        ),
        marquer = { _, _ -> }, demanderResiliation = { _, _, _ -> }, annulerDemande = {},
    )

    @Composable
    fun Programmes() = fr.rbb.tableaudebord.ui.screens.EcranProgrammes(
        etat = fr.rbb.tableaudebord.data.EtatProgrammes(
            programmes = listOf(
                fr.rbb.tableaudebord.data.Programme("1", "tri", "Tri de la boîte mail", true, (1..7).toList(), listOf("06:45", "12:00")),
                fr.rbb.tableaudebord.data.Programme("2", "archivage", "Archivage des documents (Drive)", true, listOf(7), listOf("09:50")),
                fr.rbb.tableaudebord.data.Programme("3", "perso", "Veille des offres d'énergie", false, listOf(1), listOf("08:00"), "Compare les offres d'électricité et dis-moi s'il y a mieux."),
            ),
            historique = listOf(fr.rbb.tableaudebord.data.Lancement("1", "Tri de la boîte mail", System.currentTimeMillis() - 3_600_000, false, "lancé")),
        ),
        relaisPret = true, prochain = "Tri de la boîte mail, demain à 06:45",
        nouveau = { fr.rbb.tableaudebord.data.Programme("x", it.cle, it.nom) }, sauver = {}, supprimer = {}, lancer = {}, configurerRelais = {},
    )

    @Composable
    fun Salaire() {
        fun mois(n: Long) = java.time.YearMonth.now().minusMonths(n).toString()
        fun b(n: Long, net: Double, commentaire: String? = null) = fr.rbb.tableaudebord.data.Bulletin(
            mois(n), "Employeur", salaireBase = 2650.0, brut = net * 1.28, cotisations = net * 0.24,
            netImposable = net * 1.04, prelevementSource = net * 0.04, tauxPas = 3.8, netAPayer = net, commentaire = commentaire,
        )
        fr.rbb.tableaudebord.ui.screens.VueSalaires(
            fr.rbb.tableaudebord.data.EtatSalaires(
                fr.rbb.tableaudebord.data.AnalyseSalaires(
                    genereLe = j(0),
                    bulletins = listOf(
                        b(4, 2380.0), b(3, 2380.0), b(2, 2412.5), b(1, 2412.5),
                        b(0, 2468.9, "Net en hausse de 56 € : prime exceptionnelle de 70 € brut ce mois-ci. Le taux de prélèvement à la source n'a pas changé."),
                    ),
                    alertes = listOf(fr.rbb.tableaudebord.data.AlerteSalaire("s1", "info", "Heures supplémentaires absentes", mois(0), null, "Tu en avais 4 le mois dernier : vérifie qu'elles ne sont pas décalées.")),
                ),
            ),
            deposer = {}, marquerVu = {},
        )
    }

    @Composable
    fun Analyse() = fr.rbb.tableaudebord.ui.screens.VueAnalyse(
        etat = fr.rbb.tableaudebord.data.EtatAnalyse(
            fr.rbb.tableaudebord.data.AnalyseFinance(
                genereLe = j(0),
                relevesTraites = listOf(fr.rbb.tableaudebord.data.ReleveTraite("r1", "Relevé novembre.pdf", "Banque", "novembre 2026")),
                recurrents = listOf(
                    fr.rbb.tableaudebord.data.Recurrent("Abonnement téléphone", 24.99, 19.99, 5.0, "mensuel", j(-2), "Banque", "Télécom",
                        listOf(fr.rbb.tableaudebord.data.PointMontant("2026-09", 19.99), fr.rbb.tableaudebord.data.PointMontant("2026-10", 19.99), fr.rbb.tableaudebord.data.PointMontant("2026-11", 24.99))),
                    fr.rbb.tableaudebord.data.Recurrent("Assurance habitation", 18.4, 18.4, 0.0, "mensuel", j(-6), "Banque", "Assurance"),
                    fr.rbb.tableaudebord.data.Recurrent("Salle de sport", 29.9, 34.9, -5.0, "mensuel", j(-10), "Banque", "Loisirs"),
                ),
                alertes = listOf(
                    fr.rbb.tableaudebord.data.AlerteFinance("a1", "hausse", "Abonnement téléphone", 24.99, j(-2), "+5 € par rapport au mois dernier"),
                    fr.rbb.tableaudebord.data.AlerteFinance("a2", "nouveau", "Plateforme de vidéo", 8.99, j(-4), "Nouveau prélèvement : essai gratuit terminé ?"),
                ),
                conseils = listOf(fr.rbb.tableaudebord.data.ConseilFinance("k1", "Renégocier le forfait mobile", "Des offres équivalentes existent à 12 € par mois.", 150.0)),
            ),
        ),
        envoi = false, importer = {}, marquer = { _, _ -> }, toutVu = {},
    )
}
