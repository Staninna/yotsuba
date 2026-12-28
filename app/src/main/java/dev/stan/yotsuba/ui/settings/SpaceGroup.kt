package dev.stan.yotsuba.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.KeepOnPhone
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.text.FileSize
import dev.stan.yotsuba.ui.components.ChoiceRow
import dev.stan.yotsuba.ui.components.Group
import dev.stan.yotsuba.ui.components.SwitchRow

private val DAYS = listOf(7, 30, 90, 365)
private val MEGABYTES = listOf(500, 1024, 2 * 1024, 5 * 1024, 10 * 1024, 20 * 1024, 50 * 1024)

/** How much of the vault is on this phone, and what decides that. */
@Composable
internal fun SpaceGroup(files: List<SavedMedia>, settings: Settings, change: ((Settings) -> Settings) -> Unit) = Group(stringResource(R.string.space)) {
    if (files.isNotEmpty()) SpaceUsed(files)
    ChoiceRow(
        stringResource(R.string.space_keep), KeepOnPhone.entries, settings.keepOnPhone,
        label = {
            stringResource(
                when (it) {
                    KeepOnPhone.EVERYTHING -> R.string.space_everything
                    KeepOnPhone.RECENT -> R.string.space_recent
                    KeepOnPhone.UP_TO_SIZE -> R.string.space_limit
                    KeepOnPhone.AS_LITTLE -> R.string.space_little
                },
            )
        },
        onSelect = { mode -> change { it.copy(keepOnPhone = mode) } },
    )
    when (settings.keepOnPhone) {
        KeepOnPhone.RECENT -> ChoiceRow(
            stringResource(R.string.space_days), DAYS, settings.keepDays,
            label = { pluralStringResource(R.plurals.days, it, it) },
            onSelect = { days -> change { it.copy(keepDays = days) } },
        )
        KeepOnPhone.UP_TO_SIZE -> ChoiceRow(
            stringResource(R.string.space_size), MEGABYTES, settings.keepMegabytes,
            label = { if (it < 1024) "$it MB" else "${it / 1024} GB" },
            onSelect = { size -> change { it.copy(keepMegabytes = size) } },
        )
        KeepOnPhone.EVERYTHING, KeepOnPhone.AS_LITTLE -> {}
    }
    if (settings.keepOnPhone != KeepOnPhone.EVERYTHING) {
        SwitchRow(
            stringResource(R.string.space_pictures), settings.keepPictures,
            { on -> change { it.copy(keepPictures = on) } },
            stringResource(R.string.space_pictures_summary),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SpaceUsed(files: List<SavedMedia>) {
    val here = files.filter { it.onPhone }
    val used = here.sumOf { it.sizeBytes }
    val total = files.sumOf { it.sizeBytes }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.space_used, FileSize.format(used), FileSize.format(total)), style = MaterialTheme.typography.headlineSmallEmphasized)
            LinearProgressIndicator(
                progress = { if (total == 0L) 1f else used.toFloat() / total },
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth().height(16.dp),
            )
            Text(pluralStringResource(R.plurals.space_files, files.size, here.size, files.size), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
