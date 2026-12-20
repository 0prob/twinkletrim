package com.twinkletrim.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.twinkletrim.app.data.LatLng
import com.twinkletrim.app.domain.Step
import com.twinkletrim.app.render.hex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

val Gold = StarGold
private val Ink = Brand.Night

@Composable
fun TwinkleTrimApp(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val capture = rememberGraphicsLayer()
    var showPlan by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) } // recording the share clip (~3 s)
    var showPicker by remember { mutableStateOf(false) }
    var showMap by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(true) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadBitmap(ctx, it) }?.let(vm::usePhoto) } }
    }
    fun fix() = scope.launch {
        vm.busy = true
        val p = try { currentLocation(ctx) } finally { vm.busy = false }
        when {
            p == null -> vm.error = "Location unavailable"
            !p.second -> vm.error = "Turn on Precise location for TwinkleTrim"
            else -> vm.locate(p.first)
        }
    }
    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) fix()
    }
    fun locate() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) fix()
        else locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // Season reminders need the notification permission (Android 13+). Asked once, a few seconds after the
    // person's own house is on screen, so the request comes with something worth being reminded about.
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(vm.isDemo) {
        if (vm.isDemo || Build.VERSION.SDK_INT < 33 || vm.settings.notifAsked) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return@LaunchedEffect
        delay(8_000)
        if (vm.isDemo) return@LaunchedEffect
        vm.settings.notifAsked = true
        notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Launch splash: the neon mark plays briefly, then swells and dissolves into the live 3D house.
    var splash by rememberSaveable { mutableStateOf(true) }
    val reveal = remember { Animatable(if (splash) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (splash) { delay(850); reveal.animateTo(1f, tween(750, easing = FastOutSlowInEasing)); splash = false }
    }
    val chrome = ((reveal.value - 0.35f) / 0.65f).coerceIn(0f, 1f)

    Box(Modifier.fillMaxSize().background(Ink)) {
        HouseView(vm.scene, vm.layers, vm.ambience, vm.viewMode, capture, onInteract = { hint = false }, holiday = vm.holiday)

        // top scrim for legibility
        Box(Modifier.fillMaxWidth().height(140.dp).background(Brush.verticalGradient(listOf(Ink.copy(alpha = 0.7f), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(260.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Ink.copy(alpha = 0.85f)))))

        // ---------------------------------------------------------------- top bar
        Row(Modifier.alpha(chrome).statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
            if (vm.isDemo) {
                Column(Modifier.weight(1f).padding(top = 2.dp, start = 4.dp)) {
                    Wordmark(28.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(vm.holiday.tagline.ifBlank { "Deck the Walls" }, color = Gold, fontSize = 12.sp, letterSpacing = 2.sp)
                        Spacer(Modifier.width(8.dp))
                        Canvas(Modifier.width(56.dp).height(10.dp)) { drawSwoosh(1.5f) }
                    }
                }
                if (vm.holidays.size > 1) { GlassButton(vm.holiday.glyph(), { vm.nextHoliday() }, size = 40.dp); Spacer(Modifier.width(8.dp)) }
                GlassButton(Glyph.GEAR, { showSettings = true }, size = 40.dp)
            } else {
                GlassButton(Glyph.BACK, { vm.home() })
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp)) {
                    // tap the address to pick the right building on the satellite view
                    Row(Modifier.clickable(enabled = vm.scene.satellite != null) { showPicker = true }, verticalAlignment = Alignment.CenterVertically) {
                        Text(vm.scene.profile.address.substringBefore(","), color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (vm.scene.satellite != null) { Spacer(Modifier.width(6.dp)); GlyphIcon(Glyph.PIN, tint = if (vm.scene.ambiguous) Gold else Color.White.copy(alpha = 0.4f), size = 14.dp) }
                    }
                    AnimatedVisibility(vm.scene.ambiguous && !vm.busy && vm.scene.candidates.size > 1) {
                        Text("Not your house? Tap to pick", color = Gold, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp).clickable { showPicker = true })
                    }
                    // refining in place: the house is already live; these light up as better data lands
                    AnimatedVisibility(vm.busy, enter = fadeIn(), exit = fadeOut(tween(800))) { MiniSteps(vm.steps) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (vm.holidays.size > 1) GlassButton(vm.holiday.glyph(), vm::nextHoliday)
                    GlassButton(vm.ambience.glyph(), vm::cycleAmbience)
                    if (vm.scene.photoGeometry != null) GlassButton(if (vm.viewMode == ViewMode.MODEL) Glyph.PHOTO else Glyph.CUBE, vm::toggleView)
                    if (vm.aiReady) GlassButton(Glyph.CAMERA_ADD, { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                    // Google's terms bar re-sharing Street View imagery; the 3D model view is ours to share.
                    val streetViewShown = vm.viewMode == ViewMode.PHOTO && vm.scene.profile.sources.any { it.startsWith("Google Street View") }
                    if (!streetViewShown) GlassButton(Glyph.SHARE, accent = sharing, onClick = { if (!sharing) scope.launch { sharing = true; try { share(ctx, vm) { capture.toImageBitmap().asAndroidBitmap() } } finally { sharing = false }; com.twinkletrim.app.data.Metrics.shared() } })
                }
            }
        }

        // gesture hint (fades on its own)
        LaunchedEffect(vm.scene.profile.address, splash) { if (!splash) { hint = true; delay(3500); hint = false } }
        val hintA by animateFloatAsState(if (hint && !splash) 1f else 0f, tween(600), label = "hint")
        Text("↔  rotate   ·   pinch  zoom", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, letterSpacing = 1.sp,
            modifier = Modifier.align(Alignment.Center).padding(top = 300.dp).alpha(hintA))

        // ---------------------------------------------------------------- bottom
        Column(Modifier.align(Alignment.BottomCenter).alpha(chrome).graphicsLayer { translationY = (1 - chrome) * 40.dp.toPx() }.fillMaxWidth().navigationBarsPadding().imePadding().padding(bottom = 10.dp)) {
            AnimatedContent(targetState = when { vm.busy && vm.isDemo -> 0; vm.isDemo -> 1; else -> 2 }, label = "bottom",
                transitionSpec = { (fadeIn(tween(300)) + slideInVertically { it / 3 }) togetherWith (fadeOut(tween(200)) + slideOutVertically { it / 3 }) }) { state ->
                when (state) {
                    0 -> Progress(vm.steps, vm.isDemo)
                    1 -> SearchBar(vm, ::locate) { showMap = true }
                    else -> LookDock(vm) { showPlan = true }
                }
            }
        }

        // launch splash overlay
        if (reveal.value < 1f) {
            val r = reveal.value
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Brand.Night, Brand.Indigo, Brand.Plum))).alpha(1f - r)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }, contentAlignment = Alignment.Center) {
                AnimatedLogo(Modifier.fillMaxWidth(0.72f).padding(bottom = 80.dp)
                    .graphicsLayer { val k = 1f + r * r * 0.9f; scaleX = k; scaleY = k; alpha = 1f - r })
            }
        }

        // error toast
        vm.error?.let { msg ->
            LaunchedEffect(msg) { delay(3500); vm.error = null }
            Row(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(22.dp)).background(Color(0xE05A1A1A))
                    .border(1.dp, Color(0x66FF8A8A), RoundedCornerShape(22.dp))
                    .clickable { vm.error = null }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(msg, color = Color.White, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (showPlan) PlanSheet(vm) { showPlan = false }
    var aiAsk by remember { mutableStateOf(false) }
    LaunchedEffect(showSettings) { if (!showSettings) aiAsk = vm.settings.hasAiKey && vm.settings.useAi && !vm.settings.aiNoticeSeen }
    if (aiAsk) androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        containerColor = Brand.Sheet,
        title = { Text("AI photo reading", color = Color.White) },
        text = { Text("To find windows, doors and colors, street photos of a home (and any photo you add) are sent to ${vm.settings.aiProvider}. AI readings can be wrong: check measurements before you buy.",
            color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp) },
        confirmButton = { Text("Continue", color = Gold, modifier = Modifier.clickable { vm.settings.aiNoticeSeen = true; aiAsk = false }.padding(12.dp)) },
        dismissButton = { Text("Not now", color = Color.White.copy(alpha = 0.6f), modifier = Modifier.clickable { vm.settings.aiNoticeSeen = true; vm.settings.useAi = false; aiAsk = false }.padding(12.dp)) },
    )
    if (showSettings) SettingsSheet(vm) { showSettings = false }
    if (showPicker) HousePicker(vm) { showPicker = false }
    if (showMap) {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        var near by remember { mutableStateOf<LatLng?>(null) }
        LaunchedEffect(Unit) { if (granted) near = currentLocation(ctx)?.first }
        androidx.compose.ui.window.Dialog({ showMap = false }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            MapPick(vm, near, if (granted) ({ currentLocation(ctx)?.first }) else null) { showMap = false }
        }
    }
}

@Composable
private fun SearchBar(vm: MainViewModel, onLocate: () -> Unit, onMap: () -> Unit) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val borderCol by animateColorAsState(if (focused) Gold.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.2f), tween(200), label = "searchBorder")
    Column(Modifier.padding(horizontal = 16.dp)) {
        val recent = remember(vm.isDemo) { vm.settings.recent.take(3) }
        if (recent.isNotEmpty()) Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recent.forEach { r ->
                Text(r.substringBefore(","), color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.1f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .clickable { vm.search(r) }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(30.dp))
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.15f), Color.White.copy(alpha = 0.09f))))
                .border(1.dp, borderCol, RoundedCornerShape(30.dp)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onLocate), contentAlignment = Alignment.Center) { GlyphIcon(Glyph.PIN, tint = Gold) }
            Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                if (vm.address.isEmpty()) Text("Enter your address", color = Color.White.copy(alpha = 0.45f), fontSize = 16.sp)
                BasicTextField(vm.address, { vm.address = it }, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 16.sp), cursorBrush = SolidColor(Gold),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { focus.clearFocus(); vm.search() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused })
            }
            // empty field → pick from the map; typing → clear + map + go
            if (vm.address.isBlank()) GlassButton(Glyph.MAP, { focus.clearFocus(); onMap() }, accent = true, accentColor = TrimGreen)
            else {
                Box(Modifier.size(34.dp).clip(CircleShape).clickable { vm.address = "" }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.CLOSE, tint = Color.White.copy(alpha = 0.55f), size = 15.dp)
                }
                Box(Modifier.size(38.dp).clip(CircleShape).clickable { focus.clearFocus(); onMap() }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.MAP, tint = Color.White.copy(alpha = 0.7f), size = 19.dp)
                }
                Spacer(Modifier.width(4.dp))
                GlassButton(Glyph.GO, { focus.clearFocus(); vm.search() }, accent = true, accentColor = TrimGreen)
            }
        }
    }
}

@Composable
private fun Progress(steps: Set<Step>, @Suppress("UNUSED_PARAMETER") demo: Boolean) {
    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Step.entries.forEach { s ->
            val on = s in steps
            val a by animateFloatAsState(if (on) 1f else 0.25f, tween(500), label = "step")
            Box(Modifier.padding(horizontal = 6.dp).size(38.dp).clip(CircleShape)
                .background(if (on) TrimGreen.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f)).alpha(a), contentAlignment = Alignment.Center) {
                Text(s.icon, fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun MiniSteps(steps: Set<Step>) {
    val t = clock()
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val last = Step.entries.lastOrNull { it in steps }
        Step.entries.forEach { s ->
            val on = s in steps
            val pulse = if (s == last) 0.55f + 0.45f * kotlin.math.sin(t.value * 5f).let { it * it } else 1f
            Text(s.icon, fontSize = 11.sp, modifier = Modifier.alpha(if (on) pulse else 0.22f))
        }
    }
}

/** Look carousel + price pill. Tap a swatch to re-decorate instantly. */
@Composable
private fun LookDock(vm: MainViewModel, onPlan: () -> Unit) {
    val look = vm.look
    val est = vm.estimate
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    LaunchedEffect(vm.lookIndex) {
        if (vm.lookIndex in vm.scene.looks.indices) listState.animateScrollToItem(vm.lookIndex)
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.Bottom) {
            AnimatedContent(
                targetState = look.look.id,
                transitionSpec = { (fadeIn(tween(220)) + slideInVertically { it / 4 }) togetherWith (fadeOut(tween(140)) + slideOutVertically { -it / 4 }) },
                modifier = Modifier.weight(1f),
                label = "lookHeader",
            ) { _ ->
                Column {
                    Text(look.look.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Text(look.look.tagline, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            Row(Modifier.clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Gold, Color(0xFFE5B83B))))
                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                .clickable { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPlan() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.BAG, tint = Ink, size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("$" + "%,.0f".format(est.total), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(14.dp))
        LazyRow(state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(vm.scene.looks) { i, r ->
                Swatch(r.look.palette.map(::hex), r.look.name.split(" ").first(), i == vm.lookIndex, top = i == 0 && !vm.isDemo) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    vm.selectLook(i)
                }
            }
        }
    }
}

@Composable
private fun Swatch(palette: List<Color>, label: String, selected: Boolean, top: Boolean, onClick: () -> Unit) {
    val ring by animateFloatAsState(if (selected) 1f else 0f, tween(250), label = "ring")
    val scale by animateFloatAsState(if (selected) 1.07f else 1f, tween(220), label = "swatchScale")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clickable(onClick = onClick)) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(58.dp)) {
                if (ring > 0f) drawCircle(Brush.radialGradient(listOf(Gold.copy(alpha = 0.45f * ring), Color.Transparent)), size.minDimension / 2)
                val r = size.minDimension * 0.36f
                drawCircle(Brand.Indigo, r)
                val n = palette.size.coerceAtLeast(1)
                palette.forEachIndexed { k, c ->
                    val a = k * 2 * Math.PI.toFloat() / n - Math.PI.toFloat() / 2
                    val o = center + Offset(kotlin.math.cos(a), kotlin.math.sin(a)) * (r * 0.5f)
                    drawCircle(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), o, r * 0.75f), r * 0.75f, o)
                    drawCircle(Color.White.copy(alpha = 0.9f), r * 0.09f, o)
                }
                if (selected) drawCircle(Gold, r + 4.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                drawCircle(if (selected) Gold else Color.White.copy(alpha = 0.18f), r, style = androidx.compose.ui.graphics.drawscope.Stroke(if (selected) 2.dp.toPx() else 1.dp.toPx()))
            }
            if (top) Text("★", color = Gold, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopEnd))
        }
        Text(label, color = if (selected) Color.White else Color.White.copy(alpha = 0.55f), fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

// ---------------------------------------------------------------- platform helpers

private fun loadBitmap(ctx: Context, uri: Uri): android.graphics.Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val m = maxOf(info.size.width, info.size.height); if (m > 1600) d.setTargetSampleSize(m / 1600 + 1)
    } else {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        val m = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (m / sample > 1600) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
    }
}.getOrNull()

/**
 * A fresh, precise fix: a recent accurate cached fix if one exists, else a live single update
 * (fused → GPS → network). Returns (point, isPrecise); coarse-only grants are fuzzed by Android
 * to ~1–3 km, which lands on a neighbour's house, so the caller refuses those.
 */
@Suppress("MissingPermission")
private suspend fun currentLocation(ctx: Context): Pair<LatLng, Boolean>? {
    val precise = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val now = System.currentTimeMillis()
    lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .filter { now - it.time < 60_000 && it.hasAccuracy() && it.accuracy <= 25f }
        .minByOrNull { it.accuracy }
        ?.let { return LatLng(it.latitude, it.longitude) to precise }
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) add(LocationManager.FUSED_PROVIDER)
        if (precise && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
        if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
    }
    for (prov in providers) {
        val loc = withTimeoutOrNull(if (prov == LocationManager.NETWORK_PROVIDER) 8_000 else 15_000) {
            suspendCancellableCoroutine { cont ->
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                LocationManagerCompat.getCurrentLocation(lm, prov, cancel, ContextCompat.getMainExecutor(ctx)) { if (cont.isActive) cont.resume(it) }
            }
        }
        if (loc != null) return LatLng(loc.latitude, loc.longitude) to precise
    }
    return null
}

/**
 * Share the design: a 3-second clip of the twinkling house (falls back to a still), plus a link that
 * opens the same house and look in TwinkleTrim when a share host is configured.
 */
private suspend fun share(ctx: Context, vm: MainViewModel, frame: suspend () -> android.graphics.Bitmap) {
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val first = frame()
    val clip = try {
        var c: ShareClip? = null
        try {
            c = ShareClip(File(dir, "twinkletrim.mp4"), first.width, first.height)
            c.add(first)
            repeat(35) {
                delay(1000L / 12)
                val f = frame()
                try { c.add(f) } finally { if (f !== first) f.recycle() }
            }
            c.finish()
        } catch (e: kotlinx.coroutines.CancellationException) {
            c?.release(); throw e
        } catch (_: Throwable) {
            c?.release(); null
        }
    } finally {
        // first is still needed below if falling back to JPEG
    }
    val file = try {
        clip ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            File(dir, "twinkletrim.jpg").also { f -> f.outputStream().use { first.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) } }
        }
    } finally {
        first.recycle()
    }
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    val p = vm.scene.profile
    val link = if (vm.isDemo) null else com.twinkletrim.app.data.SharedLink.build(com.twinkletrim.app.BuildConfig.SHARE_HOST, p.location, p.address, vm.look.look.id, vm.holiday.id)
    val text = (vm.holiday.tagline.ifBlank { "Deck the Walls" }) + " ✨ — designed with TwinkleTrim" + (link?.let { "\n$it" } ?: "")
    runCatching {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = if (clip != null) "video/mp4" else "image/jpeg"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, null))
    }
}
