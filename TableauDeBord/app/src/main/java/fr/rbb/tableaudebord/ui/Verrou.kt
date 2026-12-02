package fr.rbb.tableaudebord.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

private const val AUTORISES = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

/** Vrai si le téléphone a une empreinte, un visage ou un code de verrouillage configuré. */
fun verrouDisponible(activity: FragmentActivity): Boolean =
    BiometricManager.from(activity).canAuthenticate(AUTORISES) == BiometricManager.BIOMETRIC_SUCCESS

fun demanderDeverrouillage(activity: FragmentActivity, reussi: () -> Unit) {
    if (!verrouDisponible(activity)) {
        // Aucun verrou sur le téléphone : on ne peut rien demander de plus.
        reussi()
        return
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                reussi()
            }
        },
    )
    val infos = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Tableau de bord")
        .setSubtitle("Déverrouille pour voir tes tâches et documents")
        .setAllowedAuthenticators(AUTORISES)
        .build()
    prompt.authenticate(infos)
}

@Composable
fun EcranVerrou(activity: FragmentActivity, deverrouiller: () -> Unit) {
    LaunchedEffect(Unit) { demanderDeverrouillage(activity, deverrouiller) }
    EcranVerrouille { demanderDeverrouillage(activity, deverrouiller) }
}

/** L'écran lui-même, sans la demande d'empreinte (aussi utilisé pour les captures d'écran). */
@Composable
internal fun EcranVerrouille(demander: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(42.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text("Tableau de bord", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Tes tâches, tes papiers et tes comptes sont à l'abri.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 28.dp),
            )
            Button(onClick = demander, modifier = Modifier.height(52.dp)) {
                Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Déverrouiller")
            }
        }
    }
}
