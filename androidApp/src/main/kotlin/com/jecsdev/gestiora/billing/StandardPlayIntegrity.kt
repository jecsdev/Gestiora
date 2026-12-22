package com.jecsdev.gestiora.billing

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.jecsdev.gestiora.BuildConfig
import com.google.android.gms.tasks.Task
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityException
import com.google.android.play.core.integrity.StandardIntegrityManager.*
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal class StandardPlayIntegrity(context: Context, private val project: Long) {
    private val manager by lazy { IntegrityManagerFactory.createStandard(context.applicationContext) }
    private val lock = Mutex()
    private var provider: StandardIntegrityTokenProvider? = null
    private var prepareAfter = 0L

    suspend fun token(hash: String): String = lock.withLock {
        try {
            withTimeoutOrNull(60_000) {
                try {
                    request(hash)
                } catch (failure: StandardIntegrityException) {
                    if (failure.errorCode != StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID) throw failure
                    provider = null
                    request(hash)
                }
            } ?: throw PremiumFailure(PremiumIssue.Unavailable, retryable = false)
        } catch (failure: StandardIntegrityException) {
            premiumIntegrityDiagnostic("play_integrity_error", failure.errorCode)
            val issue = when (failure.errorCode) {
                StandardIntegrityErrorCode.NETWORK_ERROR, StandardIntegrityErrorCode.GOOGLE_SERVER_UNAVAILABLE,
                StandardIntegrityErrorCode.CLIENT_TRANSIENT_ERROR, StandardIntegrityErrorCode.TOO_MANY_REQUESTS,
                StandardIntegrityErrorCode.INTERNAL_ERROR -> PremiumIssue.Unavailable
                StandardIntegrityErrorCode.CLOUD_PROJECT_NUMBER_IS_INVALID -> PremiumIssue.Configuration
                else -> PremiumIssue.Integrity
            }
            throw PremiumFailure(issue, retryable = false)
        }
    }

    private suspend fun request(hash: String): String {
        val ready = provider ?: run {
            val now = SystemClock.elapsedRealtime()
            if (now < prepareAfter) throw PremiumFailure(PremiumIssue.Unavailable, retryable = false)
            prepareAfter = now + 12_000
            premiumIntegrityDiagnostic("play_prepare_start")
            manager.prepareIntegrityToken(
                PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(project).build(),
            ).await().also {
                provider = it
                premiumIntegrityDiagnostic("play_prepare_ok")
            }
        }
        premiumIntegrityDiagnostic("play_token_start")
        return ready.request(StandardIntegrityTokenRequest.builder().setRequestHash(hash).build()).await().token().also {
            premiumIntegrityDiagnostic("play_token_ok")
        }
    }
}

internal fun premiumIntegrityDiagnostic(stage: String, code: Int? = null) {
    if (BuildConfig.PREMIUM_INTEGRITY_DIAGNOSTICS) {
        Log.i("GestioraIntegrity", if (code == null) stage else "$stage code=$code")
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { result ->
        if (!continuation.isActive) return@addOnCompleteListener
        when {
            result.isCanceled -> continuation.cancel(CancellationException())
            result.isSuccessful -> continuation.resume(result.result)
            else -> continuation.resumeWithException(result.exception ?: PremiumFailure(PremiumIssue.Integrity))
        }
    }
}
