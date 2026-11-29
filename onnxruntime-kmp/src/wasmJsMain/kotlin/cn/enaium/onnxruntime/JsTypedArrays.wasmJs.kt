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

import kotlin.js.JsAny
import kotlin.js.JsName

/**
 * JS typed-array globals used for tensor data. They must live outside the
 * `@file:JsModule` file: a module-level JsModule makes every external in the
 * file resolve against that package's exports instead of the globals.
 */

/** JS `Float32Array` element storage. */
@JsName("Float32Array")
internal external class JsFloat32Array(length: Int) : JsAny

/** JS `Float64Array` element storage. */
@JsName("Float64Array")
internal external class JsFloat64Array(length: Int) : JsAny

/** JS `Int32Array` element storage. */
@JsName("Int32Array")
internal external class JsInt32Array(length: Int) : JsAny

/**
 * JS `BigInt64Array` element storage (int64 tensors); element access goes
 * through `Long`, which maps to JS BigInt on Kotlin/Wasm.
 */
@JsName("BigInt64Array")
internal external class JsBigInt64Array(length: Int) : JsAny

/** JS `Uint8Array` byte storage for in-memory models. */
@JsName("Uint8Array")
internal external class JsUint8Array(length: Int) : JsAny
