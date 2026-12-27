package fr.rbb.nexuspoche.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.nexuspoche.Etat
import fr.rbb.nexuspoche.Passee

/** Tout ce que NEXUS retient : à lire, à corriger, à effacer. */
@Composable
internal fun PageSouvenirs(etat: Etat, a: Actions) {
    val s = etat.souvenirs
    val libre = !etat.occupe
    Column(Modifier.fillMaxSize()) {
        Entete("Souvenirs", a.retour)
        // Ce qu'on est en train d'écrire : un nouveau souvenir (0), ou la correction de l'un d'eux.
        var ecrit by rememberSaveable { mutableStateOf<Long?>(null) }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Je me souviens", color = Teintes.Encre, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(if (s.actifs) "Je garde nos discussions et ce que tu dis de toi, dans ce téléphone seulement. Jamais un mot de passe ni un code."
                            else "En pause : je ne garde et ne rappelle plus rien. Ce qui est ici reste jusqu'à ce que tu l'effaces.", color = Teintes.Doux, fontSize = 14.sp)
                    }
                    Switch(s.actifs, a.seSouvenir, enabled = libre, colors = SwitchDefaults.colors(
                        uncheckedThumbColor = Teintes.Doux, uncheckedTrackColor = Teintes.Champ, uncheckedBorderColor = Teintes.Doux))
                }
            }
            if (etat.erreur != null) item { Erreur(etat.erreur) }
            if (etat.chargement) item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = Teintes.Accent)
                    Text("Chargement du modèle en mémoire…", color = Teintes.Encre, fontSize = 16.sp)
                }
            }

            item { Titre("Ce que je sais de toi") }
            if (s.faits.isEmpty()) item { Text("Rien pour l'instant. Dis-moi par exemple « j'habite à Rennes » ou « retiens que mon chat s'appelle Pixel ».", color = Teintes.Doux, fontSize = 15.sp) }
            items(s.faits, key = { "f${it.id}" }) { f ->
                if (ecrit == f.id) Ecrire(f.texte, { ecrit = null }) { a.ecrireSouvenir(f.id, it); ecrit = null }
                else Carte {
                    Text(f.texte, color = Teintes.Encre, fontSize = 16.sp)
                    if (libre) Row {
                        Petit("Corriger") { ecrit = f.id }
                        Petit("Oublier") { a.oublier(f.id, null) }
                    }
                }
            }
            if (s.actifs) item {
                if (ecrit == 0L) Ecrire("", { ecrit = null }) { a.ecrireSouvenir(null, it); ecrit = null }
                else OutlinedButton({ ecrit = 0L }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = libre) { Text("Ajouter un souvenir", color = Teintes.Encre, fontSize = 16.sp) }
            }

            item { Titre("Nos discussions") }
            if (s.passees.isEmpty()) item { Text("Aucune discussion gardée.", color = Teintes.Doux, fontSize = 15.sp) }
            items(s.passees, key = { "d${it.id}" }) { p -> CarteDiscussion(p, p.id == s.enCours, libre, a) }

            if (s.faits.isNotEmpty() || s.passees.isNotEmpty()) item {
                var sur by rememberSaveable { mutableStateOf(false) }
                TextButton({ if (sur) { sur = false; a.toutOublier() } else sur = true }, Modifier.fillMaxWidth(), enabled = libre) {
                    Text(if (sur) "Toucher encore pour tout effacer, sans retour possible" else "Tout oublier", color = if (sur) Teintes.Mauvais else Teintes.Doux, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun Titre(texte: String) = Text(texte, Modifier.padding(top = 10.dp), color = Teintes.Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Petit(texte: String, attention: Boolean = false, action: () -> Unit) =
    TextButton(action, contentPadding = PaddingValues(end = 20.dp, top = 8.dp)) { Text(texte, color = if (attention) Teintes.Mauvais else Teintes.Doux, fontSize = 14.sp) }

@Composable
private fun Carte(ouvrir: (() -> Unit)? = null, contenu: @Composable () -> Unit) {
    val forme = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(forme).background(Teintes.Panneau).border(1.dp, Teintes.Trait, forme)
        .then(if (ouvrir != null) Modifier.clickable(onClick = ouvrir) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp)) { contenu() }
}

@Composable
private fun CarteDiscussion(p: Passee, enCours: Boolean, libre: Boolean, a: Actions) = Carte(if (libre) ({ a.reprendre(p.id) }) else null) {
    Text(p.titre, color = Teintes.Encre, fontSize = 16.sp)
    Text("${p.quand} · ${p.questions} question${if (p.questions > 1) "s" else ""}" + if (enCours) " · en cours" else "", color = Teintes.Doux, fontSize = 13.sp)
    if (libre) Row {
        var sur by rememberSaveable { mutableStateOf(false) }
        Petit(if (enCours) "Y revenir" else "Reprendre") { a.reprendre(p.id) }
        Petit(if (sur) "Toucher encore pour l'effacer" else "Effacer", sur) { if (sur) { sur = false; a.supprimerDiscussion(p.id) } else sur = true }
    }
}

@Composable
private fun Ecrire(depart: String, annuler: () -> Unit, valider: (String) -> Unit) {
    var texte by rememberSaveable { mutableStateOf(depart) }
    Carte {
        OutlinedTextField(texte, { texte = it }, Modifier.fillMaxWidth(), placeholder = { Text("Avec tes mots : mon chat s'appelle Pixel", color = Teintes.Doux) }, maxLines = 4)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(annuler, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Annuler", color = Teintes.Encre, fontSize = 15.sp) }
            Button({ valider(texte) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = texte.isNotBlank()) { Text("Enregistrer", fontSize = 15.sp) }
        }
    }
}
