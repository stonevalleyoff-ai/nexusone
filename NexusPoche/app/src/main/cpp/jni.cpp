// Le pont entre Kotlin (fr.rbb.nexuspoche.moteur.MoteurNatif) et le moteur. Les textes passent en octets UTF-8 :
// les chaînes JNI « modifiées » abîment les émojis, et un jeton peut s'arrêter au milieu d'une lettre.
#include <jni.h>
#include <string>
#include "moteur.h"

#ifdef __ANDROID__
#include <android/log.h>
static void journal(ggml_log_level niveau, const char * texte, void *) {
    if (niveau >= GGML_LOG_LEVEL_WARN && niveau != GGML_LOG_LEVEL_CONT) __android_log_print(ANDROID_LOG_WARN, "NexusPoche", "%s", texte);
}
#else
static void journal(ggml_log_level, const char *, void *) {}
#endif

using poche::Moteur;
#define M(p) reinterpret_cast<Moteur *>(p)
#define NATIF(type, nom) extern "C" JNIEXPORT type JNICALL Java_fr_rbb_nexuspoche_moteur_MoteurNatif_##nom

static std::string texte(JNIEnv * env, jbyteArray octets) {
    const jsize n = env->GetArrayLength(octets);
    std::string s(n, '\0');
    env->GetByteArrayRegion(octets, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

static jbyteArray octets(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray((jsize) s.size());
    if (a) env->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

NATIF(jlong, ouvrir)(JNIEnv * env, jobject, jbyteArray fichier, jint contexte, jint fils, jboolean econome) {
    llama_log_set(journal, nullptr);
    try { return reinterpret_cast<jlong>(Moteur::ouvrir(texte(env, fichier), contexte, fils, econome)); } catch (...) { return 0; }
}
NATIF(void, fermer)(JNIEnv *, jobject, jlong p) { delete M(p); }
NATIF(jint, lire)(JNIEnv * env, jobject, jlong p, jbyteArray t) {
    try { return M(p)->lire(texte(env, t)); } catch (...) { return poche::ERREUR; }
}
/** Les octets écrits ; un tableau vide pour un jeton sans texte ; null quand la réponse est finie (voir `etat`). */
NATIF(jbyteArray, suivant)(JNIEnv * env, jobject, jlong p, jintArray etat) {
    std::string morceau;
    jint r;
    try { r = M(p)->suivant(morceau); } catch (...) { r = poche::ERREUR; }
    env->SetIntArrayRegion(etat, 0, 1, &r);
    return r == poche::FAIT ? octets(env, morceau) : nullptr;
}
NATIF(jint, compter)(JNIEnv * env, jobject, jlong p, jbyteArray t) { return M(p)->compter(texte(env, t)); }
NATIF(jint, occupe)(JNIEnv *, jobject, jlong p) { return M(p)->occupe(); }
NATIF(jint, contexte)(JNIEnv *, jobject, jlong p) { return M(p)->contexte(); }
NATIF(jint, avancement)(JNIEnv *, jobject, jlong p) { return M(p)->avancement(); }
NATIF(void, vider)(JNIEnv *, jobject, jlong p) { M(p)->vider(); }
NATIF(jboolean, garder)(JNIEnv * env, jobject, jlong p, jbyteArray f) {
    try { return M(p)->garder(texte(env, f)); } catch (...) { return false; }
}
NATIF(jboolean, revenir)(JNIEnv * env, jobject, jlong p, jbyteArray f) {
    try { return M(p)->revenir(texte(env, f)); } catch (...) { M(p)->vider(); return false; }
}
NATIF(void, reglerFils)(JNIEnv *, jobject, jlong p, jint fils) { M(p)->regler_fils(fils); }
NATIF(void, demanderArret)(JNIEnv *, jobject, jlong p) { M(p)->demander_arret(); }
NATIF(jbyteArray, description)(JNIEnv * env, jobject, jlong p) { return octets(env, M(p)->description()); }
