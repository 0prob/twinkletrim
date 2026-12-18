package com.twinkletrim.app.ui

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.twinkletrim.app.data.BomLine
import com.twinkletrim.app.data.Affiliate
import com.twinkletrim.app.data.Attribution
import com.twinkletrim.app.data.Metrics

private val SheetBg = Brand.Sheet

/** Shopping list + measurements, one sheet. Tap any line to shop it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanSheet(vm: MainViewModel, onDismiss: () -> Unit) {
    val est = vm.estimate
    val p = vm.scene.profile
    val m = vm.scene.measured
    val ctx = LocalContext.current
    var shoppingItem by remember { mutableStateOf<BomLine?>(null) }
    var swapping by remember { mutableStateOf<Int?>(null) }
    var guideOpen by remember { mutableStateOf(false) }
    val power = com.twinkletrim.app.domain.PowerPlan.of(est, vm.holiday)
    swapping?.let { i ->
        val cur = vm.effectiveLook.layers.getOrNull(i)?.itemId
        AlertDialog(
            onDismissRequest = { swapping = null },
            containerColor = SheetBg,
            title = { Text("Swap", color = Color.White) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vm.alternatives(i)) { alt ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (alt.id == cur) Gold.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f))
                            .clickable { vm.swapLayer(i, alt.id); swapping = null }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(categoryIcon(alt.category), fontSize = 16.sp); Spacer(Modifier.width(10.dp))
                            Text(alt.name, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("$" + "%,.0f".format(alt.priceUsd), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { Text("Original", color = Gold, modifier = Modifier.clickable { vm.swapLayer(i, null); swapping = null }.padding(12.dp)) },
        )
    }
    LaunchedEffect(vm.look.look.id) { if (!vm.isDemo) Metrics.planOpened(vm.look.look.id, est.total, est.lines.size) }
    shoppingItem?.let { line ->
        AlertDialog(
            onDismissRequest = { shoppingItem = null },
            containerColor = SheetBg,
            title = { Text("Compare stores", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(line.item.name, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    val sources = remember(line) {
                        Affiliate.rank(line.item.buySources, Metrics.retailerPicks(line.item.buySources.map { it.retailer }))
                    }
                    Affiliate.disclosure(sources)?.let { Text(it, color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp) }
                    sources.forEach { source ->
                        Text(source.retailer + (source.note.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                            color = Gold, fontSize = 13.sp, modifier = Modifier.clickable {
                                shoppingItem = null
                                val aff = Affiliate.isAffiliate(source)
                                Metrics.retailerClick(line.item.id, line.item.name, line.item.category, source.retailer, line.cost, aff)
                                val url = Affiliate.link(source, Attribution.current(ctx).subId)
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            })
                    }
                    Text("The catalogue amount is a planning estimate. Store search results vary by pack, color, stock, shipping, and destination; compare like-for-like listings before buying.",
                        color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
                }
            },
            confirmButton = { Text("Close", color = Gold, modifier = Modifier.clickable { shoppingItem = null }.padding(12.dp)) },
        )
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = SheetBg) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(vm.look.look.name + if (vm.swaps.isNotEmpty()) " · mixed" else "", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                        Text(vm.look.look.description, color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("$" + "%,.0f".format(est.total), color = Gold, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("📐", "${p.frontWidthFt.toInt()}×${p.depthFt.toInt()} ft")
                    Stat("💡", "${est.rooflineFt.toInt()} ft")
                    Stat("🪟", "${m.windowPerimeters.size}")
                    Stat("⚡", "${est.watts.toInt()} W")
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp)) {
                    Text("⚡  ${"%,.0f".format(power.watts)} W  ·  ${"%.1f".format(power.amps)} A  ·  ${power.circuits} circuit${if (power.circuits == 1) "" else "s"}  ·  ${power.zones} plug-in zone${if (power.zones == 1) "" else "s"}",
                        color = Color.White, fontSize = 13.sp)
                    Text("About $" + "%,.0f".format(power.cost) + " of electricity for the season (${power.hoursPerNight} h × ${power.nights} nights at $" + "%.2f".format(power.ratePerKwh) + "/kWh)" +
                        if (power.hasTimer) "" else ". Add a timer so it never runs all night.", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                }
            }
            // Mix my own look: swap any layer for another item that hangs the same way.
            val mixable = vm.look.look.layers.withIndex().filter { (i, ly) -> ly.surface != "NONE" && vm.repo.item(ly.itemId)?.category != "ACCESSORY" && vm.alternatives(i).size > 1 }
            if (mixable.isNotEmpty()) item {
                Text("Mix it", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, letterSpacing = 1.sp)
                Spacer(Modifier.height(6.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    mixable.forEach { (i, _) ->
                        val item = vm.repo.item(vm.effectiveLook.layers[i].itemId) ?: return@forEach
                        val swapped = i in vm.swaps
                        Text(categoryIcon(item.category) + " " + item.name.substringBefore(" (").substringBefore(" –"), color = if (swapped) Gold else Color.White, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = if (swapped) 0.12f else 0.06f))
                                .clickable { swapping = i }.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }
            items(est.lines) { l -> BomRow(l) { shoppingItem = l } }
            item {
                Row(Modifier.fillMaxWidth().clickable { guideOpen = !guideOpen }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🪜  Install guide for this house", color = Gold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(if (guideOpen) "–" else "+", color = Gold, fontSize = 18.sp)
                }
            }
            if (guideOpen) items(com.twinkletrim.app.domain.InstallGuide.steps(est, power).withIndex().toList()) { (n, st) ->
                Row {
                    Text("${n + 1}", color = Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                    Column {
                        Text(st.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(st.detail, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    }
                }
            }
            // Street View stills can't be shown without Google's logo, and never beside non-Google imagery.
            val streetView = p.sources.any { it.startsWith("Google Street View") }
            vm.scene.photo?.takeIf { !streetView }?.let { ph ->
                item {
                    val img = remember(ph) { ph.asImageBitmap() }
                    Image(img, null, Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop)
                }
            }
            vm.scene.satellite?.let { sat ->
                item {
                    val google = sat.source.startsWith("Google")
                    // Google tiles are square with the logo in a corner: keep the whole tile so the logo survives.
                    Box(Modifier.fillMaxWidth().aspectRatio(if (google) 1f else 1.6f).clip(RoundedCornerShape(18.dp))) {
                        val img = remember(sat) { sat.bitmap.asImageBitmap() }
                        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        if (p.footprint.size >= 3) Canvas(Modifier.fillMaxSize()) {
                            // ContentScale.Crop mapping
                            val s = maxOf(size.width / img.width, size.height / img.height)
                            val ox = (size.width - img.width * s) / 2; val oy = (size.height - img.height * s) / 2
                            val pts = p.footprint.map { ll -> val (x, y) = sat.project(ll); Offset(ox + x * s, oy + y * s) }
                            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                            drawPath(path, Gold.copy(alpha = 0.18f)); drawPath(path, Gold, style = Stroke(2.dp.toPx()))
                        }
                        // tap to correct the story count (no free data source knows it; the user does)
                        val canSet = !vm.isDemo && p.kind == com.twinkletrim.app.data.BuildingKind.HOUSE
                        Text(p.architecture.label + " · " + p.stories + (if (p.stories == 1) " story" else " stories") + (p.yearBuilt?.let { " · $it" } ?: "") + (if (canSet) "  ⇅" else ""),
                            color = Color.White, fontSize = 12.sp, modifier = Modifier.align(if (google) Alignment.TopStart else Alignment.BottomStart).padding(10.dp)
                                .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f))
                                .then(if (canSet) Modifier.clickable { vm.cycleStories() } else Modifier)
                                .padding(horizontal = 12.dp, vertical = 7.dp))
                        val credit = listOfNotNull(
                            if (google) null else "Powered by Esri · Source: Esri, Vantor, Earthstar Geographics, GIS User Community",
                            "Outline © OpenStreetMap contributors, Overture Maps Foundation".takeIf { p.footprint.size >= 3 },
                        ).joinToString("\n")
                        if (credit.isNotEmpty()) Text(credit, color = Color.White.copy(alpha = 0.7f), fontSize = 8.sp, lineHeight = 10.sp,
                            modifier = Modifier.align(if (google) Alignment.TopEnd else Alignment.BottomEnd).padding(6.dp)
                                .background(Color.Black.copy(alpha = 0.4f)).padding(horizontal = 4.dp, vertical = 2.dp))
                    }
                }
            }
            if (p.sources.any { it.endsWith("AI façade reading") }) item {
                Text("Windows, doors and colors come from an AI reading of a photo and can be wrong.", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
            }
            if (p.sources.isNotEmpty()) item {
                Text(p.sources.joinToString("  ·  "), color = Color.White.copy(alpha = 0.35f), fontSize = 10.sp)
            }
            listOfNotNull(
                p.facadeMaterial?.let { "Facade: $it" },
                p.roofMaterial?.let { "Roof: $it" },
            ).takeIf { it.isNotEmpty() }?.let { details -> item {
                Text(details.joinToString("  ·  "), color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
            } }
            item {
                Text("Planning estimates only. Tap a line to compare Amazon delivery, major retailers, and Google Shopping. Bulk C9 note: Commercial Grade Christmas Lights lists 1,000 ft wire ($275), 500 bulbs (from $319), and 500 clips ($199): about $1.31/ft at 12-inch spacing before plugs, tax, shipping, and waste. Grants Outdoor lists 1,000 ft wire ($309) plus a 500-bulb case ($399): $1.11/ft before clips and plugs. The commercial source is about $0.20/ft less for wire and bulbs; adding its clip price brings it to about $0.46/ft above the old $0.85 estimate. Check spacing and package contents.",
                    color = Color.White.copy(alpha = 0.42f), fontSize = 10.sp)
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Stat(icon: String, value: String) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.07f))
        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(icon, fontSize = 13.sp); Spacer(Modifier.width(5.dp)); Text(value, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
private fun BomRow(l: BomLine, onShop: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f))
        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(14.dp)).clickable(onClick = onShop).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
            Text(categoryIcon(l.item.category), fontSize = 17.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(l.item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("×${l.quantity}" + (l.lengthFt?.let { "  ·  ${it.toInt()} ft" } ?: "") + "  ·  " + l.item.whyBuy, color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text("$" + "%,.0f".format(l.cost), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(6.dp))
        Text("›", color = Color.White.copy(alpha = 0.35f), fontSize = 16.sp)
    }
}

private fun categoryIcon(c: String) = when (c) {
    "ROOFLINE" -> "💡"; "ICICLE" -> "🧊"; "SHRUB" -> "🌲"; "ACCENT" -> "✨"; "WINDOW" -> "🕯"; "WREATH" -> "🎄"
    "GARLAND" -> "🌿"; "BOW" -> "🎀"; "MOTIF" -> "⭐"; "DOOR" -> "🎁"; "SMART" -> "🌈"; "PUMPKIN" -> "🎃"; "BUNTING" -> "🇺🇸"; else -> "🔌"
}

/** "Wrong house?" — scrollable satellite map of the block; tap the right building. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HousePicker(vm: MainViewModel, onDismiss: () -> Unit) {
    val p = vm.scene.profile
    val start = p.footprint.takeIf { it.size >= 3 }?.let { com.twinkletrim.app.data.Geo.centroid(it) } ?: p.location ?: return
    LaunchedEffect(Unit) { vm.openPicker() }
    val state = remember { SatMapState(start, 19.2) }
    ModalBottomSheet(onDismiss, containerColor = SheetBg, sheetGesturesEnabled = false,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                GlyphIcon(Glyph.PIN, tint = Gold, size = 18.dp); Spacer(Modifier.width(8.dp))
                Text("Tap your home", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                GlassButton(Glyph.CLOSE, onDismiss, size = 36.dp)
            }
            val shapes = remember(vm.mapBuildings, vm.scene) {
                vm.mapBuildings.map { MapShape(it.outline) } + listOfNotNull(p.footprint.takeIf { it.size >= 3 }?.let { MapShape(it, selected = true) })
            }
            SatMap(state, shapes, Modifier.fillMaxWidth().aspectRatio(0.86f).clip(RoundedCornerShape(18.dp)),
                onIdle = { c, z -> vm.loadMapBuildings(c, z) }) { ll, hit ->
                val b = hit?.let { h -> vm.mapBuildings.firstOrNull { it.outline === h.outline } }
                when {
                    b != null -> vm.pickHouse(b)
                    hit?.selected == true -> Unit
                    else -> vm.pickPoint(ll) // no outline here: use the spot itself
                }
                onDismiss()
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
