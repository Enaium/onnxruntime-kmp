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

package cn.enaium.onnxruntime.example

// The js target of the example runs on Node.js, so environment and file
// access go through the node globals and the "fs" builtin module.

@JsName("process")
private external object NodeProcess {
    val env: dynamic
}

@JsModule("fs")
@JsNonModule
private external object NodeFs {
    fun existsSync(path: String): Boolean
    fun readFileSync(path: String): dynamic
}

private fun jsUndefined(): dynamic = js("undefined")

internal actual fun envVar(name: String): String? {
    val value: dynamic = NodeProcess.env[name]
    if (value === null || value === jsUndefined()) return null
    return value.toString()
}

internal actual fun fileExists(path: String): Boolean = NodeFs.existsSync(path)

internal actual fun readFile(path: String): ByteArray {
    val buffer: dynamic = NodeFs.readFileSync(path)
    val out = ByteArray(buffer.length as Int)
    for (i in out.indices) out[i] = buffer[i]
    return out
}
