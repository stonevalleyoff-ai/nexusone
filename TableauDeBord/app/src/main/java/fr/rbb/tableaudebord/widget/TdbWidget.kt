package fr.rbb.tableaudebord.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.ui.MainActivity
import fr.rbb.tableaudebord.ui.jourLisible
import fr.rbb.tableaudebord.ui.joursRestants

/**
 * Widget d'écran d'accueil : nombre de points à traiter et prochaine échéance.
 * Volontairement sans détail (titres des tâches) : il est visible téléphone verrouillé.
 */
class TdbWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as TdbApp
        val vue = app.depot.vueMaintenant()
        val alertes = app.analyse.etat.value.nonLues.size
        val nombre = vue.aTraiter.size
        val prochaine = vue.echeances.firstOrNull { (joursRestants(it.first.jour) ?: -1) >= 0 }
        val ligneEcheance = prochaine?.let { "Prochaine échéance " + jourLisible(it.first.jour) } ?: "Aucune échéance à venir"
        provideContent {
            GlanceTheme {
                Contenu(nombre, ligneEcheance, alertes)
            }
        }
    }

    @Composable
    private fun Contenu(nombre: Int, ligneEcheance: String, alertes: Int) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(FOND)
                .cornerRadius(22.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Text(
                text = "TABLEAU DE BORD",
                style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ACCENT),
            )
            Text(
                text = if (nombre == 0) "Rien à traiter" else "$nombre à traiter",
                style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ENCRE),
            )
            Text(
                text = ligneEcheance,
                style = TextStyle(fontSize = 13.sp, color = ENCRE_DOUCE),
            )
            if (alertes > 0) {
                Text(
                    text = if (alertes == 1) "1 alerte finance" else "$alertes alertes finance",
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ALERTE),
                )
            }
        }
    }

    private companion object {
        // Mêmes teintes que l'appli (ui/theme/Theme.kt), en clair et en sombre.
        val FOND = ColorProvider(day = Color(0xFFFFFDF9), night = Color(0xFF242120))
        val ENCRE = ColorProvider(day = Color(0xFF2B2520), night = Color(0xFFEDE6DC))
        val ENCRE_DOUCE = ColorProvider(day = Color(0xFF675D53), night = Color(0xFFBDB2A4))
        val ACCENT = ColorProvider(day = Color(0xFF3F6652), night = Color(0xFFA6CDB3))
        val ALERTE = ColorProvider(day = Color(0xFFA24C37), night = Color(0xFFF0B19E))
    }
}

class TdbWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TdbWidget()
}
