// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism

internal const val MAX_PINE_FILE = 12 * 1024 * 1024
internal fun checkPine() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException("Processing canceled")
}

internal class PineData private constructor(val bytes: ByteArray, val mime: String) {
    val size get() = bytes.size
    companion object {
        fun fromBytes(bytes: ByteArray, mime: String) = PineData(bytes.copyOf(),mime)
    }
}

internal data class PineFile(val name: String, val document: PineData, val text: String? = null, val fit: Boolean = false) {
    val bytes get() = document.size
    fun discard() { document.bytes.fill(0) }
}
