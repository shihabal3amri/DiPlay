package com.shilapi.xcertplay.update

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildIntegrityTest {
    private val expected = "a".repeat(64)

    @Test fun expectedCertificateIsOfficial() {
        assertEquals(
            UpdateSecurityEvidence.OFFICIAL,
            BuildIntegrity.classify(listOf(expected), expected),
        )
    }

    @Test fun differentCertificateIsUntrusted() {
        assertEquals(
            UpdateSecurityEvidence(
                UpdateSecurityTrust.UNTRUSTED,
                listOf("certificate_mismatch"),
            ),
            BuildIntegrity.classify(listOf("b".repeat(64)), expected),
        )
    }

    @Test fun unavailableAndMultipleSignersAreReportedSeparately() {
        assertEquals(
            UpdateSecurityEvidence(
                UpdateSecurityTrust.UNKNOWN,
                listOf("certificate_unavailable"),
            ),
            BuildIntegrity.classify(emptyList(), expected),
        )
        assertEquals(
            UpdateSecurityEvidence(
                UpdateSecurityTrust.UNTRUSTED,
                listOf("multiple_signers"),
            ),
            BuildIntegrity.classify(listOf(expected, "b".repeat(64)), expected),
        )
    }
}
