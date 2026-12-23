package xyz.hink.bars.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.json.JSONObject
import xyz.hink.bars.Access
import xyz.hink.bars.BarsApp
import xyz.hink.bars.BarsState
import xyz.hink.bars.BubblePrefs
import xyz.hink.bars.BuildConfig
import xyz.hink.bars.Entry
import xyz.hink.bars.Model
import xyz.hink.bars.R
import xyz.hink.bars.Setup
import xyz.hink.bars.section
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** After setup: what needs attention, then models, settings and history. */
@Composable
fun Home() {
    val state by BarsApp.app.state.collectAsStateWithLifecycle()
    val access by Setup.access.collectAsStateWithLifecycle()
    val cfg = state.cfg
    val speech = state.models.filter { !it.polish }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        ) {
            item { Header(state, access) }
            item { Attention(state, access) }
            item { HowTo() }
            item { SectionTitle("Speech model") }
            items(speech, key = { it.id }) { m -> SpeechModelRow(state, m) }
            item { SectionTitle("Polish") }
            item { PolishCard(state, cfg) }
            item { SectionTitle("Options") }
            item { Options(cfg) }
            item { SectionTitle("Bubble") }
            item { BubbleSettings() }
            item { HistoryTitle(state) }
            if (state.history.isEmpty()) {
                item { Body("Your dictations show up here. They stay on this phone.") }
            }
            items(state.history.take(50), key = { it.id }) { e -> HistoryRow(e) }
            item { Footer() }
        }
    }
}

@Composable
private fun Header(state: BarsState, access: Access) {
    val ready = access.service && access.mic && state.engine != "missing" && state.engine != "failed"
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.mipmap.ic_launcher), contentDescription = null, modifier = Modifier.size(48.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text("Bars", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (ready) {
                StatusLine("Ready in every app", Success)
            } else {
                StatusLine("Needs your attention", Warning)
            }
        }
    }
}

@Composable
private fun Card(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun Attention(state: BarsState, access: Access) {
    val ctx = LocalContext.current
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Setup.refresh(ctx) }
    val id = state.speechModelId
    val model = state.model(id)
    val progress = state.downloads[id]
    Column(Modifier.padding(top = 8.dp)) {
        if (!access.service) {
            Card {
                Text(if (access.stuck) "The bubble stopped" else "The bubble is off", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Body(
                    if (access.stuck) {
                        "Android lost track of Bars, which can happen after an update. In Accessibility settings, turn Bars off, then on again."
                    } else {
                        "Turn on Bars in Accessibility settings to dictate in your apps."
                    },
                )
                if (!access.stuck && Setup.sideloaded(ctx)) {
                    Text(
                        "If Android says \u201cRestricted setting\u201d: App info, \u22ee, Allow restricted settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    Button(onClick = { Setup.openAccessibility(ctx) }) { Text(if (access.stuck) "Open settings" else "Turn on") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { Setup.openAppInfo(ctx) }) { Text("App info") }
                }
            }
        }
        if (!access.mic) {
            Card {
                Text("Bars can't hear you", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Body("Allow the microphone, so Bars can turn what you say into text.")
                Button(onClick = { mic.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow microphone") }
            }
        }
        if (progress != null) {
            Card {
                Text("Downloading ${model?.name ?: "the speech model"}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                Text("${mb(progress.done)} of ${mb(progress.total)}", style = MaterialTheme.typography.bodySmall)
            }
        } else if (model != null && !model.installed) {
            Card {
                Text("The speech model isn't downloaded", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                state.downloadErrors[id]?.let { StatusLine("The download stopped: $it", MaterialTheme.colorScheme.error) }
                Body("Bars needs ${model.name} (${mb(model.size)}) to turn speech into text.")
                Button(onClick = { BarsApp.app.send("download", id) }) { Text("Download") }
            }
        }
        if (state.engine == "failed") {
            Card {
                Text("The speech model didn't load", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Body(state.engineError ?: "Unknown error")
            }
        }
    }
}

@Composable
private fun HowTo() {
    Card {
        Text("Dictate anywhere", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Bullet("Hold the bubble above your keyboard and talk. Let go to put your words in.")
        Bullet("Tap it to talk hands-free, and tap again when you're done.")
        Bullet("Say \u201cnew line\u201d or \u201cnew paragraph\u201d to break lines.")
    }
}

@Composable
private fun SpeechModelRow(state: BarsState, m: Model) {
    val selected = state.speechModelId == m.id
    val progress = state.downloads[m.id]
    val select = { BarsApp.app.updateConfig { it.section("model").put("id", m.id) } }
    Card(onClick = if (m.installed && !selected) select else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = if (m.installed) select else null, enabled = m.installed)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (m.tagline.isNotEmpty()) Text(m.tagline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${m.languages} \u00b7 ${mb(m.size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                progress != null -> TextButton(onClick = { BarsApp.app.send("cancelDownload", m.id) }) { Text("Stop") }
                !m.installed -> TextButton(onClick = { BarsApp.app.send("download", m.id) }) { Text("Download") }
                !selected -> TextButton(onClick = { BarsApp.app.send("deleteModel", m.id); BarsApp.app.refreshModels() }) { Text("Delete") }
            }
        }
        if (progress != null) LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PolishCard(state: BarsState, cfg: JSONObject) {
    val on = cfg.optJSONObject("text")?.optBoolean("polish") == true
    val model = state.model(state.polishModelId)
    val progress = model?.let { state.downloads[it.id] }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Polish English dictations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Switch(checked = on, onCheckedChange = { v -> BarsApp.app.updateConfig { it.section("text").put("polish", v) } })
        }
        Body("A second small model tidies what you said: filler words, repeats and false starts go, and spoken corrections are applied (\u201cto John, no wait, to Maria\u201d). It adds about a second to each dictation on a phone.")
        if (on && model != null) {
            when {
                state.polish == "unsupported" -> StatusLine("This phone's processor can't run it", MaterialTheme.colorScheme.error)
                progress != null -> {
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading ${model.name}: ${mb(progress.done)} of ${mb(progress.total)}", style = MaterialTheme.typography.bodySmall)
                }
                !model.installed -> {
                    Text("Needs ${model.name} (${mb(model.size)}).", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { BarsApp.app.send("download", model.id) }) { Text("Download") }
                }
                state.polish == "failed" -> StatusLine("Polish didn't load", MaterialTheme.colorScheme.error)
                else -> Done("${model.name} is ready")
            }
        }
    }
}

@Composable
private fun Options(cfg: JSONObject) {
    Card {
        Toggle("Sounds", "A sound when dictation starts and stops", cfg, "audio", "sounds")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Toggle("Smart spacing", "Fit dictations into the text around the cursor", cfg, "insertion", "smart_spacing")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Toggle("Remove filler words", "Drop \u201cum\u201d and \u201cuh\u201d from English dictations", cfg, "text", "remove_fillers")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Toggle("Learn from corrections", "Fix a word Bars got wrong, and it remembers", cfg, "text", "learn")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Toggle("Keep history", "Your recent dictations, on this phone only", cfg, "ui", "save_history")
    }
}

@Composable
private fun Toggle(title: String, detail: String, cfg: JSONObject, section: String, key: String) {
    val on = cfg.optJSONObject(section)?.optBoolean(key) == true
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = { v -> BarsApp.app.updateConfig { it.section(section).put(key, v) } })
    }
}

@Composable
private fun BubbleSettings() {
    val ctx = LocalContext.current
    val prefs = remember { BubblePrefs.get(ctx) }
    var size by remember { mutableIntStateOf(prefs.getInt(BubblePrefs.SIZE, BubblePrefs.DEFAULT_SIZE)) }
    Card {
        Text("Size", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BubblePrefs.sizeNames.forEachIndexed { i, name ->
                FilterChip(
                    selected = size == i,
                    onClick = {
                        size = i
                        prefs.edit().putInt(BubblePrefs.SIZE, i).apply()
                    },
                    label = { Text(name) },
                )
            }
        }
        Text(
            "Drag the bubble to move it. It stays above the keyboard, on the side you leave it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { prefs.edit().remove(BubblePrefs.RIGHT).remove(BubblePrefs.LIFT).apply() }) { Text("Put it back") }
    }
}

@Composable
private fun HistoryTitle(state: BarsState) {
    var confirm by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SectionTitle("History")
        }
        if (state.history.isNotEmpty()) {
            TextButton(onClick = { confirm = true }, modifier = Modifier.padding(top = 18.dp)) { Text("Clear") }
        }
    }
    state.stats?.takeIf { it.dictations > 0 }?.let { s ->
        Text(
            "${s.dictations} dictations \u00b7 ${s.words} words \u00b7 ${s.wpm.toInt()} words a minute",
            Modifier.padding(bottom = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Clear history?") },
            text = { Text("Your recent dictations are deleted from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    BarsApp.app.send("clearHistory")
                    confirm = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

@Composable
private fun HistoryRow(e: Entry) {
    val ctx = LocalContext.current
    val time = remember(e.at) {
        try {
            OffsetDateTime.parse(e.at).format(timeFormat)
        } catch (_: Exception) {
            ""
        }
    }
    Card(onClick = {
        if (BarsApp.app.copyText(e.text)) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
    }) {
        Text(e.text, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Text("$time \u00b7 tap to copy", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Footer() {
    Text(
        "Bars ${BuildConfig.VERSION_NAME} \u00b7 Speech is turned into text on this phone.",
        Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
