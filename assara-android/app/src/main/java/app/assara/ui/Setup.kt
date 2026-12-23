package app.assara.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.assara.R
import app.assara.work.Access

@Composable
fun Setup(visit: Int, onDone: () -> Unit) {
    val context = LocalContext.current
    var asked by remember { mutableIntStateOf(0) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked++ }
    val files = remember(visit, asked) { Access.files(context) }
    val notes = remember(visit, asked) { Access.notifications(context) }
    val battery = remember(visit, asked) { Access.battery(context) }

    Column(Modifier.fillMaxSize().background(hues.page).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().background(hues.grove)) {
            Juice(.16f, hues.juice, hues.juiceDeep, Modifier.matchParentSize())
            Column(Modifier.statusBarsPadding().padding(horizontal = 24.dp)) {
                Spacer(Modifier.height(28.dp))
                Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.setup_text), Modifier.padding(end = 48.dp),
                    style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = .88f),
                )
                LivingLemon(Mood.CALM, Modifier.align(Alignment.End).size(width = 170.dp, height = 170.dp).offset(y = (-18).dp))
            }
        }
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Ask(R.string.setup_files, R.string.setup_files_text, files) {
                // Asking for the place too: Android strips it from photos otherwise.
                if (Build.VERSION.SDK_INT >= 30) {
                    Phone.askForFiles(context)
                } else {
                    permissions.launch(
                        listOfNotNull(
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.ACCESS_MEDIA_LOCATION.takeIf { Build.VERSION.SDK_INT >= 29 },
                        ).toTypedArray(),
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Ask(R.string.setup_notes, R.string.setup_notes_text, notes) {
                    permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
            Ask(R.string.setup_battery, R.string.setup_battery_text, battery) { Phone.askForBattery(context) }

            Quiet(stringResource(R.string.setup_delete))
            BigButton(
                stringResource(if (files) R.string.setup_go else R.string.setup_need_files),
                onDone, Modifier.fillMaxWidth(), enabled = files,
            )
        }
    }
}

@Composable
private fun Ask(title: Int, text: Int, granted: Boolean, onAsk: () -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = hues.ink)
        Quiet(stringResource(text))
    }
    Spacer(Modifier.width(16.dp))
    if (granted) {
        Box(Modifier.size(48.dp).background(hues.good.copy(alpha = .14f), CircleShape), Alignment.Center) {
            Icon(Icons.Default.Check, stringResource(R.string.allowed), tint = hues.good)
        }
    } else {
        SoftButton(stringResource(R.string.allow), onAsk)
    }
}
