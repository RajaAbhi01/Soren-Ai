package com.example.data.local

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 100% offline on-device OCR using Google ML Kit Text Recognition.
 * Extracts readable text from Gallery or Camera images strictly on `Dispatchers.IO`.
 */
object ImageOcrExtractor {

    private const val MAX_OCR_CHARS = 3_500

    suspend fun extractText(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        try {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val result = suspendCancellableCoroutine<String> { cont ->
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        val cleaned = visionText.text
                            .replace(Regex("[ \\t]+"), " ")
                            .replace(Regex("\\n{3,}"), "\n\n")
                            .trim()
                            .take(MAX_OCR_CHARS)
                        if (cont.isActive) cont.resume(cleaned)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume("")
                    }
                cont.invokeOnCancellation {
                    runCatching { recognizer.close() }
                }
            }
            runCatching { recognizer.close() }
            result
        } catch (_: Exception) {
            ""
        }
    }
}
