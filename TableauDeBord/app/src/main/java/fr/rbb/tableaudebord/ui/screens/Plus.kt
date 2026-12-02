package fr.rbb.tableaudebord.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleIcone
import fr.rbb.tableaudebord.ui.Pilule
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.theme.Sens

/** Une entrée de la page « Plus » : où elle mène et, en [detail], son état du moment. */
data class EntreePlus(
    val icone: ImageVector,
    val titre: String,
    val detail: String,
    val teinte: Color = Color.Unspecified,
    /** Petit compteur ou état à droite (« 3 », « Nouveau »). */
    val etiquette: String? = null,
    val onClick: () -> Unit,
)

data class RubriquePlus(val titre: String, val entrees: List<EntreePlus>)

/**
 * Tout ce qui n'a pas d'onglet, rangé par rubrique : chaque ligne dit en clair ce qu'elle fait
 * et où elle en est (heure du réveil, prochaine tâche planifiée, version…).
 */
@Composable
fun EcranPlus(rubriques: List<RubriquePlus>, pied: String) {
    LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 0.dp, bottom = 28.dp)) {
        rubriques.forEach { r ->
            if (r.entrees.isEmpty()) return@forEach
            item(key = r.titre) {
                Column(Modifier.padding(top = 8.dp)) {
                    TitreSection(r.titre)
                    Carte(Modifier.fillMaxWidth()) {
                        r.entrees.forEachIndexed { i, e ->
                            if (i > 0) Filet()
                            LigneRepere(
                                titre = e.titre,
                                detail = e.detail,
                                repere = { PastilleIcone(e.icone, if (e.teinte.isSpecified) e.teinte else MaterialTheme.colorScheme.primary) },
                                maxLignesDetail = 2,
                                onClick = e.onClick,
                                fin = e.etiquette?.let { t -> { Pilule(t, couleur = Sens.urgent, fond = Sens.fondUrgent) } },
                            )
                        }
                    }
                }
            }
        }
        item(key = "pied") {
            Text(
                pied,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
            )
        }
    }
}
