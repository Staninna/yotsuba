package dev.stan.yotsuba

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.stan.yotsuba.data.lock.DeviceUnlock
import dev.stan.yotsuba.data.lock.LockPrompter
import dev.stan.yotsuba.domain.model.Settings
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.AppNavHost
import dev.stan.yotsuba.ui.Arrival
import dev.stan.yotsuba.ui.LockScreen
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.theme.YotsubaTheme
import kotlinx.coroutines.channels.Channel

class MainActivity : ComponentActivity() {
    private val app by lazy { (application as YotsubaApp).container() }

    /** Only the last one counts: whoever taps two links wants the second. */
    private val arrivals = Channel<Arrival>(Channel.CONFLATED)

    private val prompter by lazy {
        LockPrompter(
            title = { getString(R.string.unlock_title) },
            onUnlocked = { app.lock.unlock() },
            show = { title, onResult -> DeviceUnlock.prompt(this, title, onResult) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) intent.arrival()?.let(arrivals::trySend)
        setContent {
            val stored by app.settings.settings.collectAsStateWithLifecycle(null)
            val ready by app.lock.ready.collectAsStateWithLifecycle()
            val locked by app.lock.locked.collectAsStateWithLifecycle()
            // The lock screen takes the app's place, and with it goes whatever the app
            // remembered. This keeps the way back to where the user was.
            val holder = rememberSaveableStateHolder()
            val settings = stored
            if (settings == null || !ready) return@setContent
            LaunchedEffect(settings.appLock) {
                // The picture for the overview is taken on the way out, before the lock closes.
                setRecentsScreenshotEnabled(!settings.appLock)
            }
            YotsubaTheme(settings) {
                CompositionLocalProvider(LocalApp provides app) {
                    Surface(Modifier.fillMaxSize()) {
                        if (locked) {
                            LaunchedEffect(Unit) { prompter.prompt() }
                            LockScreen(onUnlock = prompter::prompt)
                        } else {
                            holder.SaveableStateProvider("app") {
                                NotificationPermission(settings)
                                AppNavHost(arrivals)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.arrival()?.let(arrivals::trySend)
    }

    override fun onResume() {
        super.onResume()
        if (app.lock.locked.value) prompter.onResume()
    }

    override fun onStop() {
        super.onStop()
        prompter.onStop()
    }

    /** Asked once there is a reason to: something is being watched and its replies are wanted. */
    @Composable
    private fun NotificationPermission(settings: Settings) {
        val watched by app.library.watched.collectAsStateWithLifecycle(emptyList())
        val wanted = settings.bookmarkNotifications && watched.isNotEmpty()
        var asked by rememberSaveable { mutableStateOf(false) }
        val ask = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(wanted) {
            if (!wanted || asked) return@LaunchedEffect
            asked = true
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val OPEN_WATCHING = "open_watching"
    }
}

private val LINK = Regex("""https?://\S+""")

/** A 4chan link that was tapped or shared, or a tap on the notification about several threads. */
private fun Intent.arrival(): Arrival? = when {
    getBooleanExtra(MainActivity.OPEN_WATCHING, false) -> Arrival.Watching
    action == Intent.ACTION_VIEW -> dataString?.let(Urls::parseInternal)?.let(Arrival::Link)
    action == Intent.ACTION_SEND -> getStringExtra(Intent.EXTRA_TEXT)
        ?.let { text -> LINK.findAll(text).firstNotNullOfOrNull { Urls.parseInternal(it.value) } }
        ?.let(Arrival::Link)
    else -> null
}
