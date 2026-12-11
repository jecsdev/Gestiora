package com.jecsdev.gestiora.presentation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import gestiora.shared.presentation.ui.generated.resources.Res
import gestiora.shared.presentation.ui.generated.resources.premium_privacy_link
import gestiora.shared.presentation.ui.generated.resources.privacy_policy_load_error
import gestiora.shared.presentation.ui.generated.resources.privacy_policy_url
import gestiora.shared.presentation.ui.generated.resources.retry
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal const val PRIVACY_POLICY_ORIGIN = "https://gestiora.jecsdev.com"
internal const val PRIVACY_POLICY_MAX_BYTES = 256 * 1024
private const val CONTACT_PATH = "/assets/contact.txt"
private val supportEmail = Regex("[A-Za-z0-9._+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

@Composable
internal fun PrivacyPolicy(modifier: Modifier) {
    val url = stringResource(Res.string.privacy_policy_url)
    val ui = LocalUiCopy.current
    var attempt by remember(url) { mutableIntStateOf(0) }

    key(url, attempt) {
        var blocks by remember { mutableStateOf<List<PolicyBlock>?>(null) }
        LaunchedEffect(Unit) {
            blocks = fetchPrivacyText(url)?.let(::parsePrivacyPolicy).orEmpty()
        }

        val content = blocks
        when {
            content == null -> Box(modifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            content.isEmpty() -> Column(
                modifier = modifier.padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(ui.s(Res.string.privacy_policy_load_error))
                TextButton(onClick = { attempt++ }) { Text(ui.s(Res.string.retry)) }
            }
            else -> LazyColumn(
                modifier = modifier,
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(content) { block ->
                    if (block.contactSubject != null) {
                        PrivacyContact(block.text, block.contactSubject)
                    } else {
                        SelectionContainer {
                            Text(
                                text = block.text,
                                style = if (block.heading) MaterialTheme.typography.titleMedium
                                    else MaterialTheme.typography.bodyLarge,
                                modifier = if (block.heading) Modifier.semantics { heading() } else Modifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PremiumPrivacyLink() {
    val uriHandler = LocalUriHandler.current
    val ui = LocalUiCopy.current
    val url = ui.s(Res.string.privacy_policy_url) + "#premium"
    TextButton(onClick = { uriHandler.openUri(url) }) {
        Text(ui.s(Res.string.premium_privacy_link))
    }
}

@Composable
private fun PrivacyContact(label: String, subject: String) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    TextButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                try {
                    val email = fetchPrivacyText(PRIVACY_POLICY_ORIGIN + CONTACT_PATH)?.trim()
                    failed = email == null || !supportEmail.matches(email) ||
                        runCatching { uriHandler.openUri("mailto:$email?subject=" + encodeMailSubject(subject)) }.isFailure
                } finally {
                    busy = false
                }
            }
        },
    ) {
        Text(if (failed) LocalUiCopy.current.s(Res.string.retry) else label)
    }
}

private fun encodeMailSubject(subject: String): String = ("[Gestiora] " + subject).encodeToByteArray()
    .joinToString("") { byte ->
        val value = byte.toInt() and 0xff
        if (value in 0x30..0x39 || value in 0x41..0x5a || value in 0x61..0x7a) {
            value.toChar().toString()
        } else "%" + value.toString(16).padStart(2, '0')
    }

internal expect suspend fun fetchPrivacyText(url: String): String?
