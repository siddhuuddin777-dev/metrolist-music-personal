/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.glyph

import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.lang.reflect.Proxy
import kotlin.math.roundToInt

const val GLYPH_BAR_LED_COUNT = 63

/**
 * Clean abstraction over the Nothing Phone (4a) 63-LED Glyph Bar SDK.
 * Safely compiles and operates as a no-op when glyph-matrix-sdk-2.0.aar is absent from androidApp/libs/.
 */
interface GlyphBarVisualizer {
    val sdkAvailable: Boolean
    val isActive: StateFlow<Boolean>

    fun start(context: Context)

    fun renderSpectrum(levels: FloatArray)

    fun stop()
}

/**
 * Maps normalized audio spectrum/amplitude levels into 63 LED brightness intensities (0..4095)
 * centered symmetrically on the Nothing Phone (4a) Glyph Bar.
 */
object GlyphBarFrameMapper {
    fun mapToLeds(
        spectrum: FloatArray,
        ledCount: Int = GLYPH_BAR_LED_COUNT,
        maxBrightness: Int = 4095,
    ): IntArray {
        val output = IntArray(ledCount)
        if (spectrum.isEmpty() || ledCount <= 0) return output
        val center = (ledCount - 1) / 2f
        val maxDist = center.coerceAtLeast(1f)
        for (i in 0 until ledCount) {
            val normalizedDist = kotlin.math.abs(i - center) / maxDist
            val bandIndex = (normalizedDist * (spectrum.size - 1)).roundToInt().coerceIn(0, spectrum.lastIndex)
            val level = spectrum[bandIndex].coerceIn(0f, 1f)
            output[i] = (level * maxBrightness).roundToInt().coerceIn(0, maxBrightness)
        }
        return output
    }

    /**
     * Pools arbitrary spectrum levels into 6 normalized energy bands (A1..A6) for the
     * Nothing Phone (4a) Glyph Bar (glyph-matrix-sdk-2.0.aar, DEVICE_25111).
     */
    fun mapTo6BandEnergy(
        spectrum: FloatArray,
        maxBrightness: Int = 4095,
    ): IntArray {
        val bands = IntArray(6)
        if (spectrum.isEmpty()) return bands
        val size = spectrum.size
        for (b in 0 until 6) {
            val start = (b * size) / 6
            val end = (((b + 1) * size) / 6).coerceAtLeast(start + 1).coerceAtMost(size)
            var peak = 0f
            for (i in start until end) {
                val v = spectrum[i].coerceIn(0f, 1f)
                if (v > peak) peak = v
            }
            bands[b] = (peak * maxBrightness).roundToInt().coerceIn(0, maxBrightness)
        }
        return bands
    }
}

/**
 * Reflection-backed bridge for Nothing's Glyph SDK so builds succeed identically with or without
 * androidApp/libs/glyph-matrix-sdk-2.0.aar present. Probes Phone (4a) GlyphMatrixManager first,
 * then falls back to legacy GlyphManager.
 */
class ReflectiveGlyphBarVisualizer : GlyphBarVisualizer {
    private val isMatrixSdk: Boolean
    private val managerClass: Class<*>?

    init {
        val matrixCls = runCatching { Class.forName("com.nothing.ketchum.GlyphMatrixManager") }.getOrNull()
        if (matrixCls != null) {
            isMatrixSdk = true
            managerClass = matrixCls
        } else {
            isMatrixSdk = false
            managerClass =
                runCatching { Class.forName("com.nothing.ketchum.GlyphManager") }
                    .recoverCatching { Class.forName("com.nothing.glyph.GlyphManager") }
                    .getOrNull()
        }
    }

    private val _isActive = MutableStateFlow(false)
    override val isActive: StateFlow<Boolean> = _isActive.asStateFlow()
    override val sdkAvailable: Boolean get() = managerClass != null

    @Volatile
    private var managerInstance: Any? = null

    @Volatile
    private var connected: Boolean = false

    @Volatile
    private var requestedStart: Boolean = false

    override fun start(context: Context) {
        val cls = managerClass ?: run {
            _isActive.value = false
            return
        }
        if (requestedStart && (connected || managerInstance != null)) return
        requestedStart = true
        val invoked =
            runCatching {
                val getInstance = cls.getMethod("getInstance", Context::class.java)
                val mgr = getInstance.invoke(null, context.applicationContext) ?: return
                managerInstance = mgr
                val callbackClass =
                    cls.declaredClasses.firstOrNull { it.simpleName == "Callback" }
                        ?: runCatching { Class.forName("${cls.name}\$Callback") }.getOrNull()
                if (callbackClass != null) {
                    val proxy =
                        Proxy.newProxyInstance(
                            callbackClass.classLoader,
                            arrayOf(callbackClass),
                        ) { _, method, args ->
                            when (method.name) {
                                "onServiceConnected" -> {
                                    if (!requestedStart) return@newProxyInstance null
                                    connected = true
                                    runCatching {
                                        if (isMatrixSdk) {
                                            // Register Nothing Phone (4a) DEVICE_25111 when constant exists.
                                            val glyphCls = runCatching { Class.forName("com.nothing.ketchum.Glyph") }.getOrNull()
                                            val deviceConst = glyphCls?.fields?.firstOrNull { it.name == "DEVICE_25111" }?.get(null) as? String
                                            cls.getMethod("register", String::class.java).invoke(mgr, deviceConst ?: "25111")
                                        } else {
                                            cls.getMethod("openSession").invoke(mgr)
                                            val targetPkg = (args?.firstOrNull() as? ComponentName)?.packageName ?: context.packageName
                                            cls.getMethod("register", String::class.java).invoke(mgr, targetPkg)
                                        }
                                    }
                                    _isActive.value = true
                                }

                                "onServiceDisconnected" -> {
                                    connected = false
                                    _isActive.value = false
                                }
                            }
                            null
                        }
                    cls.getMethod("init", callbackClass).invoke(mgr, proxy)
                }
                true
            }.onFailure {
                Timber.tag("GlyphBar").w(it, "Nothing Glyph SDK unavailable; falling back to no-op")
            }.getOrDefault(false)
        if (!invoked) {
            requestedStart = false
            managerInstance = null
            connected = false
            _isActive.value = false
        }
        // Async callback sets _isActive = true when onServiceConnected fires.
    }

    override fun renderSpectrum(levels: FloatArray) {
        if (!_isActive.value) return
        val mgr = managerInstance ?: return
        val payload =
            if (isMatrixSdk) GlyphBarFrameMapper.mapTo6BandEnergy(levels)
            else GlyphBarFrameMapper.mapToLeds(levels)
        runCatching {
            val method =
                if (isMatrixSdk) {
                    mgr.javaClass.methods.firstOrNull {
                        (it.name == "setMatrixFrame" || it.name == "setFrameColors") && it.parameterTypes.size == 1
                    }
                } else {
                    mgr.javaClass.methods.firstOrNull {
                        it.name == "setFrameColors" && it.parameterTypes.size == 1
                    }
                }
            method?.invoke(mgr, payload)
        }
    }

    override fun stop() {
        requestedStart = false
        val mgr = managerInstance
        managerInstance = null
        connected = false
        _isActive.value = false
        if (mgr != null) {
            runCatching { mgr.javaClass.getMethod("closeSession").invoke(mgr) }
            runCatching { mgr.javaClass.getMethod("unInit").invoke(mgr) }
        }
    }
}

/**
 * Shared singleton queried by ExoPlaybackPlayer's AudioOffloadEligibility so ExoPlayer
 * uses low-power Audio Offload whenever the Glyph Bar visualizer is off and automatically
 * switches off offload only when the visualizer is actively running.
 */
object GlyphBarVisualizerController {
    private val delegate: GlyphBarVisualizer = ReflectiveGlyphBarVisualizer()
    private val _testOverride = MutableStateFlow<Boolean?>(null)
    private val _isActivelyRunning = MutableStateFlow(false)
    val isActivelyRunning: StateFlow<Boolean> = _isActivelyRunning.asStateFlow()

    val isSdkAvailable: Boolean get() = delegate.sdkAvailable

    fun syncActiveState() {
        _isActivelyRunning.value = _testOverride.value ?: delegate.isActive.value
    }

    fun delegateActiveFlow(): StateFlow<Boolean> = delegate.isActive

    fun setActive(
        context: Context,
        enabled: Boolean,
        isPlaying: Boolean,
    ) {
        val shouldRun = enabled && isPlaying
        if (shouldRun) {
            delegate.start(context)
        } else {
            delegate.stop()
        }
        syncActiveState()
    }

    fun updateSpectrum(levels: FloatArray) {
        if (_isActivelyRunning.value) {
            delegate.renderSpectrum(levels)
        }
    }

    fun stop() {
        delegate.stop()
        syncActiveState()
    }

    internal fun setActivelyRunningForTest(running: Boolean) {
        _testOverride.value = running
        _isActivelyRunning.value = running
    }

    internal fun clearTestOverride() {
        _testOverride.value = null
        syncActiveState()
    }
}
