package app.lyfra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Navy = Color(0xFF1E1B4B)
private val Indigo = Color(0xFF818CF8)
private val Pink = Color(0xFFF472B6)

/** The Lyfra constellation: your days as stars, you (pink) at the centre. */
@Composable
fun ConstellationMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 110f
        val c = Offset(size.width / 2, size.height / 2)
        val pts = listOf(-40f to -24f, -6f to -46f, 36f to -28f, 46f to 12f, 18f to 44f, -28f to 38f, -48f to 4f).map { (x, y) -> c + Offset(x * s, y * s) }
        val radii = listOf(5f, 6f, 5f, 6f, 5f, 6f, 4f)
        val w = 2.2f * s
        pts.indices.forEach { i -> drawLine(Indigo, pts[i], pts[(i + 1) % pts.size], w) }
        listOf(1, 3, 5).forEach { drawLine(Indigo, c, pts[it], w) }
        pts.forEachIndexed { i, p -> drawCircle(Color.White, radii[i] * s, p) }
        drawCircle(Pink, 9f * s, c)
    }
}

@Composable
fun Splash() {
    Box(Modifier.fillMaxSize().background(Navy)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            ConstellationMark(Modifier.size(150.dp))
            Spacer(Modifier.height(20.dp))
            Text("Lyfra", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text("your life, as seen by your AI", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text("Made with ", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                Text("♥", color = Pink, fontSize = 18.sp)
                Text(" in India", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
            }
            Spacer(Modifier.height(6.dp))
            // Which build is installed, at a glance after an update.
            Text("v${app.lyfra.BuildConfig.VERSION_NAME} (${app.lyfra.BuildConfig.VERSION_CODE})", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
        }
    }
}
