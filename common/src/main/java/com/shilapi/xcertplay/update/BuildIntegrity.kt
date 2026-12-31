package com.shilapi.xcertplay.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.shilapi.xcertplay.host.BuildConfig
import java.security.MessageDigest

internal data class UpdateSecurityEvidence(
    val trust: UpdateSecurityTrust,
    val reasons: List<String>,
) {
    companion object {
        val OFFICIAL = UpdateSecurityEvidence(UpdateSecurityTrust.OFFICIAL, emptyList())
    }
}

/**
 * Proves that the installed APK uses the expected application signing certificate.
 * The digest is generated into BuildConfig so CI can rotate the signing identity without
 * changing source, while a casually repackaged APK does not inherit the official value.
 */
internal object BuildIntegrity {
    fun evidence(context: Context): UpdateSecurityEvidence =
        classify(signingCertificateSha256(context, context.packageName))

    fun classify(
        certificateSha256: List<String>,
        expected: String = BuildConfig.OFFICIAL_SIGNING_CERT_SHA256,
    ): UpdateSecurityEvidence {
        if (certificateSha256.isEmpty()) {
            return UpdateSecurityEvidence(
                UpdateSecurityTrust.UNKNOWN,
                listOf("certificate_unavailable"),
            )
        }
        if (certificateSha256.size != 1) {
            return UpdateSecurityEvidence(
                UpdateSecurityTrust.UNTRUSTED,
                listOf("multiple_signers"),
            )
        }
        return if (certificateSha256.single().equals(expected, ignoreCase = true)) {
            UpdateSecurityEvidence.OFFICIAL
        } else {
            UpdateSecurityEvidence(
                UpdateSecurityTrust.UNTRUSTED,
                listOf("certificate_mismatch"),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun signingCertificateSha256(context: Context, packageName: String): List<String> {
        val signatures = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                context.packageManager
                    .getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo
                    ?.apkContentsSigners
            } else {
                context.packageManager
                    .getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                    .signatures
            }
        }.getOrNull().orEmpty()
        return signatures.map { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
        }.sorted()
    }
}
