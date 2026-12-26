package fr.rbb.nexuspoche.modele

import java.io.File

/** Un fichier à télécharger : son adresse désigne une version figée, et son empreinte est vérifiée avant usage. */
interface Distant {
    val adresse: String
    val fichier: String
    val taille: Long
    val sha256: String

    fun dans(dossier: File) = File(dossier, fichier)
    fun installe(dossier: File) = dans(dossier).length() == taille
}

/** Ce qu'il faut pour parler avec NEXUS : l'oreille (Kroko), de quoi entendre un silence (Silero) et la voix (Piper, avec la prononciation d'eSpeak NG). */
enum class FichierVoix(
    private val depot: Depot, private val chemin: String, override val fichier: String,
    override val taille: Long, override val sha256: String,
) : Distant {
    ENCODEUR(Depot.OREILLE, "encoder.onnx", "oreille/encoder.onnx", 70_092_599, "e02facae1daf6f1f13da67ea3ace7c722516d0868d1768d78c0580bc22cc0c5b"),
    DECODEUR(Depot.OREILLE, "decoder.onnx", "oreille/decoder.onnx", 617_488, "6aed547570e3ab5afc05429a017cedd3a056c16df3baa5703f02461cefa25bac"),
    JONCTION(Depot.OREILLE, "joiner.onnx", "oreille/joiner.onnx", 336_817, "a51eec759bcdcaae2614686fa2a8b57417b2d420dd55a5a5558b388d35a9b2b6"),
    SYLLABES(Depot.OREILLE, "tokens.txt", "oreille/tokens.txt", 5_415, "fedfb9c844bfb2bf14171f8184863e3d617b815a8667bdd9fc9a3149fde73298"),
    SILENCE(Depot.SILENCE, "silero_vad.onnx", "oreille/silence.onnx", 1_807_522, "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28"),
    TIMBRE(Depot.VOIX, "fr_FR-siwis-medium.onnx", "piper/voix.onnx", 63_201_421, "830f55d861ce7c8a442fd5593890ff5ee50c9d5efd4c4f42d24d537fe46d2d52"),
    SONS(Depot.VOIX, "tokens.txt", "piper/tokens.txt", 921, "87c8ef66eae5473ed0cc0366b3964c736ca6c5f676c979522ea31234e47430b9"),
    PHONDATA(Depot.VOIX, "espeak-ng-data/phondata", "piper/espeak-ng-data/phondata", 550_424, "4e0288957874029a8c3c9f41a8f517ad4bf18127046decbdd4b9d1d6807ce3a3"),
    PHONINDEX(Depot.VOIX, "espeak-ng-data/phonindex", "piper/espeak-ng-data/phonindex", 39_074, "3ca7b8fa3b42624e4b0f152707e7a39245fce569aa99ea47c055d9e622fcf0c4"),
    PHONTAB(Depot.VOIX, "espeak-ng-data/phontab", "piper/espeak-ng-data/phontab", 55_796, "886f3fa402cb0ba73d483aa8ad000af47a6b7cc06293c75a97913fba68a530f6"),
    INTONATIONS(Depot.VOIX, "espeak-ng-data/intonations", "piper/espeak-ng-data/intonations", 2_040, "3f8af65fd3eda9759a10f021d61361c120871f463515229c925995c7f90918cc"),
    FRANCAIS(Depot.VOIX, "espeak-ng-data/fr_dict", "piper/espeak-ng-data/fr_dict", 63_727, "e399ab924c4d10beef1fc310b30ea56e4ddfd8b4b64b8ed978e9c65394d49b2d"),
    ANGLAIS(Depot.VOIX, "espeak-ng-data/en_dict", "piper/espeak-ng-data/en_dict", 166_944, "71bd330ba8a2e3e8076e631508208ef49449d6147c17b7bd2b4b1e1468292e35"),
    LANGUE_FR(Depot.VOIX, "espeak-ng-data/lang/roa/fr", "piper/espeak-ng-data/lang/roa/fr", 79, "95f44834b48c075dad13eace54d2c98ff79b81aa0074dd67eebaf66c2909eef8"),
    LANGUE_EN(Depot.VOIX, "espeak-ng-data/lang/gmw/en", "piper/espeak-ng-data/lang/gmw/en", 140, "4605d5330801de3641c6e366d15f129ea1f5ffbce8722642aba01ace07ab9c83");

    enum class Depot(val base: String) {
        OREILLE("csukuangfj/sherpa-onnx-streaming-zipformer-fr-kroko-2025-08-06/resolve/08b84b7b7cf519be9817e9c16919d96a7a8bad91"),
        SILENCE("csukuangfj/vad/resolve/fba88cd2e921609e7675c3aaf51e0b9b295da4bc"),
        VOIX("csukuangfj/vits-piper-fr_FR-siwis-medium/resolve/6b956227093bc8f9c05e5549508c4a510e97ef26"),
    }

    override val adresse get() = "https://huggingface.co/${depot.base}/$chemin"

    companion object {
        val TOTAL = entries.sumOf { it.taille }

        fun installes(dossier: File) = entries.all { it.installe(dossier) }

        /** Octets déjà là, fichiers entamés compris. */
        fun recus(dossier: File, t: Telechargement) = entries.sumOf { if (it.installe(dossier)) it.taille else t.provisoire(it).length() }
    }
}
