package com.example.data.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Zero-dependency, lightweight PDF text extractor running strictly on `Dispatchers.IO`.
 * Extracts text from uncompressed and FlateDecode-compressed PDF content streams without
 * adding multi-megabyte third-party PDF SDKs (keeping APK < 20 MB and 4 GB RAM safe).
 */
object PdfTextExtractor {

    private const val MAX_OUTPUT_CHARS = 3_500
    private const val MAX_INFLATE_BYTES = 512 * 1024

    suspend fun extractText(pdfBytes: ByteArray): String = withContext(Dispatchers.IO) {
        if (pdfBytes.isEmpty()) return@withContext ""
        val raw = String(pdfBytes, Charsets.ISO_8859_1)
        val extracted = StringBuilder()

        // 1. Scan direct text blocks (BT ... ET) for uncompressed PDFs
        appendTextOperators(raw, extracted)

        // 2. Scan FlateDecode / zlib streams for compressed PDF text objects
        if (extracted.length < MAX_OUTPUT_CHARS) {
            var searchFrom = 0
            while (extracted.length < MAX_OUTPUT_CHARS) {
                val streamStart = raw.indexOf("stream", searchFrom)
                if (streamStart == -1) break
                var dataStart = streamStart + 6
                if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\r'.code.toByte()) dataStart++
                if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) dataStart++

                val streamEnd = raw.indexOf("endstream", dataStart)
                if (streamEnd == -1 || streamEnd <= dataStart) break

                val inflated = tryInflate(pdfBytes, dataStart, streamEnd - dataStart)
                if (inflated != null) {
                    appendTextOperators(inflated, extracted)
                }
                searchFrom = streamEnd + 9
            }
        }

        extracted.toString()
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
            .take(MAX_OUTPUT_CHARS)
    }

    private fun tryInflate(source: ByteArray, offset: Int, length: Int): String? {
        if (length <= 2 || offset + length > source.size) return null
        return try {
            val inflater = Inflater()
            try {
                inflater.setInput(source, offset, length)
                val out = ByteArrayOutputStream(minOf(length * 2, MAX_INFLATE_BYTES))
                val buf = ByteArray(8192)
                var total = 0
                while (!inflater.finished() && total < MAX_INFLATE_BYTES) {
                    val count = inflater.inflate(buf)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                        total += count
                    }
                }
                out.toString(Charsets.ISO_8859_1.name())
            } finally {
                inflater.end()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun appendTextOperators(content: String, out: StringBuilder) {
        var idx = 0
        val len = content.length
        while (idx < len && out.length < MAX_OUTPUT_CHARS) {
            val bt = content.indexOf("BT", idx)
            if (bt == -1) break
            val et = content.indexOf("ET", bt + 2)
            if (et == -1) break

            val block = content.substring(bt + 2, et)
            extractLiteralStrings(block, out)
            if (out.isNotEmpty() && out.last() != '\n') {
                out.append('\n')
            }
            idx = et + 2
        }
    }

    private fun extractLiteralStrings(block: String, out: StringBuilder) {
        var i = 0
        val n = block.length
        while (i < n && out.length < MAX_OUTPUT_CHARS) {
            if (block[i] == '(') {
                i++
                var depth = 1
                val token = StringBuilder()
                while (i < n && depth > 0) {
                    val ch = block[i]
                    if (ch == '\\' && i + 1 < n) {
                        val next = block[i + 1]
                        when (next) {
                            'n' -> token.append('\n')
                            'r' -> token.append('\r')
                            't' -> token.append('\t')
                            '(', ')', '\\' -> token.append(next)
                            else -> token.append(next)
                        }
                        i += 2
                    } else if (ch == '(') {
                        depth++
                        token.append(ch)
                        i++
                    } else if (ch == ')') {
                        depth--
                        if (depth > 0) token.append(ch)
                        i++
                    } else {
                        if (ch.code in 32..126 || ch == '\n' || ch == '\t') {
                            token.append(ch)
                        }
                        i++
                    }
                }
                val cleaned = token.toString()
                if (cleaned.isNotBlank()) {
                    out.append(cleaned)
                    if (!cleaned.endsWith(' ') && !cleaned.endsWith('\n')) {
                        out.append(' ')
                    }
                }
            } else {
                i++
            }
        }
    }
}
