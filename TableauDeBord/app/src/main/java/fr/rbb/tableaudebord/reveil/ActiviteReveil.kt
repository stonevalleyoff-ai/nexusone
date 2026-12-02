package fr.rbb.tableaudebord.reveil

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.rbb.tableaudebord.ui.theme.TdbTheme
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Écran du réveil, affiché par-dessus l'écran de verrouillage. Le texte du récap n'apparaît que déverrouillé. */
class ActiviteReveil : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Ouvert par la notification de secours : la sonnerie n'a pas pu démarrer seule.
        if (ServiceReveil.phase.value == ServiceReveil.Phase.AUCUNE && savedInstanceState == null) {
            runCatching { ServiceReveil.lancer(this, ServiceReveil.SONNER) }
        }
        setContent {
            TdbTheme {
                val phase by ServiceReveil.phase.collectAsStateWithLifecycle()
                val texte by ServiceReveil.texte.collectAsStateWithLifecycle()
                var vuActif by remember { mutableStateOf(false) }
                LaunchedEffect(phase) {
                    if (phase != ServiceReveil.Phase.AUCUNE) vuActif = true
                    else if (vuActif) finish()
                }
                // Si rien ne démarre (service refusé), on ne reste pas affiché indéfiniment.
                LaunchedEffect(Unit) { delay(15_000); if (!vuActif) finish() }
                val verrouille = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                EcranReveil(
                    phase = phase,
                    texte = texte.takeUnless { verrouille },
                    repetition = ReglagesReveil(this).config.repetitionMinutes,
                    ecouter = { ServiceReveil.lancer(this, ServiceReveil.ECOUTER) },
                    repeter = { ServiceReveil.lancer(this, ServiceReveil.REPETER); finish() },
                    arreter = { ServiceReveil.lancer(this, ServiceReveil.ARRETER); finish() },
                )
            }
        }
    }
}

@Composable
private fun EcranReveil(
    phase: ServiceReveil.Phase,
    texte: String?,
    repetition: Int,
    ecouter: () -> Unit,
    repeter: () -> Unit,
    arreter: () -> Unit,
) {
    var maintenant by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { maintenant = LocalTime.now(); delay(1_000) }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(48.dp))
            Text("%d:%02d".format(maintenant.hour, maintenant.minute), fontSize = 72.sp, fontWeight = FontWeight.Light)
            Text(
                LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                when (phase) {
                    ServiceReveil.Phase.SONNE -> "C'est l'heure !"
                    ServiceReveil.Phase.PREPARE -> "Je prépare le récap du jour…"
                    ServiceReveil.Phase.PARLE -> "Le récap du jour"
                    ServiceReveil.Phase.AUCUNE -> ""
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (texte != null) Text(texte, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Start)
            }
            if (phase == ServiceReveil.Phase.SONNE) {
                Button(onClick = ecouter, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                    Text("Écouter le récap", fontSize = 20.sp)
                }
                OutlinedButton(onClick = repeter, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("Répéter dans $repetition min")
                }
            }
            OutlinedButton(onClick = arreter, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text(if (phase == ServiceReveil.Phase.PARLE) "Arrêter la lecture" else "Arrêter")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
