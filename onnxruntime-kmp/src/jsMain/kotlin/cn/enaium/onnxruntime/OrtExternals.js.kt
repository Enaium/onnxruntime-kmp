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

@file:JsModule("onnxruntime-web")
@file:JsNonModule

package cn.enaium.onnxruntime

import kotlin.js.Promise

/**
 * External declarations for the `onnxruntime-web` npm package. Only the
 * surface used by the bindings is declared; loosely typed values travel as
 * [dynamic].
 *
 * The standard JS typed arrays (Float32Array etc.) come from the Kotlin
 * stdlib's `org.khronos.webgl` declarations.
 */

/** `ort.env` — the global ONNX Runtime web environment configuration. */
@JsName("env")
internal external val ortEnv: OrtEnvConfig

internal external interface OrtEnvConfig {
    var logLevel: String
    val versions: OrtEnvVersions
}

internal external interface OrtEnvVersions {
    val common: String
    val web: String?
}

/** `ort.Tensor` — constructs a CPU tensor. */
@JsName("Tensor")
internal external class OrtTensor(type: String, data: dynamic, dims: Array<Int>) {
    val dims: Array<Int>
    val type: String
    val data: dynamic
}

/** `ort.InferenceSession` — created asynchronously via its static `create`. */
@JsName("InferenceSession")
internal external class OrtInferenceSession {
    val inputNames: Array<String>
    val outputNames: Array<String>
    fun run(
        feeds: dynamic,
        fetches: dynamic = definedExternally,
        options: dynamic = definedExternally,
    ): Promise<dynamic>

    fun release(): Promise<Unit>

    companion object {
        fun create(model: dynamic, options: dynamic = definedExternally): Promise<OrtInferenceSession>
    }
}

/**
 * `BigInt(string)` — builds the JS BigInt values int64 tensors store.
 */
@JsName("BigInt")
internal external fun jsBigInt(value: String): dynamic

/**
 * JS `BigInt64Array` element storage (int64 tensors); not part of the
 * stdlib's `org.khronos.webgl` declarations.
 */
@JsName("BigInt64Array")
internal external class JsBigInt64Array(length: Int) {
    val length: Int
    operator fun get(index: Int): dynamic
    operator fun set(index: Int, value: dynamic)
}
