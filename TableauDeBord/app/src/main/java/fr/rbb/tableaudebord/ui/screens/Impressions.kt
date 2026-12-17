package fr.rbb.tableaudebord.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.rbb.tableaudebord.data.Impressions
import fr.rbb.tableaudebord.model.Impression
import fr.rbb.tableaudebord.ui.Carte
import fr.rbb.tableaudebord.ui.EtatVide
import fr.rbb.tableaudebord.ui.Filet
import fr.rbb.tableaudebord.ui.LigneRepere
import fr.rbb.tableaudebord.ui.MargeEcran
import fr.rbb.tableaudebord.ui.PastilleEmoji
import fr.rbb.tableaudebord.ui.TitreSection
import fr.rbb.tableaudebord.ui.ouvrirPageWeb
import fr.rbb.tableaudebord.ui.theme.RougeUrgent
import fr.rbb.tableaudebord.ui.theme.Sens
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Impression par le service d'Android : imprimante Wi-Fi, ou « Enregistrer au format PDF » pour le télécharger. */
// La WebView doit vivre jusqu'à ce que le travail d'impression soit créé, puis la référence est lâchée.
@SuppressLint("StaticFieldLeak")
object Imprimante {
    private var enCours: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun imprimerHtml(context: Context, nom: String, html: String, paysage: Boolean) {
        val w = WebView(context)
        w.settings.javaScriptEnabled = false
        w.settings.blockNetworkLoads = true
        w.settings.allowFileAccess = false
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String?) {
                if (enCours !== view) return
                val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
                pm.print(nom, view.createPrintDocumentAdapter(nom), attributs(paysage))
                enCours = null
            }
        }
        enCours = w
        w.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    fun imprimerPdf(context: Context, nom: String, fichier: File) {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(nom, AdaptateurPdf(fichier, nom), attributs(false))
    }

    private fun attributs(paysage: Boolean): PrintAttributes = PrintAttributes.Builder()
        .setMediaSize(if (paysage) PrintAttributes.MediaSize.ISO_A4.asLandscape() else PrintAttributes.MediaSize.ISO_A4)
        .build()

    private class AdaptateurPdf(val fichier: File, val nom: String) : PrintDocumentAdapter() {
        override fun onLayout(
            ancien: PrintAttributes?, nouveau: PrintAttributes?, annulation: CancellationSignal?,
            rappel: LayoutResultCallback, extras: Bundle?,
        ) {
            if (annulation?.isCanceled == true) { rappel.onLayoutCancelled(); return }
            rappel.onLayoutFinished(
                PrintDocumentInfo.Builder("$nom.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true,
            )
        }

        override fun onWrite(pages: Array<out PageRange>?, destination: ParcelFileDescriptor, annulation: CancellationSignal?, rappel: WriteResultCallback) {
            runCatching {
                FileInputStream(fichier).use { entree -> FileOutputStream(destination.fileDescriptor).use { entree.copyTo(it) } }
            }.onSuccess { rappel.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                .onFailure { rappel.onWriteFailed(it.message) }
        }
    }
}

private val jourLong = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)

internal fun emojiImpression(i: Impression): String = when {
    Impressions.estRecommande(i) -> "📮"
    Impressions.estCourrier(i) -> "✉️"
    i.modele == "planning" -> "🍽️"
    i.modele == "liste" -> "📝"
    i.modele == "formulaire" -> "🧾"
    else -> "📄"
}

/** « À imprimer avant demain », « 2 exemplaires »… */
internal fun detailImpression(i: Impression, aujourdhui: LocalDate = LocalDate.now()): String = listOfNotNull(
    i.motif?.takeIf { it.isNotBlank() },
    i.echeance?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }?.let { d ->
        when {
            d.isBefore(aujourdhui) -> "En retard (pour ${jourLong.format(d)})"
            d == aujourdhui -> "À imprimer aujourd'hui"
            d == aujourdhui.plusDays(1) -> "À imprimer avant demain"
            else -> "Pour ${jourLong.format(d)}"
        }
    },
    i.copies?.takeIf { it > 1 }?.let { "$it exemplaires" },
).joinToString(" · ")

private fun presse(i: Impression, aujourdhui: LocalDate = LocalDate.now()) =
    i.echeance?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }?.let { !it.isAfter(aujourdhui.plusDays(1)) } == true

/**
 * Le panneau « À imprimer » : ce que Claude a préparé (courrier, recommandé, planning des repas, formulaire…).
 * Aperçu, impression (ou PDF), puis « C'est imprimé » le retire ; Claude l'enlève de son fichier au passage suivant.
 * Un courrier peut aussi partir sans imprimante, par le site de La Poste ([EnvoiLaPoste]).
 */
@Composable
fun EcranImpressions(
    liste: List<Impression>,
    apercu: (Impression) -> Unit,
    imprimer: (Impression) -> Unit,
    imprime: (String) -> Unit,
    ecarter: (String) -> Unit,
) {
    if (liste.isEmpty()) {
        EtatVide(
            Icons.Outlined.Print,
            "Rien à imprimer",
            "Quand un courrier, une lettre recommandée, un planning des repas ou un formulaire est à imprimer, Claude le prépare ici. " +
                "Demande-lui par exemple : « prépare la lettre de résiliation en recommandé » ou « fais-moi le planning des repas de la semaine à imprimer ».",
        )
        return
    }
    // Gardé par son id : le dialogue survit au passage par le service d'impression et par le navigateur.
    var idEnvoi by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(contentPadding = PaddingValues(start = MargeEcran, end = MargeEcran, top = 4.dp, bottom = 28.dp)) {
        item(key = "aide") {
            Text(
                "Imprimer ouvre le service d'impression du téléphone : choisis ton imprimante, ou « Enregistrer au format PDF » pour le garder.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp, 4.dp, 4.dp, 8.dp),
            )
        }
        items(liste, key = { it.id }) { i -> CarteImpression(i, apercu, imprimer, { idEnvoi = it.id }, imprime, ecarter) }
    }
    liste.firstOrNull { it.id == idEnvoi }?.let { i ->
        EnvoiLaPoste(i, Impressions.piecesAvec(i, liste), imprimer, fermer = { idEnvoi = null }) { idEnvoi = null; imprime(i.id) }
    }
}

@Composable
private fun CarteImpression(
    i: Impression,
    apercu: (Impression) -> Unit,
    imprimer: (Impression) -> Unit,
    envoyer: (Impression) -> Unit,
    imprime: (String) -> Unit,
    ecarter: (String) -> Unit,
) {
    Carte(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        LigneRepere(
            titre = i.titre,
            detail = detailImpression(i).ifEmpty { null },
            repere = { PastilleEmoji(emojiImpression(i), if (presse(i)) RougeUrgent else Sens.info) },
            couleurTitre = if (presse(i)) RougeUrgent else androidx.compose.ui.graphics.Color.Unspecified,
            maxLignesDetail = 4,
        )
        if (Impressions.estRecommande(i)) {
            Text(
                "Après l'impression : signe, joins les pièces, poste en recommandé avec accusé de réception et garde le récépissé.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { apercu(i) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Visibility, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Aperçu")
            }
            Button(onClick = { imprimer(i) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Imprimer")
            }
        }
        if (Impressions.estCourrier(i)) {
            OutlinedButton(
                onClick = { envoyer(i) },
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(if (Impressions.estRecommande(i)) "Envoyer en recommandé en ligne" else "Envoyer par La Poste en ligne")
            }
        }
        Filet(retrait = 0.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { ecarter(i.id) }) { Text("Écarter") }
            TextButton(onClick = { imprime(i.id) }) { Text("C'est imprimé") }
        }
    }
}

/**
 * Envoyer un courrier sans imprimante : enregistrer la lettre (et ses pièces) en PDF, puis l'importer sur le site de
 * La Poste. L'appli n'envoie et ne paie rien elle-même ; « C'est envoyé » retire le courrier comme « C'est imprimé ».
 */
@Composable
private fun EnvoiLaPoste(
    i: Impression,
    pieces: List<Impression>,
    enregistrer: (Impression) -> Unit,
    fermer: () -> Unit,
    envoye: () -> Unit,
) {
    val contexte = LocalContext.current
    val recommande = Impressions.estRecommande(i)
    AlertDialog(
        onDismissRequest = fermer,
        title = { Text(if (recommande) "Envoyer en recommandé" else "Envoyer par La Poste") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("La Poste imprime la lettre, la met sous pli et la distribue. C'est payant : le prix s'affiche sur son site avant de valider.")
                Text("1. Enregistre en PDF", fontWeight = FontWeight.Medium)
                Text("Choisis « Enregistrer au format PDF » à la place de l'imprimante.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { enregistrer(i) }, modifier = Modifier.fillMaxWidth()) { Text("La lettre") }
                pieces.forEach { p ->
                    OutlinedButton(onClick = { enregistrer(p) }, modifier = Modifier.fillMaxWidth()) { Text(p.titre, maxLines = 2) }
                }
                Text("2. Signe la lettre", fontWeight = FontWeight.Medium)
                Text("Ouvre le PDF et ajoute ta signature avant de l'importer.", style = MaterialTheme.typography.bodySmall)
                Text("3. Importe et paie sur laposte.fr", fontWeight = FontWeight.Medium)
                if (recommande && i.lettre?.accuseReception != false) {
                    Text("Pense à cocher l'option « avis de réception ».", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { ouvrirPageWeb(contexte, Impressions.lienLaPoste(i)) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Ouvrir laposte.fr")
                }
            }
        },
        confirmButton = { TextButton(onClick = envoye) { Text("C'est envoyé") } },
        dismissButton = { TextButton(onClick = fermer) { Text("Fermer") } },
    )
}

/** Les documents à imprimer sur la page Aujourd'hui : les plus pressés, et un lien vers le panneau. */
@Composable
fun AImprimer(liste: List<Impression>, ouvrirPanneau: () -> Unit, imprimer: (Impression) -> Unit) {
    Column(Modifier.padding(top = 10.dp)) {
        TitreSection("À imprimer", action = if (liste.size > 2) "Tout voir (${liste.size})" else "Ouvrir", surAction = ouvrirPanneau)
        Carte(Modifier.fillMaxWidth()) {
            liste.take(2).forEachIndexed { n, i ->
                if (n > 0) Filet()
                LigneRepere(
                    titre = i.titre,
                    detail = detailImpression(i).ifEmpty { null },
                    maxLignesDetail = 2,
                    repere = { PastilleEmoji(emojiImpression(i), if (presse(i)) RougeUrgent else Sens.info) },
                    onClick = ouvrirPanneau,
                    chevron = false,
                    fin = { IconButton(onClick = { imprimer(i) }) { Icon(Icons.Outlined.Print, contentDescription = "Imprimer") } },
                )
            }
        }
    }
}

/** Aperçu plein écran d'un document mis en page par l'appli. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApercuImpression(i: Impression, fermer: () -> Unit, imprimer: (Impression) -> Unit) {
    val html = androidx.compose.runtime.remember(i) { Impressions.html(i) }
    Dialog(onDismissRequest = fermer, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            TopAppBar(
                title = { Text(i.titre, maxLines = 1, fontWeight = FontWeight.Medium) },
                navigationIcon = { IconButton(onClick = fermer) { Icon(Icons.Outlined.Close, contentDescription = "Fermer") } },
                actions = {
                    TextButton(onClick = { imprimer(i) }) {
                        Icon(Icons.Outlined.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Imprimer")
                    }
                },
            )
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = false
                        settings.blockNetworkLoads = true
                        settings.allowFileAccess = false
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        }
                    }
                },
                update = { it.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null) },
                modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White),
            )
        }
    }
}

/** Pour l'écran : la pilule « 2 » des pressés dans le menu Plus. */
internal fun nombrePresses(liste: List<Impression>): Int = liste.count { presse(it) }
