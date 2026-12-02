package fr.rbb.tableaudebord.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.rbb.tableaudebord.R

// ---------------------------------------------------------------------------
// Palette « cosy » : papier crème, cartes blanc chaud, encre café, vert sauge, caramel et terre cuite.
// Les couleurs sont fixes (pas de couleurs tirées du fond d'écran) pour que l'appli ait la même allure partout.
// ---------------------------------------------------------------------------

private val Clair = lightColorScheme(
    primary = Color(0xFF3F6652),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E8DC),
    onPrimaryContainer = Color(0xFF163526),
    inversePrimary = Color(0xFFA6CDB3),
    secondary = Color(0xFF8F5A22),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF6E4CC),
    onSecondaryContainer = Color(0xFF4A2C0B),
    tertiary = Color(0xFFA24C37),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF9DED4),
    onTertiaryContainer = Color(0xFF4E1B0E),
    background = Color(0xFFFAF6EF),
    onBackground = Color(0xFF2B2520),
    surface = Color(0xFFFAF6EF),
    onSurface = Color(0xFF2B2520),
    surfaceVariant = Color(0xFFEFE7DA),
    onSurfaceVariant = Color(0xFF675D53),
    surfaceTint = Color(0xFF3F6652),
    inverseSurface = Color(0xFF352F2A),
    inverseOnSurface = Color(0xFFF7F0E6),
    error = Color(0xFFB3392C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE3DD),
    onErrorContainer = Color(0xFF5A130C),
    outline = Color(0xFF8A7F73),
    outlineVariant = Color(0xFFE4DACB),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFDF9),
    surfaceDim = Color(0xFFE6DFD3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFDF9),
    surfaceContainer = Color(0xFFF5EFE5),
    surfaceContainerHigh = Color(0xFFF1EADF),
    surfaceContainerHighest = Color(0xFFECE4D7),
)

private val Sombre = darkColorScheme(
    primary = Color(0xFFA6CDB3),
    onPrimary = Color(0xFF0F3421),
    primaryContainer = Color(0xFF2B4A3A),
    onPrimaryContainer = Color(0xFFCFE8D6),
    inversePrimary = Color(0xFF3F6652),
    secondary = Color(0xFFE3B984),
    onSecondary = Color(0xFF432B09),
    secondaryContainer = Color(0xFF553A17),
    onSecondaryContainer = Color(0xFFFBE0BF),
    tertiary = Color(0xFFF0B19E),
    onTertiary = Color(0xFF4E1B0E),
    tertiaryContainer = Color(0xFF6B2F20),
    onTertiaryContainer = Color(0xFFFFDBD0),
    background = Color(0xFF1B1917),
    onBackground = Color(0xFFEDE6DC),
    surface = Color(0xFF1B1917),
    onSurface = Color(0xFFEDE6DC),
    surfaceVariant = Color(0xFF3A352F),
    onSurfaceVariant = Color(0xFFBDB2A4),
    surfaceTint = Color(0xFFA6CDB3),
    inverseSurface = Color(0xFFEDE6DC),
    inverseOnSurface = Color(0xFF2B2520),
    error = Color(0xFFFFB4A6),
    onError = Color(0xFF5F150D),
    errorContainer = Color(0xFF5E241A),
    onErrorContainer = Color(0xFFFFDAD4),
    outline = Color(0xFF9A8F82),
    outlineVariant = Color(0xFF423C36),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF3B3732),
    surfaceDim = Color(0xFF141210),
    surfaceContainerLowest = Color(0xFF141210),
    surfaceContainerLow = Color(0xFF242120),
    surfaceContainer = Color(0xFF282523),
    surfaceContainerHigh = Color(0xFF312D2A),
    surfaceContainerHighest = Color(0xFF3A3632),
)

/** Couleurs de sens (urgent, bonne nouvelle, à surveiller, information), chacune avec son fond pâle. */
@Immutable
data class CouleursTdb(
    val urgent: Color,
    val fondUrgent: Color,
    val positif: Color,
    val fondPositif: Color,
    val attention: Color,
    val fondAttention: Color,
    val info: Color,
    val fondInfo: Color,
)

private val SensClair = CouleursTdb(
    urgent = Color(0xFFB3392C),
    fondUrgent = Color(0xFFFBE3DD),
    positif = Color(0xFF2F7352),
    fondPositif = Color(0xFFDCEEE2),
    attention = Color(0xFF94600F),
    fondAttention = Color(0xFFF8E8CB),
    info = Color(0xFF3F6079),
    fondInfo = Color(0xFFDFE9F0),
)

private val SensSombre = CouleursTdb(
    urgent = Color(0xFFFFB4A6),
    fondUrgent = Color(0xFF5E241A),
    positif = Color(0xFF9BD3B0),
    fondPositif = Color(0xFF244536),
    attention = Color(0xFFEDBE78),
    fondAttention = Color(0xFF523D10),
    info = Color(0xFFA9C9E0),
    fondInfo = Color(0xFF263D4D),
)

private val LocalCouleursTdb = staticCompositionLocalOf { SensClair }

/** Accès aux couleurs de sens : `Sens.positif`, `Sens.fondAttention`… */
object Sens {
    val urgent: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.urgent
    val fondUrgent: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.fondUrgent
    val positif: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.positif
    val fondPositif: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.fondPositif
    val attention: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.attention
    val fondAttention: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.fondAttention
    val info: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.info
    val fondInfo: Color @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.fondInfo
}

/** Couleur d'alerte (retard, dépassement), lisible en clair comme en sombre. */
val RougeUrgent: Color
    @Composable @ReadOnlyComposable get() = LocalCouleursTdb.current.urgent

// ---------------------------------------------------------------------------
// Typographie : Fraunces (serif douce) pour les grands titres, Figtree pour tout le reste.
// Polices libres (SIL Open Font License), embarquées dans l'appli : voir le dossier licences/.
// ---------------------------------------------------------------------------

private val Fraunces = FontFamily(
    Font(R.font.fraunces_medium, FontWeight.Medium),
    Font(R.font.fraunces_semibold, FontWeight.SemiBold),
)

private val Figtree = FontFamily(
    Font(R.font.figtree_regular, FontWeight.Normal),
    Font(R.font.figtree_medium, FontWeight.Medium),
    Font(R.font.figtree_semibold, FontWeight.SemiBold),
    Font(R.font.figtree_bold, FontWeight.Bold),
)

private fun titre(taille: Int, ligne: Int) =
    TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.SemiBold, fontSize = taille.sp, lineHeight = ligne.sp)

private fun texte(taille: Double, ligne: Int, graisse: FontWeight = FontWeight.Normal, espace: Double = 0.0) =
    TextStyle(fontFamily = Figtree, fontWeight = graisse, fontSize = taille.sp, lineHeight = ligne.sp, letterSpacing = espace.sp)

private val Typo = Typography(
    displayLarge = titre(48, 54),
    displayMedium = titre(40, 46),
    displaySmall = titre(34, 40),
    headlineLarge = titre(30, 36),
    headlineMedium = titre(26, 32),
    headlineSmall = titre(22, 28),
    titleLarge = titre(21, 27),
    titleMedium = texte(16.0, 22, FontWeight.SemiBold),
    titleSmall = texte(14.0, 20, FontWeight.SemiBold),
    bodyLarge = texte(16.0, 23),
    bodyMedium = texte(14.5, 21),
    bodySmall = texte(13.0, 18),
    labelLarge = texte(14.0, 20, FontWeight.SemiBold, 0.1),
    labelMedium = texte(12.5, 16, FontWeight.Medium, 0.1),
    labelSmall = texte(11.5, 16, FontWeight.Medium, 0.2),
)

private val Formes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TdbTheme(sombre: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCouleursTdb provides if (sombre) SensSombre else SensClair) {
        MaterialTheme(
            colorScheme = if (sombre) Sombre else Clair,
            typography = Typo,
            shapes = Formes,
            content = content,
        )
    }
}
