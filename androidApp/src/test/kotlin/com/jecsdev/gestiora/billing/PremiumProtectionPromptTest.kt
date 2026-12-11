package com.jecsdev.gestiora.billing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumProtectionPromptTest {
    private class Vault : PremiumVault {
        private val values = mutableMapOf<String, String>()
        var failWrites = false

        override fun read(name: String): String? = values[name]
        override fun write(name: String, value: String?) {
            check(!failWrites)
            if (value == null) values.remove(name) else values[name] = value
        }

        fun contains(value: String): Boolean = values.values.any { value in it }
    }

    @Test fun onlyTheIdentifiedCheckoutCanShowThePromptAfterVerificationAndRestart() {
        val vault = Vault()
        val pending = PremiumProtectionPrompt(vault)
        assertTrue(pending.begin("play-binding", 100_000))
        pending.recordCandidate("pending-token", "play-binding", 100_000)
        assertFalse(pending.visible.value)
        assertFalse(vault.contains("pending-token"))
        assertFalse(vault.contains("play-binding"))

        val afterRestart = PremiumProtectionPrompt(vault)
        afterRestart.verified("other-token")
        assertFalse(afterRestart.visible.value)
        afterRestart.verified("pending-token")
        assertTrue(PremiumProtectionPrompt(vault).visible.value)
    }

    @Test fun purchasesWithoutARecordedCandidateDoNotShowThePrompt() {
        val prompt = PremiumProtectionPrompt(Vault())
        prompt.verified("restored-token")
        assertFalse(prompt.visible.value)

        assertTrue(prompt.begin("binding", 100_000))
        prompt.recordCandidate("ambiguous-token", null, 100_000)
        prompt.recordCandidate("other-binding-token", "another-binding", 100_000)
        prompt.recordCandidate("old-token", "binding", 30_000)
        prompt.abandonUnidentifiedCheckout()
        prompt.verified("ambiguous-token")
        prompt.verified("other-binding-token")
        prompt.verified("old-token")
        assertFalse(prompt.visible.value)
    }

    @Test fun dismissalSurvivesRestartAndFailedWriteLeavesTheChoiceAvailable() {
        val vault = Vault()
        val prompt = PremiumProtectionPrompt(vault)
        assertTrue(prompt.begin("binding", 100_000))
        prompt.recordCandidate("first-token", "binding", 100_000)
        prompt.verified("first-token")

        vault.failWrites = true
        assertFalse(prompt.dismiss())
        assertTrue(prompt.visible.value)
        vault.failWrites = false
        assertTrue(prompt.dismiss())

        val afterRestart = PremiumProtectionPrompt(vault)
        assertFalse(afterRestart.visible.value)
        assertFalse(afterRestart.begin("binding", 200_000))
        afterRestart.verified("first-token")
        assertFalse(afterRestart.visible.value)
    }
}
