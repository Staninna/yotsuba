package dev.stan.yotsuba.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.stan.yotsuba.AppContainer
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.DataResult
import dev.stan.yotsuba.domain.model.NetworkError

/** The app's parts, for screens to build their view models from. */
val LocalApp = staticCompositionLocalOf<AppContainer> { error("No AppContainer in this composition") }

/** Something fetched: on its way, failed, or there. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(val error: NetworkError) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

val <T> Load<T>.valueOrNull: T? get() = (this as? Load.Ready)?.value

/** Null means the fetch has not answered yet. */
inline fun <T, R> DataResult<T>?.toLoad(transform: (T) -> R): Load<R> = when (this) {
    null -> Load.Loading
    is DataResult.Failure -> Load.Failed(error)
    is DataResult.Success -> Load.Ready(transform(value))
}

@Composable
fun <T> LoadContent(state: Load<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (state) {
        Load.Loading -> LoadingScreen(modifier)
        is Load.Failed -> Message(
            icon = if (state.error == NetworkError.Offline) Icons.Rounded.CloudOff else Icons.Rounded.ErrorOutline,
            title = errorText(state.error),
            modifier = modifier,
            action = stringResource(R.string.retry) to onRetry,
        )
        is Load.Ready -> content(state.value)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingScreen(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(64.dp)) }
}

/** An empty or failed screen. It scrolls, so pull to refresh works on it as well. */
@Composable
fun Message(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) Button(onClick = action.second) { Text(action.first) }
    }
}

@Composable
fun NoMatches(query: String, modifier: Modifier = Modifier) =
    Message(Icons.Rounded.SearchOff, stringResource(R.string.no_matches), modifier, stringResource(R.string.no_matches_for, query))

@Composable
fun errorText(error: NetworkError): String = when (error) {
    NetworkError.Offline -> stringResource(R.string.error_offline)
    NetworkError.Timeout -> stringResource(R.string.error_timeout)
    NetworkError.RateLimited -> stringResource(R.string.error_rate_limited)
    NetworkError.NotFound -> stringResource(R.string.error_not_found)
    is NetworkError.Server -> stringResource(R.string.error_server, error.code)
    is NetworkError.Unknown -> stringResource(R.string.error_unknown)
}
