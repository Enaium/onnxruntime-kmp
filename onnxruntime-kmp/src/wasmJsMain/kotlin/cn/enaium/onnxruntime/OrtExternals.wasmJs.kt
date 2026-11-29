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
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package cn.enaium.onnxruntime

import kotlin.js.Promise

/**
 * External declarations for the `onnxruntime-web` npm package, typed for
 * Kotlin/Wasm. Loosely typed values travel as [JsAny] and are accessed
 * through the js() helpers in OnnxRuntime.wasmJs.kt.
 */

/** `ort.env` — the global ONNX Runtime web environment configuration. */
@JsName("env")
internal external val ortEnv: OrtEnvConfig

internal external interface OrtEnvConfig : JsAny {
    var logLevel: String
    val versions: OrtEnvVersions
}

internal external interface OrtEnvVersions : JsAny {
    val common: String
    val web: String?
}

/** `ort.Tensor` — constructs a CPU tensor. */
@JsName("Tensor")
internal external class OrtTensor(type: String, data: JsAny?, dims: JsAny?) : JsAny {
    val dims: JsAny?
    val type: String
    val data: JsAny?
}

/** `ort.InferenceSession` — created asynchronously via its static `create`. */
@JsName("InferenceSession")
internal external class OrtInferenceSession : JsAny {
    val inputNames: JsAny?
    val outputNames: JsAny?
    fun run(
        feeds: JsAny?,
        fetches: JsAny? = definedExternally,
        options: JsAny? = definedExternally,
    ): Promise<JsAny?>

    fun release(): Promise<JsAny?>

    companion object {
        fun create(model: String, options: JsAny? = definedExternally): Promise<OrtInferenceSession>

        fun create(model: JsAny?, options: JsAny? = definedExternally): Promise<OrtInferenceSession>
    }
}

