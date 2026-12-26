#include "moteur.h"
#include <algorithm>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>

namespace poche {

// Un lot court : l'arrêt demandé pendant une longue lecture est pris en compte sans attendre.
static constexpr int LOT = 128;

Moteur * Moteur::ouvrir(const std::string & fichier, int contexte, int fils, bool econome) {
    static const bool pret = [] { llama_backend_init(); return true; }();
    (void) pret;
    auto * m = new Moteur();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    // Par défaut, le moteur garde une copie des poids rangée pour aller plus vite : plus d'un gigaoctet que le téléphone
    // ne peut pas reprendre. En économe, il lit le fichier directement, et le système libère ces pages au besoin.
    mp.use_extra_bufts = !econome;
    m->modele = llama_model_load_from_file(fichier.c_str(), mp);
    if (!m->modele) { delete m; return nullptr; }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = contexte;
    cp.n_batch = LOT;
    cp.n_ubatch = LOT;
    cp.n_seq_max = 1;
    cp.n_threads = fils;
    cp.n_threads_batch = fils;
    m->ctx = llama_init_from_model(m->modele, cp);
    if (!m->ctx) { delete m; return nullptr; }
    m->mots = llama_model_get_vocab(m->modele);
    m->lot = llama_batch_ext_init(m->ctx);

    // Réglages prudents : un petit modèle s'égare vite quand on le laisse trop libre.
    m->choix = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(m->choix, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(m->choix, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(m->choix, llama_sampler_init_temp(0.6f));
    llama_sampler_chain_add(m->choix, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    return m;
}

Moteur::~Moteur() {
    if (choix) llama_sampler_free(choix);
    if (lot) llama_batch_ext_free(lot);
    if (ctx) llama_free(ctx);
    if (modele) llama_model_free(modele);
}

std::vector<llama_token> Moteur::decouper(const std::string & texte) const {
    int n = -llama_tokenize(mots, texte.data(), (int) texte.size(), nullptr, 0, false, true);
    std::vector<llama_token> jetons(std::max(n, 0));
    if (n > 0) llama_tokenize(mots, texte.data(), (int) texte.size(), jetons.data(), n, false, true);
    return jetons;
}

int Moteur::compter(const std::string & texte) const { return (int) decouper(texte).size(); }

int Moteur::traiter(const llama_token * jetons, int nombre) {
    llama_batch_ext_clear(lot);
    for (int i = 0; i < nombre; i++) {
        const int32_t place = llama_batch_ext_add_token(lot, 0, jetons[i]);
        const llama_pos p = position + i;
        if (place < 0 || !llama_batch_ext_set_pos(lot, place, &p)) return ERREUR;
        if (i == nombre - 1 && !llama_batch_ext_set_output_logits(lot, place, true)) return ERREUR;
    }
    if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, lot) != 0) return ERREUR;
    position += nombre;
    return FAIT;
}

int Moteur::lire(const std::string & texte) {
    arret = false;
    lecture = 0;
    std::vector<llama_token> jetons;
    if (attente >= 0) jetons.push_back(attente);
    else if (position == 0 && llama_vocab_get_add_bos(mots)) jetons.push_back(llama_vocab_bos(mots));   // Gemma et LFM en ont besoin, pas Qwen
    for (llama_token j : decouper(texte)) jetons.push_back(j);
    if (jetons.empty()) return 0;
    const int total = (int) jetons.size();
    if (position + total >= contexte()) return PLEIN;
    attente = -1;
    for (int fait = 0; fait < total; ) {
        if (arret) return ARRETE;
        const int n = std::min(LOT, total - fait);
        if (traiter(jetons.data() + fait, n) != FAIT) return ERREUR;
        fait += n;
        lecture = 100 * fait / total;
    }
    return total;
}

int Moteur::suivant(std::string & morceau) {
    morceau.clear();
    if (attente >= 0) {
        if (position + 1 >= contexte()) return PLEIN;
        const llama_token j = attente;
        attente = -1;
        if (traiter(&j, 1) != FAIT) return ERREUR;
    }
    const llama_token j = llama_sampler_sample(choix, ctx, -1);
    attente = j;
    if (llama_vocab_is_eog(mots, j)) return 1;
    char tampon[256];
    const int n = llama_token_to_piece(mots, j, tampon, sizeof tampon, 0, false);
    if (n > 0) morceau.assign(tampon, n);
    return FAIT;
}

void Moteur::vider() {
    llama_memory_clear(llama_get_memory(ctx), true);
    llama_sampler_reset(choix);
    position = 0;
    attente = -1;
}

bool Moteur::garder(const std::string & fichier) {
    repere.clear();
    const size_t n = llama_state_seq_get_size(ctx, 0);
    if (attente >= 0 || position == 0 || n == 0) return false;
    const int32_t p = position;
    repere.resize(sizeof p + n);
    std::memcpy(repere.data(), &p, sizeof p);
    if (llama_state_seq_get_data(ctx, repere.data() + sizeof p, n, 0) != n) { repere.clear(); return false; }
    if (!fichier.empty()) {
        // Un nom provisoire : une appli fermée au mauvais moment ne laisse pas un fichier à moitié écrit.
        const std::string provisoire = fichier + ".partiel";
        std::ofstream sortie(provisoire, std::ios::binary | std::ios::trunc);
        sortie.write(reinterpret_cast<const char *>(repere.data()), (std::streamsize) repere.size());
        sortie.close();
        if (!sortie || std::rename(provisoire.c_str(), fichier.c_str()) != 0) std::remove(provisoire.c_str());
    }
    return true;
}

bool Moteur::revenir(const std::string & fichier) {
    if (!fichier.empty()) {
        std::ifstream entree(fichier, std::ios::binary);
        repere.assign(std::istreambuf_iterator<char>(entree), std::istreambuf_iterator<char>());
    }
    vider();
    int32_t p = 0;
    if (repere.size() <= sizeof p) return false;
    std::memcpy(&p, repere.data(), sizeof p);
    const size_t n = repere.size() - sizeof p;
    if (p <= 0 || p >= contexte() || llama_state_seq_set_data(ctx, repere.data() + sizeof p, n, 0) != n) {
        repere.clear();
        vider();
        return false;
    }
    position = p;
    return true;
}

std::string Moteur::description() const {
    char texte[128] = "";
    llama_model_desc(modele, texte, sizeof texte);
    return texte;
}

}  // namespace poche
