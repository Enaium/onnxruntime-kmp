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

import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.js.JsAny
import kotlin.js.JsName
import kotlin.js.Promise

/**
 * JS's `Promise` viewed as a non-parametric class: an `actual typealias` to
 * the generic [Promise] is not allowed for an expect class, so a separate
 * external class stands in for it (same trick as kotlinx-coroutines-test's
 * `TestResult`).
 */
@JsName("Promise")
public external class JsPromise

actual typealias TestHandle = JsPromise

actual fun awaitTest(block: suspend () -> Unit): TestHandle {
    val promise: Promise<JsAny?> = Promise { resolve, reject ->
        block.startCoroutine(
            object : Continuation<Unit> {
                override val context: CoroutineContext = EmptyCoroutineContext

                override fun resumeWith(result: Result<Unit>) {
                    result.fold(
                        onSuccess = { resolve(null) },
                        onFailure = { failure ->
                            // Reject with a JS Error so the test framework
                            // reports the failure message.
                            reject(jsNewError(failure.message ?: failure.toString())!!)
                        },
                    )
                }
            },
        )
    }
    return asJsPromise(promise)
}

@Suppress("UNUSED_PARAMETER")
private fun jsNewError(message: String): JsAny? = js("new Error(message)")

@Suppress("UNUSED_PARAMETER")
private fun asJsPromise(value: JsAny?): JsPromise = js("value")
