package dev.jdtech.jellyfin.presentation.settings

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.BuildConfig
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings

private const val FINFLOW_GITHUB_URL = "https://github.com/jam7ee/FinFlow"
private const val FINDROID_KOFI_URL = "https://ko-fi.com/jarnedemeulemeester"
private const val FINFLOW_PRIVACY_URL =
    "https://raw.githubusercontent.com/jam7ee/FinFlow/main/PRIVACY"

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val focusRequester = remember { FocusRequester() }

    fun openExternalUrl(url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: Exception) {
            Toast.makeText(
                    context,
                    context.getString(CoreR.string.tv_no_browser_installed),
                    Toast.LENGTH_SHORT,
                )
                .show()
        }
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Box(
        modifier = Modifier.fillMaxSize().padding(MaterialTheme.spacings.extraLarge),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
        ) {
            Image(
                painter = painterResource(CoreR.drawable.ic_banner),
                contentDescription = null,
                modifier = Modifier.width(260.dp),
            )
            Text(
                text = "FinFlow ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = stringResource(CoreR.string.app_description),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(CoreR.string.tribute_to_findroid),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(CoreR.string.open_source_license),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(MaterialTheme.spacings.small))
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium)) {
                Button(
                    onClick = { openExternalUrl(FINFLOW_GITHUB_URL) },
                    modifier = Modifier.focusRequester(focusRequester),
                ) {
                    Icon(
                        painter = painterResource(CoreR.drawable.ic_github),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                    Text(text = "GitHub")
                }
                OutlinedButton(onClick = { openExternalUrl(FINDROID_KOFI_URL) }) {
                    Icon(
                        painter = painterResource(CoreR.drawable.ic_coffee),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                    Text(text = "Ko-fi (Findroid)")
                }
                OutlinedButton(onClick = { openExternalUrl(FINFLOW_PRIVACY_URL) }) {
                    Icon(
                        painter = painterResource(CoreR.drawable.ic_info),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                    Text(text = stringResource(CoreR.string.privacy_policy))
                }
            }
            Spacer(modifier = Modifier.height(MaterialTheme.spacings.small))
            Text(
                text = "$FINFLOW_GITHUB_URL\n$FINFLOW_PRIVACY_URL",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun AboutScreenPreview() {
    FindroidTheme { AboutScreen() }
}
