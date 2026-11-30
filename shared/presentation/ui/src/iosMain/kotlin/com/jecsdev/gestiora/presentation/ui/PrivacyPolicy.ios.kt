package com.jecsdev.gestiora.presentation.ui

import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.dataTaskWithRequest

@OptIn(ExperimentalForeignApi::class)
private val privacySession = NSURLSession.sessionWithConfiguration(
    NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
        HTTPShouldSetCookies = false
        timeoutIntervalForResource = 12.0
    },
)

@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun fetchPrivacyText(url: String): String? {
    if (!url.startsWith("$PRIVACY_POLICY_ORIGIN/")) return null
    val target = NSURL(string = url) ?: return null
    val request = NSURLRequest.requestWithURL(target, NSURLRequestReloadIgnoringLocalCacheData, 8.0)
    return suspendCancellableCoroutine { continuation ->
        val task = privacySession.dataTaskWithRequest(request) { data, response, error ->
            val http = response as? NSHTTPURLResponse
            val text = if (
                error == null && http?.statusCode == 200L && http.URL?.absoluteString == url &&
                data != null && data.length in 1uL..PRIVACY_POLICY_MAX_BYTES.toULong()
            ) {
                data.bytes?.readBytes(data.length.toInt())?.decodeToString()
            } else null
            continuation.resume(text)
        }
        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}
