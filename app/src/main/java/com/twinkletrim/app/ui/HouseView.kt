package com.twinkletrim.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.twinkletrim.app.render.Ambience
import com.twinkletrim.app.render.Ambient
import com.twinkletrim.app.render.Ambient.vignette
import com.twinkletrim.app.render.Ambient.windowGlow
import com.twinkletrim.app.render.Camera
import com.twinkletrim.app.render.DecorRenderer
import com.twinkletrim.app.render.Projector
import com.twinkletrim.app.render.RC
import com.twinkletrim.app.render.ResolvedLayer
import com.twinkletrim.app.render.Scene3D
import kotlin.math.sin

/**
 * The hero: the decorated home, full-bleed. 3D model → drag to orbit, pinch to zoom, double-tap to reset
 * (gently auto-sways until touched). Photo → drag to pan, pinch to zoom.
 */
@Composable
fun HouseView(
    scene: Scene,
    layers: List<ResolvedLayer>,
    ambience: Ambience,
    mode: ViewMode,
    captureLayer: GraphicsLayer,
    modifier: Modifier = Modifier,
    onInteract: () -> Unit = {},
    holiday: com.twinkletrim.app.data.HolidaySpec = com.twinkletrim.app.data.HolidaySpec.CHRISTMAS,
) {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { time.floatValue = (it - start) / 1e9f }
    }
    var cam by remember(scene.profile.address, mode) { mutableStateOf(Camera()) }
    var touched by remember(scene.profile.address, mode) { mutableStateOf(false) }
    val autoYaw = remember { floatArrayOf(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val resetAnim = remember(scene.profile.address, mode) { Animatable(1f) }
    val photo = remember(scene.photo) { scene.photo?.asImageBitmap() }
    val isPhoto = mode == ViewMode.PHOTO && photo != null && scene.photoGeometry != null

    Canvas(
        modifier
            .fillMaxSize()
            .pointerInput(scene.profile.address, mode, isPhoto) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (resetAnim.isRunning) scope.launch { resetAnim.stop() }
                    if (!touched) { touched = true; cam = cam.copy(yaw = autoYaw[0]); onInteract() }
                    cam = if (isPhoto) cam.copy(panX = cam.panX + pan.x, panY = cam.panY + pan.y, zoom = (cam.zoom * zoom).coerceIn(1f, 4f))
                    else cam.copy(
                        yaw = (cam.yaw - pan.x * 0.25f).coerceIn(-80f, 80f),
                        pitch = (cam.pitch + pan.y * 0.12f).coerceIn(1f, 45f),
                        zoom = (cam.zoom * zoom).coerceIn(0.55f, 3.4f),
                    )
                }
            }
            .pointerInput(scene.profile.address, mode, isPhoto) {
                detectTapGestures(onDoubleTap = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val from = if (!touched) cam.copy(yaw = autoYaw[0]) else cam
                    val target = Camera(yaw = if (isPhoto) 0f else (18f * sin(time.floatValue * 0.21f)))
                    scope.launch {
                        resetAnim.snapTo(0f)
                        resetAnim.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) {
                            val k = value
                            cam = Camera(
                                yaw = from.yaw + (target.yaw - from.yaw) * k,
                                pitch = from.pitch + (target.pitch - from.pitch) * k,
                                zoom = from.zoom + (target.zoom - from.zoom) * k,
                                panX = from.panX + (target.panX - from.panX) * k,
                                panY = from.panY + (target.panY - from.panY) * k,
                            )
                        }
                        cam = Camera()
                        touched = false
                    }
                })
            }
            .drawWithContent { captureLayer.record { this@drawWithContent.drawContent() }; drawLayer(captureLayer) }
    ) {
        val t = time.floatValue
        if (isPhoto) {
            drawRect(Color(0xFF05070D))
            val b = photo
            val s = minOf(size.width / b.width, size.height / b.height) * cam.zoom
            val w = b.width * s; val h = b.height * s
            val left = (size.width - w) / 2 + cam.panX; val top = (size.height - h) / 2 + cam.panY - size.height * 0.04f
            translate(left, top) {
                drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset.Zero, IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
                    colorFilter = Ambient.matrix(ambience)?.let { ColorFilter.colorMatrix(it) })
                val g = scene.photoGeometry
                val pxPerFt = w * (g.houseRight - g.houseLeft) / scene.profile.frontWidthFt.toFloat()
                val rc = RC(Size(w, h), g, pxPerFt, ambience, t)
                windowGlow(rc)
                DecorRenderer.draw(this, rc, layers)
                vignette(rc)
            }
            Scene3D.drawWeather(this, ambience, t, holiday.sky)
        } else {
            val c = if (!touched) cam.copy(yaw = (18f * sin(t * 0.21f)).also { autoYaw[0] = it }) else cam
            Scene3D.drawSky(this, ambience, t)
            val pj = Projector(scene.house, c, size)
            val g = Scene3D.drawHouse(this, scene.house, pj, ambience, t, snow = holiday.ground == "SNOW")
            val rc = RC(size, g, pj.pxPerFt(), ambience, t)
            DecorRenderer.draw(this, rc, layers)
            // light spill on the snow in front of the house
            if (ambience != Ambience.DAY) {
                val base = pj.project(com.twinkletrim.app.render.V3(0f, 0f, scene.house.depthFt / 2 + 6f))
                drawOval(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0x33FFC46B), Color.Transparent), base, size.width * 0.45f),
                    Offset(base.x - size.width * 0.45f, base.y - size.width * 0.12f), Size(size.width * 0.9f, size.width * 0.24f),
                    blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
            }
            Scene3D.drawWeather(this, ambience, t, holiday.sky)
        }
    }
}
