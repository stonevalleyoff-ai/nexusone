// Le moteur de NEXUS de poche : un modèle GGUF, un seul fil de discussion, sur le processeur du téléphone.
// Aucune dépendance à Android ici : le même code est essayé sur un PC avec le vrai modèle.
#pragma once
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"

namespace poche {

enum Resultat { FAIT = 0, ARRETE = -1, PLEIN = -2, ERREUR = -3 };

class Moteur {
public:
    /** nullptr si le fichier n'est pas un modèle lisible ou si la mémoire manque. */
    static Moteur * ouvrir(const std::string & fichier, int contexte, int fils, bool econome);
    ~Moteur();

    /** Fait lire un texte au modèle, à la suite du fil. Renvoie le nombre de jetons lus, ou un Resultat négatif. */
    int lire(const std::string & texte);
    /** Écrit le jeton suivant dans `morceau` (parfois une moitié de lettre accentuée). FAIT, ou 1 quand la réponse est finie. */
    int suivant(std::string & morceau);

    int compter(const std::string & texte) const;
    int occupe() const { return position + (attente >= 0 ? 1 : 0); }
    int contexte() const { return (int) llama_n_ctx(ctx); }
    void vider();
    /**
     * Retient ce qui vient d'être lu (les consignes), pour y revenir sans le relire ; aussi dans `fichier` s'il est
     * donné, pour la prochaine ouverture de l'appli.
     */
    bool garder(const std::string & fichier);
    /** Remet le modèle juste après ce que `garder` a retenu, ou ce que contient `fichier` s'il est donné. */
    bool revenir(const std::string & fichier);
    void regler_fils(int fils) { llama_set_n_threads(ctx, fils, fils); }
    void demander_arret() { arret = true; }
    /** Part du texte en cours déjà lue, de 0 à 100. */
    int avancement() const { return lecture; }
    std::string description() const;

private:
    Moteur() = default;
    std::vector<llama_token> decouper(const std::string & texte) const;
    int traiter(const llama_token * jetons, int nombre);

    llama_model * modele = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * mots = nullptr;
    llama_batch_ext * lot = nullptr;
    llama_sampler * choix = nullptr;
    std::vector<uint8_t> repere;    // ce que `garder` a retenu : la position (4 octets), puis l'état du modèle
    int position = 0;               // jetons déjà dans la mémoire du modèle
    llama_token attente = -1;       // dernier jeton choisi, pas encore relu par le modèle
    std::atomic<bool> arret{false};
    std::atomic<int> lecture{0};
};

}  // namespace poche
