package com.twinkletrim.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinkletrim.app.data.LatLng
import kotlinx.coroutines.launch

/**
 * Pick from the map: a full-screen satellite map. Zoom in, tap your home (any building — house,
 * apartment block, office…), and it's decorated. [locate] resolves the device position when asked.
 */
@Composable
fun MapPick(vm: MainViewModel, initial: LatLng?, locate: (suspend () -> LatLng?)?, onClose: () -> Unit) {
    val start = vm.mapStart() ?: initial?.let { it to 18.5 } ?: (LatLng(39.5, -98.35) to 3.6) // continental US
    val state = remember { SatMapState(start.first, start.second) }
    LaunchedEffect(initial) { if (initial != null && vm.mapStart() == null) state.moveTo(initial, 18.5) }
    val shapes = remember(vm.mapBuildings) { vm.mapBuildings.map { MapShape(it.outline) } }
    Box(Modifier.fillMaxSize().background(Brand.Night)) {
        SatMap(state, shapes, Modifier.fillMaxSize(), onIdle = { c, z -> vm.loadMapBuildings(c, z) }) { ll, hit ->
            if (state.zoom < 16.5) { state.moveTo(ll, (state.zoom + 3).coerceAtMost(18.5)); return@SatMap }
            val b = hit?.let { h -> vm.mapBuildings.firstOrNull { it.outline === h.outline } }
            vm.pickFromMap(b, ll); onClose()
        }
        Row(Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlassButton(Glyph.CLOSE, onClose)
            Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(20.dp)).background(Brand.Indigo.copy(alpha = 0.75f)).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.PIN, tint = Gold, size = 16.dp); Spacer(Modifier.width(6.dp))
                Text(if (state.zoom < 16.5) "Zoom in to your home" else "Tap your home", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.weight(1f))
            if (locate != null) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                GlassButton(Glyph.LOCATE, { scope.launch { locate()?.let { state.moveTo(it, 19.0) } } })
            } else Spacer(Modifier.width(44.dp))
        }
        AnimatedVisibility(state.zoom >= 16.5 && vm.mapBuildings.isEmpty(), enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp)) {
            Text("Loading building outlines…  or tap the roof", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}
