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

/*
 * Compatibility shims for glibc symbols that are newer than the Kotlin/Native
 * Linux sysroot (glibc 2.19 on x64, 2.25 on arm64). They let the modern
 * libstdc++.a we embed for the static ONNX Runtime link stay self-contained
 * instead of requiring glibc 2.36 on the consumer machine.
 *
 * No libc headers are used, so this file compiles with any clang for the
 * target architectures, e.g.:
 *
 *   clang --target=x86_64-unknown-linux-gnu  -O2 -fPIC -c linux_compat.c -o x86_64/linux_compat.o
 *   ar rcs x86_64/libortshims.a x86_64/linux_compat.o
 *   clang --target=aarch64-unknown-linux-gnu -O2 -fPIC -c linux_compat.c -o aarch64/linux_compat.o
 *   ar rcs aarch64/libortshims.a aarch64/linux_compat.o
 */

typedef unsigned long size_t;
typedef unsigned int uint32_t;

/*
 * libstdc++ reads this to skip locking on single-threaded startup. Keeping it
 * 0 selects the safe multi-threaded paths.
 */
char __libc_single_threaded = 0;

long syscall(long number, ...);

#if defined(__x86_64__)
#define SYS_getrandom 318
#elif defined(__aarch64__)
#define SYS_getrandom 278
#endif

/* glibc 2.25+ (used by std::random_device). */
int getentropy(void *buffer, size_t length) {
    unsigned char *bytes = (unsigned char *)buffer;
    size_t done = 0;
    while (done < length) {
        long n = syscall(SYS_getrandom, bytes + done, length - done, 0u);
        if (n == -4 /* EINTR */) continue;
        if (n <= 0) return -1;
        done += (size_t)n;
    }
    return 0;
}

/* glibc 2.36+ (used by std::random_device). */
uint32_t arc4random(void) {
    uint32_t value = 0;
    getentropy(&value, sizeof(value));
    return value;
}
