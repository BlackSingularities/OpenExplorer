package com.blacksingularities.openexplorer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.browser.BrowserState
import com.blacksingularities.openexplorer.browser.PageError
import com.blacksingularities.openexplorer.browser.PageErrorKind
import com.blacksingularities.openexplorer.browser.PageErrors
import com.blacksingularities.openexplorer.browser.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Wyjaśnienie, dlaczego strona się nie wczytała, z ponowieniem i zapisaną wcześniej kopią. */
@Composable
fun ErrorPage(state: BrowserState, tab: Tab, error: PageError) {
    val copy by produceState<File?>(null, error) {
        value = withContext(Dispatchers.IO) { PageErrors.offlineCopy(state.tools.offlineDir, error.url) }
    }
    val host = hostOf(error.url)
    val (title, text) = when (error.kind) {
        PageErrorKind.OFFLINE -> R.string.error_offline_title to R.string.error_offline_text
        PageErrorKind.DNS -> R.string.error_dns_title to R.string.error_dns_text
        PageErrorKind.CONNECT -> R.string.error_connect_title to R.string.error_connect_text
        PageErrorKind.TIMEOUT -> R.string.error_timeout_title to R.string.error_timeout_text
        PageErrorKind.HTTPS -> R.string.error_https_title to R.string.error_https_text
        PageErrorKind.CERTIFICATE -> R.string.error_certificate_title to R.string.error_certificate_text
        PageErrorKind.OTHER -> R.string.error_other_title to R.string.error_other_text
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val offline = error.kind == PageErrorKind.OFFLINE
        Icon(if (offline) Icons.Rounded.CloudOff else Icons.Rounded.Warning, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(text, host), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (error.detail.isNotBlank()) Text(error.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Button(onClick = { state.retry(tab) }) { Text(stringResource(R.string.error_retry)) }
        copy?.let { f ->
            OutlinedButton(onClick = { state.load(tab, "file://" + f.absolutePath) }) {
                Text(stringResource(R.string.error_offline_copy, DateUtils.getRelativeTimeSpanString(f.lastModified()).toString()))
            }
        }
    }
}
