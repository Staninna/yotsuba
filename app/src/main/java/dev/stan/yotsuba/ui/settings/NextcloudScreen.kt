package dev.stan.yotsuba.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.net.toUri
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.cloud.CloudError
import dev.stan.yotsuba.data.cloud.CloudRecord
import dev.stan.yotsuba.data.cloud.NextcloudAccount
import dev.stan.yotsuba.domain.model.KeepOnPhone
import dev.stan.yotsuba.ui.LocalNav
import dev.stan.yotsuba.ui.components.Button
import dev.stan.yotsuba.ui.components.ConfirmDialog
import dev.stan.yotsuba.ui.components.Group
import dev.stan.yotsuba.ui.components.GroupRow
import dev.stan.yotsuba.ui.components.LargeBar
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.SwitchRow
import dev.stan.yotsuba.ui.components.cloudStatus
import dev.stan.yotsuba.ui.components.copySecret
import dev.stan.yotsuba.ui.components.openUrl
import dev.stan.yotsuba.ui.components.say
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NextcloudScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val model = viewModel { NextcloudViewModel(app) }
    val step by model.step.collectAsStateWithLifecycle()
    val stored by app.cloud.record.collectAsStateWithLifecycle(null)
    val snackbar = remember { SnackbarHostState() }
    val ask = rememberLauncherForActivityResult(RequestPermission(), model::onPermission)
    LaunchedEffect(step) {
        if (step is LoginStep.NeedsPermission) ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { LargeBar(stringResource(R.string.nextcloud), scroll, nav::back) },
    ) { padding ->
        val record = stored ?: return@Scaffold
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).imePadding().padding(vertical = 8.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            val account = record.account
            val problem = (step as? LoginStep.Idle)?.problem
            when (val now = step) {
                is LoginStep.InBrowser -> Waiting(now.url, model::cancel)
                is LoginStep.Busy -> Busy(now.text)
                is LoginStep.NeedsPermission -> Busy(R.string.loading)
                is LoginStep.Idle -> when {
                    account == null -> LoginForm(problem, model::logIn)
                    record.code == null -> CodeForm(problem, model::openVault, model::logOut)
                    else -> Connected(record, account, record.code, problem, model, snackbar)
                }
            }
        }
    }
}

@Composable
private fun Paragraph(text: String, error: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 24.dp),
)

@Composable
private fun LoginForm(@StringRes problem: Int?, onLogIn: (String) -> Unit) {
    var server by rememberSaveable { mutableStateOf("") }
    Paragraph(stringResource(R.string.nextcloud_about))
    OutlinedTextField(
        value = server,
        onValueChange = { server = it },
        label = { Text(stringResource(R.string.nextcloud_server)) },
        placeholder = { Text(stringResource(R.string.nextcloud_server_hint)) },
        isError = problem != null,
        supportingText = problem?.let { { Text(stringResource(it)) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onLogIn(server) }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
    )
    Button(onClick = { onLogIn(server) }, enabled = server.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.nextcloud_log_in))
    }
}

@Composable
private fun Waiting(url: String, onCancel: () -> Unit) {
    val context = LocalContext.current
    // Once for each login: not again when the app comes back from behind its lock.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(url) {
        if (opened != url) {
            opened = url
            context.openUrl(url)
        }
    }
    Busy(R.string.nextcloud_waiting)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.Center) {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        TextButton(onClick = { context.openUrl(url) }) { Text(stringResource(R.string.nextcloud_open_again)) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Busy(@StringRes text: Int) = Column(
    Modifier.fillMaxWidth().padding(24.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterHorizontally,
) {
    LoadingIndicator()
    Text(stringResource(text))
}

/** The server has a vault this phone does not know the code of. */
@Composable
private fun CodeForm(@StringRes problem: Int?, onOpen: (String) -> Unit, onLogOut: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    // What was said about the last try goes when the next one is being typed.
    var tried by rememberSaveable { mutableStateOf("") }
    val shown = problem.takeIf { code == tried }
    fun open() { tried = code; onOpen(code) }
    Paragraph(stringResource(R.string.recovery_code_enter))
    OutlinedTextField(
        value = code,
        onValueChange = { code = it },
        label = { Text(stringResource(R.string.recovery_code)) },
        isError = shown != null,
        supportingText = shown?.let { { Text(stringResource(it)) } },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        // As a password, so no keyboard learns it and a password manager may offer to fill it in.
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, false, KeyboardType.Password, ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { open() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
    )
    Button(onClick = ::open, enabled = code.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.recovery_code_open))
    }
    Paragraph(stringResource(R.string.recovery_code_lost))
    TextButton(onClick = onLogOut, modifier = Modifier.padding(horizontal = 16.dp)) { Text(stringResource(R.string.nextcloud_log_out)) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Connected(
    record: CloudRecord,
    account: NextcloudAccount,
    code: String,
    @StringRes problem: Int?,
    model: NextcloudViewModel,
    snackbar: SnackbarHostState,
) {
    val app = LocalApp.current
    val context = LocalContext.current
    val status = cloudStatus()
    val settings by app.settings.settings.collectAsStateWithLifecycle(null)
    val files by app.vault.items.collectAsStateWithLifecycle()
    val blocked by model.blocked.collectAsStateWithLifecycle()
    var showCode by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(model) {
        model.checkBlocked()
        onPauseOrDispose {}
    }

    problem?.let { Paragraph(stringResource(it), error = true) }
    if (blocked) {
        val activity = LocalActivity.current
        val ask = rememberLauncherForActivityResult(RequestPermission()) { granted ->
            if (granted) {
                model.checkBlocked()
                model.syncNow()
            } else if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK) == false) {
                // Refused for good: Android no longer asks, and only its own settings can change it.
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
        Paragraph(stringResource(R.string.nextcloud_local_denied), error = true)
        TextButton(
            onClick = { ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) },
            modifier = Modifier.padding(horizontal = 16.dp),
        ) { Text(stringResource(R.string.allow_access)) }
    }
    if (!record.codeSaved) RecoveryCodeCard(code, snackbar, onSaved = model::codeSaved)
    Group {
        GroupRow(
            stringResource(R.string.nextcloud_account, account.loginName, account.server.toUri().host.orEmpty()),
            icon = Icons.Rounded.Cloud,
        )
        GroupRow(
            status?.text.orEmpty(),
            icon = Icons.Rounded.Sync,
            trailing = when {
                status?.progress != null -> null
                // The vault's key stays: this only gets the phone a new password.
                record.error == CloudError.SIGNED_OUT -> {
                    { TextButton(onClick = { model.logIn(account.server) }) { Text(stringResource(R.string.nextcloud_log_in)) } }
                }
                else -> {
                    { TextButton(onClick = model::syncNow) { Text(stringResource(R.string.sync_now)) } }
                }
            },
        )
        status?.progress?.takeIf { it.total > 0 }?.let { progress ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                LinearWavyProgressIndicator({ progress.done.toFloat() / progress.total }, Modifier.fillMaxWidth().padding(16.dp))
            }
        }
        settings?.let { s ->
            SwitchRow(
                stringResource(R.string.nextcloud_mobile_data), s.syncOnMobileData,
                { on -> app.change { it.copy(syncOnMobileData = on) } },
                stringResource(R.string.nextcloud_mobile_data_summary),
            )
        }
        if (record.codeSaved) {
            GroupRow(stringResource(R.string.recovery_code_show), icon = Icons.Rounded.Key, onClick = { showCode = !showCode })
        }
        GroupRow(stringResource(R.string.nextcloud_log_out), icon = Icons.AutoMirrored.Rounded.Logout, onClick = { leaving = true })
    }
    if (record.codeSaved && showCode) RecoveryCodeCard(code, snackbar, onSaved = null)
    settings?.let { s ->
        SpaceGroup(files.orEmpty(), s, app::change)
        Paragraph(
            stringResource(
                when {
                    s.keepOnPhone == KeepOnPhone.EVERYTHING -> R.string.space_about_everything
                    record.codeSaved -> R.string.space_about
                    else -> R.string.space_about_unsaved
                },
            ),
        )
    }
    Paragraph(stringResource(R.string.nextcloud_about))
    if (leaving) {
        val away = files.orEmpty().count { it.onlyInCloud }
        ConfirmDialog(
            title = stringResource(R.string.nextcloud_log_out),
            text = listOfNotNull(
                if (record.codeSaved) null else stringResource(R.string.nextcloud_log_out_unsaved),
                if (away > 0) pluralStringResource(R.plurals.nextcloud_log_out_away, away, away) else null,
                stringResource(R.string.nextcloud_log_out_text),
            ).joinToString("\n\n"),
            confirm = stringResource(R.string.nextcloud_log_out),
            onConfirm = model::logOut,
            onDismiss = { leaving = false },
        )
    }
}

@Composable
private fun RecoveryCodeCard(code: String, snackbar: SnackbarHostState, onSaved: (() -> Unit)?) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.recovery_code), style = MaterialTheme.typography.titleMedium)
            // Four groups to a line, or the line breaks inside one.
            Text(code.chunked(20).joinToString("\n"), style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
            Text(stringResource(R.string.recovery_code_text), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { clipboard.copySecret(code); snackbar.say(copied) } }) {
                    Text(stringResource(R.string.recovery_code_copy))
                }
                if (onSaved != null) {
                    // The default is the primary color, which barely shows on this card.
                    TextButton(onClick = onSaved, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
                        Text(stringResource(R.string.recovery_code_saved))
                    }
                }
            }
        }
    }
}
