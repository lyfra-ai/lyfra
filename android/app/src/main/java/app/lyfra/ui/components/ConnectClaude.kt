package app.lyfra.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** The connector URL with Copy / Share / QR, and the three steps to add it to Claude. */
@Composable
fun ConnectClaude(url: String?) {
    val ctx = LocalContext.current
    var showQr by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    if (url == null) {
        Muted("No relay saved yet. Go back one step (or open Settings → AI connection), enter your relay address and token, and Save. You create the relay yourself, free; the install guide shows how. Your connector link then appears here.")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("1. Copy your private link (it's a password: don't post it).", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lyfra connector", url).apply {
                    description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                })
                copied = true
            }) { Text(if (copied) "Copied ✓" else "Copy link") }
            OutlinedButton(onClick = { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Send to your computer")) }) { Text("Share") }
            TextButton(onClick = { showQr = !showQr }) { Text(if (showQr) "Hide QR" else "QR code") }
        }
        if (showQr) {
            val bmp = remember(url) { app.lyfra.util.Connector.qr(url) }
            Image(bmp.asImageBitmap(), "Connector QR code", Modifier.size(220.dp))
            Muted("Scan it with your computer's camera, or from claude.ai on another phone.")
        }
        Text("2. In your AI app, add a custom MCP connector (in Claude: Settings → Connectors → Add custom connector). Name it Lyfra and paste the link.", style = MaterialTheme.typography.bodyMedium)
        // OAuth: the plain address, then Claude opens a sign-in page that asks for the key (nothing secret in the URL).
        val base = url.substringBefore("/mcp/") + "/mcp"
        val key = url.substringAfter("/mcp/", "")
        var copiedBase by remember { mutableStateOf(false) }
        var copiedKey by remember { mutableStateOf(false) }
        Muted("Or sign in instead: paste just the address below, and when your AI opens the sign-in page, paste the key.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lyfra address", base)); copiedBase = true
            }) { Text(if (copiedBase) "Address copied ✓" else "Copy address") }
            if (key.isNotEmpty()) TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lyfra key", key).apply {
                    description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                }); copiedKey = true
            }) { Text(if (copiedKey) "Key copied ✓" else "Copy key") }
        }
        Text("3. In a new chat, ask \"How did I sleep this week?\". Your AI asks your phone, which answers live.", style = MaterialTheme.typography.bodyMedium)
        Muted("Any assistant that supports MCP connectors works the same way. Changing the device token turns this link off and makes a new one.")
    }
}
