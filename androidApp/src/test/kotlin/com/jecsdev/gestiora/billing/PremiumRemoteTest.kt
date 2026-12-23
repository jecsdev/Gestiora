package com.jecsdev.gestiora.billing

import com.jecsdev.gestiora.domain.repository.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class PremiumRemoteTest {
    private val signer = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val key = object : InstallationKey {
        override val publicKey = PublicJwk.from(signer.public as ECPublicKey)
        override fun sign(bytes: ByteArray): ByteArray =
            derToP1363(Signature.getInstance("SHA256withECDSA").apply { initSign(signer.private); update(bytes) }.sign())
    }
    private val id = key.publicKey.thumbprint()
    private val config = PremiumConfig("https://worker.example", "https://issuer.example", PLAY_PACKAGE,
        "production", mapOf("current" to signer.public), 1, remote = true, checkout = true)
    private val start = 1_790_003_600L
    private val expires = start + 3600
    private val headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private var now = PremiumTime(2, start * 1000, 500_000)
    private val recoveryCode = "D".repeat(43)
    private val oldCode = "R".repeat(43)
    private val target = "T".repeat(43)

    @Test fun canonicalJwkAndProofMatchWorker() {
        val jwk = PublicJwk("EC", "P-256", "A".repeat(43), "Q".repeat(43))
        assertEquals("1FLFBA6I56xXGNd2MhX3XesPfG531tavhAZ5pJwGhKA", jwk.thumbprint())
        val body = """{"v":1,"action":"prepare"}""".encodeToByteArray()
        val proof = RequestProof(DEVICES, "A".repeat(43), "B".repeat(32), body)
        assertEquals("Ua2ULVj6Z6DG-K2_8yI8HPvuV1UCaYDEA_vNzB68BB4", proof.integrityHash)
        assertTrue(checkSignature(proof, b64(key.sign(proof.signedBytes))))
        assertNotEquals(proof.integrityHash, RequestProof(DEVICES, "A".repeat(43), "B".repeat(32), body + 32.toByte()).integrityHash)
    }

    @Test fun pinnedJwsChecksSignatureKidInstallationEnvironmentClaimsAndScope() {
        val verifier = EntitlementVerifier(config)
        val valid = grant()
        assertEquals(setOf(PremiumScope.PdfExport), verifier.verify(valid, id, expires).scopes)
        val parts = valid.split(".")
        val corrupt = unb64(parts.last()).apply { this[0] = (this[0].toInt() xor 1).toByte() }
        val badSignature = parts.take(2).joinToString(".") + "." + b64(corrupt)
        val unknownKey = """{"alg":"ES256","typ":"JWT","kid":"other"}"""
        val injectedKey = """{"alg":"ES256","typ":"JWT","kid":"current","jwk":{}}"""
        val wrongAlgorithm = """{"alg":"HS256","typ":"JWT","kid":"current"}"""
        val invalid = listOf(badSignature, grant(header = unknownKey), grant(header = injectedKey),
            grant(header = wrongAlgorithm), grant(installation = target), grant(env = "sandbox"),
            grant(source = "DevelopmentPreview"), grant(test = true), grant(scope = "other"),
            grant(product = "wrong"), grant(expiry = start), grant(expiry = start + 72 * 3600 + 1))
        invalid.forEach { assertTrue(runCatching { verifier.verify(it, id, expires) }.isFailure) }
        assertTrue(runCatching { verifier.verify(valid, id, expires + 1) }.isFailure)
    }

    @Test fun monotonicTimeRejectsExpiryRollbackAndReboot() {
        val signed = EntitlementVerifier(config).verify(grant(), id, expires)
        assertEquals(3_600_000L, now.remaining(signed, start, now))
        assertNull(now.remaining(signed, start, now.copy(wallMillis = now.wallMillis - 200_000)))
        assertNull(now.remaining(signed, start, now.copy(boot = 3)))
        assertNull(now.remaining(signed, start, now.copy(elapsedMillis = now.elapsedMillis - 1)))
        assertNull(now.remaining(signed, start, now.copy(wallMillis = now.wallMillis + 3_600_000,
            elapsedMillis = now.elapsedMillis + 3_600_000)))
    }

    @Test fun reviewSkipsIntegrityAndCachedGrantSurvivesTransientFailureUntilRevocation() = runBlocking {
        var revoked = false
        val vault = TestVault()
        val client = HttpClient(MockEngine { req ->
            val body = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            assertNull(req.headers["X-Gestiora-Integrity"])
            when (req.url.encodedPath) {
                REGISTER -> respond(registration(body, "C".repeat(32)), headers = headers)
                REVIEW -> respond(decision(grant(source = "AuthorizedReview")), headers = headers)
                REFRESH -> if (revoked) respond("""{"v":1,"result":"Rejected","code":"no_entitlement"}""", headers = headers)
                    else respond(unavailable, HttpStatusCode.ServiceUnavailable, headers)
                else -> error("Unexpected request")
            }
        })
        fun remote() = RemotePremium(config, PremiumApi(client, config.origin) { error("Unexpected Integrity") }, vault, { key }, { now }, {})
        remote().activateReview(oldCode)
        val restarted = remote()
        restarted.initialize()
        assertEquals(EntitlementSource.AuthorizedReview, restarted.entitlement.value?.source)
        assertTrue(restarted.hasAccess(PremiumScope.PdfExport))
        assertFalse(restarted.hasAccess(PremiumScope.ClinicalAttachments))
        restarted.reconcile(reconnected = true)
        assertTrue(restarted.hasAccess())
        revoked = true
        now = now.copy(elapsedMillis = now.elapsedMillis + 60_001, wallMillis = now.wallMillis + 60_001)
        restarted.reconcile(reconnected = true)
        assertFalse(restarted.hasAccess())
        assertNull(vault.read("grant"))
        client.close()
    }

    @Test fun disabledInitialMutationClearsOnlyDefinitiveRefusals() = runBlocking {
        val vault = TestVault()
        var ambiguous = false
        val client = HttpClient(MockEngine { req ->
            val raw = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            when (req.url.encodedPath) {
                REGISTER -> respond(registration(raw, "A".repeat(32)), headers = headers)
                DEVICES -> if (ambiguous) {
                    ambiguous = false
                    respond(unavailable, HttpStatusCode.ServiceUnavailable, headers)
                } else respond("""{"v":1,"code":"billing_disabled"}""", HttpStatusCode.ServiceUnavailable, headers)
                else -> error("Unexpected path")
            }
        })
        val preflight = PremiumConfig(config.origin, config.issuer, PLAY_PACKAGE, "production", config.publicKeys,
            1, remote = true, checkout = false)
        fun remote(c: PremiumConfig) = RemotePremium(c, PremiumApi(client, c.origin) { it }, vault, { key }, { now }, {})
        val device = remote(preflight)
        assertEquals(id, device.recoveryInstallation())
        assertFalse(preflight.managementReady)
        assertEquals(PremiumIssue.Configuration, issue { device.mutate(DeviceRequest("rotate_code")) })
        val active = remote(config)
        assertEquals(PremiumIssue.Configuration, issue { active.mutate(DeviceRequest("rotate_code")) })
        assertFalse(active.pendingStatus().pending)
        ambiguous = true
        assertEquals(PremiumIssue.Configuration, issue { active.mutate(DeviceRequest("rotate_code")) })
        assertTrue(active.pendingStatus().pending)
        assertEquals(PremiumIssue.Configuration, issue { active.retryMutation() })
        assertTrue(active.pendingStatus().pending)
        client.close()
    }

    @Test fun lostReplyRetriesIdenticalRecoveryBytesAfterProcessRestart() = runBlocking {
        var nonces = 0
        val submitted = mutableListOf<Pair<String, String>>()
        val vault = TestVault()
        val client = HttpClient(MockEngine { req ->
            val bytes = (req.body as OutgoingContent.ByteArrayContent).bytes()
            val raw = bytes.decodeToString()
            val nonce = req.headers["X-Gestiora-Nonce"]
            if (nonce != null) {
                val proof = RequestProof(req.url.encodedPath, id, nonce, bytes)
                assertTrue(checkSignature(proof, requireNotNull(req.headers["X-Gestiora-Signature"])))
                assertEquals(proof.integrityHash, req.headers["X-Gestiora-Integrity"])
            }
            when (req.url.encodedPath) {
                REGISTER -> respond(registration(raw, ('A' + nonces++).toString().repeat(32)), headers = headers)
                DEVICES -> {
                    submitted += raw to requireNotNull(nonce)
                    if (submitted.size <= 2) respond(unavailable, HttpStatusCode.ServiceUnavailable, headers)
                    else respond("""{"v":1,"status":"ok","recoveryCode":"$recoveryCode"}""", headers = headers)
                }
                else -> error("Unexpected request")
            }
        })
        fun remote() = RemotePremium(config, PremiumApi(client, config.origin) { it }, vault, { key }, { now }, {})
        assertEquals(PremiumIssue.Unavailable, issue { remote().mutate(DeviceRequest("rotate_code")) })
        val recovered = remote()
        assertTrue(recovered.pendingStatus().pending)
        assertEquals(recoveryCode, recovered.retryMutation().code)
        assertEquals(1, submitted.map { it.first }.distinct().size)
        assertEquals(3, submitted.map { it.second }.distinct().size)
        assertTrue(OPERATION_ID.matches(requireNotNull(field(submitted.first().first, "operationId"))))
        assertEquals(recoveryCode, remote().pendingStatus().code)
        assertFalse(recovered.pendingStatus().pending)
        client.close()
    }

    @Test fun freshInstallationRestoresOwnedPurchaseWithoutManagementOrCheckout() = runBlocking {
        val client = HttpClient(MockEngine { req ->
            val raw = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            when (req.url.encodedPath) {
                REGISTER -> respond(registration(raw, "C".repeat(32)), headers = headers)
                VERIFY -> {
                    assertEquals("true", field(raw, "autoRestore"))
                    assertEquals("owned", field(raw, "purchaseToken"))
                    assertEquals("integrity", req.headers["X-Gestiora-Integrity"])
                    respond(decision(grant()), headers = headers)
                }
                else -> error("Unexpected request")
            }
        })
        val remote = RemotePremium(config, PremiumApi(client, config.origin) { "integrity" }, TestVault(), { key }, { now }, {})
        remote.initialize()
        assertFalse(remote.hasAccess())
        val owned = SubscriptionPurchase("owned", SubscriptionPurchase.Phase.Purchased)
        for (empty in listOf(PurchaseState.Idle, PurchaseState.NothingToRestore)) {
            assertEquals(PurchaseState.Active, resolvePremiumPurchases(listOf(owned), empty, remote::verify))
            assertTrue(remote.hasAccess())
        }
        client.close()
    }

    @Test fun pairingAndRestorationRequireAuthorizationAndRevocationClearsGrant() = runBlocking {
        var denied = true
        val client = HttpClient(MockEngine { req ->
            val raw = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            when (req.url.encodedPath) {
                REGISTER -> respond(registration(raw, "C".repeat(32)), headers = headers)
                VERIFY -> respond("""{"v":1,"result":"Rejected","code":"purchase_binding"}""", headers = headers)
                DEVICES -> when (field(raw, "action")) {
                    "prepare" -> respond("""{"v":1,"playAccountBinding":"${"B".repeat(32)}"}""", headers = headers)
                    "pair" -> {
                        assertEquals(target, field(raw, "targetInstallation"))
                        respond("""{"v":1,"challenge":"$recoveryCode","expiresAt":${start + 300}}""", headers = headers)
                    }
                    "restore" -> if (denied) respond("""{"v":1,"error":"recovery_denied","requestId":"fixture"}""",
                        HttpStatusCode.Forbidden, headers) else respond(decision(grant(), recoveryCode), headers = headers)
                    "revoke_device" -> respond("""{"v":1,"status":"ok"}""", headers = headers)
                    "list" -> {
                        assertNull(req.headers["X-Gestiora-Integrity"])
                        respond("""{"v":1,"devices":[{"installationId":"$id","authorizedAt":$start}]}""", headers = headers)
                    }
                    else -> error("Unexpected action")
                }
                else -> error("Unexpected request")
            }
        })
        val remote = RemotePremium(config, PremiumApi(client, config.origin) { "integrity" }, TestVault(), { key }, { now }, {})
        assertEquals(PurchaseVerificationResult.RestoreRequired, remote.verify(PurchaseProof(PREMIUM_PRODUCT_ID, "owned")))
        assertFalse(remote.hasAccess())
        assertEquals("B".repeat(32), remote.prepare())
        assertEquals(recoveryCode, remote.mutate(DeviceRequest("pair", targetInstallation = target)).challenge)
        val restore = DeviceRequest("restore", purchaseToken = "owned", authorization = RecoveryAuthorization("code", code = oldCode))
        assertEquals(PremiumIssue.InvalidCode, issue { remote.mutate(restore) })
        assertFalse(remote.pendingStatus().pending)
        denied = false
        assertEquals(recoveryCode, remote.mutate(restore).code)
        assertTrue(remote.hasAccess())
        assertEquals(id, remote.devices().single().installationId)
        remote.revokeDevice(id)
        assertFalse(remote.hasAccess())
        client.close()
    }

    @Test fun transportTimeoutAndDisabledBillingAreDistinct() = runBlocking {
        assertEquals(PremiumIssue.Configuration, issueFor(503, "billing_disabled"))
        assertEquals(PremiumIssue.Unavailable, issueFor(429, "rate_limited"))
        assertEquals(PremiumIssue.Integrity, issueFor(403, "integrity_denied"))
        assertEquals(PremiumIssue.Unauthorized, issueFor(403, "device_unauthorized"))
        val client = HttpClient(MockEngine {
            delay(100)
            error("No response expected")
        }) { install(HttpTimeout) { requestTimeoutMillis = 5 } }
        val api = PremiumApi(client, config.origin) { error("Unexpected Integrity") }
        assertEquals(PremiumIssue.Unavailable, issue { api.register(key, commercial = false) })
        client.close()
    }

    @Test fun disabledConfigurationAndMissingInstallationCannotGrantAccess() = runBlocking {
        val client = HttpClient(MockEngine { error("Unexpected remote call") })
        val api = PremiumApi(client, config.origin) { error("Unexpected Integrity") }
        val disabled = PremiumConfig(config.origin, config.issuer, config.audience, config.environment,
            config.publicKeys, 0, remote = false, checkout = false)
        val vault = TestVault()
        val unavailable = RemotePremium(disabled, api, vault, { error("Unexpected Keystore access") }, { now }, {})
        assertEquals(PurchaseVerificationResult.Unavailable, unavailable.verify(PurchaseProof(PREMIUM_PRODUCT_ID, "owned")))
        assertEquals(PremiumIssue.Configuration, issue { unavailable.prepare() })
        assertFalse(unavailable.hasAccess())
        val saved = CachedGrant(grant(), expires, id, start, now)
        vault.write("grant", premiumJson.encodeToString(saved))
        val lostKey = RemotePremium(config, api, vault, { null }, { now }, {})
        lostKey.initialize()
        assertFalse(lostKey.hasAccess())
        assertNull(vault.read("grant"))
        client.close()
    }

    @Test fun sandboxPurchasesAndReviewGrantsHaveIndependentTestClaims() {
        val sandboxConfig = PremiumConfig(config.origin, config.issuer, config.audience, "sandbox", config.publicKeys,
            1, remote = true, checkout = true)
        val sandbox = EntitlementVerifier(sandboxConfig)
        val testPurchase = grant(env = "sandbox", test = true)
        assertEquals(EntitlementSource.VerifiedPurchase, sandbox.verify(testPurchase, id, expires).source)
        assertEquals(EntitlementSource.AuthorizedReview,
            sandbox.verify(grant(env = "sandbox", source = "AuthorizedReview"), id, expires).source)
        assertTrue(runCatching { EntitlementVerifier(config).verify(testPurchase, id, expires) }.isFailure)
        assertTrue(runCatching { sandbox.verify(grant(env = "sandbox"), id, expires) }.isFailure)
    }

    private suspend fun issue(block: suspend () -> Unit): PremiumIssue? =
        (runCatching { block() }.exceptionOrNull() as? PremiumFailure)?.issue

    private fun checkSignature(proof: RequestProof, signature: String) = Signature.getInstance("SHA256withECDSA").apply {
        initVerify(signer.public); update(proof.signedBytes)
    }.verify(p1363ToDer(unb64(signature)))

    private fun registration(input: String, nonce: String) = if (field(input, "action") == "challenge")
        """{"v":1,"nonce":"$nonce","expiresAt":${start + 120}}""" else """{"v":1,"installationId":"$id"}"""

    private fun field(json: String, name: String) = Json.parseToJsonElement(json).jsonObject[name]?.jsonPrimitive?.content
    private fun decision(token: String, code: String? = null): String =
        """{"v":1,"result":"Verified","entitlement":"$token","expiresAt":$expires""" +
            (code?.let { ""","recoveryCode":"$it"""" } ?: "") + "}"

    private fun grant(
        header: String = """{"alg":"ES256","typ":"JWT","kid":"current"}""",
        installation: String = id, env: String = config.environment, expiry: Long = expires,
        product: String = PREMIUM_PRODUCT_ID, source: String = "VerifiedPurchase", test: Boolean = false,
        scope: String = "pdf_export",
    ): String {
        val claims = """{"v":1,"iss":"${config.issuer}","aud":"${config.audience}","sub":"$installation","env":"$env","product":"$product","source":"$source","jti":"${"X".repeat(32)}","iat":$start,"exp":$expiry,"cnf":{"jkt":"$installation"},"test":$test,"scopes":["$scope"]}"""
        val input = b64(header.encodeToByteArray()) + "." + b64(claims.encodeToByteArray())
        return input + "." + b64(key.sign(input.encodeToByteArray()))
    }

    private class TestVault : PremiumVault {
        private val values = mutableMapOf<String, String>()
        override fun read(name: String): String? = values[name]
        override fun write(name: String, value: String?) {
            if (value == null) values.remove(name) else values[name] = value
        }
    }

    private companion object {
        const val unavailable = """{"v":1,"result":"Unavailable","code":"provider_unavailable","requestId":"fixture"}"""
    }
}
