package com.jecsdev.gestiora

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

@Composable
internal fun AndroidPrivacyPolicy(modifier: Modifier) {
    val context = LocalContext.current
    val language = when (LocalConfiguration.current.locales[0].language) {
        "es" -> "es"
        "fr" -> "fr"
        else -> "en"
    }
    val document = remember(context, language) {
        context.assets.open("privacy/$language.html").bufferedReader().use { it.readText() }
    }
    val background = MaterialTheme.colorScheme.surface.toArgb()
    val foreground = MaterialTheme.colorScheme.onSurface.toArgb()
    val textZoom = (LocalDensity.current.fontScale * 100).roundToInt()
    val styledDocument = remember(document, background, foreground) {
        val style = """
            <style>
                body {
                    max-width: 44rem;
                    margin: 0 auto;
                    padding: 8px 24px 32px;
                    background: ${cssColor(background)};
                    color: ${cssColor(foreground)};
                    font: 1rem/1.6 system-ui, sans-serif;
                    overflow-wrap: anywhere;
                }
                h2 { font-size: 1.2rem; line-height: 1.3; margin: 1.4em 0 0.35em; }
                p { margin: 0 0 0.85em; }
            </style>
        """.trimIndent()
        document.replace("</head>", "$style\n</head>")
    }

    key(styledDocument) {
        AndroidView(
            modifier = modifier,
            factory = { viewContext ->
                WebView(viewContext).apply {
                    setBackgroundColor(background)
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    settings.textZoom = textZoom
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    }
                    loadDataWithBaseURL(
                        "https://appassets.androidplatform.net/",
                        styledDocument,
                        "text/html",
                        "UTF-8",
                        null,
                    )
                }
            },
            update = { it.settings.textZoom = textZoom },
            onRelease = { it.destroy() },
        )
    }
}

private fun cssColor(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')
