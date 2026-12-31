package com.shilapi.xcertplay.update

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UpdateReleaseLookupTest {
    private lateinit var server: HttpServer
    private lateinit var root: String

    @Before fun startServer() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        root = "http://${server.address.hostString}:${server.address.port}"
        server.executor = Executors.newSingleThreadExecutor()
        server.start()
    }

    @After fun stopServer() = server.stop(0)

    @Test fun missingChannelIsReportedWithoutFallingBackToStable() {
        server.createContext("/beta/check") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.createContext("/beta/latest") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }

        val result = UpdateReleaseLookup.latest(
            installedVersionCode = 1L,
            userAgent = "DiPlay/test",
            channel = UpdateChannel.BETA,
            openConnection = { url ->
                URL("$root/${if (url.path.endsWith("/check")) "beta/check" else "beta/latest"}").openConnection()
            },
        )

        assertTrue(result is UpdateLookupResult.ChannelUnavailable)
    }

    @Test fun newerManifestAndUpToDateAreDistinguished() {
        server.createContext("/stable/check") { exchange ->
            val body = response(manifest(versionCode = 100L)).toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val opener = { _: URL -> URL("$root/stable/check").openConnection() }

        val available = UpdateReleaseLookup.latest(99L, "DiPlay/test", UpdateChannel.STABLE, opener)
        assertTrue(available is UpdateLookupResult.Available)
        assertEquals(100L, (available as UpdateLookupResult.Available).release.versionCode)

        assertEquals(
            UpdateLookupResult.UpToDate(),
            UpdateReleaseLookup.latest(100L, "DiPlay/test", UpdateChannel.STABLE, opener),
        )
    }

    @Test fun malformedManifestFailsInsteadOfClaimingUpToDate() {
        server.createContext("/stable/check") { exchange ->
            val body = """{"schemaVersion":2,"blocked":false,"notice":null,"update":{}}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        try {
            UpdateReleaseLookup.latest(1L, "DiPlay/test", UpdateChannel.STABLE,
                openConnection = { URL("$root/stable/check").openConnection() })
            throw AssertionError("expected a malformed-manifest failure")
        } catch (_: IOException) {
        }
    }

    @Test fun missingSecurityEndpointNeverUsesAnUncheckedManifest() {
        server.createContext("/stable/check") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.createContext("/stable/latest") { exchange ->
            val body = manifest(versionCode = 101L).toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val result = UpdateReleaseLookup.latest(
            100L,
            "DiPlay/test",
            UpdateChannel.STABLE,
            openConnection = { url ->
                URL("$root/${if (url.path.endsWith("/check")) "stable/check" else "stable/latest"}").openConnection()
            },
        )
        assertEquals(UpdateLookupResult.ChannelUnavailable(), result)
    }

    @Test fun blockedResponseNeverParsesOrReturnsAnUpdate() {
        server.createContext("/stable/check") { exchange ->
            val body = """
                {
                  "schemaVersion": 2,
                  "blocked": true,
                  "notice": {
                    "id": "mock-blocked",
                    "title": "检测到非官方版本",
                    "message": "请从官方网站重新安装。",
                    "severity": "critical",
                    "display": "ALWAYS",
                    "dismissible": true
                  },
                  "update": ${manifest(versionCode = 999L)}
                }
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val blocked = UpdateReleaseLookup.latest(
            100L,
            "DiPlay/test",
            UpdateChannel.STABLE,
            openConnection = { URL("$root/stable/check").openConnection() },
        )
        assertTrue(blocked is UpdateLookupResult.Blocked)
        assertEquals("mock-blocked", (blocked as UpdateLookupResult.Blocked).securityNotice?.id)
    }

    @Test fun requestContainsCertificateEvidenceAndClientIdentity() {
        server.createContext("/stable/check") { exchange ->
            val request = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            val evidence = request.getJSONObject("evidence")
            assertEquals("official", evidence.getString("trust"))
            assertEquals(100L, evidence.getLong("versionCode"))
            assertEquals("test-client", evidence.getString("clientId"))
            assertEquals(0, evidence.getJSONArray("reasons").length())
            val body = response(null).toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val result = UpdateReleaseLookup.latest(
            installedVersionCode = 100L,
            userAgent = "DiPlay/test",
            channel = UpdateChannel.STABLE,
            openConnection = { URL("$root/stable/check").openConnection() },
            clientId = "test-client",
        )
        assertTrue(result is UpdateLookupResult.ChannelUnavailable)
    }

    @Test fun warningNoticeCanAccompanyAnAvailableUpdate() {
        server.createContext("/stable/check") { exchange ->
            val body = """
                {
                  "schemaVersion": 2,
                  "blocked": false,
                  "notice": {
                    "id": "mock-warning",
                    "title": "安装包校验提醒",
                    "message": "请谨慎使用。",
                    "severity": "warning",
                    "display": "ONCE_PER_DAY",
                    "dismissible": true
                  },
                  "update": ${manifest(versionCode = 101L)}
                }
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val result = UpdateReleaseLookup.latest(
            100L,
            "DiPlay/test",
            UpdateChannel.STABLE,
            openConnection = { URL("$root/stable/check").openConnection() },
        )
        assertTrue(result is UpdateLookupResult.Available)
        assertEquals(101L, (result as UpdateLookupResult.Available).release.versionCode)
        assertEquals("mock-warning", result.securityNotice?.id)
    }

    private fun response(update: String?) = """
        {
          "schemaVersion": 2,
          "blocked": false,
          "notice": null,
          "update": ${update ?: "null"}
        }
    """.trimIndent()

    private fun manifest(versionCode: Long) = """
        {
          "schemaVersion": 1,
          "version": "0.3.0",
          "versionCode": $versionCode,
          "artifacts": [
            {
              "name": "DiPlay-0.3.0.apk",
              "arch": "universal",
              "url": "https://dl.example.com/DiPlay-0.3.0.apk",
              "checksumsUrl": "https://dl.example.com/SHA256SUMS.txt"
            }
          ]
        }
    """.trimIndent()
}
