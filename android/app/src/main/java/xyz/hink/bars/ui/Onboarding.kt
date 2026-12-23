package xyz.hink.bars.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.hink.bars.Access
import xyz.hink.bars.BarsApp
import xyz.hink.bars.BarsState
import xyz.hink.bars.Phase
import xyz.hink.bars.R
import xyz.hink.bars.Setup

private enum class Step { Welcome, Microphone, Model, Accessibility, Battery, Try }

/**
 * First-run setup: what Bars is, then each thing it needs, one screen at a
 * time, each checked when the user comes back from system settings, and a
 * first dictation to finish.
 */
@Composable
fun Onboarding(onDone: () -> Unit) {
    val state by BarsApp.app.state.collectAsStateWithLifecycle()
    val access by Setup.access.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableStateOf(Step.Welcome) }
    val next = { step = Step.entries.getOrElse(step.ordinal + 1) { step } }
    // Starts at the first thing still to do, so coming back (after Android
    // stopped Bars while the user was in system settings, say) skips the rest.
    val start = {
        val speech = state.speechModelId
        step = when {
            !access.mic -> Step.Microphone
            state.model(speech)?.installed != true && state.downloads[speech] == null -> Step.Model
            !access.service -> Step.Accessibility
            !access.battery -> Step.Battery
            else -> Step.Try
        }
    }
    BackHandler(enabled = step.ordinal > 0) { step = Step.entries[step.ordinal - 1] }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
            if (step != Step.Welcome) {
                Spacer(Modifier.height(16.dp))
                StepDots(current = step.ordinal - 1, count = Step.entries.size - 1)
            }
            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "step",
            ) { s ->
                when (s) {
                    Step.Welcome -> Welcome(start)
                    Step.Microphone -> Microphone(access, next)
                    Step.Model -> ModelStep(state, next)
                    Step.Accessibility -> AccessibilityStep(access, next)
                    Step.Battery -> BatteryStep(access, next)
                    Step.Try -> TryStep(state, access, onDone, back = { step = Step.Accessibility })
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            Box(
                Modifier
                    .height(4.dp)
                    .width(if (i == current) 28.dp else 12.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (i <= current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

@Composable
private fun StepPage(
    title: String,
    primary: String?,
    onPrimary: () -> Unit = {},
    secondary: String? = null,
    onSecondary: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 28.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            if (primary != null) {
                Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text(primary, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (secondary != null) {
                TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth()) { Text(secondary) }
            }
        }
    }
}

@Composable
private fun Welcome(next: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(48.dp))
            Image(painterResource(R.mipmap.ic_launcher), contentDescription = null, modifier = Modifier.size(104.dp))
            Spacer(Modifier.height(28.dp))
            Text("Spit some bars!", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            Body(
                "Talk instead of typing, in any app. Hold the bubble above your keyboard, speak, and let go: your words appear where your cursor is.",
                Modifier.padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(24.dp))
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Success))
                    Spacer(Modifier.width(10.dp))
                    Text("Bars listens on your phone. Nothing you say leaves it.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(48.dp))
        }
        Button(onClick = next, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Set up Bars", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "Takes a couple of minutes",
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Microphone(access: Access, next: () -> Unit) {
    val ctx = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asked = true
        Setup.refresh(ctx)
        if (granted) next()
    }
    // Asked, refused, and Android won't show its question again.
    val blocked = asked && !access.mic &&
        ctx.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
    StepPage(
        title = "Let Bars hear you",
        primary = when {
            access.mic -> "Continue"
            blocked -> "Open App info"
            else -> "Allow microphone"
        },
        onPrimary = {
            when {
                access.mic -> next()
                blocked -> Setup.openAppInfo(ctx)
                else -> launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
    ) {
        Body("Bars uses the microphone only while you hold or tap its bubble. Android shows a green dot while it listens.")
        Body("What you say is turned into text right here on your phone. Recordings are never saved or sent anywhere.")
        if (access.mic) Done("Microphone allowed")
        if (blocked) {
            Hint(
                "Android won't ask again",
                "In App info, open Permissions, then Microphone, and choose Allow only while using the app.",
            )
        }
    }
}

@Composable
private fun ModelStep(state: BarsState, next: () -> Unit) {
    val ctx = LocalContext.current
    val id = state.speechModelId
    val model = state.model(id)
    val progress = state.downloads[id]
    val error = state.downloadErrors[id]
    val installed = model?.installed == true
    val metered = remember { Setup.metered(ctx) }
    StepPage(
        title = "Get the speech model",
        primary = when {
            installed || progress != null -> "Continue"
            error != null -> "Try again"
            else -> "Download (${mb(model?.size)})"
        },
        onPrimary = { if (installed || progress != null) next() else BarsApp.app.send("download", id) },
    ) {
        Body("Bars turns speech into text with a model that runs on your phone, so it works offline and nothing leaves it. It's a one-time download.")
        if (model != null) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(model.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (model.tagline.isNotEmpty()) Text(model.tagline, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${model.languages} · ${mb(model.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        when {
            installed -> Done("Downloaded")
            progress != null -> {
                if (progress.total > 0) {
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${mb(progress.done)} of ${mb(progress.total)}", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Body("You can carry on: it keeps downloading while you finish setting up.")
            }
            error != null -> StatusLine("The download stopped: $error", MaterialTheme.colorScheme.error)
            metered -> Hint(null, "You're on mobile data. Wi-Fi is better for a download this size.")
        }
    }
}

@Composable
private fun AccessibilityStep(access: Access, next: () -> Unit) {
    val ctx = LocalContext.current
    val sideloaded = remember { Setup.sideloaded(ctx) }
    StepPage(
        title = "Turn on the bubble",
        primary = if (access.service) "Continue" else "Open Accessibility settings",
        onPrimary = { if (access.service) next() else Setup.openAccessibility(ctx) },
    ) {
        Body("Bars works through Android's Accessibility settings. That lets it:")
        Bullet("show its bubble above your keyboard, in any app")
        Bullet("put your words where your cursor is")
        Bullet("read the text around the cursor, so your words fit in with the right spaces and capitals")
        Body("Android warns that this lets Bars see your screen. Bars only looks at the text box you're dictating into, and never saves or sends what's on your screen.")
        if (access.service) {
            Done("Bars is on")
        } else if (access.stuck) {
            Gap(2)
            Hint(
                "Bars is on, but not running",
                "Android sometimes loses track of Bars after an update. In Accessibility settings, turn Bars off, then on again.",
            )
        } else {
            Gap(2)
            Numbered(1, "Tap Open Accessibility settings.")
            Numbered(2, if (Setup.samsung) "Tap Installed apps, then Bars." else "Find Bars (under Downloaded apps or Installed apps) and tap it.")
            Numbered(3, "Turn it on, allow it, and come back here.")
            if (sideloaded) {
                Gap(2)
                Hint(
                    "Says \u201cRestricted setting\u201d?",
                    "Android is careful with apps installed from outside an app store. Open App info, tap \u22ee at the top, choose Allow restricted settings, then try again.",
                ) {
                    TextButton(onClick = { Setup.openAppInfo(ctx) }) { Text("Open App info") }
                }
            }
        }
    }
}

@Composable
private fun BatteryStep(access: Access, next: () -> Unit) {
    val ctx = LocalContext.current
    StepPage(
        title = "Keep Bars ready",
        primary = if (access.battery) "Continue" else "Allow",
        onPrimary = { if (access.battery) next() else Setup.askBattery(ctx) },
        secondary = if (access.battery) null else "Not now",
        onSecondary = next,
    ) {
        Body("To save battery, Android stops apps it thinks you're not using. If it stops Bars, the bubble goes away until you open Bars again.")
        Body("Bars only works while you dictate, so leaving it running costs next to no battery.")
        if (access.battery) Done("Bars can keep running")
        if (Setup.samsung) {
            Hint(
                "On Samsung phones",
                "Also add Bars to Never auto sleeping apps: Settings, Battery, Background usage limits.",
            )
        }
    }
}

@Composable
private fun TryStep(state: BarsState, access: Access, onDone: () -> Unit, back: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val start = rememberSaveable { state.transcripts }
    val worked = state.transcripts > start
    StepPage(title = if (worked) "You're all set" else "Try it", primary = "Finish", onPrimary = onDone) {
        if (worked) {
            Body("Bars works in any app with a text box. Models, settings and your recent dictations are in this app.")
        } else {
            Body("Tap the box below. The Bars bubble appears above your keyboard.")
            Bullet("Hold the bubble and talk. Let go to put your words in.")
            Bullet("Or tap it, talk hands-free, and tap it again when you're done. The cross cancels.")
            Bullet("Drag the bubble to move it.")
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            placeholder = { Text("Tap here, then hold the bubble") },
        )
        TryStatus(state, access, back)
    }
}

@Composable
private fun TryStatus(state: BarsState, access: Access, back: () -> Unit) {
    val id = state.speechModelId
    val progress = state.downloads[id]
    when {
        !access.service -> {
            StatusLine("The bubble needs Bars turned on in Accessibility.", Warning)
            TextButton(onClick = back) { Text("Turn it on") }
        }
        !access.mic -> StatusLine("Bars needs the microphone.", Warning)
        progress != null -> {
            StatusLine("The speech model is downloading. Try it once it's done.", Warning)
            LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
        }
        state.engine == "missing" -> {
            StatusLine("The speech model isn't downloaded.", Warning)
            TextButton(onClick = { BarsApp.app.send("download", id) }) { Text("Download it") }
        }
        state.engine == "loading" -> StatusLine("Getting the speech model ready\u2026", Warning)
        state.engine == "failed" -> StatusLine("The speech model didn't load: ${state.engineError}", MaterialTheme.colorScheme.error)
        state.phase == Phase.Recording -> StatusLine("Listening\u2026", RecordingRed)
        state.phase == Phase.Transcribing -> StatusLine("Writing\u2026", Accent)
    }
}
