package fr.rbb.nexuspoche.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Les couleurs de la fenêtre NEXUS sur PC (nexus/desktop.py). */
object Teintes {
    val Fond = Color(0xFF0D1520)
    val Panneau = Color(0xFF132030)
    val Champ = Color(0xFF1A2B3F)
    val Trait = Color(0xFF24384F)
    val Encre = Color(0xFFE6EEF7)
    val Doux = Color(0xFF8EA3B8)
    val Accent = Color(0xFF6CC7F0)
    val Bouton = Color(0xFF1F7FA8)
    val Bon = Color(0xFF5FD39A)
    val Attention = Color(0xFFF2B84B)
    val Mauvais = Color(0xFFFF7B72)
}

@Composable
fun ThemePoche(contenu: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Teintes.Bouton, onPrimary = Color.White,
        secondary = Teintes.Accent, onSecondary = Teintes.Fond,
        background = Teintes.Fond, onBackground = Teintes.Encre,
        surface = Teintes.Fond, onSurface = Teintes.Encre,
        surfaceVariant = Teintes.Panneau, onSurfaceVariant = Teintes.Doux,
        surfaceContainerHigh = Teintes.Panneau,
        outline = Teintes.Trait, error = Teintes.Mauvais,
    ),
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp)),
    content = contenu,
)
