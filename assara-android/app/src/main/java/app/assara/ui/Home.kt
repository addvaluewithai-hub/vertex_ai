package app.assara.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.assara.R
import app.assara.app
import app.assara.core.Skip
import app.assara.data.Fail
import app.assara.data.Item
import app.assara.data.KeptTotals
import app.assara.data.Settings
import app.assara.data.State
import app.assara.data.Totals
import app.assara.work.Access
import app.assara.work.Hold
import app.assara.work.Live
import app.assara.work.SqueezeService
import java.io.File

private val Nothing = Totals(0, 0, 0)

@Composable
fun Home(visit: Int, onKept: () -> Unit = {}, onSettings: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.prefs.settings.collectAsStateWithLifecycle()
    val live by app.engine.live.collectAsStateWithLifecycle()
    val done by remember { app.items.done() }.collectAsStateWithLifecycle(Nothing)
    val old by remember { app.items.oldWaiting() }.collectAsStateWithLifecycle(null)
    val recent by remember { app.items.recent() }.collectAsStateWithLifecycle(emptyList())
    val kept by remember { app.items.keptTotals() }.collectAsStateWithLifecycle(KeptTotals(0, 0))
    val battery = remember(visit) { Access.battery(context) }
    val awake = remember(visit) { Access.staysAwakeUnopened(context) }

    fun change(edit: (Settings) -> Settings) {
        app.prefs.update(edit)
        SqueezeService.start(context)
    }

    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize().background(hues.page), contentPadding = PaddingValues(bottom = bottom + 24.dp)) {
        item { Hero(done, live, settings, old, onSettings) }
        if (!battery) item {
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Heading(R.string.battery_title)
                Quiet(stringResource(R.string.battery_text))
                Spacer(Modifier.height(12.dp))
                SoftButton(stringResource(R.string.allow), { Phone.askForBattery(context) })
            }
        } else if (!awake) item {
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Heading(R.string.unused_title)
                Quiet(stringResource(R.string.unused_text))
                Spacer(Modifier.height(12.dp))
                SoftButton(stringResource(R.string.unused_open), { Phone.openUnusedSwitch(context) })
            }
        }
        item {
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), padding = 0.dp) {
                SwitchRow(
                    stringResource(R.string.new_title), stringResource(R.string.new_text),
                    settings.squeezeNew, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                ) { on -> change { it.copy(squeezeNew = on) } }
            }
        }
        old?.let { totals ->
            item { OldLibrary(totals, settings.squeezeOld, settings.keepDays) { on -> change { it.copy(squeezeOld = on) } } }
            if (totals.files == 0 && done.files > 0 && !settings.photosOpened) item {
                Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                    Heading(R.string.photos_title)
                    Quiet(stringResource(R.string.photos_text))
                    Spacer(Modifier.height(12.dp))
                    SoftButton(stringResource(R.string.photos_open), {
                        change { it.copy(hideUntilDone = true, photosOpened = true) }
                        Phone.openGooglePhotos(context)
                    })
                }
            }
        }
        if (kept.files > 0) item {
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                Heading(R.string.kept_title)
                Quiet(pluralStringResource(R.plurals.kept_text, kept.files, number(kept.files), context.size(kept.bytes)))
                Spacer(Modifier.height(12.dp))
                SoftButton(stringResource(R.string.kept_open), onKept)
            }
        }
        item { Heading(R.string.recent_title, Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 6.dp)) }
        if (recent.isEmpty()) item {
            Quiet(stringResource(R.string.recent_none), Modifier.padding(horizontal = 24.dp))
        }
        items(recent, key = { it.path }) { RecentRow(it) }
    }
}

@Composable
internal fun Hero(done: Totals, live: Live, settings: Settings, old: Totals?, onSettings: () -> Unit) {
    val context = LocalContext.current
    val saved = done.before - done.after
    val active = live.shown
    val hold = live.hold
    val on = settings.squeezeNew || settings.squeezeOld
    val mood = when {
        active != null -> Mood.SQUEEZING
        hold == Hold.PERMISSION || hold == Hold.HEAT || hold == Hold.BATTERY -> Mood.WORRIED
        !on -> Mood.ASLEEP
        else -> Mood.CALM
    }
    // The more has been wrung out, the higher the juice.
    val share = if (done.before > 0) saved.toFloat() / done.before else 0f
    val level by animateFloatAsState(.15f + .13f * share, label = "level")

    Box(Modifier.fillMaxWidth().background(hues.grove)) {
        Juice(level, hues.juice, hues.juiceDeep, Modifier.matchParentSize())
        Column(Modifier.statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.app_name), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, color = Lemon,
                )
                IconButton(onSettings) {
                    Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = Color.White)
                }
            }
            Column(Modifier.padding(horizontal = 24.dp)) {
                if (saved > 0) {
                    Text(stringResource(R.string.saved), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = .88f))
                    Text(context.size(saved), style = MaterialTheme.typography.displayLarge, color = Color.White)
                    Text(
                        pluralStringResource(R.plurals.saved_from, done.files, number(done.files)),
                        style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = .88f),
                    )
                } else {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.saved_nothing), style = MaterialTheme.typography.displayLarge, color = Color.White)
                    Text(
                        stringResource(R.string.saved_nothing_text),
                        style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = .88f),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).padding(bottom = 92.dp)) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Ink.copy(alpha = .92f))
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Text(
                            when {
                                active != null && active.progress > 0f -> stringResource(R.string.now_working, percent(active.progress))
                                active != null -> stringResource(R.string.now_checking)
                                hold != null -> stringResource(SqueezeService.holdText(hold))
                                !on -> stringResource(R.string.now_off)
                                !settings.squeezeNew && old?.files == 0 -> stringResource(R.string.now_off)
                                else -> stringResource(R.string.now_watching)
                            },
                            style = MaterialTheme.typography.labelMedium, color = Color.White,
                        )
                        if (active != null) {
                            Text(
                                active.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                                style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .8f),
                            )
                            Spacer(Modifier.height(6.dp))
                            val bar = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                            if (active.progress > 0f) {
                                LinearProgressIndicator({ active.progress }, bar, Lemon, Color.White.copy(alpha = .25f), drawStopIndicator = {})
                            } else {
                                LinearProgressIndicator(bar, Lemon, Color.White.copy(alpha = .25f))
                            }
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                LivingLemon(mood, Modifier.padding(bottom = 22.dp).size(168.dp))
            }
        }
    }
}

@Composable
private fun OldLibrary(old: Totals, running: Boolean, keepDays: Int, onRun: (Boolean) -> Unit) {
    val context = LocalContext.current
    var asking by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Heading(R.string.old_title)
        if (old.files == 0) {
            Quiet(stringResource(R.string.old_none))
            return@Card
        }
        Quiet(
            pluralStringResource(
                R.plurals.old_text, old.files, number(old.files), context.size(old.before), context.size(old.after),
            ),
        )
        Spacer(Modifier.height(14.dp))
        if (running) SoftButton(stringResource(R.string.old_pause), { onRun(false) }, Modifier.fillMaxWidth())
        else BigButton(stringResource(R.string.old_start), { asking = true }, Modifier.fillMaxWidth())
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.old_ask), style = MaterialTheme.typography.titleLarge) },
        text = {
            val ask = if (keepDays > 0) stringResource(R.string.old_ask_keep, context.daysText(keepDays)) else stringResource(R.string.old_ask_text)
            Text(ask + "\n\n" + stringResource(R.string.old_ask_try), style = MaterialTheme.typography.bodyLarge)
        },
        confirmButton = {
            BigButton(stringResource(R.string.old_start), {
                asking = false
                onRun(true)
            })
        },
        dismissButton = {
            TextButton({ asking = false }, Modifier.padding(vertical = 4.dp)) {
                Text(stringResource(R.string.not_now), style = MaterialTheme.typography.labelLarge, color = hues.ink)
            }
        },
        containerColor = hues.card,
    )
}

@Composable
private fun RecentRow(item: Item) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { Phone.openFile(context, item.path, item.kind) }
            .padding(horizontal = 24.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item.path, item.kind)
        Column(Modifier.weight(1f)) {
            if (item.state == State.DONE) {
                Text(
                    stringResource(R.string.before_after, context.size(item.originalBytes), context.size(item.bytes)),
                    style = MaterialTheme.typography.titleMedium, color = hues.ink,
                )
            } else {
                Text(stringResource(reason(item)), style = MaterialTheme.typography.titleMedium, color = hues.ink)
            }
            Text(
                File(item.path).name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr), color = hues.quiet,
            )
        }
        Text(
            if (item.state == State.DONE) {
                stringResource(R.string.saved_percent, percent(1f - item.bytes.toFloat() / item.originalBytes))
            } else {
                stringResource(R.string.kept)
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (item.state == State.DONE) hues.good else hues.quiet,
        )
    }
}

private fun reason(item: Item): Int = when (item.reason) {
    Skip.CHOSEN.name -> R.string.skip_chosen
    Skip.LIGHT.name -> R.string.skip_light
    Skip.SMALL.name -> R.string.skip_small
    Skip.SLOW_MOTION.name -> R.string.skip_slow
    Skip.MOTION_PHOTO.name -> R.string.skip_motion
    Skip.PANORAMA_360.name -> R.string.skip_360
    Skip.TRANSPARENT.name -> R.string.skip_transparent
    Fail.UNREADABLE.name -> R.string.fail_unreadable
    Fail.NO_SPACE.name -> R.string.fail_space
    Fail.NOT_WRITABLE.name -> R.string.fail_write
    Fail.LOOKS_WRONG.name -> R.string.fail_wrong
    Fail.ENCODER.name -> R.string.fail_encoder
    Fail.BIGGER.name -> R.string.fail_bigger
    else -> R.string.skip_unsupported
}
