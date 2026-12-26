package fr.rbb.nexuspoche.modele

import fr.rbb.nexuspoche.moteur.Dialogue
import java.io.File

/**
 * Un modèle proposé. L'adresse désigne une version figée du dépôt, et l'empreinte est vérifiée après le
 * téléchargement : l'appli n'ouvre jamais un fichier différent de celui qui a été essayé.
 */
enum class Modele(
    val nom: String,
    val resume: String,
    val depot: String,
    val version: String,
    val fichier: String,
    val taille: Long,
    val sha256: String,
    /** Mémoire réservée une fois chargé sans économie, mesurée sur un PC. */
    val memoire: Long,
    val dialogue: Dialogue,
) {
    MALIN(
        "Malin", "Le plus fiable en français (Gemma 4 E2B)",
        "unsloth/gemma-4-E2B-it-GGUF", "0314792d7f1f7e229411f620751375812bb9faf2", "gemma-4-E2B-it-Q4_0.gguf",
        3_041_378_400, "31d3a3c630d4e71a7416498c42660dd3805066948acaec76a47e1ffac7010132", 1_500_000_000, Dialogue.GEMMA,
    ),
    LEGER(
        "Léger", "Trois fois plus petit à télécharger, se trompe plus souvent (Qwen3 1.7B)",
        "unsloth/Qwen3-1.7B-GGUF", "d7f544eead698dbd1f15126ef60b45a1e1933222", "Qwen3-1.7B-Q4_0.gguf",
        1_056_782_912, "c876f159707a4e4f70e045106c69db15bfc935a4981706fd4f65c6e7ea1e81c5", 1_600_000_000, Dialogue.QWEN,
    ),
    VIF(
        "Vif", "Le plus petit et le plus rapide, mauvais en calcul (LFM2.5 1.2B)",
        "LiquidAI/LFM2.5-1.2B-Instruct-GGUF", "8ed288026e23958ad9dfa92d53ed773a8eee7125", "LFM2.5-1.2B-Instruct-QAD-Q4_0.gguf",
        695_755_488, "bb741ebb106d543e9de114b843a3d3d73d51c74b5801e69da2abde821a0cb3e1", 760_000_000, Dialogue.LFM,
    );

    val adresse get() = "https://huggingface.co/$depot/resolve/$version/$fichier"

    fun dans(dossier: File) = File(dossier, fichier)
    fun installe(dossier: File) = dans(dossier).length() == taille

    /**
     * Vrai s'il faut ménager la mémoire, sinon Android ferme l'appli. La marge est courte parce que le mode rapide change
     * tout, et qu'une fermeture se rattrape : l'appli la remarque et passe en économe.
     */
    fun econome(libre: Long) = libre < memoire * 115 / 100

    companion object {
        /** Le grand demande un téléphone d'au moins 6 Go (Android en annonce toujours un peu moins). */
        fun conseille(memoireTotale: Long) = if (memoireTotale >= 5_000_000_000) MALIN else LEGER
    }
}
