package fr.rbb.tableaudebord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Marge latérale commune à tous les écrans. */
val MargeEcran = 16.dp

/**
 * Carte de l'appli : blanc chaud posé sur le fond crème, coins bien ronds, filet discret au lieu d'une ombre.
 * Avec [couleur], la carte prend cette teinte (alerte, mise en avant) et perd son filet.
 */
@Composable
fun Carte(
    modifier: Modifier = Modifier,
    couleur: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    contenu: @Composable ColumnScope.() -> Unit,
) {
    val fond = if (couleur.isSpecified) couleur else MaterialTheme.colorScheme.surfaceContainerLow
    val filet = if (couleur.isSpecified) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val forme = MaterialTheme.shapes.large
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = forme, color = fond, border = filet) { Column(content = contenu) }
    } else {
        Surface(modifier = modifier, shape = forme, color = fond, border = filet) { Column(content = contenu) }
    }
}

/** Petit titre de rubrique au-dessus d'une carte ou d'une liste, avec une action facultative à droite. */
@Composable
fun TitreSection(
    titre: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    surAction: () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            titre,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            TextButton(onClick = surAction, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
                Text(action)
            }
        }
    }
}

/** Icône dans un carré arrondi teinté : le repère visuel de chaque ligne. */
@Composable
fun PastilleIcone(icone: ImageVector, teinte: Color = MaterialTheme.colorScheme.primary, taille: Dp = 40.dp) {
    Box(
        Modifier.size(taille).clip(RoundedCornerShape(taille * 0.32f)).background(teinte.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icone, contentDescription = null, tint = teinte, modifier = Modifier.size(taille * 0.55f))
    }
}

/** Même repère, avec un émoji (catégories venues des fichiers de Claude). */
@Composable
fun PastilleEmoji(emoji: String, teinte: Color = MaterialTheme.colorScheme.secondary, taille: Dp = 40.dp) {
    Box(
        Modifier.size(taille).clip(RoundedCornerShape(taille * 0.32f)).background(teinte.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, fontSize = (taille.value * 0.45f).sp)
    }
}

/** Point de couleur (jours Tempo, état d'une ligne). */
@Composable
fun Point(couleur: Color, taille: Dp = 10.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(taille).clip(CircleShape).background(couleur))
}

/**
 * Ligne type : repère à gauche, titre et détail, puis [fin] (un chevron quand la ligne se touche).
 * Se place seule dans une [Carte] ou empilée avec des [Filet] entre les lignes.
 */
@Composable
fun LigneRepere(
    titre: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    repere: @Composable (() -> Unit)? = null,
    couleurTitre: Color = Color.Unspecified,
    maxLignesTitre: Int = 3,
    maxLignesDetail: Int = 4,
    onClick: (() -> Unit)? = null,
    chevron: Boolean = onClick != null,
    fin: @Composable (() -> Unit)? = null,
    suite: @Composable (ColumnScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (repere != null) {
            repere()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                titre,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = couleurTitre,
                maxLines = maxLignesTitre,
                overflow = TextOverflow.Ellipsis,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = maxLignesDetail,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            suite?.invoke(this)
        }
        if (fin != null) {
            Spacer(Modifier.width(8.dp))
            fin()
        }
        if (chevron) {
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Filet entre deux lignes d'une même carte, aligné sur le texte. */
@Composable
fun Filet(retrait: Dp = 66.dp) {
    HorizontalDivider(Modifier.padding(start = retrait), thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

/** Étiquette arrondie : un état, un compteur, une échéance. */
@Composable
fun Pilule(
    texte: String,
    couleur: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    fond: Color = MaterialTheme.colorScheme.secondaryContainer,
    modifier: Modifier = Modifier,
) {
    Text(
        texte,
        style = MaterialTheme.typography.labelMedium,
        color = couleur,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(fond).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** Écran ou rubrique sans contenu : une icône douce, une phrase, et l'explication de ce qui viendra ici. */
@Composable
fun EtatVide(icone: ImageVector, titre: String, detail: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icone, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(30.dp))
        }
        Text(titre, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Choix entre deux ou trois vues d'un même écran : une réglette arrondie, la vue choisie en blanc chaud. */
@Composable
fun Segments(options: List<String>, choisi: Int, modifier: Modifier = Modifier, surChoix: (Int) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, o ->
            val actif = i == choisi
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50))
                    .background(if (actif) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
                    .clickable { surChoix(i) }
                    .heightIn(min = 40.dp).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    o,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (actif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Onglets d'une page (Finance) : des pastilles qui défilent, celle de la vue ouverte en vert. */
@Composable
fun OngletsPilules(titres: List<String>, choisi: Int, modifier: Modifier = Modifier, surChoix: (Int) -> Unit) {
    val defilement = androidx.compose.foundation.rememberScrollState()
    // L'onglet ouvert par un raccourci (ex. « Salaire » depuis Aujourd'hui) doit être visible.
    androidx.compose.runtime.LaunchedEffect(choisi, defilement.maxValue) {
        defilement.animateScrollTo(defilement.maxValue * choisi / (titres.size - 1).coerceAtLeast(1))
    }
    Row(
        modifier.fillMaxWidth().horizontalScroll(defilement).padding(horizontal = MargeEcran, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        titres.forEachIndexed { i, t ->
            val actif = i == choisi
            Surface(
                onClick = { surChoix(i) },
                shape = RoundedCornerShape(50),
                color = if (actif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (actif) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    t,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (actif) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** Flèche ronde pour passer d'un mois ou d'une année à l'autre. */
@Composable
fun BoutonRond(icone: ImageVector, description: String, actif: Boolean = true, onClick: () -> Unit) {
    androidx.compose.material3.FilledTonalIconButton(
        onClick = onClick,
        enabled = actif,
        colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) { Icon(icone, contentDescription = description) }
}
