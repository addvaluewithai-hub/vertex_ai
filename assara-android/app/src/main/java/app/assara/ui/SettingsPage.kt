package app.assara.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.assara.R
import app.assara.app
import app.assara.core.Planner
import app.assara.core.Quality
import app.assara.data.Settings
import app.assara.media.Folder
import app.assara.work.SqueezeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val s by app.prefs.settings.collectAsStateWithLifecycle()
    val folders by produceState(emptyList<Folder>()) {
        value = withContext(Dispatchers.IO) { app.index.folders() }
    }

    fun change(edit: (Settings) -> Settings) {
        app.prefs.update(edit)
        SqueezeService.start(context)
    }

    Column(Modifier.fillMaxSize().background(hues.page).statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) {
                Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.back), tint = hues.ink)
            }
            Heading(R.string.settings)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
        ) {
            Section(R.string.quality)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                QualityRow(R.string.quality_clear, Quality.CLEAR, 0f, s.quality) { q -> change { it.copy(quality = q) } }
                QualityRow(R.string.quality_medium, Quality.MEDIUM, .55f, s.quality) { q -> change { it.copy(quality = q) } }
                QualityRow(R.string.quality_strong, Quality.STRONG, 1.3f, s.quality) { q -> change { it.copy(quality = q) } }
            }

            Section(R.string.keep)
            Card(Modifier.selectableGroup(), padding = 0.dp) {
                Spacer(Modifier.height(6.dp))
                for (days in listOf(1, 3, 7, 0)) {
                    ChoiceRow(
                        if (days > 0) stringResource(R.string.keep_for, context.daysText(days)) else stringResource(R.string.keep_none),
                        if (days > 0) null else stringResource(R.string.keep_none_text),
                        s.keepDays == days,
                    ) { change { it.copy(keepDays = days) } }
                }
                Spacer(Modifier.height(6.dp))
            }

            Section(R.string.what)
            Card(padding = 0.dp) {
                val row = Modifier.padding(horizontal = 20.dp)
                Spacer(Modifier.height(6.dp))
                SwitchRow(stringResource(R.string.what_videos), null, s.videos, row) { on -> change { it.copy(videos = on) } }
                SwitchRow(stringResource(R.string.what_photos), null, s.photos, row) { on -> change { it.copy(photos = on) } }
                if (s.photos) {
                    SwitchRow(
                        stringResource(R.string.what_motion), stringResource(R.string.what_motion_text), s.motionPhotos, row,
                    ) { on -> change { it.copy(motionPhotos = on) } }
                }
                Spacer(Modifier.height(6.dp))
            }

            Section(R.string.when_title)
            Card(padding = 0.dp) {
                SwitchRow(
                    stringResource(R.string.when_charging), stringResource(R.string.when_charging_text),
                    s.oldOnlyCharging, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                ) { on -> change { it.copy(oldOnlyCharging = on) } }
            }

            Section(R.string.gphotos)
            Card(padding = 0.dp) {
                SwitchRow(
                    stringResource(R.string.gphotos_hide), stringResource(R.string.gphotos_hide_text),
                    s.hideUntilDone, Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                ) { on -> change { it.copy(hideUntilDone = on) } }
            }

            if (folders.isNotEmpty()) {
                Section(R.string.folders)
                Card(padding = 0.dp) {
                    Spacer(Modifier.height(6.dp))
                    for (folder in folders) {
                        SwitchRow(
                            folder.name,
                            pluralStringResource(R.plurals.folder_text, folder.files, number(folder.files), context.size(folder.bytes)),
                            s.includes(folder.path), Modifier.padding(horizontal = 20.dp),
                        ) { on ->
                            change {
                                if (on) it.copy(foldersOn = it.foldersOn + folder.path, foldersOff = it.foldersOff - folder.path)
                                else it.copy(foldersOn = it.foldersOn - folder.path, foldersOff = it.foldersOff + folder.path)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Section(R.string.autostart)
            Card {
                Quiet(stringResource(R.string.autostart_text))
                Spacer(Modifier.height(12.dp))
                SoftButton(stringResource(R.string.autostart_open), { Phone.openAutostart(context) })
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Section(title: Int) =
    Heading(title, Modifier.padding(start = 8.dp, end = 8.dp, top = 24.dp, bottom = 10.dp))

@Composable
private fun ChoiceRow(title: String, text: String?, picked: Boolean, onPick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .selectable(picked, role = Role.RadioButton, onClick = onPick)
        .padding(horizontal = 20.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = hues.ink)
        if (text != null) Quiet(text)
    }
    RadioButton(picked, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = hues.good, unselectedColor = hues.quiet))
}

/** The same lemon, squeezed as hard as your files will be. */
@Composable
private fun QualityRow(name: Int, quality: Quality, squash: Float, chosen: Quality, onPick: (Quality) -> Unit) {
    val context = LocalContext.current
    val picked = quality == chosen
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (picked) Lemon.copy(alpha = .22f) else hues.card)
            .border(if (picked) 2.dp else 1.dp, if (picked) hues.good else hues.line, shape)
            .selectable(picked, role = Role.RadioButton) { onPick(quality) }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StillLemon(squash, Modifier.size(58.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), style = MaterialTheme.typography.titleMedium, color = hues.ink)
            Quiet(
                stringResource(
                    R.string.quality_text,
                    context.size(Planner.videoMinuteBytes(quality)), context.size(Planner.photoBytes(quality)),
                ),
            )
        }
    }
}
