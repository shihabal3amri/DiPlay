package com.shilapi.xcertplay

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shilapi.xcertplay.mfi.MfiProtocolMajorResult
import com.shilapi.xcertplay.mfi.MfiSelfCheck
import com.shilapi.xcertplay.mfi.MfiSelfCheckResult
import com.shilapi.xcertplay.transport.LinuxI2cTransport
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var status by mutableStateOf<DiagnosticStatus>(DiagnosticStatus.Idle)
    private var appNight by mutableStateOf(true)
    private var stopObservingAppearance: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appNight = resolveAppNightNow()
        enableEdgeToEdge()
        setContent {
            val palette = DiPlayPalette.of(appNight)
            val background = Color(palette.background)
            val surface = Color(palette.surface)
            val primaryText = Color(palette.primaryText)
            val secondaryText = Color(palette.secondaryText)
            val accent = Color(palette.accent)
            val onAccent = Color(palette.onAccent)
            val idle = status !is DiagnosticStatus.Running
            var devicePath by remember { mutableStateOf("/dev/i2c-1") }
            val shape = RoundedCornerShape(8.dp)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(background)
                    .systemBarsPadding(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BasicText(
                        text = "Board I2C diagnostic",
                        style = TextStyle(color = primaryText, fontSize = 20.sp, fontWeight = FontWeight.Medium),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicText(
                            text = "Linux I2C device",
                            style = TextStyle(color = secondaryText, fontSize = 12.sp),
                        )
                        BasicTextField(
                            value = devicePath,
                            onValueChange = { devicePath = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(surface, shape)
                                .border(1.dp, if (idle) accent else secondaryText, shape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            singleLine = true,
                            enabled = idle,
                            textStyle = TextStyle(color = primaryText, fontSize = 15.sp),
                            cursorBrush = SolidColor(accent),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(if (idle) accent else surface)
                            .clickable(enabled = idle) { runSelfCheck(devicePath) }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            text = "Run MFi self-check",
                            style = TextStyle(
                                color = if (idle) onAccent else secondaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    BasicText(
                        text = status.message(),
                        style = TextStyle(color = primaryText, fontSize = 14.sp),
                    )
                    BasicText(
                        text = "CH341 requires deployment-specific VID/PID configuration.",
                        style = TextStyle(color = secondaryText, fontSize = 13.sp),
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        appNight = resolveAppNightNow()
        stopObservingAppearance?.invoke()
        stopObservingAppearance = AppAppearanceRuntime.observeHost {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) appNight = resolveAppNightNow()
            }
        }
    }

    override fun onPause() {
        stopObservingAppearance?.invoke()
        stopObservingAppearance = null
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun runSelfCheck(devicePath: String) {
        status = DiagnosticStatus.Running
        executor.execute {
            val next = try {
                LinuxI2cTransport.open(devicePath).use { MfiSelfCheck(it).run() }
                    .let { DiagnosticStatus.Result(it) }
            } catch (error: LinkageError) {
                DiagnosticStatus.Failure(error.message ?: "I2C native library is unavailable")
            } catch (error: Exception) {
                DiagnosticStatus.Failure(error.message ?: error.javaClass.simpleName)
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) status = next
            }
        }
    }
}

private sealed class DiagnosticStatus {
    data object Idle : DiagnosticStatus()
    data object Running : DiagnosticStatus()
    data class Result(val selfCheck: MfiSelfCheckResult) : DiagnosticStatus()
    data class Failure(val message: String) : DiagnosticStatus()

    fun message(): String = when (this) {
        Idle -> "Idle"
        Running -> "Running…"
        is Failure -> "Failed: $message"
        is Result -> {
            val chip = selfCheck.chip ?: return if (selfCheck.discovery.interrupted) {
                "MFi scan interrupted"
            } else {
                "Found: none"
            }
            val major = when (val result = chip.protocolMajor) {
                is MfiProtocolMajorResult.Value -> "%d".format(result.major)
                is MfiProtocolMajorResult.MfiFailure -> result.error.message ?: result.error.javaClass.simpleName
                is MfiProtocolMajorResult.TransportFailure -> result.error.message ?: result.error.javaClass.simpleName
            }
            "Found: 0x%02X; device version: 0x%02X; protocol major (raw): %s".format(
                chip.address7Bit,
                chip.deviceVersion,
                major,
            )
        }
    }
}
