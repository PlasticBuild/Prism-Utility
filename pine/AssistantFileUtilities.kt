// SPDX-License-Identifier: GPL-3.0-only
// Adapted from PlasticBuild/Ripple-AI (a130f78), December 2026.
// Prism uses direct operation selection, local files and cancelable worker threads.
package com.plasticbuild.prism

import java.io.IOException
import java.math.BigDecimal
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

/** Closed byte operations on passed original attachments. No paths, uploads or archive/document rewriting. */
internal object AssistantFileUtilities {
    const val NAME = "Local file tools"
    const val MAX_RANDOM_BYTES = 1024 * 1024
    private const val MAX_TOTAL_BYTES = 24L * 1024 * 1024
    private const val MIME = "application/octet-stream"
    enum class Operation { SPLIT_PARTS, SPLIT_BYTES, JOIN, BASE64_ENCODE, BASE64_DECODE, RANDOM_BINARY }
    data class Plan(val operation: Operation, val amount: Int = 0, val rawBytes: Boolean = false)
    internal fun valid(plan: Plan): Boolean = when (plan.operation) {
        Operation.SPLIT_PARTS -> plan.amount in 2..6
        Operation.SPLIT_BYTES -> plan.amount in 1..MAX_PINE_FILE
        Operation.JOIN, Operation.BASE64_ENCODE, Operation.BASE64_DECODE -> plan.amount == 0
        Operation.RANDOM_BINARY -> plan.amount in 1..MAX_RANDOM_BYTES
    }

    private fun originalSize(source: PineFile): Int? = source.document.size
    private fun validationError(plan: Plan, sources: List<PineFile>): String? {
        if (!valid(plan)) return "These file settings exceed the supported limits: two to six parts, 12 MB per file, or 1 MiB for random binary generation."
        if (plan.operation == Operation.RANDOM_BINARY)
            return if (sources.isEmpty()) null else "Generate a random file without attachments, so no supplied file is silently ignored."
        if (sources.isEmpty() || sources.size > 6 || sources.any { originalSize(it) == null })
            return "Attach up to six original files. Text previews and photo thumbnails cannot substitute for original file bytes."
        val sizes = sources.map { originalSize(it)!! }
        if (sizes.any { it !in 0..MAX_PINE_FILE } || sizes.sumOf { it.toLong() } > MAX_TOTAL_BYTES)
            return "Choose original files up to 12 MB each and 24 MB in total."
        if (plan.operation != Operation.JOIN && sources.size != 1) return "Attach exactly one original file for this operation."
        when (plan.operation) {
            Operation.SPLIT_PARTS -> if (sizes.single() < plan.amount) return "Each part must contain at least one byte. Choose fewer parts or a larger original."
            Operation.SPLIT_BYTES -> {
                val count = (sizes.single().toLong() + plan.amount - 1) / plan.amount
                if (count !in 2L..6L) return "Choose a smaller or larger chunk size that creates two to six nonempty parts."
            }
            Operation.JOIN -> if (sources.size < 2 || sizes.sumOf { it.toLong() } > MAX_PINE_FILE)
                return "Join two to six files in attachment order, producing a file no larger than 12 MB."
            Operation.BASE64_ENCODE -> if ((sizes.single().toLong() + 2L) / 3L * 4L > MAX_PINE_FILE)
                return "Base64 expands file size. Choose an original up to 9 MiB so its encoded text stays within 12 MB."
            else -> Unit
        }
        return null
    }

    fun execute(plan: Plan, sources: List<PineFile>): List<PineFile> = run {
        val originals = sources.toList()
        fun guard() {
            checkPine()
        }
        guard()
        validationError(plan, originals)?.let { throw IOException(it) }
        data class Output(val name: String, val bytes: ByteArray, val mime: String = MIME)
        val staged = mutableListOf<Output>()
        val attachments = mutableListOf<PineFile>()
        fun original(source: PineFile): ByteArray = source.document.bytes

        fun copy(from: ByteArray, start: Int, until: Int, into: ByteArray, offset: Int = 0) {
            var position = start
            while (position < until) {
                guard()
                val end = minOf(position + 64 * 1024, until)
                from.copyInto(into, offset + position - start, position, end)
                position = end
            }
        }
        try {
            when (plan.operation) {
                Operation.SPLIT_PARTS, Operation.SPLIT_BYTES -> {
                    val data = original(originals.single())
                    try {
                        val count = if (plan.operation == Operation.SPLIT_PARTS) plan.amount else (data.size + plan.amount - 1) / plan.amount
                        var position = 0
                        for (index in 0 until count) {
                            guard()
                            val length = if (plan.operation == Operation.SPLIT_BYTES) minOf(plan.amount, data.size - position)
                                else data.size / count + if (index < data.size % count) 1 else 0
                            val bytes = ByteArray(length)
                            // Own the buffer before a cancellable copy so finally always clears it.
                            staged += Output("${safeName(originals.single().name)}.part-${(index + 1).toString().padStart(2, '0')}-of-${count.toString().padStart(2, '0')}.part", bytes)
                            copy(data, position, position + length, bytes)
                            position += length
                        }
                    } finally { data.fill(0) }
                }
                Operation.JOIN -> {
                    val joined = ByteArray(originals.sumOf { originalSize(it)!! })
                    staged += Output("joined-${safeName(originals.first().name)}.bin", joined)
                    var offset = 0
                    for (source in originals) {
                        val data = original(source)
                        try { copy(data, 0, data.size, joined, offset); offset += data.size }
                        finally { data.fill(0) }
                    }
                }
                Operation.BASE64_ENCODE -> {
                    val data = original(originals.single())
                    try {
                        guard()
                        staged += Output("${safeName(originals.single().name)}.base64.txt", Base64.getEncoder().encode(data), "text/plain")
                    } finally { data.fill(0) }
                }
                Operation.BASE64_DECODE -> {
                    val data = original(originals.single())
                    try {
                        val normalized = StringBuilder(data.size)
                        for (index in data.indices) {
                            if (index % (64 * 1024) == 0) guard()
                            val byte = data[index].toInt() and 255
                            if (byte == 9 || byte == 10 || byte == 13 || byte == 32) continue
                            if (byte !in 33..126) throw IOException("This is not a strict Base64 text file.")
                            normalized.append(byte.toChar())
                        }
                        val value = normalized.toString()
                        if (value.length % 4 != 0 || !Regex("[A-Za-z0-9+/]*={0,2}").matches(value))
                            throw IOException("This is not a strict padded Base64 text file.")
                        val bytes = try { Base64.getDecoder().decode(value) }
                        catch (_: IllegalArgumentException) { throw IOException("This Base64 file could not be decoded.") }
                        staged += Output("${safeName(originals.single().name)}.decoded.bin", bytes)
                        if (bytes.size > MAX_PINE_FILE || Base64.getEncoder().encodeToString(bytes) != value)
                            throw IOException("This Base64 file has invalid padding or exceeds the output limit.")
                    } finally { data.fill(0) }
                }
                Operation.RANDOM_BINARY -> {
                    val bytes = ByteArray(plan.amount)
                    staged += Output("random-${plan.amount}-bytes.bin", bytes)
                    SecureRandom().nextBytes(bytes)
                }
            }
            guard()
            if (staged.size > 6 || staged.any { it.bytes.size > MAX_PINE_FILE } || staged.sumOf { it.bytes.size.toLong() } > MAX_TOTAL_BYTES)
                throw IOException("The resulting files exceed the six-file or 24 MB limit.")
            for (output in staged) {
                guard()
                attachments += PineFile(output.name, document = PineData.fromBytes(output.bytes, output.mime))
            }
            guard()
            attachments.toList()
        } catch (failure: Throwable) {
            attachments.forEach { it.discard() }; attachments.clear()
            throw failure
        } finally { staged.forEach { it.bytes.fill(0) }; staged.clear() }
    }

    private fun safeName(name: String) = name.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(100).trim('.', ' ').ifBlank { "file" }
}
