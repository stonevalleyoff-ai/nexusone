package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.data.FichierSkills
import fr.rbb.tableaudebord.data.GenreSkill
import fr.rbb.tableaudebord.data.ListeVue
import fr.rbb.tableaudebord.data.RappelVue
import fr.rbb.tableaudebord.data.ReglagesCartes
import fr.rbb.tableaudebord.data.Skill
import fr.rbb.tableaudebord.data.Skills
import fr.rbb.tableaudebord.data.SkillsParDefaut
import fr.rbb.tableaudebord.model.Carte as CarteClaude
import fr.rbb.tableaudebord.model.Note
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleEmoji
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------------------
// Cartes libres de Claude (page Aujourd'hui)
// ---------------------------------------------------------------------------

internal val EMOJIS = mapOf(
    "projet" to "🚀", "dossier" to "🗂️", "argent" to "💶", "sante" to "🩺", "maison" to "🏠", "voiture" to "🚗",
    "travail" to "💼", "famille" to "👨‍👩‍👧", "voyage" to "✈️", "administratif" to "📋", "info" to "💡",
    "liste" to "🛒", "note" to "📝",
)

@Composable
internal fun couleurSens(sens: String?): Color = when (sens) {
    "alerte" -> Sens.urgent
    "surveiller" -> Sens.attention
    "bon" -> Sens.positif
    else -> Sens.info
}

/** Les cartes que Claude compose lui-même : projets en cours, dossiers importants… Rendu générique, texte seul. */
@Composable
fun CartesDeClaude(
    cartes: List<CarteClaude>,
    masquer: (String) -> Unit,
    versTaches: () -> Unit,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    versAgenda: () -> Unit,
    cocher: (ligneId: String, fait: Boolean) -> Unit = { _, _ -> },
) {
    if (cartes.isEmpty()) return
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TitreSection("Suivi par Claude")
        cartes.forEach { c -> CarteDeClaude(c, masquer, versTaches, ouvrirDocument, versAgenda, cocher) }
    }
}

@Composable
internal fun CarteDeClaude(
    c: CarteClaude,
    masquer: (String) -> Unit,
    versTaches: () -> Unit,
    ouvrirDocument: (String, String) -> Unit,
    versAgenda: () -> Unit,
    cocher: (String, Boolean) -> Unit,
) {
    val teinte = couleurSens(c.sens)
    var menu by remember { mutableStateOf(false) }
    Carte(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            PastilleEmoji(EMOJIS[c.icone] ?: "✦", teinte = teinte, taille = 36.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    (if (fr.rbb.tableaudebord.data.Commun.estCommun(c.id)) "👫 " else "") + c.titre,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2,
                )
                c.majLe?.takeIf { it.length >= 10 }?.let {
                    Text("Mis à jour " + fr.rbb.tableaudebord.ui.jourLisible(it), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (c.epinglee) Icon(Icons.Outlined.PushPin, contentDescription = "Épinglée", Modifier.size(18.dp), tint = teinte)
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.Close, contentDescription = "Masquer la carte") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Masquer cette carte") }, onClick = { menu = false; masquer(c.id) })
            }
        }
        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            c.texte?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            c.avancement?.let { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { a / 100f }, Modifier.weight(1f).height(6.dp), color = teinte)
                    Spacer(Modifier.width(8.dp))
                    Text("$a %", style = MaterialTheme.typography.labelMedium)
                }
            }
            c.lignes.forEach { l ->
                // Ligne avec un id (liste, note) : se coche d'une touche ; Claude retire les lignes cochées à son passage.
                Row(
                    if (l.id != null) Modifier.fillMaxWidth().clickable { cocher(l.id, !l.fait) }.padding(vertical = 4.dp) else Modifier,
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(if (l.fait) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, contentDescription = null,
                        Modifier.size(18.dp), tint = if (l.fait) Sens.positif else MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(8.dp))
                    Text(l.texte, style = MaterialTheme.typography.bodyMedium,
                        textDecoration = if (l.fait) TextDecoration.LineThrough else null,
                        color = if (l.fait) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (c.liens.isNotEmpty()) {
                val navigateur = androidx.compose.ui.platform.LocalUriHandler.current
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    c.liens.filter { it.type != "web" || it.id.startsWith("https://") }.take(3).forEach { l ->
                        val titre = l.titre ?: when (l.type) { "document" -> "Document"; "agenda" -> "Agenda"; "web" -> "Ouvrir"; else -> "Tâche" }
                        TextButton(onClick = {
                            when (l.type) {
                                "web" -> runCatching { navigateur.openUri(l.id) }
                                "document" -> ouvrirDocument(l.id, titre)
                                "agenda" -> versAgenda()
                                else -> versTaches()
                            }
                        }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(titre, maxLines = 1) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Anciens rappels (page Aujourd'hui), en attendant que Claude les passe dans l'agenda
// ---------------------------------------------------------------------------

private val formatRappel = DateTimeFormatter.ofPattern("EEE d MMM 'à' HH'h'mm", Locale.FRENCH)

fun quandLisible(quand: LocalDateTime, maintenant: LocalDateTime = LocalDateTime.now()): String {
    val heure = DateTimeFormatter.ofPattern("HH'h'mm").format(quand)
    return when (java.time.temporal.ChronoUnit.DAYS.between(maintenant.toLocalDate(), quand.toLocalDate())) {
        0L -> "aujourd'hui à $heure"
        1L -> "demain à $heure"
        else -> formatRappel.format(quand)
    }
}

/** Les rappels des prochaines 48 heures, en haut de la page Aujourd'hui. */
@Composable
fun RappelsProches(rappels: List<RappelVue>, fait: (String) -> Unit) {
    val proches = rappels.filter { it.quand.isBefore(LocalDateTime.now().plusHours(48)) }
    if (proches.isEmpty()) return
    Column(Modifier.padding(top = 10.dp)) {
        TitreSection("Rappels")
        Carte(Modifier.fillMaxWidth()) {
            proches.forEachIndexed { i, r ->
                if (i > 0) Filet()
                val passe = r.quand.isBefore(LocalDateTime.now())
                LigneRepere(
                    r.rappel.texte,
                    detail = quandLisible(r.quand),
                    repere = { PastilleIcone(Icons.Outlined.Alarm, if (passe) Sens.urgent else MaterialTheme.colorScheme.secondary) },
                    fin = { TextButton(onClick = { fait(r.rappel.id) }) { Text("Fait") } },
                )
            }
        }
    }
}

@Composable
fun EcranSkills(
    etat: FichierSkills,
    sauver: (Skill) -> Unit,
    supprimer: (String) -> Unit,
    reglerCartes: (ReglagesCartes) -> Unit,
    partagerSkill: () -> Unit,
) {
    var edition by remember { mutableStateOf<Skill?>(null) }
    var choixGenre by remember { mutableStateOf(false) }
    var cartes by remember { mutableStateOf(false) }
    edition?.let { s -> DialogueSkill(s, sauver = { sauver(it); edition = null }, supprimer = { supprimer(it); edition = null }, fermer = { edition = null }) }
    if (cartes) DialogueCartes(etat.cartes, valider = { reglerCartes(it); cartes = false }, fermer = { cartes = false })
    if (choixGenre) {
        AlertDialog(
            onDismissRequest = { choixGenre = false },
            title = { Text("Nouvelle skill") },
            text = {
                Column {
                    GenreSkill.entries.forEach { g ->
                        LigneRepere(g.nom, detail = g.description, onClick = { choixGenre = false; edition = SkillsParDefaut.nouvelle(g) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choixGenre = false }) { Text("Annuler") } },
        )
    }
    LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, bottom = 24.dp)) {
        item {
            Text(
                "Quand tu parles à Claude (« rappelle-moi… », « note… », « ajoute aux courses… »), il applique la skill " +
                    "dont une phrase correspond, avec ces réglages. Le résultat arrive dans l'appli à la synchronisation suivante.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp, 8.dp),
            )
        }
        item {
            Carte(Modifier.fillMaxWidth()) {
                etat.skills.forEachIndexed { i, s ->
                    if (i > 0) Filet()
                    val genre = GenreSkill.de(s.genre)
                    LigneRepere(
                        s.nom,
                        detail = (genre.nom + " · " + s.declencheurs.take(3).joinToString(", ") { "« $it »" }).trimEnd(' ', '·'),
                        repere = { PastilleIcone(icone(genre), if (s.actif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) },
                        onClick = { edition = s },
                        fin = { Switch(checked = s.actif, onCheckedChange = { sauver(s.copy(actif = it)) }) },
                    )
                }
            }
        }
        item {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { choixGenre = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Ajouter une skill")
                }
            }
        }
        item {
            Column(Modifier.padding(top = 14.dp)) {
                TitreSection("Cartes sur la page Aujourd'hui")
                Carte(Modifier.fillMaxWidth()) {
                    LigneRepere(
                        if (etat.cartes.actif) "Claude crée ses cartes" else "Pas de cartes",
                        detail = if (etat.cartes.actif) "${etat.cartes.sujets} · ${etat.cartes.max} au plus" else "Claude n'en crée pas",
                        repere = { PastilleIcone(Icons.Outlined.AutoAwesome, MaterialTheme.colorScheme.tertiary) },
                        onClick = { cartes = true },
                        fin = { Switch(checked = etat.cartes.actif, onCheckedChange = { reglerCartes(etat.cartes.copy(actif = it)) }) },
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(top = 14.dp)) {
                TitreSection("Installer dans Claude (une seule fois)")
                Carte(Modifier.fillMaxWidth()) {
                    LigneRepere(
                        "Envoyer la skill « tableau-de-bord »",
                        detail = "Le fichier à téléverser dans claude.ai → Réglages → Capacités → Skills. Les réglages ci-dessus, eux, " +
                            "restent dans l'appli : pas besoin de réinstaller quand tu les changes.",
                        repere = { PastilleIcone(Icons.Outlined.Share, MaterialTheme.colorScheme.tertiary) },
                        onClick = partagerSkill,
                    )
                }
            }
        }
    }
}

private fun icone(g: GenreSkill) = when (g) {
    GenreSkill.RAPPEL -> Icons.Outlined.Alarm
    GenreSkill.NOTE -> Icons.Outlined.EditNote
    GenreSkill.LISTE -> Icons.AutoMirrored.Outlined.ListAlt
    GenreSkill.PERSO -> Icons.Outlined.AutoAwesome
}

@Composable
private fun DialogueSkill(s: Skill, sauver: (Skill) -> Unit, supprimer: (String) -> Unit, fermer: () -> Unit) {
    val genre = GenreSkill.de(s.genre)
    var nom by remember { mutableStateOf(s.nom) }
    var phrases by remember { mutableStateOf(s.declencheurs.joinToString("\n")) }
    var heure by remember { mutableStateOf(s.heureParDefaut.orEmpty()) }
    var carnet by remember { mutableStateOf(s.carnet.orEmpty()) }
    var listes by remember { mutableStateOf(s.listes.joinToString("\n")) }
    var creerListe by remember { mutableStateOf(s.creerListe) }
    var consigne by remember { mutableStateOf(s.consigne.orEmpty()) }
    var confirmer by remember { mutableStateOf(s.confirmer) }
    val parDefaut = s.id in setOf("rappel", "note", "listes")
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(genre.nom) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nom, { nom = it }, label = { Text("Nom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phrases, { phrases = it }, label = { Text("Phrases qui la déclenchent (une par ligne)") },
                    minLines = 3, modifier = Modifier.fillMaxWidth())
                when (genre) {
                    GenreSkill.RAPPEL -> OutlinedTextField(heure, { heure = it }, label = { Text("Heure si seul le jour est dit (ex. 9:00)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    GenreSkill.NOTE -> OutlinedTextField(carnet, { carnet = it }, label = { Text("Carnet par défaut") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    GenreSkill.LISTE -> {
                        OutlinedTextField(listes, { listes = it }, label = { Text("Listes (une par ligne, la première par défaut)") },
                            minLines = 2, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Claude peut créer une nouvelle liste", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = creerListe, onCheckedChange = { creerListe = it })
                        }
                    }
                    GenreSkill.PERSO -> Unit
                }
                OutlinedTextField(consigne, { consigne = it },
                    label = { Text(if (genre == GenreSkill.PERSO) "Ce que Claude doit faire" else "Précisions pour Claude (facultatif)") },
                    minLines = if (genre == GenreSkill.PERSO) 4 else 2, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Demander confirmation avant d'écrire", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = confirmer, onCheckedChange = { confirmer = it })
                }
                if (genre == GenreSkill.PERSO) {
                    Text("Le résultat ne peut être qu'une tâche, une note, un rappel, un élément de liste ou une carte dans l'appli.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                sauver(s.copy(nom = nom, declencheurs = Skills.phrases(phrases), heureParDefaut = heure.ifBlank { null },
                    carnet = carnet, listes = Skills.phrases(listes), creerListe = creerListe, consigne = consigne, confirmer = confirmer))
            }) { Text("Enregistrer") }
        },
        dismissButton = {
            Row {
                if (!parDefaut) TextButton(onClick = { supprimer(s.id) }) { Text("Supprimer") }
                TextButton(onClick = fermer) { Text("Annuler") }
            }
        },
    )
}

@Composable
private fun DialogueCartes(r: ReglagesCartes, valider: (ReglagesCartes) -> Unit, fermer: () -> Unit) {
    var sujets by remember { mutableStateOf(r.sujets) }
    var max by remember { mutableStateOf(r.max.toString()) }
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text("Cartes de Claude") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Claude crée, met à jour et retire lui-même ses cartes sur la page Aujourd'hui, au tri du matin et en " +
                    "conversation. Tu peux masquer une carte ; il ne la recrée pas.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(sujets, { sujets = it }, label = { Text("Ce qu'il doit suivre en cartes") }, minLines = 3,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(max, { max = it.filter { c -> c.isDigit() }.take(2) }, label = { Text("Nombre de cartes au plus") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { valider(r.copy(sujets = sujets.trim().ifEmpty { r.sujets }, max = max.toIntOrNull() ?: r.max)) }) {
                Text("Enregistrer")
            }
        },
        dismissButton = { TextButton(onClick = fermer) { Text("Annuler") } },
    )
}

// ---------------------------------------------------------------------------
// Réglages changés par Claude (page Plus → Réglages par Claude)
// ---------------------------------------------------------------------------

@Composable
fun EcranReglagesClaude(
    journal: List<fr.rbb.tableaudebord.data.ChangementClaude>,
    retablir: (Int) -> Unit,
    envoiParClaude: Boolean = true,
    changerEnvoiParClaude: (Boolean) -> Unit = {},
) {
    var aConfirmer by remember { mutableStateOf<Int?>(null) }
    var parClaude by remember { mutableStateOf(envoiParClaude) }
    aConfirmer?.let { i ->
        AlertDialog(
            onDismissRequest = { aConfirmer = null },
            title = { Text("Revenir en arrière ?") },
            text = { Text("Les réglages touchés par ce changement reprennent leur valeur d'avant. Les autres ne bougent pas.") },
            confirmButton = { TextButton(onClick = { aConfirmer = null; retablir(i) }) { Text("Rétablir") } },
            dismissButton = { TextButton(onClick = { aConfirmer = null }) { Text("Annuler") } },
        )
    }
    LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, bottom = 24.dp)) {
        item {
            Text(
                "Demande à Claude de changer un réglage (« décale le réveil à 7 h 30 », « lance le tri à midi en semaine », " +
                    "« coupe les notifications Tempo »…) : il l'écrit dans Drive, l'appli vérifie et l'applique à la synchronisation " +
                    "suivante. Les mots de passe, jetons, l'appairage NEXUS et la finance restent sur le téléphone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp, 8.dp),
            )
        }
        item {
            Carte(Modifier.fillMaxWidth()) {
                LigneRepere(
                    "Mails confirmés de vive voix",
                    detail = if (parClaude) "Quand tu dis à Claude « oui, envoie-le », un mail La Poste part à la synchronisation suivante " +
                        "(un mail Gmail, Claude l'envoie lui-même). Réglage du téléphone seulement : Claude ne peut pas le changer."
                    else "Coupé : un mail ne part que quand tu touches « Envoyer » sur sa carte.",
                    fin = { Switch(checked = parClaude, onCheckedChange = { parClaude = it; changerEnvoiParClaude(it) }) },
                    maxLignesDetail = 6,
                )
            }
        }
        if (journal.isEmpty()) {
            item { EtatVide(Icons.Outlined.AutoAwesome, "Aucun changement", "Les réglages changés par Claude apparaîtront ici, avec un bouton pour revenir en arrière.") }
        }
        journal.forEachIndexed { i, c ->
            item(key = "j$i" + c.traitee.id) {
                Carte(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.traitee.raison ?: "Changement de réglages", style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (c.retabli) Pilule("Rétabli", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
                        }
                        Text(fr.rbb.tableaudebord.ui.jourLisible(c.traitee.le), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        c.traitee.changements.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        c.traitee.refus.forEach { Text("✕ $it", style = MaterialTheme.typography.bodySmall, color = Sens.urgent) }
                        if (!c.retabli) {
                            OutlinedButton(onClick = { aConfirmer = i }, modifier = Modifier.padding(top = 4.dp)) { Text("Rétablir comme avant") }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Mails préparés par Claude (page Aujourd'hui) : le mail, ses pièces jointes, Envoyer / Annuler
// ---------------------------------------------------------------------------

@Composable
fun MailsAEnvoyer(
    envois: List<fr.rbb.tableaudebord.model.EnvoiMail>,
    etats: Map<String, String>,
    ouvrirDocument: (driveId: String, titre: String) -> Unit,
    envoyer: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit,
    annuler: (String) -> Unit,
    modifies: Set<String> = emptySet(),
    modifier: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit = {},
    retablir: (String) -> Unit = {},
) {
    if (envois.isEmpty()) return
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TitreSection(if (envois.size == 1) "Mail à envoyer" else "Mails à envoyer")
        envois.forEach { CarteMail(it, etats[it.id], ouvrirDocument, envoyer, annuler, it.id in modifies, modifier, retablir) }
    }
}

@Composable
private fun CarteMail(
    e: fr.rbb.tableaudebord.model.EnvoiMail,
    etat: String?,
    ouvrirDocument: (String, String) -> Unit,
    envoyer: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit,
    annuler: (String) -> Unit,
    modifie: Boolean,
    modifier: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit,
    retablir: (String) -> Unit,
) {
    var edition by remember(e.id) { mutableStateOf(false) }
    if (edition) {
        DialogueModifierMail(e, modifie, enregistrer = { edition = false; modifier(it) }, retablir = { edition = false; retablir(e.id) }, fermer = { edition = false })
    }
    var toutLire by remember(e.id) { mutableStateOf(false) }
    var confirmer by remember(e.id) { mutableStateOf(false) }
    var abandonner by remember(e.id) { mutableStateOf(false) }
    val enCours = etat == "Envoi en cours…"
    val boite = if (e.boite == "laposte") "La Poste" else "Gmail"
    val probleme = fr.rbb.tableaudebord.data.VerifEnvoi.probleme(e)
    if (confirmer) {
        AlertDialog(
            onDismissRequest = { confirmer = false },
            title = { Text("Envoyer ce mail ?") },
            text = { Text("Depuis $boite, à ${(e.a + e.cc).joinToString(", ")}" + if (e.piecesJointes.isEmpty()) "." else ", avec ${e.piecesJointes.size} pièce(s) jointe(s).") },
            confirmButton = { TextButton(onClick = { confirmer = false; envoyer(e) }) { Text("Envoyer") } },
            dismissButton = { TextButton(onClick = { confirmer = false }) { Text("Pas maintenant") } },
        )
    }
    if (abandonner) {
        AlertDialog(
            onDismissRequest = { abandonner = false },
            title = { Text("Annuler ce mail ?") },
            text = { Text("Il ne partira pas, et Claude le retirera.") },
            confirmButton = { TextButton(onClick = { abandonner = false; annuler(e.id) }) { Text("Annuler le mail") } },
            dismissButton = { TextButton(onClick = { abandonner = false }) { Text("Garder") } },
        )
    }
    Carte(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PastilleEmoji("✉️", teinte = Sens.info, taille = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.objet.ifBlank { "(sans objet)" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    e.raison?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                }
                Pilule(boite)
            }
            if (e.statut == "confirme") Pilule("Confirmé à Claude : part à la prochaine synchronisation", Sens.positif, Sens.fondPositif)
            if (modifie) Pilule("✏️ Modifié par toi")
            LigneEntete("À", e.a)
            LigneEntete("Cc", e.cc)
            LigneEntete("Cci", e.cci)
            Filet(retrait = 0.dp)
            Text(e.corps, style = MaterialTheme.typography.bodyMedium, maxLines = if (toutLire) Int.MAX_VALUE else 8)
            if (!toutLire && (e.corps.lines().size > 8 || e.corps.length > 500)) {
                TextButton(onClick = { toutLire = true }, contentPadding = PaddingValues(0.dp)) { Text("Lire tout le mail") }
            }
            if (e.piecesJointes.isNotEmpty()) {
                Text("Pièces jointes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                e.piecesJointes.forEach { p ->
                    TextButton(onClick = { ouvrirDocument(p.driveId, p.titre) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text("📎 " + p.titre, maxLines = 1)
                    }
                }
            }
            (etat ?: probleme)?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = if (msg == etat && enCours) MaterialTheme.colorScheme.onSurfaceVariant else Sens.urgent)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { abandonner = true }, enabled = !enCours) { Text("Annuler") }
                TextButton(onClick = { edition = true }, enabled = !enCours) { Text("Modifier") }
                androidx.compose.material3.Button(onClick = { confirmer = true }, enabled = !enCours && probleme == null) {
                    Text(if (enCours) "Envoi…" else "Envoyer")
                }
            }
        }
    }
}

/** Modifier un mail préparé par Claude : destinataires, objet, texte, pièces jointes (on peut en retirer). */
@Composable
private fun DialogueModifierMail(
    e: fr.rbb.tableaudebord.model.EnvoiMail,
    modifie: Boolean,
    enregistrer: (fr.rbb.tableaudebord.model.EnvoiMail) -> Unit,
    retablir: () -> Unit,
    fermer: () -> Unit,
) {
    var a by remember(e) { mutableStateOf(e.a.joinToString(", ")) }
    var cc by remember(e) { mutableStateOf(e.cc.joinToString(", ")) }
    var cci by remember(e) { mutableStateOf(e.cci.joinToString(", ")) }
    var objet by remember(e) { mutableStateOf(e.objet) }
    var corps by remember(e) { mutableStateOf(e.corps) }
    var pieces by remember(e) { mutableStateOf(e.piecesJointes) }
    val nouveau = e.copy(
        a = fr.rbb.tableaudebord.data.ModifsEnvoi.liste(a),
        cc = fr.rbb.tableaudebord.data.ModifsEnvoi.liste(cc),
        cci = fr.rbb.tableaudebord.data.ModifsEnvoi.liste(cci),
        objet = objet,
        corps = corps,
        piecesJointes = pieces,
        statut = "a_confirmer",
    )
    val probleme = fr.rbb.tableaudebord.data.VerifEnvoi.probleme(nouveau)
    androidx.compose.ui.window.Dialog(
        onDismissRequest = fermer,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Modifier le mail", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Depuis " + (if (e.boite == "laposte") "La Poste" else "Gmail") + ". Plusieurs adresses : sépare-les par des virgules.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(a, { a = it }, label = { Text("À") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(cc, { cc = it }, label = { Text("Cc") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(cci, { cci = it }, label = { Text("Cci") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(objet, { objet = it }, label = { Text("Objet") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(corps, { corps = it }, label = { Text("Texte") }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp))
                if (e.piecesJointes.isNotEmpty()) {
                    Text("Pièces jointes", style = MaterialTheme.typography.labelLarge)
                    e.piecesJointes.forEach { p ->
                        val gardee = p in pieces
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(gardee, { pieces = if (it) e.piecesJointes.filter { x -> x in pieces || x == p } else pieces - p })
                            Text("📎 " + p.titre, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        "Pour ajouter une pièce jointe, demande-le à Claude.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                probleme?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sens.urgent) }
                Text(
                    "Le mail ne part pas tout seul : il faudra toucher « Envoyer ». Claude reçoit ta version et repart d'elle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (modifie) TextButton(onClick = retablir) { Text("Version de Claude") }
                    TextButton(onClick = fermer) { Text("Fermer") }
                    androidx.compose.material3.Button(onClick = { enregistrer(nouveau) }, enabled = probleme == null) { Text("Enregistrer") }
                }
            }
        }
    }
}

@Composable
private fun LigneEntete(nom: String, adresses: List<String>) {
    if (adresses.isEmpty()) return
    Row {
        Text("$nom : ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(adresses.joinToString(", "), style = MaterialTheme.typography.bodySmall)
    }
}
