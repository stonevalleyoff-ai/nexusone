package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.nexus.Appareil
import fr.rbb.tableaudebord.nexus.Nexus
import fr.rbb.tableaudebord.nexus.RUBRIQUES
import fr.rbb.tableaudebord.ui.CarteVide
import fr.rbb.tableaudebord.ui.MaisonViewModel
import fr.rbb.tableaudebord.ui.Section
import fr.rbb.tableaudebord.ui.VueMaison

/** L'onglet Maison : appairage avec NEXUS, puis ce que NEXUS lit de Home Assistant. */
@Composable
fun EcranMaison(vue: VueMaison, vm: MaisonViewModel) {
    if (!vue.appaire) {
        EcranAppairage(vue, vm)
        return
    }
    val etat = vue.etat
    var reglages by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        vue.message?.let { m -> item { Bandeau(m) { vm.oublierMessage() } } }
        when {
            etat == null -> item {
                Section("Maison") { if (vue.chargement) CircularProgressIndicator() else CarteVide("NEXUS ne répond pas pour l'instant.") }
            }
            !etat.branche -> item {
                Section("Maison") {
                    CarteVide("Home Assistant n'est pas encore branché à NEXUS. Sur le PC : nexus maison installer " +
                        "(ou nexus maison brancher http://ADRESSE:8123 s'il tourne ailleurs).")
                }
            }
            else -> {
                etat.erreur?.let { item { Section("Maison") { CarteVide(it) } } }
                if (etat.propositions.isNotEmpty()) {
                    item { Section("NEXUS attend ta réponse") {} }
                    items(etat.propositions, key = { "p" + it.id }) { p ->
                        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(p.resume, style = MaterialTheme.typography.bodyLarge)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    val occupe = "proposition-${p.id}" in vue.enCours
                                    TextButton(onClick = { vm.repondre(p.id, false) }, enabled = !occupe) { Text("Non") }
                                    Button(onClick = { vm.repondre(p.id, true) }, enabled = !occupe) { Text("Oui, fais-le") }
                                }
                            }
                        }
                    }
                }
                val lignes = RUBRIQUES.mapNotNull { (cle, titre) ->
                    etat.resume[cle]?.takeIf { it.isNotEmpty() }?.let { titre to it.joinToString(" ; ") }
                }
                if (lignes.isNotEmpty()) item {
                    Section(etat.nom.ifBlank { "La maison" }) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                lignes.forEach { (titre, texte) ->
                                    Text("$titre : $texte", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                val groupes = etat.appareils.filter { it.actions.isNotEmpty() || it.interdit }.groupBy { it.type }
                groupes.forEach { (type, appareils) ->
                    item(key = "t$type") { Section(type.replaceFirstChar { it.uppercase() } + "s") {} }
                    items(appareils, key = { it.entite }) { a ->
                        LigneAppareil(a, a.entite in vue.enCours, reglages, vm)
                    }
                }
                item {
                    Column(Modifier.padding(16.dp)) {
                        OutlinedButton(onClick = { reglages = !reglages }) {
                            Text(if (reglages) "Terminer" else "Choisir ce que NEXUS peut commander…")
                        }
                        if (reglages) {
                            Spacer(Modifier.height(6.dp))
                            Text("Coché : NEXUS peut commander l'appareil quand tu le lui demandes dans la discussion " +
                                "(« éteins la lumière du salon »). Il te demande d'abord, sauf si tu changes son niveau sur le PC " +
                                "(nexus activite niveau appareil). Serrures, alarmes et portails : jamais.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        item { PiedNexus(vue, vm) }
    }
}

@Composable
private fun LigneAppareil(a: Appareil, occupe: Boolean, reglages: Boolean, vm: MaisonViewModel) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (reglages && !a.interdit) {
                Checkbox(checked = a.autorise, onCheckedChange = { vm.autoriser(a, it) }, enabled = !occupe)
            }
            Column(Modifier.weight(1f)) {
                Text(a.nom, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(a.texte + if (a.autorise) " · NEXUS peut le commander" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                a.interdit -> Icon(Icons.Outlined.Lock, contentDescription = "Jamais commandé depuis NEXUS", Modifier.size(22.dp))
                occupe -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                a.domaine == "climate" && "regler" in a.actions -> Consigne(a, vm)
                a.bascule -> Switch(checked = a.allume, onCheckedChange = { vm.basculer(a) })
                "eteindre" in a.actions -> TextButton(onClick = { vm.commander(a, "eteindre") }) { Text("Éteindre") }
            }
        }
    }
}

@Composable
private fun Consigne(a: Appareil, vm: MaisonViewModel) {
    val actuelle = a.consigne ?: 19.0
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { vm.commander(a, "regler", actuelle - 0.5) }, enabled = actuelle > 7.0) { Text("−") }
        Text("%.1f °C".format(actuelle), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { vm.commander(a, "regler", actuelle + 0.5) }, enabled = actuelle < 25.0) { Text("+") }
    }
}

@Composable
private fun Bandeau(texte: String, fermer: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(texte, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = fermer) { Text("OK") }
        }
    }
}

@Composable
private fun PiedNexus(vue: VueMaison, vm: MaisonViewModel) {
    var oublier by remember { mutableStateOf(false) }
    if (oublier) {
        AlertDialog(
            onDismissRequest = { oublier = false },
            title = { Text("Oublier NEXUS ?") },
            text = { Text("Ce téléphone ne parlera plus à NEXUS. Pour révoquer aussi sa clé côté PC : nexus serveur appareils, puis revoquer N.") },
            confirmButton = { TextButton(onClick = { oublier = false; vm.oublier() }) { Text("Oublier") } },
            dismissButton = { TextButton(onClick = { oublier = false }) { Text("Annuler") } },
        )
    }
    if (!vue.appaire) return
    Column(Modifier.padding(16.dp)) {
        Text("NEXUS : ${vue.adresse}", style = MaterialTheme.typography.bodySmall)
        vue.empreinte?.let {
            Text("Autorité de la maison : ${it.take(23)}…", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        Row {
            TextButton(onClick = { vm.actualiser() }) { Text("Actualiser") }
            TextButton(onClick = { oublier = true }) { Text("Oublier NEXUS") }
        }
    }
}

/** Appairer le téléphone à NEXUS : adresse, empreinte comparée à celle du PC, code à usage unique. */
@Composable
private fun EcranAppairage(vue: VueMaison, vm: MaisonViewModel) {
    var adresse by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val aVerifier = vue.aVerifier
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        vue.message?.let { m -> item { Bandeau(m) { vm.oublierMessage() } } }
        item {
            Section("Brancher NEXUS") {
                Text("NEXUS tourne sur le PC de la maison et lit Home Assistant. Rien ne passe par Internet : le téléphone " +
                    "lui parle sur le réseau de la maison, ou par le tunnel privé de NEXUS.\n\n" +
                    "Sur le PC : nexus serveur appairer. Il affiche un code et l'empreinte de l'autorité de la maison.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (aVerifier == null) {
                    OutlinedTextField(adresse, { adresse = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Adresse du PC (ex. 192.168.1.20)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { vm.preparerAppairage(adresse) }, enabled = adresse.isNotBlank() && !vue.chargement) {
                        Text("Continuer")
                    }
                } else {
                    Text("Empreinte de l'autorité reçue de ${aVerifier.first} :", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(Nexus.empreinte(aVerifier.second), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(8.dp))
                    Text("Elle doit être exactement celle affichée sur le PC. Si elle diffère, quelqu'un s'interpose : annuler.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(code, { code = it.filter { c -> c.isLetterOrDigit() || c == '-' }.take(20) },
                        Modifier.fillMaxWidth(), singleLine = true, label = { Text("Code affiché sur le PC") })
                    Spacer(Modifier.height(8.dp))
                    Row {
                        TextButton(onClick = { vm.annulerAppairage() }) { Text("Annuler") }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { vm.appairer(code) }, enabled = code.length >= 4 && !vue.chargement) {
                            Text("L'empreinte est la même : appairer")
                        }
                    }
                }
                if (vue.chargement) {
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator()
                }
            }
        }
    }
}
