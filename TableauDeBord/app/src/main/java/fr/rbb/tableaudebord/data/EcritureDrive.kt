package fr.rbb.tableaudebord.data

import fr.rbb.tableaudebord.net.ErreurApi
import fr.rbb.tableaudebord.net.GoogleApi

/**
 * Écrit dans Drive un fichier JSON qui appartient à l'appli (retours, corrections, demandes, alertes lues).
 * Met à jour le fichier déjà connu ; s'il n'est plus accessible (supprimé, appli réinstallée), reprend celui
 * du même nom plutôt que d'en créer un second ; sinon le crée. Renvoie l'id à retenir.
 */
internal suspend fun ecrireJsonAppli(api: GoogleApi, dossier: String, nom: String, idConnu: String?, contenu: String): String {
    suspend fun maj(id: String): Boolean = try {
        api.majJson(id, contenu)
        true
    } catch (e: ErreurApi) {
        // 403/404 : fichier supprimé, ou créé par quelqu'un d'autre que l'appli.
        if (e.code == 403 || e.code == 404) false else throw e
    }
    if (idConnu != null && maj(idConnu)) return idConnu
    val trouve = api.listerDrive(
        "'$dossier' in parents and name = '$nom' and trashed = false",
        "modifiedTime desc",
    ).firstOrNull()?.id
    if (trouve != null && trouve != idConnu && maj(trouve)) return trouve
    return api.creerJson(dossier, nom, contenu)
}
