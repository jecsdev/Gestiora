package com.jecsdev.gestiora.presentation.ui

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal actual suspend fun fetchPrivacyText(url: String): String? = runInterruptible(Dispatchers.IO) {
    if (!url.startsWith("$PRIVACY_POLICY_ORIGIN/")) return@runInterruptible null
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.useCaches = false
        if (connection.responseCode != 200) return@runInterruptible null
        connection.inputStream.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val count = stream.read(buffer)
                if (count == -1) break
                if (output.size() + count > PRIVACY_POLICY_MAX_BYTES) return@runInterruptible null
                output.write(buffer, 0, count)
            }
            output.toByteArray().decodeToString()
        }
    } catch (_: IOException) {
        null
    } finally {
        connection.disconnect()
    }
}
