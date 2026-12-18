package com.twinkletrim.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.twinkletrim.app.data.KeyCheck
import com.twinkletrim.app.data.KeySpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class KeyState { NONE, CHECKING, OK, SAVED, BAD }

/**
 * One-tap key setup. "Get key" opens the provider's key page in an in-app browser tab with the
 * steps listed here; on return the copied key is picked up from the clipboard, saved and tested
 * with a free call. Accounts and terms stay with the person — providers require that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(vm: MainViewModel, onDismiss: () -> Unit) {
    val s = vm.settings
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val values = remember { mutableStateMapOf<String, String>().apply { KeyCheck.specs.forEach { put(it.id, KeyCheck.get(s, it.id)) } } }
    val states = remember { mutableStateMapOf<String, KeyState>() }
    var open by remember { mutableStateOf(KeyCheck.specs.firstOrNull { s.byoKeys && KeyCheck.get(s, it.id).isBlank() }?.id) }
    var pending by remember { mutableStateOf<String?>(null) }
    var ai by remember { mutableStateOf(s.useAi) }

    fun verify(spec: KeySpec) {
        val v = values[spec.id].orEmpty()
        if (v.isBlank()) { states[spec.id] = KeyState.NONE; return }
        val check = spec.check ?: run { states[spec.id] = KeyState.SAVED; return }
        states[spec.id] = KeyState.CHECKING
        scope.launch {
            delay(500); if (values[spec.id] != v) return@launch // still typing
            val ok = runCatching { check(v) }.getOrDefault(false)
            if (values[spec.id] == v) states[spec.id] = if (ok) KeyState.OK else KeyState.BAD
            if (ok && open == spec.id) open = KeyCheck.specs.firstOrNull { values[it.id].isNullOrBlank() }?.id
        }
    }
    fun save(spec: KeySpec, v: String) { values[spec.id] = v.trim(); KeyCheck.set(s, spec.id, v.trim()); verify(spec) }
    fun clip(): String? = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
    fun fromClipboard(spec: KeySpec): Boolean {
        val key = clip()?.let { spec.pattern.find(it)?.value } ?: return false
        save(spec, key); return true
    }

    LaunchedEffect(Unit) { if (s.byoKeys) KeyCheck.specs.forEach(::verify) }

    // Back from the provider's page: take the key straight off the clipboard.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(life) {
        val id = pending ?: return@LaunchedEffect
        if (life != Lifecycle.State.RESUMED) return@LaunchedEffect
        val spec = KeyCheck.specs.first { it.id == id }
        repeat(6) { delay(250); if (fromClipboard(spec)) { pending = null; return@LaunchedEffect } } // clipboard opens once the window has focus
    }

    ModalBottomSheet({ s.useAi = ai; onDismiss() }, containerColor = Brand.Sheet, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 18.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Data sources", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text("✓ Built in, no key: OpenStreetMap, Overture building heights, KartaView street photos, US Census",
                color = TrimGreen.copy(alpha = 0.85f), fontSize = 12.sp)
            // Release builds take no keys: photo reading and property records run on the TwinkleTrim backend.
            if (s.byoKeys) KeyCheck.specs.forEach { spec ->
                KeyRow(spec, values[spec.id].orEmpty(), states[spec.id] ?: KeyState.NONE, open == spec.id, pending == spec.id,
                    onToggle = { open = if (open == spec.id) null else spec.id },
                    onGet = {
                        pending = spec.id; open = spec.id
                        val i = Intent(Intent.ACTION_VIEW, Uri.parse(spec.url)).apply {
                            // Custom-tab extras: Chrome opens it as an in-app tab, other browsers as a normal page.
                            putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
                            putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF14173F.toInt())
                        }
                        runCatching { ctx.startActivity(i) }.onFailure { pending = null }
                    },
                    onPaste = { if (!fromClipboard(spec)) clip()?.trim()?.takeIf { it.length >= 16 && ' ' !in it }?.let { save(spec, it) } },
                    onEdit = { save(spec, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI photo reading", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(ai, { ai = it; s.useAi = it }, colors = SwitchDefaults.colors(checkedTrackColor = Gold))
            }
            Text(if (s.byoKeys) "Gemini's free tier may use photos to improve Google's products. Keys stay on this phone."
                else "Street photos of a home are read by ${s.aiProvider} to place lights. TwinkleTrim doesn't store them.",
                color = Color.White.copy(alpha = 0.35f), fontSize = 11.sp)
            var stats by remember { mutableStateOf(s.usageStats) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Usage stats", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(stats, { stats = it; s.usageStats = it }, colors = SwitchDefaults.colors(checkedTrackColor = Gold))
            }
            Text("Anonymous app usage via Google Analytics. Never your address, location or photos.",
                color = Color.White.copy(alpha = 0.35f), fontSize = 11.sp)
            var credits by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (com.twinkletrim.app.BuildConfig.PRIVACY_POLICY_URL.isNotBlank())
                    Text("Privacy", color = Gold, fontSize = 13.sp, modifier = Modifier.clickable {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(com.twinkletrim.app.BuildConfig.PRIVACY_POLICY_URL))) }
                    }.padding(vertical = 6.dp))
                Text("Licences & credits", color = Gold, fontSize = 13.sp, modifier = Modifier.clickable { credits = true }.padding(vertical = 6.dp))
            }
            if (credits) CreditsSheet { credits = false }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun KeyRow(spec: KeySpec, value: String, state: KeyState, expanded: Boolean, waiting: Boolean,
                   onToggle: () -> Unit, onGet: () -> Unit, onPaste: () -> Unit, onEdit: (String) -> Unit) {
    val dot = when (state) { KeyState.OK -> TrimGreen; KeyState.SAVED -> Gold; KeyState.CHECKING -> Color.White.copy(alpha = 0.5f); KeyState.BAD -> Color(0xFFFF5A5A); KeyState.NONE -> Color.White.copy(alpha = 0.18f) }
    val status = when (state) { KeyState.OK -> "Working"; KeyState.SAVED -> "Saved"; KeyState.CHECKING -> "Checking…"; KeyState.BAD -> "Key not accepted"; KeyState.NONE -> spec.cost }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(spec.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(status, color = if (state == KeyState.BAD) Color(0xFFFF8A8A) else Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
            }
            if (state == KeyState.NONE || state == KeyState.BAD) Pill(if (waiting) "Waiting…" else "Get key", Gold, onGet)
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(spec.unlocks, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                spec.steps.forEachIndexed { i, t -> Text("${i + 1}. $t", color = Color.White, fontSize = 12.sp) }
                Text(if (spec.check != null) "Copy the key and come back — it's filled in and tested automatically." else "Copy the key and come back — it's filled in automatically.",
                    color = TrimGreen.copy(alpha = 0.8f), fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value, onEdit, singleLine = true, placeholder = { Text("Key", fontSize = 13.sp) },
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Gold, focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Gold),
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Pill("Paste", Color.White.copy(alpha = 0.8f), onPaste)
                }
                if (state != KeyState.NONE && state != KeyState.BAD) Pill("Open ${Uri.parse(spec.url).host}", Color.White.copy(alpha = 0.6f), onGet)
            }
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, onClick: () -> Unit) =
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
