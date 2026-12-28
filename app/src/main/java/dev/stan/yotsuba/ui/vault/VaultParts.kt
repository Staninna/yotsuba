package dev.stan.yotsuba.ui.vault

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.vault.LegacyImport
import dev.stan.yotsuba.data.vault.PickedFolder
import dev.stan.yotsuba.data.work.ImportWorker
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.Button
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.SaveMark
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.VideoMarks
import dev.stan.yotsuba.ui.components.sharedMedia
import dev.stan.yotsuba.ui.viewer.vaultKey

/** One file. [selected] is null while nothing is being selected. */
@Composable
fun MediaTile(media: SavedMedia, picture: Any?, selected: Boolean?, onClick: () -> Unit, onHold: (() -> Unit)? = null) {
    // Outside of selecting there is nothing to animate, and a grid scrolls lighter without.
    val inset = if (selected == null) 0.dp else selectionInset(selected)
    Box(
        Modifier
            .aspectRatio(1f)
            .background(if (selected == true) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onHold)
            .semantics { if (selected != null) this.selected = selected },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(inset.coerceAtLeast(0.dp))
                .sharedMedia(vaultKey(media.id))
                .clip(RoundedCornerShape(4.dp + inset.coerceAtLeast(0.dp))),
        ) {
            Thumbnail(picture, media.displayName, Modifier.fillMaxSize())
            if (media.isVideo) VideoMarks(media.durationMs, media.hasSound)
            when {
                media.onPhone -> {}
                media.onlyInCloud -> Icon(
                    if (media.away) Icons.Rounded.Cloud else Icons.Rounded.CloudDownload,
                    stringResource(if (media.away) R.string.on_nextcloud else R.string.not_on_phone),
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(3.dp).size(14.dp),
                )
                else -> SaveMark(if (media.error != null) SaveState.FAILED else SaveState.QUEUED, Modifier.align(Alignment.TopEnd))
            }
        }
        if (selected != null) {
            Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp)
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Black.copy(alpha = 0.3f), CircleShape),
            )
        }
    }
}

/** How far a tile shrinks inside its square. It starts at zero, so the first one picked moves too. */
@Composable
private fun selectionInset(selected: Boolean): Dp {
    val inset = remember { Animatable(0.dp, Dp.VectorConverter) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    LaunchedEffect(selected) { inset.animateTo(if (selected) 10.dp else 0.dp, spec) }
    return inset.value
}

/** What the sync is doing, or what it needs. */
@Composable
fun StatusLine(text: String, icon: ImageVector, urgent: Boolean, onClick: () -> Unit) = Surface(
    onClick = onClick,
    color = if (urgent) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(icon, null)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun KeptThreadRow(touch: MutableInteractionSource, title: String, details: String, files: Int, onClick: () -> Unit, onFiles: () -> Unit) =
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().clickable(touch, LocalIndication.current, onClick = onClick).padding(16.dp),
        ) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(details, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (files > 0) AssistChip(onClick = onFiles, label = { Text(pluralStringResource(R.plurals.files, files, files)) })
        }
    }

/** 2.x's folder on shared storage, as long as there are files in it. */
data class OldVault(val files: Int, val moving: Boolean, val moved: Int, val left: Int, val cloudReady: Boolean)

@Composable
fun oldVault(): OldVault? {
    val app = LocalApp.current
    val legacy by app.legacyVault.collectAsStateWithLifecycle(null)
    val cloud by app.cloud.record.collectAsStateWithLifecycle(null)
    val imports = remember(app) { app.work.import }
    val work by imports.collectAsStateWithLifecycle(null)
    val files = legacy?.files ?: return null
    val state = work?.state
    return OldVault(
        files = files,
        moving = state == WorkInfo.State.RUNNING || state == WorkInfo.State.ENQUEUED,
        moved = work?.progress?.getInt(ImportWorker.MOVED, 0) ?: 0,
        left = work?.outputData?.getInt(ImportWorker.FAILED, 0) ?: 0,
        cloudReady = cloud?.ready == true,
    )
}

/** The old folder as the folder picker knows it, so it opens in the right place. */
private val OLD_FOLDER: Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:${LegacyImport.FOLDER_NAME}")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ImportCard(old: OldVault) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val resolver = LocalContext.current.contentResolver
    var wrongName by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val name = PickedFolder(resolver, tree).name
        wrongName = name.takeIf { it != LegacyImport.FOLDER_NAME }
        if (wrongName == null) {
            // Moving thousands of files can outlast this process.
            resolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            app.work.import(tree)
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.import_title), style = MaterialTheme.typography.titleMedium)
            if (old.moving) {
                Text(stringResource(R.string.import_running) + " · " + stringResource(R.string.progress_of, old.moved, old.files))
                LinearWavyProgressIndicator({ if (old.files == 0) 0f else old.moved.toFloat() / old.files }, Modifier.fillMaxWidth())
                return@Column
            }
            Text(
                if (old.left > 0) pluralStringResource(R.plurals.import_left, old.left, old.left)
                else pluralStringResource(R.plurals.import_text, old.files, old.files),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!old.cloudReady) Text(stringResource(R.string.import_cloud_hint), style = MaterialTheme.typography.bodyMedium)
            wrongName?.let {
                Text(stringResource(R.string.import_wrong_folder, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(OLD_FOLDER) }) { Text(stringResource(R.string.import_pick)) }
                if (!old.cloudReady) {
                    OutlinedButton(onClick = nav::nextcloud, colors = ButtonDefaults.outlinedButtonColors(contentColor = LocalContentColor.current)) {
                        Text(stringResource(R.string.import_connect))
                    }
                }
            }
        }
    }
}
