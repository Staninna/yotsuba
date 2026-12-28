package dev.stan.yotsuba.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.cloud.CloudError
import dev.stan.yotsuba.data.cloud.SyncProgress
import dev.stan.yotsuba.domain.text.TimeFormat

/** How the Nextcloud copy stands, in one line. */
data class CloudStatus(
    val text: String,
    /** The user has to do something about it. */
    val needsUser: Boolean = false,
    /** Null while no sync runs. */
    val progress: SyncProgress? = null,
    /** Everything is on the server. */
    val upToDate: Boolean = false,
)

/** Null when there is no Nextcloud. */
@Composable
fun cloudStatus(): CloudStatus? {
    val app = LocalApp.current
    val record by app.cloud.record.collectAsStateWithLifecycle(null)
    val progress by app.sync.progress.collectAsStateWithLifecycle()
    val pending by app.pendingSync.collectAsStateWithLifecycle(null)
    val now = record?.takeIf { it.account != null } ?: return null
    val running = progress
    return when {
        now.code == null -> CloudStatus(stringResource(R.string.recovery_code_enter), needsUser = true)
        running != null -> {
            val phase = stringResource(
                when (running.phase) {
                    SyncProgress.Phase.COMPARING -> R.string.sync_comparing
                    SyncProgress.Phase.UPLOADING -> R.string.sync_uploading
                    SyncProgress.Phase.DOWNLOADING -> R.string.sync_downloading
                    SyncProgress.Phase.MAKING_ROOM -> R.string.sync_making_room
                },
            )
            val count = if (running.total > 0) " · " + stringResource(R.string.progress_of, running.done, running.total) else ""
            CloudStatus(phase + count, progress = running)
        }
        now.error != null -> CloudStatus(
            stringResource(now.error.message),
            needsUser = now.error in setOf(CloudError.SIGNED_OUT, CloudError.SERVER_FULL, CloudError.DAMAGED),
        )
        !now.codeSaved -> CloudStatus(stringResource(R.string.recovery_code_unsaved), needsUser = true)
        (pending?.uploads ?: 0) > 0 -> pending?.uploads.let {
            CloudStatus(pluralStringResource(R.plurals.sync_waiting, it ?: 0, it ?: 0))
        }
        now.syncedAt == 0L -> CloudStatus(stringResource(R.string.sync_never))
        else -> CloudStatus(stringResource(R.string.sync_done, TimeFormat.relativeMillis(now.syncedAt)), upToDate = true)
    }
}

val CloudError.message: Int
    get() = when (this) {
        CloudError.SIGNED_OUT -> R.string.cloud_error_signed_out
        CloudError.SERVER_FULL -> R.string.cloud_error_full
        CloudError.OFFLINE -> R.string.cloud_error_offline
        CloudError.DAMAGED -> R.string.cloud_error_damaged
        CloudError.REFUSED -> R.string.cloud_error_refused
        CloudError.SERVER -> R.string.cloud_error_server
    }
