package app.assara.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.assara.Egypt
import app.assara.R
import app.assara.app
import app.assara.data.Kept
import java.text.SimpleDateFormat
import java.util.Date

/** Every original that can still come back. */
@Composable
fun KeptPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val kept by remember { app.items.kept() }.collectAsStateWithLifecycle(null)
    var asking by rememberSaveable { mutableStateOf(false) }
    val list = kept ?: emptyList()

    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().background(hues.page).statusBarsPadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) {
                Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.back), tint = hues.ink)
            }
            Heading(R.string.kept_page)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom + 24.dp)) {
            if (kept?.isEmpty() == true) item {
                Quiet(stringResource(R.string.kept_none), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
            if (list.isNotEmpty()) item {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp)) {
                    Quiet(stringResource(R.string.kept_page_text))
                    Spacer(Modifier.height(12.dp))
                    SoftButton(stringResource(R.string.kept_drop), { asking = true })
                }
            }
            items(list, key = { it.path }) { KeptRow(it) { app.engine.keepOriginal(it.originalPath) } }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.kept_ask), style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                stringResource(R.string.kept_ask_text, context.size(list.sumOf { it.originalBytes })),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        confirmButton = {
            BigButton(stringResource(R.string.kept_ask_yes), {
                asking = false
                app.engine.dropAllKept()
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
private fun KeptRow(kept: Kept, onRestore: () -> Unit) {
    val context = LocalContext.current
    var asked by remember(kept.path) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(kept.path, kept.kind)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.kept_size, context.size(kept.originalBytes)),
                style = MaterialTheme.typography.titleMedium, color = hues.ink,
            )
            Quiet(stringResource(R.string.kept_until, SimpleDateFormat("EEEE d MMMM", Egypt).format(Date(kept.until))))
        }
        SoftButton(stringResource(if (asked) R.string.kept_restoring else R.string.kept_restore), {
            if (!asked) {
                asked = true
                onRestore()
            }
        })
    }
}
