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

package cn.enaium.onnxruntime.example

import kotlin.js.JsAny
import kotlin.js.JsName
import kotlin.js.JsModule
import kotlin.js.js

// The wasmJs target of the example runs on Node.js, so environment and file
// access go through the node globals and the "fs" builtin module.

@JsName("process")
private external object NodeProcess {
    val env: JsAny?
}

@JsModule("fs")
private external object NodeFs {
    fun existsSync(path: String): Boolean
    fun readFileSync(path: String): JsAny?
}

@Suppress("UNUSED_PARAMETER")
private fun jsObjectGetStringOrUndefined(obj: JsAny?, name: String): String? =
    js("(obj[name] === undefined ? null : obj[name])")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayLength(array: JsAny?): Int = js("array.length")

@Suppress("UNUSED_PARAMETER")
private fun jsArrayGetByte(array: JsAny?, index: Int): Byte = js("array[index]")

internal actual fun envVar(name: String): String? = jsObjectGetStringOrUndefined(NodeProcess.env, name)

internal actual fun fileExists(path: String): Boolean = NodeFs.existsSync(path)

internal actual fun readFile(path: String): ByteArray {
    val buffer = NodeFs.readFileSync(path)
    val out = ByteArray(jsArrayLength(buffer))
    for (i in out.indices) out[i] = jsArrayGetByte(buffer, i)
    return out
}
