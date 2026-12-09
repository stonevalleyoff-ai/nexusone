package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.tempo.Couleur
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Analyse de la consommation (façon comparateur d'énergie) : talon, journée type, chauffage selon la météo,
// répartition par usage, comparaison avec des foyers semblables, conseils chiffrés. Tout est calculé sur le
// téléphone, à partir des jours Linky ; les températures viennent d'Open-Meteo (archives).
// ---------------------------------------------------------------------------

/** Description du foyer : sert à la comparaison et à la part d'eau chaude. Réglable par Claude (reglages.json). */
@Serializable
data class Foyer(
    /** Surface chauffée en m². */
    val surface: Int? = null,
    val personnes: Int? = null,
    /** maison | appartement | inconnu */
    val logement: String = "inconnu",
    /** electrique (radiateurs) | pac (pompe à chaleur) | gaz | fioul | bois | autre | inconnu */
    val chauffage: String = "inconnu",
    /** electrique (ballon) | thermodynamique | gaz | autre | inconnu */
    @SerialName("eau_chaude") val eauChaude: String = "inconnu",
    /** Puissance souscrite (compteur), en kVA. */
    @SerialName("puissance_kva") val puissanceKva: Int? = null,
) {
    val renseigne get() = surface != null || personnes != null || chauffage != "inconnu" || eauChaude != "inconnu"

    companion object {
        val LOGEMENTS = listOf("maison", "appartement", "inconnu")
        val CHAUFFAGES = listOf("electrique", "pac", "gaz", "fioul", "bois", "autre", "inconnu")
        val EAUX_CHAUDES = listOf("electrique", "thermodynamique", "gaz", "autre", "inconnu")
        val PUISSANCES = listOf(3, 6, 9, 12, 15, 18, 24, 30, 36)
        fun nomChauffage(c: String) = when (c) {
            "electrique" -> "Radiateurs électriques"; "pac" -> "Pompe à chaleur"; "gaz" -> "Gaz"; "fioul" -> "Fioul"
            "bois" -> "Bois ou granulés"; "autre" -> "Autre"; else -> "Je ne sais pas"
        }
        fun nomEauChaude(c: String) = when (c) {
            "electrique" -> "Ballon électrique"; "thermodynamique" -> "Ballon thermodynamique"; "gaz" -> "Gaz"
            "autre" -> "Autre"; else -> "Je ne sais pas"
        }
    }
}

/** Chauffage selon la météo : consommation d'un jour = base + pente × degrés-jours (base 18 °C). */
data class Thermo(val kwhParDju: Double, val baseKwhJour: Double, val r2: Double, val jours: Int)

/** Répartition estimée sur une année type, en kWh/an. */
data class Repartition(val chauffage: Double, val eauChaude: Double, val talon: Double, val autres: Double) {
    val total get() = chauffage + eauChaude + talon + autres
}

data class Tendance(val libelle: String, val kwhJour: Double, val kwhJourAvant: Double, val corrigeMeteo: Boolean) {
    val ecart get() = if (kwhJourAvant > 0) kwhJour / kwhJourAvant - 1 else 0.0
}

data class Comparaison(val toi: Double, val reference: Double, val detail: String)

@Serializable
data class ConseilEnergie(
    val id: String,
    val titre: String,
    val texte: String,
    @SerialName("gain_eur_an") val gainEurAn: Double? = null,
    /** haute | moyenne | basse */
    val priorite: String = "moyenne",
    /** chauffage | eau_chaude | talon | tempo | abonnement | usages | contrat | autre */
    val categorie: String = "autre",
)

data class AnalyseConso(
    val joursComplets: Int,
    val joursHoraires: Int,
    val kwhJour: Double,
    /** € par kWh payé en moyenne (Tempo, hors abonnement). */
    val prixMoyen: Double,
    /** Consommation permanente (veilles, frigo, box…), en W. */
    val talonW: Double?,
    /** Wh moyens de chaque heure d'horloge, jours de semaine et week-end. */
    val profilSemaine: List<Double>?,
    val profilWeekend: List<Double>?,
    val pointeW: Double?,
    val pointeLe: String?,
    val thermo: Thermo?,
    /** Jours qui ont une température connue. */
    val joursMeteo: Int,
    val repartition: Repartition?,
    val tendances: List<Tendance>,
    val comparaison: Comparaison?,
    val conseils: List<ConseilEnergie>,
) {
    val talonEurAn get() = talonW?.let { it * 8.76 * prixMoyen }
}

object AnalyseEnergie {
    /** Degrés-jours de chauffage d'une année type en France (base 18 °C), ordre de grandeur. */
    const val DJU_ANNEE_TYPE = 2300.0
    /** Talon courant d'un logement, en W. */
    const val TALON_COURANT = 150.0

    fun dju(tMoyenne: Double) = max(0.0, 18.0 - tMoyenne)

    /**
     * Talon : la plus faible heure de chaque jour. Médiane sur les jours sans chauffage (moins d'un degré-jour)
     * s'il y en a au moins 3 ; sinon le 1er décile de tous les jours (en plein hiver, un peu de chauffage reste dedans).
     */
    fun talon(jours: List<JourConso>, temperatures: Map<String, Double> = emptyMap()): Double? {
        val parJour = jours.mapNotNull { j -> j.heures?.takeIf { j.minutes >= 23 * 60 }?.minOrNull()?.takeIf { it >= 0 }?.let { j.jour to it } }
        val doux = parJour.filter { (d, _) -> temperatures[d]?.let { dju(it) < 1 } == true }.map { it.second }
        if (doux.size >= 3) return mediane(doux)
        val tous = parJour.map { it.second }.sorted()
        if (tous.size < 3) return null
        return if (temperatures.isEmpty()) mediane(tous) else tous[(tous.size - 1) / 10]
    }

    fun profil(jours: List<JourConso>, weekend: Boolean): List<Double>? {
        val choisis = jours.filter { j ->
            j.heures != null && j.minutes >= 23 * 60 &&
                (LocalDate.parse(j.jour).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) == weekend
        }
        if (choisis.isEmpty()) return null
        return (0 until 24).map { h -> choisis.sumOf { it.heures!![h] } / choisis.size }
    }

    /** Régression kWh/jour = base + pente × DJU sur les jours complets qui ont une température. */
    fun thermo(jours: List<JourConso>, temperatures: Map<String, Double>): Thermo? {
        val pts = jours.filter { it.complet && it.minutes >= 23 * 60 }.mapNotNull { j ->
            temperatures[j.jour]?.let { dju(it) to (j.hpWh + j.hcWh) / 1000 }
        }
        if (pts.size < 21) return null
        val mx = pts.sumOf { it.first } / pts.size
        val my = pts.sumOf { it.second } / pts.size
        val sxx = pts.sumOf { (it.first - mx) * (it.first - mx) }
        // Pas assez d'écart de température (tout l'été, ou tout l'hiver au même froid) : rien à conclure.
        if (sxx / pts.size < 4.0) return null
        val sxy = pts.sumOf { (it.first - mx) * (it.second - my) }
        val syy = pts.sumOf { (it.second - my) * (it.second - my) }
        val pente = sxy / sxx
        val base = my - pente * mx
        val r2 = if (syy > 0) (sxy * sxy) / (sxx * syy) else 0.0
        return Thermo(pente, base, r2, pts.size)
    }

    /** Le chauffage électrique se voit-il dans la consommation ? */
    fun chauffageVisible(t: Thermo?) = t != null && t.kwhParDju >= 0.15 && t.r2 >= 0.3

    fun analyser(
        jours: List<JourConso>,
        couleurs: Map<String, Couleur>,
        tarifs: Tarifs,
        temperatures: Map<String, Double>,
        foyer: Foyer,
        bilan: BilanEnergie?,
        aujourdhui: LocalDate = LocalDate.now(),
    ): AnalyseConso? {
        val complets = jours.filter { it.complet }
        if (complets.isEmpty()) return null
        val kwhJour = complets.sumOf { (it.hpWh + it.hcWh) / 1000 } / complets.size
        val prixMoyen = bilan?.let { b ->
            val energie = b.parCouleur.values.sumOf { it.cout }
            if (b.totalKwh > 0) energie / b.totalKwh else null
        } ?: tarifs.base
        val talonWh = talon(jours, temperatures)
        val talonW = talonWh // Wh sur une heure = W moyens
        val horaires = jours.filter { it.heures != null }
        val pointe = jours.filter { it.pointeW != null }.maxByOrNull { it.pointeW!! }
        val thermo = thermo(jours, temperatures)
        val visible = chauffageVisible(thermo)

        // Répartition sur une année type.
        val repartition = run {
            val chauffageKnown = foyer.chauffage in setOf("gaz", "fioul", "bois")
            val horsChauffageJour = when {
                visible -> thermo!!.baseKwhJour.coerceAtLeast(0.0)
                chauffageKnown || (thermo != null && !visible) -> kwhJour
                // Ni météo ni foyer : on ne sait pas séparer le chauffage.
                else -> return@run null
            }
            val chauffage = if (visible) thermo!!.kwhParDju * DJU_ANNEE_TYPE else 0.0
            val horsChauffage = horsChauffageJour * 365
            val talonAn = ((talonW ?: 0.0) * 8.76).coerceAtMost(horsChauffage)
            val eauChaude = when (foyer.eauChaude) {
                "electrique", "thermodynamique" -> {
                    val mesure = eauChaudeNocturne(jours, temperatures, talonW)
                    val ref = (foyer.personnes ?: 2) * 800.0 * (if (foyer.eauChaude == "thermodynamique") 0.4 else 1.0)
                    (mesure ?: ref).coerceAtMost((horsChauffage - talonAn).coerceAtLeast(0.0))
                }
                else -> 0.0
            }
            Repartition(chauffage, eauChaude, talonAn, (horsChauffage - talonAn - eauChaude).coerceAtLeast(0.0))
        }

        val tendances = tendances(complets, temperatures, thermo.takeIf { visible }, aujourdhui)
        val comparaison = comparer(foyer, repartition)
        val analyse = AnalyseConso(
            joursComplets = complets.size,
            joursHoraires = horaires.size,
            kwhJour = kwhJour,
            prixMoyen = prixMoyen,
            talonW = talonW,
            profilSemaine = profil(jours, weekend = false),
            profilWeekend = profil(jours, weekend = true),
            pointeW = pointe?.pointeW,
            pointeLe = pointe?.jour,
            thermo = thermo,
            joursMeteo = complets.count { it.jour in temperatures },
            repartition = repartition,
            tendances = tendances,
            comparaison = comparaison,
            conseils = emptyList(),
        )
        return analyse.copy(conseils = conseils(analyse, jours, couleurs, tarifs, foyer, bilan))
    }

    /**
     * Eau chaude d'un ballon en heures creuses : la nuit (22h-6h), ce qui dépasse le talon, les jours sans
     * chauffage (moins de 2 degrés-jours). Null s'il n'y a pas assez de tels jours.
     */
    fun eauChaudeNocturne(jours: List<JourConso>, temperatures: Map<String, Double>, talonW: Double?): Double? {
        if (talonW == null) return null
        val nuits = jours.filter { j -> j.heures != null && j.minutes >= 23 * 60 && temperatures[j.jour]?.let { dju(it) < 2 } == true }
        if (nuits.size < 7) return null
        val heuresNuit = listOf(22, 23, 0, 1, 2, 3, 4, 5)
        val surplus = nuits.map { j -> heuresNuit.sumOf { h -> (j.heures!![h] - talonW).coerceAtLeast(0.0) } }
        return mediane(surplus) / 1000 * 365
    }

    private fun tendances(complets: List<JourConso>, temperatures: Map<String, Double>, thermo: Thermo?, aujourdhui: LocalDate): List<Tendance> {
        val fin = complets.maxOf { LocalDate.parse(it.jour) }
        // Consommation corrigée de la météo : on retire la part qui dépend du froid du jour.
        fun valeur(j: JourConso): Double? {
            val kwh = (j.hpWh + j.hcWh) / 1000
            if (thermo == null) return kwh
            val t = temperatures[j.jour] ?: return null
            return kwh - thermo.kwhParDju * dju(t)
        }
        fun moyenne(de: LocalDate, a: LocalDate): Double? {
            val v = complets.filter { LocalDate.parse(it.jour).let { d -> !d.isBefore(de) && !d.isAfter(a) } }.mapNotNull(::valeur)
            return if (v.size >= 14) v.average() else null
        }
        val res = mutableListOf<Tendance>()
        val m30 = moyenne(fin.minusDays(29), fin)
        val m60 = moyenne(fin.minusDays(59), fin.minusDays(30))
        if (m30 != null && m60 != null) res += Tendance("30 derniers jours, par rapport aux 30 d'avant", m30, m60, thermo != null)
        val an = moyenne(fin.minusDays(29).minusYears(1), fin.minusYears(1))
        if (m30 != null && an != null) res += Tendance("30 derniers jours, par rapport à l'an dernier", m30, an, thermo != null)
        return res
    }

    /** Ordre de grandeur pour un foyer semblable (moyennes nationales arrondies). */
    fun comparer(foyer: Foyer, r: Repartition?): Comparaison? {
        val p = foyer.personnes ?: return null
        if (r == null) return null
        val usages = 1200.0 + 550.0 * p
        val eau = when (foyer.eauChaude) {
            "electrique" -> 800.0 * p; "thermodynamique" -> 320.0 * p; else -> 0.0
        }
        val parM2 = if (foyer.logement == "appartement") 55.0 else 80.0
        val chauffage = when (foyer.chauffage) {
            "electrique" -> foyer.surface?.let { it * parM2 }
            "pac" -> foyer.surface?.let { it * parM2 / 2.5 }
            "gaz", "fioul", "bois" -> 0.0
            else -> null
        }
        return if (chauffage != null) {
            Comparaison(r.total, usages + eau + chauffage, "chauffage, eau chaude et usages, année type")
        } else {
            Comparaison(r.total - r.chauffage, usages + eau, "hors chauffage")
        }
    }

    private fun eur(x: Double) = "${x.roundToInt()} €"

    fun conseils(a: AnalyseConso, jours: List<JourConso>, couleurs: Map<String, Couleur>, t: Tarifs, foyer: Foyer, bilan: BilanEnergie?): List<ConseilEnergie> {
        val c = mutableListOf<ConseilEnergie>()
        a.talonW?.let { w ->
            if (w > TALON_COURANT) {
                val gain = (w - TALON_COURANT * 0.8) * 8.76 * a.prixMoyen
                c += ConseilEnergie(
                    "talon", "Ton talon est élevé : ${w.roundToInt()} W en permanence",
                    "C'est ce qui consomme jour et nuit, même quand tout semble éteint : ${eur(a.talonEurAn ?: 0.0)} par an. " +
                        "Un talon courant tourne autour de 80 à 150 W. Piste : multiprise à interrupteur pour la télé, la box et la console, " +
                        "vieux frigo ou congélateur (le plus gourmand des appareils en marche permanente), pompe de piscine, aquarium, " +
                        "ballon d'eau chaude qui chauffe aussi le jour. Pour trouver le coupable : couper un disjoncteur à la fois en regardant le compteur.",
                    gain, if (w > 300) "haute" else "moyenne", "talon",
                )
            }
        }
        bilan?.parCouleur?.get(Couleur.ROUGE)?.let { rouge ->
            if (rouge.jours > 0) {
                val hpJour = rouge.hpKwh / rouge.jours
                val gain = hpJour * 22 * 0.3 * (t.rougeHp - t.rougeHc)
                if (gain >= 10) c += ConseilEnergie(
                    "rouge", "Les jours rouges : ${"%.1f".format(hpJour)} kWh en heures pleines",
                    "Le kWh y coûte ${"%.2f".format(t.rougeHp)} € entre 6h et 22h, contre ${"%.2f".format(t.rougeHc)} € la nuit. " +
                        "Décaler 30 % de ces heures pleines (lessive, sèche-linge, lave-vaisselle, recharge, ballon d'eau chaude) après 22h " +
                        "ferait gagner environ ${eur(gain)} sur les 22 jours rouges d'un hiver. Baisser le chauffage d'un ou deux degrés ces jours-là compte aussi beaucoup.",
                    gain, if (gain > 60) "haute" else "moyenne", "tempo",
                )
            }
        }
        val thermo = a.thermo.takeIf { chauffageVisible(it) }
        val r = a.repartition
        if (thermo != null && r != null && r.chauffage > 0) {
            val gain = r.chauffage * 0.07 * a.prixMoyen
            c += ConseilEnergie(
                "chauffage", "Le chauffage : environ ${(r.chauffage / r.total * 100).roundToInt()} % de ta consommation",
                "Chaque degré de froid en plus dehors te coûte ${"%.1f".format(thermo.kwhParDju)} kWh par jour. Sur une année type, " +
                    "le chauffage représente environ ${(r.chauffage / 100).roundToInt() * 100} kWh. Baisser la consigne d'un degré économise environ 7 % : " +
                    "${eur(gain)} par an. 19 °C dans les pièces de vie, 17 °C dans les chambres, et un programmateur pour baisser la nuit et en journée quand personne n'est là.",
                gain, if (r.chauffage / r.total > 0.5) "haute" else "moyenne", "chauffage",
            )
        }
        if (r != null && r.eauChaude > 0 && foyer.eauChaude == "electrique") {
            val hc = a.profilSemaine?.let { p -> listOf(22, 23, 0, 1, 2, 3, 4, 5).sumOf { p[it] } / p.sum().coerceAtLeast(1.0) }
            c += ConseilEnergie(
                "eau_chaude", "L'eau chaude : environ ${(r.eauChaude / 100).roundToInt() * 100} kWh par an",
                "Vérifie que le ballon ne chauffe qu'en heures creuses (contacteur jour/nuit sur « auto ») et que sa température est réglée vers 55 °C : " +
                    "au-delà, il perd de la chaleur pour rien. Une douche plus courte d'une minute, c'est environ 5 % d'eau chaude en moins." +
                    (if (hc != null && hc < 0.35) " Ta nuit pèse peu dans ta journée type : le ballon chauffe peut-être en partie en heures pleines." else ""),
                r.eauChaude * 0.05 * a.prixMoyen, "basse", "eau_chaude",
            )
        }
        val kva = foyer.puissanceKva
        if (kva != null && a.pointeW != null && a.joursHoraires >= 30) {
            // La mesure est une moyenne sur 30 ou 60 min : la vraie pointe est plus haute, on garde une marge.
            val besoin = a.pointeW / 1000 * 1.5
            val conseille = Foyer.PUISSANCES.firstOrNull { it >= besoin } ?: kva
            if (conseille < kva) {
                val gain = (kva - conseille) / 3 * 36.0
                c += ConseilEnergie(
                    "puissance", "Ton abonnement de $kva kVA est peut-être trop fort",
                    "Ta plus forte demi-heure ou heure a atteint ${"%.1f".format(a.pointeW / 1000)} kW (le ${jourEnClair(a.pointeLe ?: "")}). " +
                        "Même avec une marge pour les pointes de quelques minutes, $conseille kVA pourraient suffire, soit environ ${eur(gain)} d'abonnement en moins par an. " +
                        "À vérifier sur un hiver complet avant de changer : si le disjoncteur saute, on remonte d'un cran.",
                    gain, "basse", "abonnement",
                )
            }
        }
        a.tendances.firstOrNull()?.let { td ->
            if (td.ecart > 0.15 && td.kwhJour - td.kwhJourAvant > 1.0) {
                c += ConseilEnergie(
                    "hausse", "Ta consommation monte : +${(td.ecart * 100).roundToInt()} %",
                    "Sur les ${td.libelle}, ta consommation est passée de ${"%.1f".format(td.kwhJourAvant)} à ${"%.1f".format(td.kwhJour)} kWh par jour" +
                        (if (td.corrigeMeteo) ", météo déjà prise en compte" else "") +
                        ". Un nouvel appareil, un chauffage d'appoint, un ballon qui chauffe plus ? Le profil horaire aide à voir à quelle heure ça se passe.",
                    (td.kwhJour - td.kwhJourAvant) * 365 * a.prixMoyen, "moyenne", "usages",
                )
            }
        }
        a.comparaison?.let { cp ->
            if (cp.reference > 0 && cp.toi > cp.reference * 1.25) {
                c += ConseilEnergie(
                    "comparaison", "Tu consommes plus qu'un foyer semblable",
                    "Environ ${(cp.toi / 100).roundToInt() * 100} kWh par an (${cp.detail}) contre ${(cp.reference / 100).roundToInt() * 100} pour un foyer comparable, en ordre de grandeur. " +
                        "Ce repère est grossier (isolation, météo, équipements) : regarde d'abord le talon et le chauffage.",
                    null, "basse", "usages",
                )
            }
        }
        if (bilan != null && bilan.coutTempo > bilan.coutBase) {
            c += ConseilEnergie(
                "option", "L'option Base aurait coûté ${eur(bilan.coutTempo - bilan.coutBase)} de moins",
                "Sur la période importée, Tempo t'a coûté plus cher que l'option Base. À juger sur un hiver complet : " +
                    "Tempo gagne surtout si tu peux réduire fortement ta consommation les 22 jours rouges.",
                null, "moyenne", "contrat",
            )
        }
        if (jours.any { it.estime }) {
            c += ConseilEnergie(
                "courbe", "Active la courbe de charge sur le site d'Enedis",
                "Une partie de tes relevés est journalière : heures pleines et creuses sont estimées, et sans détail horaire on ne voit ni le talon ni ta journée type. " +
                    "Sur ton compte Enedis, active « l'enregistrement de la consommation horaire », puis importe le fichier de consommation horaire.",
                null, "basse", "autre",
            )
        }
        return c.sortedByDescending { it.gainEurAn ?: 0.0 }
    }

    private fun mediane(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}

// ---------------------------------------------------------------------------
// energie.json : ce que l'appli publie dans Drive pour que Claude donne ses conseils (agrégats, jamais la courbe brute)
// ---------------------------------------------------------------------------

@Serializable
data class FichierEnergie(
    val version: Int = 1,
    @SerialName("genere_le") val genereLe: String? = null,
    val debut: String,
    val fin: String,
    @SerialName("jours_complets") val joursComplets: Int,
    @SerialName("jours_horaires") val joursHoraires: Int,
    val foyer: Foyer,
    val tarifs: Tarifs,
    @SerialName("cout_tempo") val coutTempo: Double? = null,
    @SerialName("cout_base") val coutBase: Double? = null,
    @SerialName("par_couleur") val parCouleur: List<CouleurE> = emptyList(),
    val mois: List<MoisE> = emptyList(),
    @SerialName("kwh_jour") val kwhJour: Double? = null,
    @SerialName("prix_moyen_kwh") val prixMoyen: Double? = null,
    @SerialName("talon_w") val talonW: Double? = null,
    @SerialName("talon_eur_an") val talonEurAn: Double? = null,
    @SerialName("pointe_w") val pointeW: Double? = null,
    @SerialName("pointe_le") val pointeLe: String? = null,
    /** kWh par degré-jour (base 18 °C), consommation à 0 degré-jour, qualité de l'ajustement (0-1). */
    val thermo: ThermoE? = null,
    /** kWh/an sur une année type (2 300 degrés-jours). */
    val repartition: RepartitionE? = null,
    /** kWh moyens de chaque heure d'horloge (indice 0 = 0h-1h). */
    @SerialName("profil_semaine_kwh") val profilSemaine: List<Double>? = null,
    @SerialName("profil_weekend_kwh") val profilWeekend: List<Double>? = null,
    val tendances: List<TendanceE> = emptyList(),
    val comparaison: ComparaisonE? = null,
    @SerialName("conseils_appli") val conseilsAppli: List<ConseilEnergie> = emptyList(),
    /** 62 derniers jours : couleur Tempo, kWh en heures pleines et creuses, température moyenne. */
    @SerialName("jours_recents") val joursRecents: List<JourE> = emptyList(),
) {
    @Serializable data class CouleurE(val couleur: String, val jours: Int, @SerialName("hp_kwh") val hpKwh: Double, @SerialName("hc_kwh") val hcKwh: Double, val cout: Double)
    @Serializable data class MoisE(val mois: String, val kwh: Double, @SerialName("cout_tempo") val coutTempo: Double, @SerialName("cout_base") val coutBase: Double)
    @Serializable data class ThermoE(@SerialName("kwh_par_dju") val kwhParDju: Double, @SerialName("base_kwh_jour") val baseKwhJour: Double, val r2: Double, val jours: Int)
    @Serializable data class RepartitionE(val chauffage: Double, @SerialName("eau_chaude") val eauChaude: Double, val talon: Double, val autres: Double)
    @Serializable data class TendanceE(val libelle: String, @SerialName("kwh_jour") val kwhJour: Double, @SerialName("kwh_jour_avant") val kwhJourAvant: Double, @SerialName("corrige_meteo") val corrigeMeteo: Boolean)
    @Serializable data class ComparaisonE(@SerialName("toi_kwh_an") val toi: Double, @SerialName("reference_kwh_an") val reference: Double, val detail: String)
    @Serializable data class JourE(val jour: String, val couleur: String? = null, @SerialName("hp_kwh") val hpKwh: Double, @SerialName("hc_kwh") val hcKwh: Double, @SerialName("temperature") val temperature: Double? = null)

    companion object {
        private fun r(x: Double, n: Int = 2): Double = java.math.BigDecimal(x).setScale(n, java.math.RoundingMode.HALF_UP).toDouble()

        fun depuis(
            jours: List<JourConso>,
            couleurs: Map<String, Couleur>,
            temperatures: Map<String, Double>,
            tarifs: Tarifs,
            foyer: Foyer,
            bilan: BilanEnergie?,
            a: AnalyseConso?,
        ): FichierEnergie? {
            if (jours.isEmpty()) return null
            return FichierEnergie(
                debut = bilan?.debut ?: jours.first().jour,
                fin = bilan?.fin ?: jours.last().jour,
                joursComplets = jours.count { it.complet },
                joursHoraires = jours.count { it.heures != null },
                foyer = foyer,
                tarifs = tarifs,
                coutTempo = bilan?.coutTempo?.let { r(it) },
                coutBase = bilan?.coutBase?.let { r(it) },
                parCouleur = bilan?.parCouleur?.map { (c, x) -> CouleurE(c.name.lowercase(), x.jours, r(x.hpKwh, 1), r(x.hcKwh, 1), r(x.cout)) }.orEmpty(),
                mois = bilan?.mois?.map { MoisE(it.mois, r(it.kwh, 1), r(it.coutTempo), r(it.coutBase)) }.orEmpty(),
                kwhJour = a?.kwhJour?.let { r(it) },
                prixMoyen = a?.prixMoyen?.let { r(it, 4) },
                talonW = a?.talonW?.let { r(it, 0) },
                talonEurAn = a?.talonEurAn?.let { r(it, 0) },
                pointeW = a?.pointeW?.let { r(it, 0) },
                pointeLe = a?.pointeLe,
                thermo = a?.thermo?.let { ThermoE(r(it.kwhParDju, 3), r(it.baseKwhJour), r(it.r2), it.jours) },
                repartition = a?.repartition?.let { RepartitionE(r(it.chauffage, 0), r(it.eauChaude, 0), r(it.talon, 0), r(it.autres, 0)) },
                profilSemaine = a?.profilSemaine?.map { r(it / 1000, 3) },
                profilWeekend = a?.profilWeekend?.map { r(it / 1000, 3) },
                tendances = a?.tendances?.map { TendanceE(it.libelle, r(it.kwhJour), r(it.kwhJourAvant), it.corrigeMeteo) }.orEmpty(),
                comparaison = a?.comparaison?.let { ComparaisonE(r(it.toi, 0), r(it.reference, 0), it.detail) },
                conseilsAppli = a?.conseils.orEmpty().map { it.copy(gainEurAn = it.gainEurAn?.let { g -> r(g, 0) }) },
                joursRecents = jours.filter { it.complet }.takeLast(62).map { j ->
                    JourE(j.jour, couleurs[j.jour]?.takeIf { it != Couleur.INCONNUE }?.name?.lowercase(), r(j.hpWh / 1000), r(j.hcWh / 1000), temperatures[j.jour]?.let { r(it, 1) })
                },
            )
        }
    }
}
