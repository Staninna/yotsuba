package dev.stan.yotsuba.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.BuildConfig
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.cloud.NextcloudAccount
import dev.stan.yotsuba.data.cloud.NextcloudLogin
import dev.stan.yotsuba.data.cloud.PendingLogin
import dev.stan.yotsuba.data.net.HttpException
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** How far the login is. */
sealed interface LoginStep {
    data class Idle(@param:StringRes val problem: Int? = null) : LoginStep

    /** The server is on the home network, which Android asks the user about first. */
    data class NeedsPermission(val server: HttpUrl) : LoginStep
    data class InBrowser(val url: String) : LoginStep
    data class Busy(@param:StringRes val text: Int) : LoginStep
}

class NextcloudViewModel(private val app: AppContainer) : ViewModel() {
    private val _step = MutableStateFlow<LoginStep>(LoginStep.Idle())
    val step: StateFlow<LoginStep> = _step

    private val _blocked = MutableStateFlow(false)

    /** The server is at home and Android keeps the app away from it, as after moving to a new phone. */
    val blocked: StateFlow<Boolean> = _blocked

    private var job: Job? = null

    private fun mayReachHome() =
        app.context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    fun checkBlocked() {
        viewModelScope.launch {
            val server = app.cloud.now().account?.server
            _blocked.value = server != null && !mayReachHome() && NextcloudLogin.isLocal(server.toHttpUrl().host)
        }
    }

    fun logIn(typed: String) {
        val server = NextcloudLogin.serverUrl(typed, allowHttp = BuildConfig.DEBUG)
        if (server == null) {
            _step.value = LoginStep.Idle(R.string.nextcloud_server_invalid)
            return
        }
        work(R.string.loading) {
            if (!mayReachHome() && NextcloudLogin.isLocal(server.host)) _step.value = LoginStep.NeedsPermission(server)
            else throughBrowser(server)
        }
    }

    fun onPermission(granted: Boolean) {
        val server = (_step.value as? LoginStep.NeedsPermission)?.server ?: return
        if (granted) work(R.string.loading) { throughBrowser(server) }
        else _step.value = LoginStep.Idle(R.string.nextcloud_local_denied)
    }

    fun cancel() {
        job?.cancel()
        _step.value = LoginStep.Idle()
    }

    fun openVault(code: String) = work(R.string.nextcloud_connecting) {
        val opened = app.sync.enterCode(code)
        _step.value = LoginStep.Idle(if (opened) null else R.string.recovery_code_wrong)
        if (opened) app.syncNow()
    }

    fun codeSaved() {
        app.scope.launch {
            app.sync.codeSaved()
            // Files that had to wait for this may leave the phone now.
            app.syncNow(asked = false)
        }
    }

    fun syncNow() {
        viewModelScope.launch { app.syncNow() }
    }

    /** The phone lets go at once; taking the password back on the server is a courtesy that may fail. */
    fun logOut() {
        app.scope.launch {
            val account = app.cloud.now().account ?: return@launch
            app.sync.disconnect()
            try {
                app.login.signOut(account)
            } catch (_: IOException) {
            }
        }
    }

    private suspend fun throughBrowser(server: HttpUrl) {
        val pending = app.login.begin(server)
        _step.value = LoginStep.InBrowser(pending.url)
        val account = withTimeoutOrNull(LOGIN_LASTS) { approved(pending) }
        if (account != null) {
            _step.value = LoginStep.Busy(R.string.nextcloud_connecting)
            // Leaving the screen now must not waste the login.
            app.scope.async {
                app.sync.connect(account)
                if (app.cloud.now().ready) app.syncNow()
            }.await()
        }
        _step.value = LoginStep.Idle()
    }

    private suspend fun approved(login: PendingLogin): NextcloudAccount {
        while (true) {
            delay(POLL_EVERY)
            try {
                app.login.poll(login)?.let { return it }
            } catch (_: IOException) {
                // The phone can be offline for a moment while the browser has the screen.
            }
        }
    }

    private fun work(@StringRes text: Int, block: suspend () -> Unit) {
        job?.cancel()
        _step.value = LoginStep.Busy(text)
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _step.value = LoginStep.Idle(
                    // Any other answer than Nextcloud's: an error page, or something that isn't JSON.
                    if (e is IOException && e !is HttpException) R.string.nextcloud_unreachable else R.string.nextcloud_not_nextcloud,
                )
            }
        }
    }

    private companion object {
        val POLL_EVERY = 2.seconds

        /** How long Nextcloud itself keeps a login open. */
        val LOGIN_LASTS = 20.minutes
    }
}
