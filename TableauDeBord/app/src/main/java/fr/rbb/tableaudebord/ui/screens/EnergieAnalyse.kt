package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.AnalyseConso
import fr.rbb.tableaudebord.data.AnalyseEnergie
import fr.rbb.tableaudebord.data.ConseilEnergie
import fr.rbb.tableaudebord.data.Foyer
import fr.rbb.tableaudebord.data.jourEnClair
import fr.rbb.tableaudebord.model.AvisEnergie
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import kotlin.math.roundToInt

// Couleurs des graphiques : quatre teintes fixes, validées pour le daltonisme (clair et sombre).
private data class TeintesGraphe(val bleu: Color, val orange: Color, val aqua: Color, val jaune: Color)

@Composable
private fun teintes(): TeintesGraphe = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    TeintesGraphe(Color(0xFF338CED), Color(0xFFE76624), Color(0xFF00A888), Color(0xFFD28E05))
} else {
    TeintesGraphe(Color(0xFF257DE0), Color(0xFFF47230), Color(0xFF00B894), Color(0xFFF2A600))
}

private fun kwh(x: Double) = if (x >= 100) "${(x / 10).roundToInt() * 10} kWh" else "${"%.1f".format(x)} kWh"
private fun eur(x: Double) = "${x.roundToInt()} €"

@Composable
private fun Note(texte: String, modifier: Modifier = Modifier) {
    Text(
        texte,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
    )
}

/** Avis de Claude : résumé, conseils chiffrés, réponses ; champ pour lui poser une question. */
@Composable
fun SectionAvisClaude(
    avis: AvisEnergie?,
    demandeEnCours: Boolean,
    demander: (String?) -> Unit,
    conseilTraite: (String, String) -> Unit,
) {
    var question by remember { mutableStateOf("") }
    Column {
        TitreSection("Conseils de Claude")
        Carte(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (avis == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PastilleIcone(Icons.Outlined.AutoAwesome, MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Claude lit ton analyse (sans la courbe brute), tes factures d'électricité s'il en trouve, et te donne ses conseils personnalisés.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    avis.resume?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    avis.majLe?.let {
                        Text(
                            "Avis du ${jourEnClair(it.take(10))}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (demandeEnCours) LinearProgressIndicator(Modifier.fillMaxWidth())
                FilledTonalButton(onClick = { demander(null) }, enabled = !demandeEnCours, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (avis == null) "Demander l'avis de Claude" else "Mettre à jour l'avis de Claude")
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("Une question précise ?") },
                    placeholder = { Text("Mon ballon d'eau chaude est-il bien réglé ?") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 1,
                    maxLines = 4,
                )
                if (question.isNotBlank()) {
                    TextButton(
                        onClick = { demander(question); question = "" },
                        enabled = !demandeEnCours,
                        modifier = Modifier.align(Alignment.End),
                    ) { Text("Poser la question") }
                }
            }
        }
        if (avis != null && avis.conseils.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Carte(Modifier.fillMaxWidth()) {
                avis.conseils.forEachIndexed { i, c ->
                    if (i > 0) Filet(retrait = 16.dp)
                    LigneConseil(c, traiter = { statut -> conseilTraite(c.id, statut) })
                }
            }
        }
        avis?.reponses?.asReversed()?.forEach { r ->
            Spacer(Modifier.height(10.dp))
            Carte(Modifier.fillMaxWidth(), couleur = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("« ${r.question} »", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    Text(r.reponse, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Un conseil chiffré ; [traiter] (fait / écarté) seulement pour ceux de Claude. */
@Composable
fun LigneConseil(c: ConseilEnergie, traiter: ((String) -> Unit)? = null) {
    var ouvert by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { ouvert = !ouvert }.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.titre, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            c.gainEurAn?.takeIf { it >= 1 }?.let {
                Spacer(Modifier.width(8.dp))
                Pilule("≈ ${eur(it)}/an", couleur = Sens.positif, fond = Sens.fondPositif)
            }
            if (traiter != null) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "Options du conseil") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("C'est fait") }, onClick = { menu = false; traiter("fait") })
                        DropdownMenuItem(text = { Text("Pas pour moi") }, onClick = { menu = false; traiter("ignore") })
                    }
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        Text(
            c.texte,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (ouvert) Int.MAX_VALUE else 2,
            modifier = Modifier.padding(top = 4.dp, end = 12.dp),
        )
    }
}

/** Où part l'électricité sur une année type : barre segmentée fine, puis une ligne par usage. */
@Composable
fun SectionRepartition(a: AnalyseConso) {
    val r = a.repartition ?: return
    val t = teintes()
    val parts = listOf(
        Triple("Chauffage", r.chauffage, t.bleu),
        Triple("Eau chaude", r.eauChaude, t.orange),
        Triple("Talon (veilles, frigo, box…)", r.talon, t.aqua),
        Triple("Autres usages (cuisine, lavage, éclairage…)", r.autres, t.jaune),
    ).filter { it.second > 0 }
    val total = r.total.takeIf { it > 0 } ?: return
    Column {
        TitreSection("Où part ton électricité")
        Carte(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("${kwh(total)} sur une année type", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    "≈ ${eur(total * a.prixMoyen)} hors abonnement",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = parts.joinToString { "${it.first} ${(it.second / total * 100).roundToInt()} %" } },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    parts.forEach { (_, v, c) ->
                        Box(Modifier.weight((v / total).toFloat().coerceAtLeast(0.01f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c))
                    }
                }
                Spacer(Modifier.height(8.dp))
                parts.forEach { (nom, v, c) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
                        Spacer(Modifier.width(10.dp))
                        Text(nom, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text("${(v / total * 100).roundToInt()} %", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            eur(v * a.prixMoyen),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(56.dp),
                        )
                    }
                }
            }
        }
        Note(
            if (AnalyseEnergie.chauffageVisible(a.thermo)) {
                "Estimation : le chauffage est déduit du lien entre ta consommation et la température de chaque jour ; l'eau chaude, de tes nuits sans chauffage ; le talon, de l'heure la plus calme de chaque jour."
            } else {
                "Estimation sans chauffage électrique visible : ta consommation ne monte pas avec le froid (ou la météo manque)."
            },
        )
    }
}

/** Journée type : 24 barres, heures creuses et pleines en deux teintes, une barre touchée donne sa valeur. */
@Composable
fun SectionJournee(a: AnalyseConso) {
    val semaine = a.profilSemaine
    val weekend = a.profilWeekend
    if (semaine == null && weekend == null) return
    var finDeSemaine by remember { mutableStateOf(semaine == null) }
    val profil = (if (finDeSemaine) weekend else semaine) ?: semaine ?: weekend!!
    var choisie by remember { mutableStateOf<Int?>(null) }
    val t = teintes()
    val max = profil.max().takeIf { it > 0 } ?: 1.0
    val hc = { h: Int -> h >= 22 || h < 6 }
    Column {
        TitreSection("Ta journée type")
        Carte(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (semaine != null) FilterChip(selected = !finDeSemaine, onClick = { finDeSemaine = false; choisie = null }, label = { Text("En semaine") })
                    if (weekend != null) FilterChip(selected = finDeSemaine, onClick = { finDeSemaine = true; choisie = null }, label = { Text("Le week-end") })
                }
                val h = choisie
                Text(
                    if (h != null) "De ${h}h à ${h + 1}h : ${"%.2f".format(profil[h] / 1000)} kWh en moyenne (${if (hc(h)) "heure creuse" else "heure pleine"})"
                    else "${"%.1f".format(profil.sum() / 1000)} kWh par jour en moyenne · touche une barre",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp, bottom = 10.dp),
                )
                Row(
                    Modifier.fillMaxWidth().height(120.dp).semantics {
                        contentDescription = "Consommation moyenne par heure ; la plus forte de ${profil.indexOf(profil.max())}h à ${profil.indexOf(profil.max()) + 1}h"
                    },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    profil.forEachIndexed { i, wh ->
                        val couleur = if (hc(i)) t.bleu else t.orange
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clickable { choisie = if (choisie == i) null else i },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .fillMaxHeight((wh / max).toFloat().coerceIn(0.02f, 1f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(if (choisie == null || choisie == i) couleur else couleur.copy(alpha = 0.35f)),
                            )
                        }
                    }
                }
                // Un repère toutes les 6 heures, aligné sur la première barre de chaque groupe.
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    listOf("0h", "6h", "12h", "18h").forEach { l ->
                        Text(l, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(6f))
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(3.dp)).background(t.bleu))
                    Text(" Heures creuses (22h-6h)", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(14.dp))
                    Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(3.dp)).background(t.orange))
                    Text(" Heures pleines", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Repères chiffrés : talon, pointe, chauffage selon la météo, tendances, comparaison. */
@Composable
fun SectionReperes(a: AnalyseConso, foyer: Foyer, meteo: Boolean) {
    val lignes = buildList<Pair<String, String>> {
        a.talonW?.let { add("Talon : ${it.roundToInt()} W en permanence" to "≈ ${eur(a.talonEurAn ?: 0.0)} par an, jour et nuit. Repère : 80 à 150 W pour un logement courant.") }
        a.pointeW?.let { w ->
            add(
                "Pointe : ${"%.1f".format(w / 1000)} kW" to
                    "Ta demi-heure (ou heure) la plus chargée, le ${jourEnClair(a.pointeLe ?: "")}" +
                    (foyer.puissanceKva?.let { " ; abonnement de $it kVA" } ?: " ; renseigne ta puissance souscrite dans « Ton foyer »") + ".",
            )
        }
        val th = a.thermo
        when {
            AnalyseEnergie.chauffageVisible(th) -> add(
                "Chauffage : ${"%.1f".format(th!!.kwhParDju)} kWh par degré de froid" to
                    "Chaque degré de moins dehors (sous 18 °C) ajoute ${"%.1f".format(th.kwhParDju)} kWh à ta journée ; sans froid, tu consommes ${"%.1f".format(th.baseKwhJour)} kWh par jour.",
            )
            !meteo -> add("Météo absente" to "Choisis ta ville dans la météo de l'appli : elle sert à séparer le chauffage du reste.")
            th == null && a.joursMeteo < 21 -> add("Chauffage : pas encore assez de jours" to "Il faut au moins trois semaines de relevés avec des températures variées.")
            else -> add("Pas de chauffage électrique visible" to "Ta consommation ne monte pas nettement quand il fait froid.")
        }
        a.tendances.forEach { td ->
            val signe = if (td.ecart >= 0) "+" else "−"
            add(
                "${signe}${(kotlin.math.abs(td.ecart) * 100).roundToInt()} % : ${td.libelle}" to
                    "${"%.1f".format(td.kwhJour)} kWh par jour contre ${"%.1f".format(td.kwhJourAvant)}" + if (td.corrigeMeteo) ", froid pris en compte." else ".",
            )
        }
        a.comparaison?.let { c ->
            add(
                "Foyer semblable : ${kwh(c.reference)} par an" to
                    "Toi : ${kwh(c.toi)} (${c.detail}). Ordre de grandeur seulement : isolation, région et équipements comptent beaucoup.",
            )
        }
    }
    if (lignes.isEmpty()) return
    Column {
        TitreSection("Repères")
        Carte(Modifier.fillMaxWidth()) {
            lignes.forEachIndexed { i, (titre, detail) ->
                if (i > 0) Filet(retrait = 16.dp)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(titre, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Conseils calculés par l'appli, avec leur gain estimé. */
@Composable
fun SectionConseilsAppli(conseils: List<ConseilEnergie>) {
    if (conseils.isEmpty()) return
    Column {
        TitreSection("Pistes d'économie")
        Carte(Modifier.fillMaxWidth()) {
            conseils.forEachIndexed { i, c ->
                if (i > 0) Filet(retrait = 16.dp)
                LigneConseil(c)
            }
        }
        Note("Gains estimés sur un an, au prix moyen que tu paies le kWh. Touche un conseil pour le lire en entier.")
    }
}

/** Ton foyer : sert à la comparaison, à l'eau chaude et à l'abonnement. */
@Composable
fun SectionFoyer(foyer: Foyer, modifier: () -> Unit) {
    Carte(Modifier.fillMaxWidth(), onClick = modifier) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            PastilleIcone(Icons.Outlined.Home, MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Ton foyer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (!foyer.renseigne) "À renseigner : surface, personnes, chauffage, eau chaude, puissance. Sans ça, pas de comparaison."
                    else listOfNotNull(
                        foyer.surface?.let { "$it m²" },
                        foyer.personnes?.let { "$it personne${if (it > 1) "s" else ""}" },
                        Foyer.nomChauffage(foyer.chauffage).takeIf { foyer.chauffage != "inconnu" },
                        ("eau chaude : " + Foyer.nomEauChaude(foyer.eauChaude).lowercase()).takeIf { foyer.eauChaude != "inconnu" },
                        foyer.puissanceKva?.let { "$it kVA" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun DialogueFoyer(foyer: Foyer, fermer: () -> Unit, valider: (Foyer) -> Unit) {
    var surface by remember { mutableStateOf(foyer.surface?.toString().orEmpty()) }
    var personnes by remember { mutableStateOf(foyer.personnes?.toString().orEmpty()) }
    var logement by remember { mutableStateOf(foyer.logement) }
    var chauffage by remember { mutableStateOf(foyer.chauffage) }
    var eau by remember { mutableStateOf(foyer.eauChaude) }
    var kva by remember { mutableStateOf(foyer.puissanceKva) }
    val s = surface.trim().toIntOrNull()
    val p = personnes.trim().toIntOrNull()
    val valide = (surface.isBlank() || s in 10..1000) && (personnes.isBlank() || p in 1..15)
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Ton foyer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        surface, { surface = it.filter(Char::isDigit).take(4) }, label = { Text("Surface (m²)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        personnes, { personnes = it.filter(Char::isDigit).take(2) }, label = { Text("Personnes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f),
                    )
                }
                Choix("Logement", Foyer.LOGEMENTS, logement, { when (it) { "maison" -> "Maison"; "appartement" -> "Appartement"; else -> "?" } }) { logement = it }
                Choix("Chauffage", Foyer.CHAUFFAGES, chauffage, Foyer::nomChauffage) { chauffage = it }
                Choix("Eau chaude", Foyer.EAUX_CHAUDES, eau, Foyer::nomEauChaude) { eau = it }
                Choix("Puissance souscrite (sur la facture)", listOf("") + Foyer.PUISSANCES.map { it.toString() }, kva?.toString() ?: "", { if (it.isEmpty()) "?" else "$it kVA" }) {
                    kva = it.toIntOrNull()
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valide, onClick = {
                valider(Foyer(s, p, logement, chauffage, eau, kva))
            }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Choix(titre: String, valeurs: List<String>, actuelle: String, nom: (String) -> String, choisir: (String) -> Unit) {
    Column {
        Text(titre, style = MaterialTheme.typography.labelLarge)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            valeurs.forEach { v -> FilterChip(selected = v == actuelle, onClick = { choisir(v) }, label = { Text(nom(v)) }) }
        }
    }
}
