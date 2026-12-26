package fr.rbb.nexuspoche.moteur

import java.io.File

/** Ce qu'il faut savoir du processeur : ses cœurs rapides, et s'il a les instructions dont le moteur se sert. */
class Processeur(private val racine: File = File("/")) {
    /** Les vitesses maximales de chaque cœur, en kHz (0 quand le téléphone ne le dit pas). */
    val vitesses: List<Int> by lazy {
        val dossier = File(racine, "sys/devices/system/cpu")
        generateSequence(0) { it + 1 }.map { File(dossier, "cpu$it") }.takeWhile { it.isDirectory }
            .map { d -> runCatching { File(d, "cpufreq/cpuinfo_max_freq").readText().trim().toInt() }.getOrDefault(0) }
            .toList()
    }

    val coeurs: Int get() = vitesses.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()

    /** Les cœurs nettement plus rapides que les plus lents ; tous s'ils se valent. Les lents freineraient les autres. */
    val rapides: Int get() {
        val lent = vitesses.minOrNull() ?: 0
        val vite = vitesses.maxOrNull() ?: 0
        if (lent == 0 || vite <= lent * 1.15) return coeurs.coerceIn(1, 4)
        val seuil = lent + (vite - lent) / 3
        return vitesses.count { it > seuil }.coerceIn(1, 6)
    }

    /**
     * Les nombres de fils à départager par la mesure. La vitesse annoncée ne suffit pas à choisir : certaines puces ont
     * deux gros cœurs et six petits à des fréquences presque égales.
     */
    val candidats: List<Int> get() = listOf(2, rapides, rapides + 2, coeurs).map { it.coerceIn(1, minOf(coeurs, 8)) }.distinct().sorted()

    /**
     * Les fils de l'IA pendant une conversation à la voix, si elle en a [fils] d'habitude. Piper ne calcule que par à-coups :
     * essayé sur un PC, lui réserver des cœurs ralentit plus l'IA que de les partager. Avec six cœurs ou plus, les
     * derniers apportent peu à l'IA : on lui en laisse deux.
     */
    fun enParlant(fils: Int) = if (coeurs >= 6) minOf(fils, coeurs - 2) else fils

    /** Le moteur est compilé pour les puces 64 bits qui ont ces instructions (depuis 2018 environ). */
    val compatible: Boolean get() {
        val traits = runCatching { File(racine, "proc/cpuinfo").readLines() }.getOrDefault(emptyList())
            .filter { it.startsWith("Features") }
        // Chaque cœur doit les avoir : le système peut déplacer le calcul de l'un à l'autre.
        return traits.isEmpty() || traits.all { l -> l.split(' ', '\t').let { "asimddp" in it && "asimdhp" in it } }
    }
}
