package app.assara.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.assara.data.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(hues.card)
            .border(1.dp, hues.line, shape)
            .padding(padding),
        content = content,
    )
}

@Composable
fun Heading(@StringRes text: Int, modifier: Modifier = Modifier) = Text(
    stringResource(text), modifier.semantics { heading() },
    style = MaterialTheme.typography.titleLarge, color = hues.ink,
)

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = hues.quiet)

@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) = Button(
    onClick, modifier.heightIn(min = 54.dp), enabled = enabled,
    shape = RoundedCornerShape(18.dp),
    colors = ButtonDefaults.buttonColors(
        containerColor = Lemon, contentColor = Ink,
        disabledContainerColor = hues.line, disabledContentColor = hues.quiet,
    ),
    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
) { Text(text, style = MaterialTheme.typography.labelLarge) }

@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Button(
    onClick, modifier.heightIn(min = 48.dp),
    shape = RoundedCornerShape(16.dp),
    colors = ButtonDefaults.buttonColors(containerColor = hues.line, contentColor = hues.ink),
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
) { Text(text, style = MaterialTheme.typography.labelLarge) }

/** The whole row is the switch, so it is easy to hit. */
@Composable
fun SwitchRow(
    title: String, text: String?, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit,
) = Row(
    modifier
        .fillMaxWidth()
        .toggleable(on, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = hues.ink)
        if (text != null) Quiet(text)
    }
    Switch(on, onCheckedChange = null)
}

@Composable
fun Thumb(path: String, kind: Kind, modifier: Modifier = Modifier) {
    val picture by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { thumbnail(File(path), kind) }.getOrNull() }
    }
    Box(modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(hues.line)) {
        picture?.let {
            Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Suppress("DEPRECATION")
internal fun thumbnail(file: File, kind: Kind): Bitmap? = when {
    Build.VERSION.SDK_INT >= 29 && kind == Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, Size(192, 192), null)
    Build.VERSION.SDK_INT >= 29 -> ThumbnailUtils.createImageThumbnail(file, Size(192, 192), null)
    kind == Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file.path, MediaStore.Images.Thumbnails.MINI_KIND)
    else -> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 192).coerceAtLeast(1)
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

