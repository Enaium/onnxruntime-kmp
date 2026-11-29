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

@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package cn.enaium.onnxruntime

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.Promise

/**
 * Kotlin/Wasm implementation backed by the official `onnxruntime-web` npm
 * package (wasm execution provider). Every ONNX Runtime operation is a
 * JavaScript promise, so [createSession] and [Session.run] suspend.
 *
 * The JS object/array members that travel as [JsAny] are accessed through
 * the js() helpers below, whose snippets reference their parameters by name.
 */

// ---------------------------------------------------------------------
// js() helpers: the snippet is inserted verbatim, so the identifiers in it
// must be the parameter names.
// ---------------------------------------------------------------------

@Suppress("UNUSED_PARAMETER")
private fun jsNewObject(): JsAny? = js("({})")

@Suppress("UNUSED_PARAMETER")
private fun jsNewArray(): JsAny? = js("([])")

@Suppress("UNUSED_PARAMETER")
private fun jsObjectGet(obj: JsAny?, name: String): JsAny? = js("obj[name]")

@Suppress("UNUSED_PARAMETER")
private fun jsObjectSetAny(obj: JsAny?, name: String, value: JsAny?): Unit = js("{ obj[name] = value }")

@Suppress("UNUSED_PARAMETER")
private fun jsObjectSetInt(obj: JsAny?, name: String, value: Int): Unit = js("{ obj[name] = value }")

@Suppress("UNUSED_PARAMETER")
private fun jsObjectSetString(obj: JsAny?, name: String, value: String): Unit = js("{ obj[name] = value }")

@Suppress("UNUSED_PARAMETER")
private fun jsObjectSetBoolean(obj: JsAny?, name: String, value: Boolean): Unit = js("{ obj[name] = value }")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayLength(array: JsAny?): Int = js("array.length")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayGetInt(array: JsAny?, index: Int): Int = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayGetString(array: JsAny?, index: Int): String = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayPushInt(array: JsAny?, value: Int): Unit = js("{ array.push(value) }")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayPushString(array: JsAny?, value: String): Unit = js("{ array.push(value) }")

@Suppress("UNUSED_PARAMETER")
private fun float32ArrayGet(array: JsAny?, index: Int): Float = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun float32ArraySet(array: JsAny?, index: Int, value: Float): Unit = js("{ array[index] = value }")

internal operator fun JsFloat32Array.get(index: Int): Float = float32ArrayGet(this, index)

internal operator fun JsFloat32Array.set(index: Int, value: Float) {
    float32ArraySet(this, index, value)
}

internal val JsFloat32Array.size: Int get() = jsArrayLength(this)

@Suppress("UNUSED_PARAMETER")
private fun float64ArrayGet(array: JsAny?, index: Int): Double = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun float64ArraySet(array: JsAny?, index: Int, value: Double): Unit = js("{ array[index] = value }")

internal operator fun JsFloat64Array.get(index: Int): Double = float64ArrayGet(this, index)

internal operator fun JsFloat64Array.set(index: Int, value: Double) {
    float64ArraySet(this, index, value)
}

internal val JsFloat64Array.size: Int get() = jsArrayLength(this)

@Suppress("UNUSED_PARAMETER")
private fun int32ArrayGet(array: JsAny?, index: Int): Int = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun int32ArraySet(array: JsAny?, index: Int, value: Int): Unit = js("{ array[index] = value }")

internal operator fun JsInt32Array.get(index: Int): Int = int32ArrayGet(this, index)

internal operator fun JsInt32Array.set(index: Int, value: Int) {
    int32ArraySet(this, index, value)
}

internal val JsInt32Array.size: Int get() = jsArrayLength(this)

// Long maps to JS BigInt, so no string round-trip is needed here.
@Suppress("UNUSED_PARAMETER")
private fun bigInt64ArrayGet(array: JsAny?, index: Int): Long = js("array[index]")

@Suppress("UNUSED_PARAMETER")
private fun bigInt64ArraySet(array: JsAny?, index: Int, value: Long): Unit = js("{ array[index] = value }")

internal operator fun JsBigInt64Array.get(index: Int): Long = bigInt64ArrayGet(this, index)

internal operator fun JsBigInt64Array.set(index: Int, value: Long) {
    bigInt64ArraySet(this, index, value)
}

internal val JsBigInt64Array.size: Int get() = jsArrayLength(this)

@Suppress("UNUSED_PARAMETER")
private fun uint8ArraySet(array: JsAny?, index: Int, value: Byte): Unit = js("{ array[index] = value }")

internal operator fun JsUint8Array.set(index: Int, value: Byte) {
    uint8ArraySet(this, index, value)
}

// ---------------------------------------------------------------------
// Runtime implementation
// ---------------------------------------------------------------------

/** Awaits a JavaScript promise from a suspend function. */
internal suspend fun <T : JsAny?> Promise<T>.await(): T = suspendCoroutine { continuation ->
    then<JsAny?>(
        { value ->
            continuation.resume(value)
            null
        },
        { reason ->
            continuation.resumeWithException(OnnxRuntimeException(-1, reason.toString()))
            null
        },
    )
}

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

private fun OrtInferenceSession.inputNameList(): List<String> {
    val names = inputNames ?: return emptyList()
    return List(jsArrayLength(names)) { i -> jsArrayGetString(names, i) }
}

private fun OrtInferenceSession.outputNameList(): List<String> {
    val names = outputNames ?: return emptyList()
    return List(jsArrayLength(names)) { i -> jsArrayGetString(names, i) }
}

/**
 * The `ort.env` singleton has no lifecycle, so the environment is only a
 * configuration view; [close] is a no-op.
 */
internal class WasmJsEnv internal constructor() : Env {
    override val version: String
        get() = ortEnv.versions.web ?: ortEnv.versions.common

    override fun close() = Unit
}

actual fun createEnv(logLevel: LogLevel, logId: String): Env {
    ortEnv.logLevel = logLevel.toOrtWeb()
    return WasmJsEnv()
}

/** Collects the session options and translates them at [createSession] time. */
internal class WasmJsSessionOptions : SessionOptions {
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

    internal fun toSessionOptions(): JsAny? {
        val options = jsNewObject()
        intraOpThreads?.let { jsObjectSetInt(options, "intraOpNumThreads", it) }
        interOpThreads?.let { jsObjectSetInt(options, "interOpNumThreads", it) }
        optimizationLevel?.let { jsObjectSetString(options, "graphOptimizationLevel", it.toOrtWeb()) }
        logLevel?.let { jsObjectSetInt(options, "logSeverityLevel", it.value) }
        if (extraEntries.isNotEmpty()) {
            val extra = jsNewObject()
            for ((key, value) in extraEntries) jsObjectSetString(extra, key, value)
            jsObjectSetAny(options, "extra", extra)
        }
        return options
    }
}

actual fun createSessionOptions(): SessionOptions = WasmJsSessionOptions()

/**
 * [setTerminate] is honoured for runs started afterwards; ort-web has no way
 * to interrupt an already running inference through its options object.
 */
internal class WasmJsRunOptions : RunOptions {
    internal var terminateRequested = false

    override fun setTerminate() {
        terminateRequested = true
    }

    override fun unsetTerminate() {
        terminateRequested = false
    }

    override fun close() = Unit

    internal fun toRunOptions(): JsAny? {
        val options = jsNewObject()
        if (terminateRequested) jsObjectSetBoolean(options, "terminate", true)
        return options
    }
}

actual fun createRunOptions(): RunOptions = WasmJsRunOptions()

internal class WasmJsSession internal constructor(
    internal val session: OrtInferenceSession,
) : Session {
    override val inputNames: List<String> get() = session.inputNameList()

    override val outputNames: List<String> get() = session.outputNameList()

    override suspend fun run(
        inputs: Map<String, Tensor>,
        outputs: Set<String>,
        runOptions: RunOptions?,
    ): Map<String, Tensor> {
        require(inputs.isNotEmpty()) { "At least one input is required" }

        val feeds = jsNewObject()
        for ((name, tensor) in inputs) jsObjectSetAny(feeds, name, tensor.toOrtTensor())

        val ortRunOptions = (runOptions as? WasmJsRunOptions)?.toRunOptions()
        val results = if (ortRunOptions != null) {
            session.run(feeds, null, ortRunOptions).await()
        } else {
            session.run(feeds).await()
        }

        val converted = LinkedHashMap<String, Tensor>(outputs.size)
        for (name in session.outputNameList()) {
            if (name in outputs) {
                converted[name] = (jsObjectGet(results, name) as OrtTensor).toTensor()
            }
        }
        return converted
    }

    override fun close() {
        // release() resolves asynchronously; a failure here is best-effort
        // and must not crash the process with an unhandled rejection.
        session.release().catch<JsAny?> { null }
    }
}

internal fun Tensor.toOrtTensor(): OrtTensor {
    val dims = jsNewArray()
    for (d in shape) jsArrayPushInt(dims, d.toInt())
    return when (this) {
        is FloatTensor -> {
            val data = JsFloat32Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("float32", data, dims)
        }
        is DoubleTensor -> {
            val data = JsFloat64Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("float64", data, dims)
        }
        is LongTensor -> {
            val data = JsBigInt64Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("int64", data, dims)
        }
        is IntTensor -> {
            val data = JsInt32Array(this.data.size)
            for (i in this.data.indices) data[i] = this.data[i]
            OrtTensor("int32", data, dims)
        }
        is StringTensor -> {
            val data = jsNewArray()
            for (value in this.data) jsArrayPushString(data, value)
            OrtTensor("string", data, dims)
        }
    }
}

internal fun OrtTensor.toTensor(): Tensor {
    val dimsArray = dims
    val shape = if (dimsArray == null) {
        longArrayOf()
    } else {
        LongArray(jsArrayLength(dimsArray)) { i -> jsArrayGetInt(dimsArray, i).toLong() }
    }
    return when (type) {
        "float32" -> {
            val data = data as JsFloat32Array
            FloatTensor(shape, FloatArray(data.size) { data[it] })
        }
        "float64" -> {
            val data = data as JsFloat64Array
            DoubleTensor(shape, DoubleArray(data.size) { data[it] })
        }
        "int64" -> {
            val data = data as JsBigInt64Array
            LongTensor(shape, LongArray(data.size) { data[it] })
        }
        "int32" -> {
            val data = data as JsInt32Array
            IntTensor(shape, IntArray(data.size) { data[it] })
        }
        "string" -> {
            val data = data ?: jsNewArray()
            StringTensor(shape, Array(jsArrayLength(data)) { i -> jsArrayGetString(data, i) })
        }
        else -> throw OnnxRuntimeException(-1, "Unsupported output tensor type '$type'")
    }
}

private fun ByteArray.toJsBytes(): JsUint8Array {
    val out = JsUint8Array(size)
    for (i in indices) out[i] = this[i]
    return out
}

actual suspend fun createSession(env: Env, modelPath: String, options: SessionOptions?): Session {
    val ortOptions = (options as? WasmJsSessionOptions)?.toSessionOptions()
    val session = if (ortOptions != null) {
        OrtInferenceSession.create(modelPath, ortOptions).await()
    } else {
        OrtInferenceSession.create(modelPath).await()
    }
    return WasmJsSession(session)
}

actual suspend fun createSession(env: Env, model: ByteArray, options: SessionOptions?): Session {
    val ortOptions = (options as? WasmJsSessionOptions)?.toSessionOptions()
    val bytes = model.toJsBytes()
    val session = if (ortOptions != null) {
        OrtInferenceSession.create(bytes, ortOptions).await()
    } else {
        OrtInferenceSession.create(bytes).await()
    }
    return WasmJsSession(session)
}
