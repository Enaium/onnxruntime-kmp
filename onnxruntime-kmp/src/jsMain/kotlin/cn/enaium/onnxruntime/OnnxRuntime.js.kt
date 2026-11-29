/*
 * Copyright (c) 2026 Enaium
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package cn.enaium.onnxruntime

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.Promise
import org.khronos.webgl.*

/**
 * JS implementation backed by the official `onnxruntime-web` npm package
 * (wasm execution provider). Every ONNX Runtime operation is a JavaScript
 * promise, so [createSession] and [Session.run] suspend.
 */

/** Awaits a JavaScript promise from a suspend function. */
internal suspend fun <T> Promise<T>.await(): T = suspendCoroutine { continuation ->
    then(
        { continuation.resume(it) },
        { continuation.resumeWithException(it) },
    )
}

/** Creates an empty plain JavaScript object (a `dynamic` bag of fields). */
internal fun newObject(): dynamic = js("({})")

internal fun LogLevel.toOrtWeb(): String = when (this) {
    LogLevel.VERBOSE -> "verbose"
    LogLevel.INFO -> "info"
    LogLevel.WARNING -> "warning"
    LogLevel.ERROR -> "error"
    LogLevel.FATAL -> "fatal"
}

internal fun GraphOptimizationLevel.toOrtWeb(): String = when (this) {
    GraphOptimizationLevel.DISABLE_ALL -> "disabled"
    GraphOptimizationLevel.ENABLE_BASIC -> "basic"
    GraphOptimizationLevel.ENABLE_EXTENDED -> "extended"
    GraphOptimizationLevel.ENABLE_ALL -> "all"
}

/**
 * The `ort.env` singleton has no lifecycle, so the environment is only a
 * configuration view; [close] is a no-op.
 */
internal class JsEnv internal constructor() : Env {
    override val version: String
        get() = ortEnv.versions.web ?: ortEnv.versions.common

    override fun close() = Unit
}

actual fun createEnv(logLevel: LogLevel, logId: String): Env {
    ortEnv.logLevel = logLevel.toOrtWeb()
    return JsEnv()
}

/** Collects the session options and translates them at [createSession] time. */
internal class JsSessionOptions : SessionOptions {
    internal var intraOpThreads: Int? = null
    internal var interOpThreads: Int? = null
    internal var optimizationLevel: GraphOptimizationLevel? = null
    internal var logLevel: LogLevel? = null
    internal val extraEntries = LinkedHashMap<String, String>()

    override fun setIntraOpNumThreads(threads: Int) {
        intraOpThreads = threads
    }

    override fun setInterOpNumThreads(threads: Int) {
        interOpThreads = threads
    }

    override fun setGraphOptimizationLevel(level: GraphOptimizationLevel) {
        optimizationLevel = level
    }

    override fun setSessionLogLevel(level: LogLevel) {
        logLevel = level
    }

    override fun addConfigEntry(key: String, value: String) {
        extraEntries[key] = value
    }

    override fun close() = Unit

    internal fun toSessionOptions(): dynamic {
        val options = newObject()
        intraOpThreads?.let { options.intraOpNumThreads = it }
        interOpThreads?.let { options.interOpNumThreads = it }
        optimizationLevel?.let { options.graphOptimizationLevel = it.toOrtWeb() }
        logLevel?.let { options.logSeverityLevel = it.value }
        if (extraEntries.isNotEmpty()) {
            val extra = newObject()
            for ((key, value) in extraEntries) extra[key] = value
            options.extra = extra
        }
        return options
    }
}

actual fun createSessionOptions(): SessionOptions = JsSessionOptions()

/**
 * [setTerminate] is honoured for runs started afterwards; ort-web has no way
 * to interrupt an already running inference through its options object.
 */
internal class JsRunOptions : RunOptions {
    internal var terminateRequested = false

    override fun setTerminate() {
        terminateRequested = true
    }

    override fun unsetTerminate() {
        terminateRequested = false
    }

    override fun close() = Unit

    internal fun toRunOptions(): dynamic {
        val options = newObject()
        if (terminateRequested) options.terminate = true
        return options
    }
}

actual fun createRunOptions(): RunOptions = JsRunOptions()

internal class JsSession internal constructor(
    internal val session: OrtInferenceSession,
) : Session {
    override val inputNames: List<String> get() = session.inputNames.toList()

    override val outputNames: List<String> get() = session.outputNames.toList()

    override suspend fun run(
        inputs: Map<String, Tensor>,
        outputs: Set<String>,
        runOptions: RunOptions?,
    ): Map<String, Tensor> {
        require(inputs.isNotEmpty()) { "At least one input is required" }

        val feeds = newObject()
        for ((name, tensor) in inputs) feeds[name] = tensor.toOrtTensor()

        val ortRunOptions = (runOptions as? JsRunOptions)?.toRunOptions()
        val results = if (ortRunOptions != null) {
            session.run(feeds, undefined, ortRunOptions).await<dynamic>()
        } else {
            session.run(feeds).await<dynamic>()
        }

        val converted = LinkedHashMap<String, Tensor>(outputs.size)
        for (name in session.outputNames) {
            if (name in outputs) {
                @Suppress("UNCHECKED_CAST")
                converted[name] = (results[name] as OrtTensor).toTensor()
            }
        }
        return converted
    }

    override fun close() {
        // release() resolves asynchronously; a failure here is best-effort
        // and must not crash the process with an unhandled rejection.
        session.release().catch { }
    }
}

internal fun Tensor.toOrtTensor(): OrtTensor {
    val dims = shape.map { it.toInt() }.toTypedArray()
    return when (this) {
        is FloatTensor -> {
            val data = Float32Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("float32", data, dims)
        }
        is DoubleTensor -> {
            val data = Float64Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("float64", data, dims)
        }
        is LongTensor -> {
            val data = JsBigInt64Array(this.data.size)
            for (i in this.data.indices) data[i] = jsBigInt(this.data[i].toString())
            OrtTensor("int64", data, dims)
        }
        is IntTensor -> {
            val data = Int32Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("int32", data, dims)
        }
        is StringTensor -> OrtTensor("string", data, dims)
    }
}

internal fun OrtTensor.toTensor(): Tensor {
    val shape = dims.map { it.toLong() }.toLongArray()
    return when (type) {
        "float32" -> {
            val data = data as Float32Array
            FloatTensor(shape, FloatArray(data.length) { data[it] })
        }
        "float64" -> {
            val data = data as Float64Array
            DoubleTensor(shape, DoubleArray(data.length) { data[it] })
        }
        "int64" -> {
            val data = data as JsBigInt64Array
            LongTensor(shape, LongArray(data.length) { data[it].toString().toLong() })
        }
        "int32" -> {
            val data = data as Int32Array
            IntTensor(shape, IntArray(data.length) { data[it] })
        }
        "string" -> StringTensor(shape, data as Array<String>)
        else -> throw OnnxRuntimeException(-1, "Unsupported output tensor type '$type'")
    }
}

private fun ByteArray.toJsBytes(): Uint8Array {
    val out = Uint8Array(size)
    for (i in indices) out[i] = this[i]
    return out
}

actual suspend fun createSession(env: Env, modelPath: String, options: SessionOptions?): Session {
    val ortOptions = (options as? JsSessionOptions)?.toSessionOptions()
    val session = if (ortOptions != null) {
        OrtInferenceSession.create(modelPath, ortOptions).await()
    } else {
        OrtInferenceSession.create(modelPath).await()
    }
    return JsSession(session)
}

actual suspend fun createSession(env: Env, model: ByteArray, options: SessionOptions?): Session {
    val ortOptions = (options as? JsSessionOptions)?.toSessionOptions()
    val bytes = model.toJsBytes()
    val session = if (ortOptions != null) {
        OrtInferenceSession.create(bytes, ortOptions).await()
    } else {
        OrtInferenceSession.create(bytes).await()
    }
    return JsSession(session)
}
