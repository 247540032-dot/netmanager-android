package com.example.networkmanager.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class LocalAiStatus {
    UNLOADED,
    LOADING,
    READY,
    GENERATING,
    ERROR
}

data class LocalAiState(
    val status: LocalAiStatus = LocalAiStatus.UNLOADED,
    val modelName: String = "Model seçilmedi",
    val modelPath: String = "",
    val lastError: String? = null
)

interface TokenStreamCallback {
    fun onToken(token: String)
}

object LocalAiEngine {
    private const val PREFS_NAME = "netmanager_local_ai"
    private const val KEY_MODEL_PATH = "model_path"
    private const val KEY_MODEL_NAME = "model_name"

    private var nativeLibraryLoaded = false

    private val _state = MutableStateFlow(LocalAiState())
    val state: StateFlow<LocalAiState> = _state.asStateFlow()

    init {
        nativeLibraryLoaded = try {
            System.loadLibrary("netmanager_ai")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isNativeReady(): Boolean = nativeLibraryLoaded

    private external fun nativeLoadModel(modelPath: String, nThreads: Int, nCtx: Int): Boolean
    private external fun nativeIsLoaded(): Boolean
    private external fun nativeStop()
    private external fun nativeUnload()
    private external fun nativeGenerate(prompt: String, maxTokens: Int, temperature: Float): String
    private external fun nativeGenerateStream(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        callback: TokenStreamCallback?
    ): String

    fun getSavedModelInfo(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val name = prefs.getString(KEY_MODEL_NAME, "") ?: ""
        val path = prefs.getString(KEY_MODEL_PATH, "") ?: ""
        return name to path
    }

    private fun saveModelInfo(context: Context, name: String, path: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODEL_NAME, name)
            .putString(KEY_MODEL_PATH, path)
            .apply()
    }

    private fun queryFileName(context: Context, uri: Uri): String {
        var name = "model.gguf"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }

    suspend fun importAndLoadModel(
        context: Context,
        uri: Uri,
        nThreads: Int = 4,
        nCtx: Int = 512
    ): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLibraryLoaded) {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                lastError = "Yerel AI motoru (libnetmanager_ai.so) yüklenemedi."
            )
            return@withContext false
        }

        val fileName = queryFileName(context, uri)
        _state.value = LocalAiState(
            status = LocalAiStatus.LOADING,
            modelName = fileName,
            lastError = null
        )

        try {
            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val destFile = File(modelsDir, fileName)

            if (!destFile.exists() || destFile.length() == 0L) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Seçilen dosya okunamadı.")
            }

            val ok = nativeLoadModel(destFile.absolutePath, nThreads, nCtx)
            if (ok) {
                saveModelInfo(context, fileName, destFile.absolutePath)
                _state.value = LocalAiState(
                    status = LocalAiStatus.READY,
                    modelName = fileName,
                    modelPath = destFile.absolutePath,
                    lastError = null
                )
                true
            } else {
                _state.value = LocalAiState(
                    status = LocalAiStatus.ERROR,
                    modelName = fileName,
                    lastError = "Model belleğe yüklenemedi."
                )
                false
            }
        } catch (e: Exception) {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = fileName,
                lastError = e.message ?: "Model kopyalama hatası."
            )
            false
        }
    }

    suspend fun loadSavedModel(
        context: Context,
        nThreads: Int = 4,
        nCtx: Int = 512
    ): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLibraryLoaded) return@withContext false
        val (name, path) = getSavedModelInfo(context)
        if (path.isBlank() || !File(path).exists()) return@withContext false

        _state.value = LocalAiState(
            status = LocalAiStatus.LOADING,
            modelName = name.ifBlank { File(path).name },
            modelPath = path,
            lastError = null
        )

        val ok = nativeLoadModel(path, nThreads, nCtx)
        if (ok) {
            _state.value = LocalAiState(
                status = LocalAiStatus.READY,
                modelName = name.ifBlank { File(path).name },
                modelPath = path,
                lastError = null
            )
        } else {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = name.ifBlank { File(path).name },
                lastError = "Kayıtlı model yüklenemedi."
            )
        }
        ok
    }

    suspend fun generate(
        prompt: String,
        maxTokens: Int = 128,
        temperature: Float = 0.3f
    ): String = withContext(Dispatchers.IO) {
        if (!nativeLibraryLoaded || !nativeIsLoaded()) {
            return@withContext "Yerel AI modeli yüklü değil."
        }
        val prev = _state.value
        _state.value = prev.copy(status = LocalAiStatus.GENERATING, lastError = null)
        try {
            nativeGenerate(prompt, maxTokens, temperature).trim()
        } catch (e: Exception) {
            "Hata: ${e.message}"
        } finally {
            _state.value = prev.copy(status = LocalAiStatus.READY)
        }
    }

    suspend fun generateStream(
        prompt: String,
        maxTokens: Int = 128,
        temperature: Float = 0.3f,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        if (!nativeLibraryLoaded || !nativeIsLoaded()) {
            return@withContext "Yerel AI modeli yüklü değil."
        }
        val prev = _state.value
        _state.value = prev.copy(status = LocalAiStatus.GENERATING, lastError = null)
        val buffer = StringBuilder()
        try {
            val cb = object : TokenStreamCallback {
                override fun onToken(token: String) {
                    buffer.append(token)
                    onPartialText(buffer.toString())
                }
            }
            val finalText = nativeGenerateStream(prompt, maxTokens, temperature, cb).trim()
            finalText.ifBlank { buffer.toString().trim() }
        } catch (e: Exception) {
            "Hata: ${e.message}"
        } finally {
            _state.value = prev.copy(status = LocalAiStatus.READY)
        }
    }

    fun stopGeneration() {
        if (nativeLibraryLoaded) {
            nativeStop()
        }
    }

    fun unload() {
        if (nativeLibraryLoaded) {
            nativeUnload()
        }
        _state.value = LocalAiState(status = LocalAiStatus.UNLOADED)
    }
}
