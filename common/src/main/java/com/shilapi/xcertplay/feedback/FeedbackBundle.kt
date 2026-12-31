package com.shilapi.xcertplay.feedback

import android.content.Context
import com.shilapi.xcertplay.DiagnosticArchive
import com.shilapi.xcertplay.DiagnosticEvidence
import com.shilapi.xcertplay.DiPlayPreferences
import com.shilapi.xcertplay.pioneer.PioneerDiagnosticReader
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Builds the small, redacted archive uploaded by the feedback screen. */
internal object FeedbackBundle {
    internal const val MAX_BYTES = 5L * 1024 * 1024
    private const val ARCHIVE_CONTENT_LIMIT = 4_800_000L
    private const val ENTRY_LIMIT = 2_000_000
    private const val REPORT_LIMIT = 1_500_000

    fun build(
        context: Context, meta: FeedbackMeta, output: File,
        diagnostics: (Context) -> List<PioneerDiagnosticReader.Item> = PioneerDiagnosticReader::collect,
    ): File {
        val app = context.applicationContext
        output.parentFile?.mkdirs()
        output.delete()
        val sensitive = sensitiveLiterals(app)
        val report = FeedbackReport.build(app, meta).take(REPORT_LIMIT)
        val redactedMeta = meta.copy(bundleBytes = 0, bundleSha256 = "", clientId = null).toJson()
        val feedbackJson = JSONObject(scrub(redactedMeta.toString(), sensitive)).apply {
            meta.clientId?.let { put("clientId", it) }
        }.toString(2)

        DiagnosticArchive(
            output,
            textLimit = ENTRY_LIMIT,
            totalLimit = ARCHIVE_CONTENT_LIMIT,
        ).use { archive ->
            archive.raw("feedback.json", feedbackJson.toByteArray(Charsets.UTF_8))
            archive.raw("README.txt", README.toByteArray(Charsets.UTF_8))
            archive.text("report.txt") { report }
            // Same evidence set as the QR export: app logs first, then HUD, then system text.
            DiagnosticEvidence.appendAll(app, archive, diagnostics)
        }

        verify(output)
        check(output.length() <= MAX_BYTES) { "The feedback bundle is too large" }
        return output
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sensitiveLiterals(context: Context): List<String> = buildList {
        val name = DiPlayPreferences.phoneName(context)
        if (name.isNotBlank() && name != "Your iPhone" && name.length >= 3) add(name)
        DiPlayPreferences.phoneAddress(context)?.takeIf { it.length >= 3 }?.let(::add)
    }

    private fun scrub(text: String, sensitive: List<String>): String {
        var result = text
        sensitive.forEach { literal -> result = result.replace(literal, "[device]") }
        return result
    }

    private fun verify(file: File) {
        ZipFile(file).use { zip ->
            val required = listOf("feedback.json", "report.txt", "manifest.json", "README.txt")
            required.forEach { path -> check(zip.getEntry(path) != null) { "Missing $path" } }
            zip.entries().asSequence().forEach { entry ->
                zip.getInputStream(entry).use { it.copyTo(NullOutput, 64 * 1024) }
            }
        }
    }

    private object NullOutput : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
    }

    private const val README = """DiPlay feedback bundle

This archive contains a redacted diagnostic summary, bounded DiPlay session logs, and a crash
record when one exists, plus bounded HUD settings, state and recent metadata, and read-only
system diagnostic text. HUD firmware evidence records only the current hashes of three navigation
libraries through the shared root service. See manifest.json for unavailable or size-limited evidence. HUD state/history describe
the current process; firmware.json records those hashes for diagnosis.
It does not intentionally include pairing keys, hotspot passwords,
protocol payloads, system code, installed-package inventories, phone names, Bluetooth addresses,
SSIDs or IP addresses.

The description in feedback.json is written by the person sending the feedback. The same file
includes the client ID for this DiPlay installation. Log entries are
redacted before they are added to the archive. The matching that replaces the phone name and
address runs before the archive writer.

The server keeps the bundle for 90 days. The administrator can delete it earlier.
"""
}
