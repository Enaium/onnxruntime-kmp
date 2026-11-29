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

import cn.enaium.onnxruntime.createEnv

fun main() {
    // Kotlin/Native rejects suspend entry points, so the shared body runs
    // through awaitTest, which blocks on the JVM and native targets. The js
    // and wasmJs targets compile this without an executable and never run it.
    awaitTest {
        val modelPath = resolveModelPath()
        val env = createEnv()
        println("ONNX Runtime ${env.version}")

        // A hand-drawn "3".
        val pixels = FloatArray(28 * 28)
        val rows = listOf(
            "  #############  ",
            " ##############  ",
            " #############   ",
            " ####            ",
            " ####            ",
            " ####            ",
            " ######          ",
            " ############    ",
            " ##############  ",
            "      #########  ",
            "            ###  ",
            "            ###  ",
            "           ####  ",
            "          ####   ",
            " #############   ",
            " ##############  ",
        )
        for (y in rows.indices) {
            val row = rows[y]
            for (x in row.indices) {
                if (row[x] == '#') pixels[(y + 6) * 28 + (x + 5)] = 1.0f
            }
        }
        println(renderDigit(pixels))

        val digit = runMnistInference(modelPath, pixels)
        println("Recognized digit: $digit")
    }
}
