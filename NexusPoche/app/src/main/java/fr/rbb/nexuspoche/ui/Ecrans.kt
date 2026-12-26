package fr.rbb.nexuspoche.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.nexuspoche.Etat
import fr.rbb.nexuspoche.Mesure
import fr.rbb.nexuspoche.Message
import fr.rbb.nexuspoche.Page
import fr.rbb.nexuspoche.Reception
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import java.util.Locale

/** Ce que les écrans demandent à l'appli. */
class Actions(
    val aller: (Page) -> Unit = {},
    val choisir: (Modele) -> Unit = {},
    val telecharger: () -> Unit = {},
    val arreterTelechargement: () -> Unit = {},
    val supprimer: (Modele) -> Unit = {},
    val ouvrir: (Page) -> Unit = {},
    val demander: (String) -> Unit = {},
    val arreter: () -> Unit = {},
    val nouvelle: () -> Unit = {},
    val mesurer: () -> Unit = {},
    val partager: (String) -> Unit = {},
)

private fun un(v: Double) = "%.1f".format(Locale.FRANCE, v)

@Composable
fun Appli(etat: Etat, actions: Actions) = ThemePoche {
    Column(Modifier.fillMaxSize().background(Teintes.Fond).safeDrawingPadding().imePadding()) {
        when (etat.page) {
            Page.ACCUEIL -> Accueil(etat, actions)
            Page.DISCUSSION -> Discussion(etat, actions)
            Page.MESURE -> PageMesure(etat, actions)
            Page.APROPOS -> APropos(actions)
        }
    }
}

@Composable
private fun Entete(titre: String, retour: (() -> Unit)?, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(Teintes.Panneau).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (retour != null) TextButton(retour) { Text("‹ Retour", color = Teintes.Accent, fontSize = 16.sp) } else Spacer(Modifier.padding(6.dp))
        Text(titre, Modifier.weight(1f).padding(horizontal = 6.dp), color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        action?.invoke()
    }
}

@Composable
private fun Erreur(texte: String?) {
    if (texte != null) Text(texte, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A1A1A)).padding(12.dp),
        color = Teintes.Mauvais, fontSize = 15.sp)
}

@Composable
private fun Accueil(etat: Etat, a: Actions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("◉ NEXUS de poche", color = Teintes.Accent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Une IA qui tourne dans ton téléphone. Une fois le modèle téléchargé, elle répond sans Internet et rien de ce que tu écris n'en sort.",
            color = Teintes.Encre, fontSize = 16.sp)
        if (etat.incompatible) {
            Erreur("Le processeur de ce téléphone est trop ancien pour NEXUS de poche.")
            return@Column
        }
        val libre = etat.reception == null && !etat.occupe
        for (m in Modele.entries) CarteModele(etat, m, libre, a)
        Erreur(etat.erreur)

        val m = etat.modele
        val r = etat.reception
        when {
            r is Reception.EnCours -> {
                LinearProgressIndicator({ r.recu.toFloat() / m.taille }, Modifier.fillMaxWidth(), color = Teintes.Accent, trackColor = Teintes.Champ)
                val reste = if (r.octetsS > 0) ((m.taille - r.recu) / r.octetsS / 60 + 1).let { ", encore $it min environ" } else ""
                Text("${Telechargement.enGo(r.recu)} sur ${Telechargement.enGo(m.taille)}$reste. Garde l'appli ouverte.", color = Teintes.Doux, fontSize = 14.sp)
                OutlinedButton(a.arreterTelechargement, Modifier.fillMaxWidth()) { Text("Mettre en pause", color = Teintes.Encre, fontSize = 16.sp) }
            }
            r is Reception.Verification -> {
                LinearProgressIndicator({ r.part / 100f }, Modifier.fillMaxWidth(), color = Teintes.Bon, trackColor = Teintes.Champ)
                Text("Vérification du fichier : ${r.part} %", color = Teintes.Doux, fontSize = 14.sp)
            }
            m !in etat.installes -> {
                val deja = etat.commences[m] ?: 0
                Gros(if (deja > 0) "Reprendre (${Telechargement.enGo(m.taille - deja)} restants)" else "Télécharger (${Telechargement.enGo(m.taille)})", a.telecharger)
                Text("À faire en Wi-Fi. C'est le seul moment où l'appli va sur Internet.", color = Teintes.Doux, fontSize = 14.sp)
            }
            etat.chargement -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = Teintes.Accent)
                Text("Chargement du modèle en mémoire…", color = Teintes.Encre, fontSize = 16.sp)
            }
            else -> {
                Gros("Discuter") { a.ouvrir(Page.DISCUSSION) }
                OutlinedButton({ a.ouvrir(Page.MESURE) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Mesurer la vitesse", color = Teintes.Encre, fontSize = 17.sp)
                }
            }
        }
        TextButton({ a.aller(Page.APROPOS) }, Modifier.align(Alignment.CenterHorizontally)) { Text("À propos", color = Teintes.Doux, fontSize = 15.sp) }
    }
}

@Composable
private fun Gros(texte: String, action: () -> Unit) =
    Button(action, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(texte, fontSize = 18.sp, fontWeight = FontWeight.Bold) }

@Composable
private fun CarteModele(etat: Etat, m: Modele, libre: Boolean, a: Actions) {
    val choisi = etat.modele == m
    val forme = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(forme).background(if (choisi) Teintes.Champ else Teintes.Panneau)
        .border(if (choisi) 2.dp else 1.dp, if (choisi) Teintes.Accent else Teintes.Trait, forme)
        .clickable(enabled = libre) { a.choisir(m) }.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.nom, Modifier.weight(1f), color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(when {
                m in etat.installes -> "installé"
                m == etat.conseille -> "conseillé"
                else -> ""
            }, color = if (m in etat.installes) Teintes.Bon else Teintes.Accent, fontSize = 14.sp)
        }
        Text("${m.resume} · ${Telechargement.enGo(m.taille)}", color = Teintes.Doux, fontSize = 14.sp)
        if (choisi && libre && (m in etat.installes || (etat.commences[m] ?: 0) > 0)) {
            var sur by rememberSaveable(m) { mutableStateOf(false) }
            TextButton({ if (sur) { sur = false; a.supprimer(m) } else sur = true }) {
                Text(if (sur) "Toucher encore pour le supprimer" else "Supprimer du téléphone", color = if (sur) Teintes.Mauvais else Teintes.Doux, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun Discussion(etat: Etat, a: Actions) {
    Column(Modifier.fillMaxSize()) {
        Entete("NEXUS", { a.aller(Page.ACCUEIL) }) {
            TextButton(a.nouvelle, enabled = !etat.occupe && etat.messages.isNotEmpty()) {
                Text("Nouvelle", color = if (etat.occupe || etat.messages.isEmpty()) Teintes.Trait else Teintes.Accent, fontSize = 16.sp)
            }
        }
        val liste = rememberLazyListState()
        val dernier = etat.messages.lastOrNull()
        LaunchedEffect(etat.messages.size, dernier?.texte?.length, dernier?.chrono) {
            if (etat.messages.isNotEmpty() && !liste.isScrollInProgress) liste.scrollToItem(etat.messages.size, 0)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), liste, contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (etat.messages.isEmpty()) item {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pose-moi une question. Je peux expliquer, rédiger, résumer ou t'aider à réfléchir.", color = Teintes.Encre, fontSize = 17.sp)
                    Text("Je suis un petit modèle : je me trompe, surtout sur les faits précis et les calculs. Je ne vois ni ton agenda ni tes fichiers, " +
                        "et la discussion s'efface quand l'appli se ferme.", color = Teintes.Doux, fontSize = 15.sp)
                    if (etat.prepare) Text("Je lis mes consignes, tu peux déjà écrire.", color = Teintes.Accent, fontSize = 15.sp)
                    for (idee in listOf("Écris un message pour souhaiter un bon anniversaire à un collègue", "Explique-moi simplement comment marche une pompe à chaleur"))
                        Text(idee, Modifier.clip(RoundedCornerShape(12.dp)).background(Teintes.Champ).clickable(enabled = !etat.occupe) { a.demander(idee) }.padding(12.dp),
                            color = Teintes.Accent, fontSize = 15.sp)
                }
            }
            items(etat.messages) { Bulle(it, etat) }
            item { Erreur(etat.erreur); Spacer(Modifier.padding(2.dp)) }
        }
        var saisie by rememberSaveable { mutableStateOf("") }
        Row(Modifier.fillMaxWidth().background(Teintes.Panneau).padding(10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(saisie, { saisie = it }, Modifier.weight(1f), placeholder = { Text("Écris à NEXUS", color = Teintes.Doux) }, maxLines = 5)
            if (etat.repond) Button(a.arreter, Modifier.heightIn(min = 56.dp)) { Text("Arrêter", fontSize = 16.sp) }
            else Button({ a.demander(saisie); saisie = "" }, Modifier.heightIn(min = 56.dp), enabled = saisie.isNotBlank() && !etat.occupe) { Text("Envoyer", fontSize = 16.sp) }
        }
    }
}

@Composable
private fun Bulle(m: Message, etat: Etat) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.deMoi) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(14.dp)).background(if (m.deMoi) Teintes.Bouton else Teintes.Panneau).padding(12.dp)) {
            if (m.texte.isEmpty()) {
                val part = etat.lecture ?: 0
                Text(if (part in 1..99) "Je lis… $part %" else "Je réfléchis…", color = Teintes.Doux, fontSize = 16.sp)
            } else SelectionContainer { Text(misEnForme(m.texte), color = Teintes.Encre, fontSize = 16.sp) }
            m.note?.let { Text(it, Modifier.padding(top = 6.dp), color = Teintes.Attention, fontSize = 13.sp) }
            m.chrono?.let {
                Text("Premier mot après ${un(it.attenteS)} s · ${un(it.motsParSeconde)} mots/s", Modifier.padding(top = 6.dp), color = Teintes.Doux, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PageMesure(etat: Etat, a: Actions) {
    Column(Modifier.fillMaxSize()) {
        Entete("Vitesse", { a.aller(Page.ACCUEIL) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("NEXUS lit un texte, cherche le meilleur réglage pour ton téléphone, puis écrit une longue réponse. " +
                "Compte une à trois minutes, écran allumé, téléphone débranché.", color = Teintes.Encre, fontSize = 16.sp)
            val mesure = etat.mesure
            if (mesure != null) {
                LinearProgressIndicator({ mesure.first / Mesure.ETAPES.toFloat() }, Modifier.fillMaxWidth(), color = Teintes.Accent, trackColor = Teintes.Champ)
                Text("${mesure.second}…", color = Teintes.Doux, fontSize = 15.sp)
                OutlinedButton(a.arreter, Modifier.fillMaxWidth()) { Text("Arrêter", color = Teintes.Encre, fontSize = 16.sp) }
            } else Gros(if (etat.bilan == null) "Lancer la mesure" else "Refaire la mesure", a.mesurer)
            Erreur(etat.erreur)
            etat.bilan?.let { b ->
                Text(b.verdict, color = if (b.motsS >= 2.5) Teintes.Bon else if (b.motsS >= 1.2) Teintes.Attention else Teintes.Mauvais,
                    fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (b.tenue < 80) Text("Le téléphone ralentit en chauffant : la fin est à ${b.tenue} % de la vitesse du début.", color = Teintes.Attention, fontSize = 15.sp)
            }
            etat.rapport?.let { r ->
                SelectionContainer {
                    Text(r, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Teintes.Panneau).padding(14.dp), color = Teintes.Encre, fontSize = 14.sp)
                }
                Gros("Envoyer ce résultat") { a.partager(r) }
                OutlinedButton({ a.ouvrir(Page.DISCUSSION) }, Modifier.fillMaxWidth()) { Text("Discuter", color = Teintes.Encre, fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun APropos(a: Actions) {
    Column(Modifier.fillMaxSize()) {
        Entete("À propos", { a.aller(Page.ACCUEIL) })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (t in listOf(
                "Une appli d'essai, pour savoir si NEXUS peut vivre dans un téléphone. Elle ne remplace pas NEXUS sur PC et n'est pas reliée à Tableau de bord.",
                "Internet ne sert qu'à télécharger le modèle depuis Hugging Face. Ni tes messages ni tes mesures ne sont envoyés : le résultat d'une mesure ne part que si tu l'envoies toi-même.",
                "Moteur : llama.cpp, licence MIT, © les auteurs de ggml.",
                "Modèles : Gemma 4 E2B de Google et Qwen3 1.7B d'Alibaba Cloud, licence Apache 2.0, convertis par Unsloth ; " +
                    "LFM2.5 1.2B de Liquid AI, licence LFM 1.0.",
            )) Text(t, color = Teintes.Encre, fontSize = 16.sp)
        }
    }
}
