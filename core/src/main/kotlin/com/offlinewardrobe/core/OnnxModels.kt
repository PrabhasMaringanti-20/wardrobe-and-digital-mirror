package com.offlinewardrobe.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.hypot

/**
 * Runs both networks on this device with ONNX Runtime. Nothing is downloaded or sent.
 * The library itself comes from the app (Android) or the tests (desktop), so this file only compiles against it.
 */
class OnnxModels(segmenter: ByteArray, classifier: ByteArray, threads: Int = 4) : VisionModels {
    private val environment = OrtEnvironment.getEnvironment()
    private val segment: OrtSession
    private val classify: OrtSession

    init {
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.addConfigEntry("session.intra_op.allow_spinning", "0") // Waiting threads sleep, which saves battery.
            segment = environment.createSession(segmenter, options)
            classify = try { environment.createSession(classifier, options) } catch (e: Exception) { segment.close(); throw e }
        }
    }

    override fun segment(rgb: FloatArray, seeds: List<Seed>): FloatArray {
        val side = VisionModels.SIDE
        val input = FloatArray(side * side * 4)
        for (i in 0 until side * side) {
            input[i * 4] = rgb[i * 3]; input[i * 4 + 1] = rgb[i * 3 + 1]; input[i * 4 + 2] = rgb[i * 3 + 2]
        }
        // The fourth channel is a map of dots showing where the owner, or the finder, tapped.
        for (s in seeds) {
            val cx = s.x * side
            val cy = s.y * side
            for (y in (cy - DOT).toInt().coerceAtLeast(0)..(cy + DOT).toInt().coerceAtMost(side - 1)) {
                for (x in (cx - DOT).toInt().coerceAtLeast(0)..(cx + DOT).toInt().coerceAtMost(side - 1)) {
                    if (hypot(x - cx, y - cy) <= DOT) input[(y * side + x) * 4 + 3] = 1f
                }
            }
        }
        return run(segment, input, longArrayOf(1, side.toLong(), side.toLong(), 4))
    }

    override fun classify(item: Picture): FloatArray {
        val side = VisionModels.CLASS_SIDE
        val p = item.scaled(side, side).pixels
        // The network was trained on 0..255 and scales the values itself.
        val input = FloatArray(side * side * 3) { (p[it / 3] shr (16 - 8 * (it % 3)) and 255).toFloat() }
        return run(classify, input, longArrayOf(1, side.toLong(), side.toLong(), 3))
    }

    private fun run(session: OrtSession, input: FloatArray, shape: LongArray): FloatArray =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val out = (result[0] as OnnxTensor).floatBuffer
                FloatArray(out.remaining()).also(out::get)
            }
        }

    override fun close() {
        segment.close()
        classify.close()
    }

    private companion object { const val DOT = 6f }
}
