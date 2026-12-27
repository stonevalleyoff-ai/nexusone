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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.nexuspoche.Etat
import fr.rbb.nexuspoche.Mesure
import fr.rbb.nexuspoche.Message
import fr.rbb.nexuspoche.Moment
import fr.rbb.nexuspoche.Page
import fr.rbb.nexuspoche.R
import fr.rbb.nexuspoche.Reception
import fr.rbb.nexuspoche.Voix
import fr.rbb.nexuspoche.modele.FichierVoix
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.modele.Telechargement
import fr.rbb.nexuspoche.PocheViewModel.Companion.ENVOI_INTERNET
import fr.rbb.nexuspoche.PocheViewModel.Companion.ENVOI_WIKIPEDIA
import fr.rbb.nexuspoche.savoir.Demande
import fr.rbb.nexuspoche.savoir.Extrait
import fr.rbb.nexuspoche.savoir.Ou
import java.time.format.DateTimeFormatter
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
    val parler: () -> Unit = {},
    val conclure: () -> Unit = {},
    val mainsLibres: (Boolean) -> Unit = {},
    val proposerVoix: (Boolean) -> Unit = {},
    val telechargerVoix: () -> Unit = {},
    val supprimerVoix: () -> Unit = {},
    val retour: () -> Unit = {},
    val reprendre: (Long) -> Unit = {},
    val supprimerDiscussion: (Long) -> Unit = {},
    val seSouvenir: (Boolean) -> Unit = {},
    val oublier: (Long, String?) -> Unit = { _, _ -> },
    val ecrireSouvenir: (Long?, String) -> Unit = { _, _ -> },
    val toutOublier: () -> Unit = {},
    val permettre: (Ou, Boolean) -> Unit = { _, _ -> },
    val chercher: (Demande, Boolean) -> Unit = { _, _ -> },
    val expliquer: () -> Unit = {},
    val ouvrirPage: (String) -> Unit = {},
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
            Page.SOUVENIRS -> PageSouvenirs(etat, actions)
        }
    }
}

@Composable
internal fun Entete(titre: String, retour: (() -> Unit)?, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(Teintes.Panneau).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (retour != null) TextButton(retour) { Text("‹ Retour", color = Teintes.Accent, fontSize = 16.sp) } else Spacer(Modifier.padding(6.dp))
        Text(titre, Modifier.weight(1f).padding(horizontal = 6.dp), color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        action?.invoke()
    }
}

@Composable
internal fun Erreur(texte: String?) {
    if (texte != null) Text(texte, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A1A1A)).padding(12.dp),
        color = Teintes.Mauvais, fontSize = 15.sp)
}

@Composable
private fun Accueil(etat: Etat, a: Actions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("◉ NEXUS de poche", color = Teintes.Accent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Une IA qui tourne dans ton téléphone. Une fois le modèle téléchargé, elle répond sans Internet. " +
            if (etat.savoir.permis.isEmpty()) "Rien de ce que tu écris ou dis n'en sort." else "Seules les questions qu'elle cherche en ligne en sortent, et l'écran te montre lesquelles.",
            color = Teintes.Encre, fontSize = 16.sp)
        if (etat.incompatible) {
            Erreur("Le processeur de ce téléphone est trop ancien pour NEXUS de poche.")
            return@Column
        }
        val libre = etat.reception == null && !etat.occupe
        for (m in Modele.entries) CarteModele(etat, m, libre, a)
        Erreur(etat.erreur)

        val m = etat.modele
        when {
            etat.reception != null && !etat.recoitVoix -> Avancement(etat.reception, m.taille, a)
            m !in etat.installes -> {
                val deja = etat.commences[m] ?: 0
                Gros(if (deja > 0) "Reprendre (${Telechargement.enGo(m.taille - deja)} restants)" else "Télécharger (${Telechargement.enGo(m.taille)})", etat.reception == null, a.telecharger)
                Text("À faire en Wi-Fi, une seule fois.", color = Teintes.Doux, fontSize = 14.sp)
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
        if (etat.installes.isNotEmpty()) { CarteSavoir(etat, a); CarteVoix(etat, libre, a) }
        if (etat.installes.isNotEmpty() || etat.souvenirs.passees.isNotEmpty()) OutlinedButton({ a.aller(Page.SOUVENIRS) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text("Souvenirs", color = Teintes.Encre, fontSize = 17.sp)
        }
        TextButton({ a.aller(Page.APROPOS) }, Modifier.align(Alignment.CenterHorizontally)) { Text("À propos", color = Teintes.Doux, fontSize = 15.sp) }
    }
}

@Composable
private fun Avancement(r: Reception, taille: Long, a: Actions) {
    val dire = if (taille < 1_000_000_000) Telechargement::enMo else Telechargement::enGo
    when (r) {
        is Reception.EnCours -> {
            LinearProgressIndicator({ r.recu.toFloat() / taille }, Modifier.fillMaxWidth(), color = Teintes.Accent, trackColor = Teintes.Champ)
            val reste = if (r.octetsS > 0) ((taille - r.recu) / r.octetsS / 60 + 1).let { ", encore $it min environ" } else ""
            Text("${dire(r.recu)} sur ${dire(taille)}$reste. Garde l'appli ouverte.", color = Teintes.Doux, fontSize = 14.sp)
            OutlinedButton(a.arreterTelechargement, Modifier.fillMaxWidth()) { Text("Mettre en pause", color = Teintes.Encre, fontSize = 16.sp) }
        }
        is Reception.Verification -> {
            LinearProgressIndicator({ r.part / 100f }, Modifier.fillMaxWidth(), color = Teintes.Bon, trackColor = Teintes.Champ)
            Text("Vérification du fichier : ${r.part} %", color = Teintes.Doux, fontSize = 14.sp)
        }
    }
}

/** Le bouton de téléchargement de la voix, ou son avancement. */
@Composable
private fun RecevoirVoix(etat: Etat, a: Actions) {
    if (etat.reception != null) { if (etat.recoitVoix) Avancement(etat.reception, FichierVoix.TOTAL, a); return }
    val reste = Telechargement.enMo(FichierVoix.TOTAL - etat.voix.recu)
    OutlinedButton(a.telechargerVoix, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !etat.occupe) {
        Text(if (etat.voix.recu > 0) "Reprendre ($reste restants)" else "Télécharger la voix ($reste)", color = Teintes.Encre, fontSize = 16.sp)
    }
}

@Composable
private fun CarteVoix(etat: Etat, libre: Boolean, a: Actions) {
    val forme = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(forme).background(Teintes.Panneau).border(1.dp, Teintes.Trait, forme).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("La voix", Modifier.weight(1f), color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (etat.voix.installee) Text("installée", color = Teintes.Bon, fontSize = 14.sp)
        }
        Text(if (etat.voix.installee) "Ouvre la discussion et touche « Parler ». Ta voix reste dans le téléphone, rien n'est enregistré."
            else "Parle à NEXUS et écoute sa réponse, sans Internet non plus.", color = Teintes.Doux, fontSize = 14.sp)
        if (!etat.voix.installee) RecevoirVoix(etat, a)
        else if (libre) {
            var sur by rememberSaveable { mutableStateOf(false) }
            TextButton({ if (sur) { sur = false; a.supprimerVoix() } else sur = true }) {
                Text(if (sur) "Toucher encore pour la supprimer" else "Supprimer du téléphone", color = if (sur) Teintes.Mauvais else Teintes.Doux, fontSize = 14.sp)
            }
        }
    }
}

/** Où NEXUS peut chercher des faits, et ce qui part du téléphone dans chaque cas. */
@Composable
private fun CarteSavoir(etat: Etat, a: Actions) {
    val forme = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(forme).background(Teintes.Panneau).border(1.dp, Teintes.Trait, forme).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Chercher des faits", color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Pour une question précise, NEXUS cite une page au lieu de répondre de tête.", color = Teintes.Doux, fontSize = 14.sp)
        for ((ou, quoi) in listOf(Ou.WIKIPEDIA to "Pour les définitions, les dates, les lieux. $ENVOI_WIKIPEDIA", Ou.INTERNET to "Pour les prix, les horaires, l'actualité, les modes d'emploi. $ENVOI_INTERNET"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(ou.nom, color = Teintes.Encre, fontSize = 16.sp)
                    Text(quoi, color = Teintes.Doux, fontSize = 13.sp)
                }
                Bascule(ou in etat.savoir.permis, !etat.occupe) { a.permettre(ou, it) }
            }
    }
}

@Composable
private fun Bascule(oui: Boolean, actif: Boolean = true, changer: (Boolean) -> Unit) = Switch(oui, changer, enabled = actif, colors = SwitchDefaults.colors(
    uncheckedThumbColor = Teintes.Doux, uncheckedTrackColor = Teintes.Champ, uncheckedBorderColor = Teintes.Doux))

@Composable
private fun Gros(texte: String, actif: Boolean = true, action: () -> Unit) =
    Button(action, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = actif) { Text(texte, fontSize = 18.sp, fontWeight = FontWeight.Bold) }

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
            TextButton({ a.aller(Page.SOUVENIRS) }, enabled = !etat.occupe) { Text("Souvenirs", color = if (etat.occupe) Teintes.Trait else Teintes.Accent, fontSize = 16.sp) }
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
                    Text("Je suis un petit modèle : je me trompe, surtout sur les faits précis et les calculs. " +
                        (if (etat.savoir.permis.isEmpty()) "" else "Pour un fait, je cherche sur ${etat.savoir.permis.sorted().joinToString(" et ") { it.nom }} et je cite la page. ") + "Je ne vois ni ton agenda ni tes fichiers. " +
                        if (etat.souvenirs.actifs) "Je me souviens de nos discussions et de ce que tu me dis de toi, dans ce téléphone seulement." else "Ma mémoire est en pause : la discussion s'efface quand l'appli se ferme.", color = Teintes.Doux, fontSize = 15.sp)
                    if (etat.prepare) Text("Je lis mes consignes, tu peux déjà écrire.", color = Teintes.Accent, fontSize = 15.sp)
                    etat.souvenirs.passees.firstOrNull()?.let { p ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Teintes.Panneau).border(1.dp, Teintes.Trait, RoundedCornerShape(12.dp))
                            .clickable(enabled = !etat.occupe) { a.reprendre(p.id) }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Reprendre notre dernière discussion", color = Teintes.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("${p.titre} · ${p.quand}", color = Teintes.Doux, fontSize = 14.sp)
                        }
                    }
                    for (idee in listOf("Écris un message pour souhaiter un bon anniversaire à un collègue", "Explique-moi simplement comment marche une pompe à chaleur"))
                        Text(idee, Modifier.clip(RoundedCornerShape(12.dp)).background(Teintes.Champ).clickable(enabled = !etat.occupe) { a.demander(idee) }.padding(12.dp),
                            color = Teintes.Accent, fontSize = 15.sp)
                }
            }
            itemsIndexed(etat.messages) { i, m -> Bulle(m, i == etat.messages.lastIndex, etat, a) }
            item { Erreur(etat.erreur); Spacer(Modifier.padding(2.dp)) }
        }
        var saisie by rememberSaveable { mutableStateOf("") }
        Column(Modifier.fillMaxWidth().background(Teintes.Panneau).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val v = etat.voix
            if (v.moment == Moment.OUVRE || v.moment == Moment.ECOUTE) { PanneauEcoute(v, a); return@Column }
            if (v.proposee && !v.installee) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pour parler, il me faut une oreille et une voix, à télécharger une seule fois.", Modifier.weight(1f), color = Teintes.Encre, fontSize = 15.sp)
                    if (etat.reception == null) TextButton({ a.proposerVoix(false) }) { Text("Plus tard", color = Teintes.Doux, fontSize = 15.sp) }
                }
                RecevoirVoix(etat, a)
            }
            if (v.moment == Moment.PAROLE && !etat.repond) Text("Je te réponds à voix haute.", color = Teintes.Accent, fontSize = 15.sp)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(saisie, { saisie = it }, Modifier.weight(1f), placeholder = { Text("Écris à NEXUS", color = Teintes.Doux) }, maxLines = 5)
                val grand = Modifier.heightIn(min = 56.dp)
                if (etat.repond || v.moment != Moment.REPOS) Button(a.arreter, grand) { Text("Arrêter", fontSize = 16.sp) }
                else if (saisie.isNotBlank()) Button({ a.demander(saisie); saisie = "" }, grand, enabled = !etat.occupe) { Text("Envoyer", fontSize = 16.sp) }
                else Button(a.parler, grand, enabled = !etat.occupe && etat.reception == null) {
                    Icon(painterResource(R.drawable.micro), null, Modifier.size(20.dp))
                    Text("Parler", Modifier.padding(start = 6.dp), fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun PanneauEcoute(v: Voix, a: Actions) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(painterResource(R.drawable.micro), null, Modifier.size(28.dp), tint = Teintes.Accent)
        Text(if (v.moment == Moment.OUVRE) "J'écoute. Mon oreille s'ouvre, tu peux déjà parler." else "J'écoute…", color = Teintes.Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
    Text(v.entendu.ifEmpty { "Pose ta question. Je réponds dès que tu t'arrêtes." }, Modifier.heightIn(min = 44.dp), color = if (v.entendu.isEmpty()) Teintes.Doux else Teintes.Encre, fontSize = 17.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Mains libres", color = Teintes.Encre, fontSize = 15.sp)
            Text(if (v.mainsLibres) "Je réécoute après chaque réponse. Pour finir\u00a0: «\u00a0merci, c'est tout\u00a0»." else "Touche « Parler » à chaque question.", color = Teintes.Doux, fontSize = 13.sp)
        }
        Bascule(v.mainsLibres, changer = a.mainsLibres)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(a.arreter, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Annuler", color = Teintes.Encre, fontSize = 16.sp) }
        Button(a.conclure, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("J'ai fini", fontSize = 16.sp) }
    }
}

@Composable
private fun Citation(p: Extrait, a: Actions) {
    SelectionContainer { Text(passage(p), color = Teintes.Encre, fontSize = 16.sp) }
    val quand = p.date?.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRANCE))
    Text("${p.site}\u00a0: ${p.titre}", Modifier.clickable { a.ouvrirPage(p.adresse) }.padding(top = 6.dp, bottom = if (quand == null) 8.dp else 0.dp),
        color = Teintes.Accent, fontSize = 14.sp, textDecoration = TextDecoration.Underline)
    if (quand != null) Text("Page du $quand", Modifier.padding(bottom = 8.dp), color = Teintes.Doux, fontSize = 12.sp)
}

/** [derniere] : les gestes ne sont proposés que sous la réponse la plus récente. */
@Composable
private fun Bulle(m: Message, derniere: Boolean, etat: Etat, a: Actions) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.deMoi) Alignment.End else Alignment.Start) {
        Column(Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(14.dp)).background(if (m.deMoi) Teintes.Bouton else Teintes.Panneau).padding(12.dp)) {
            if (m.texte.isEmpty()) {
                val part = etat.lecture ?: 0
                Text(etat.savoir.enCours?.let { "Je cherche sur ${it.nom}…" } ?: if (part in 1..99) "Je lis… $part %" else "Je réfléchis…", color = Teintes.Doux, fontSize = 16.sp)
            } else if (m.pages.isNotEmpty()) for (p in m.pages) Citation(p, a)
            else SelectionContainer { Text(misEnForme(m.texte), color = Teintes.Encre, fontSize = 16.sp) }
            m.source?.let { Text(it, Modifier.padding(top = 6.dp), color = Teintes.Accent, fontSize = 13.sp) }
            m.cherche?.let { Text(it, color = Teintes.Doux, fontSize = 12.sp) }
            m.note?.let { Text(it, Modifier.padding(top = 6.dp), color = Teintes.Attention, fontSize = 13.sp) }
            m.chrono?.let {
                Text("Premier mot après ${un(it.attenteS)} s · ${un(it.motsParSeconde)} mots/s" + (m.voixS?.let { s -> " · voix après ${un(s)} s" } ?: ""), Modifier.padding(top = 6.dp), color = Teintes.Doux, fontSize = 12.sp)
            }
        }
        if (derniere && !m.deMoi && !etat.occupe) {
            m.offre?.let { d ->
                if (m.accord) OutlinedButton({ a.chercher(d, true) }, Modifier.padding(top = 8.dp)) { Text("Autoriser ${d.ou.nom} et chercher", color = Teintes.Encre, fontSize = 16.sp) }
                else TextButton({ a.chercher(d, false) }) {
                    Text(if (m.pages.isEmpty()) "Chercher sur ${d.ou.nom}" else "Chercher aussi sur ${d.ou.nom}", color = Teintes.Accent, fontSize = 15.sp)
                }
            }
            if (m.pages.isNotEmpty()) TextButton(a.expliquer) { Text("Répondre plus simplement", color = Teintes.Accent, fontSize = 15.sp) }
        }
        for ((s, ancien) in m.retenus) Row(Modifier.widthIn(max = 340.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Retenu\u00a0: ${s.texte}" + if (ancien != null) " (à la place de\u00a0: ${ancien.texte})" else "", Modifier.weight(1f, fill = false), color = Teintes.Bon, fontSize = 13.sp)
            TextButton({ a.oublier(s.id, ancien?.texte) }, enabled = !etat.occupe) { Text("Oublier", color = Teintes.Doux, fontSize = 13.sp) }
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
            } else Gros(if (etat.bilan == null) "Lancer la mesure" else "Refaire la mesure", action = a.mesurer)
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
        Entete("À propos", a.retour)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (t in listOf(
                "Une appli d'essai, pour savoir si NEXUS peut vivre dans un téléphone. Elle ne remplace pas NEXUS sur PC et n'est pas reliée à Tableau de bord.",
                "Internet sert à télécharger les modèles depuis Hugging Face et, si tu l'autorises à l'accueil, à chercher des faits. Ni ta voix, ni tes souvenirs, ni tes discussions ne sont envoyés, et le résultat d'une mesure ne part que si tu l'envoies toi-même.",
                "Wikipédia : $ENVOI_WIKIPEDIA Comme tout site, elle voit l'adresse de ta connexion. Ses textes sont sous licence CC BY-SA 4.0 ; le lien sous chaque extrait mène à la page et à ses auteurs.",
                "Internet : $ENVOI_INTERNET Ce service est gratuit, sans compte et peut être limité ou s'arrêter. Une question qui contient un mot de passe, un code ou un numéro de carte n'est jamais envoyée.",
                "Le micro n'est ouvert que lorsque l'écran affiche « J'écoute ». Le son est transformé en texte au fur et à mesure et n'est jamais enregistré.",
                "Tes discussions et ce que NEXUS retient de toi sont gardés dans ce téléphone seulement, sans copie ailleurs. Tu peux tout lire, corriger et effacer dans « Souvenirs ». Désinstaller l'appli efface tout.",
                "Cette appli est un logiciel libre, sous licence GPL 3.0. Son code : github.com/stonevalleyoff-ai/nexusone, dossier NexusPoche.",
                "Moteur : llama.cpp, licence MIT, © les auteurs de ggml.",
                "Modèles : Gemma 4 E2B de Google et Qwen3 1.7B d'Alibaba Cloud, licence Apache 2.0, convertis par Unsloth ; " +
                    "LFM2.5 1.2B de Liquid AI, licence LFM 1.0.",
                "Voix : Piper, voix « siwis » (corpus SIWIS, CC BY 4.0), avec la prononciation d'eSpeak NG, licence GPL 3.0. " +
                    "Écoute : Kroko ASR de Banafo, licence CC BY-SA, et Silero VAD, licence MIT. " +
                    "Les trois tournent avec sherpa-onnx, licence Apache 2.0, et ONNX Runtime, licence MIT.",
            )) Text(t, color = Teintes.Encre, fontSize = 16.sp)
        }
    }
}
