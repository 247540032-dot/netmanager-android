package com.example.networkmanager.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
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

object LocalAiEngine {
    private const val TAG = "LocalAiEngine"
    private const val PREFS_NAME = "netmanager_local_ai"
    private const val KEY_MODEL_PATH = "selected_model_path"
    private const val KEY_MODEL_NAME = "selected_model_name"

    private var nativeLibAvailable = false

    init {
        nativeLibAvailable = try {
            System.loadLibrary("netmanager_ai")
            true
        } catch (t: UnsatisfiedLinkError) {
            Log.e(TAG, "netmanager_ai native kutuphanesi yuklenemedi", t)
            false
        }
    }

    private val _state = MutableStateFlow(LocalAiState())
    val state: StateFlow<LocalAiState> = _state.asStateFlow()

    // C++ llama_jni.cpp ile birebir eşleşen JNI imzaları
    private external fun nativeLoadModel(modelPath: String, nThreads: Int, nCtx: Int): Boolean
    private external fun nativeIsLoaded(): Boolean
    private external fun nativeUnload()
    private external fun nativeGenerate(prompt: String, maxTokens: Int, temperature: Float): String

    fun isNativeReady(): Boolean = nativeLibAvailable

    fun getSavedModelInfo(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_MODEL_PATH, "") ?: ""
        val name = prefs.getString(KEY_MODEL_NAME, "Model seçilmedi") ?: "Model seçilmedi"
        return name to path
    }

    private fun saveModelInfo(context: Context, name: String, path: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODEL_NAME, name)
            .putString(KEY_MODEL_PATH, path)
            .apply()
    }

    private fun resolveDisplayName(context: Context, uri: Uri, fallback: String): String {
        if (fallback.isNotBlank()) return fallback
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else {
                        null
                    }
                } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
        }
    }

    /**
     * Cihaz hafızasından seçilen .gguf dosyasını uygulamanın kendi iç klasörüne kopyalar
     * ve doğrudan C++ motoruna yükler. (OnePlus 15 için varsayılan 6 çekirdek, 2048 bağlam)
     */
    suspend fun importAndLoadModel(
        context: Context,
        uri: Uri,
        displayName: String = "",
        nThreads: Int = 6,
        nCtx: Int = 2048
    ): Boolean = withContext(Dispatchers.IO) {
        val resolvedName = resolveDisplayName(context, uri, displayName)

        if (!nativeLibAvailable) {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = resolvedName,
                lastError = "Yerel AI kütüphanesi (netmanager_ai) derlemede eksik."
            )
            return@withContext false
        }

        _state.value = LocalAiState(
            status = LocalAiStatus.LOADING,
            modelName = resolvedName,
            lastError = null
        )

        try {
            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val safeName = resolvedName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "model.gguf" }
            val targetFile = File(modelsDir, safeName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(1024 * 64)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: run {
                _state.value = LocalAiState(
                    status = LocalAiStatus.ERROR,
                    modelName = resolvedName,
                    lastError = "Seçilen dosya okunamadı."
                )
                return@withContext false
            }

            saveModelInfo(context, resolvedName, targetFile.absolutePath)
            return@withContext loadModelFromPath(targetFile.absolutePath, resolvedName, nThreads, nCtx)
        } catch (e: Exception) {
            Log.e(TAG, "Model ice aktarma hatasi", e)
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = resolvedName,
                lastError = e.message ?: "Model kopyalanırken hata oluştu."
            )
            return@withContext false
        }
    }

    suspend fun loadSavedModel(
        context: Context,
        nThreads: Int = 6,
        nCtx: Int = 2048
    ): Boolean = withContext(Dispatchers.IO) {
        val (name, path) = getSavedModelInfo(context)
        if (path.isBlank() || !File(path).exists()) {
            _state.value = LocalAiState(
                status = LocalAiStatus.UNLOADED,
                modelName = "Model seçilmedi",
                modelPath = ""
            )
            return@withContext false
        }
        loadModelFromPath(path, name, nThreads, nCtx)
    }

    suspend fun loadModelFromPath(
        path: String,
        displayName: String = File(path).name,
        nThreads: Int = 6,
        nCtx: Int = 2048
    ): Boolean = withContext(Dispatchers.IO) {
        if (!nativeLibAvailable) {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = displayName,
                modelPath = path,
                lastError = "netmanager_ai kütüphanesi yüklü değil."
            )
            return@withContext false
        }

        _state.value = LocalAiState(
            status = LocalAiStatus.LOADING,
            modelName = displayName,
            modelPath = path,
            lastError = null
        )

        val ok = try {
            nativeLoadModel(path, nThreads, nCtx)
        } catch (e: Exception) {
            Log.e(TAG, "nativeLoadModel hatasi", e)
            false
        }

        if (ok) {
            _state.value = LocalAiState(
                status = LocalAiStatus.READY,
                modelName = displayName,
                modelPath = path,
                lastError = null
            )
        } else {
            _state.value = LocalAiState(
                status = LocalAiStatus.ERROR,
                modelName = displayName,
                modelPath = path,
                lastError = "Model belleğe yüklenemedi. Dosyanın geçerli bir .gguf olduğundan emin ol."
            )
        }
        ok
    }

    suspend fun generate(
        prompt: String,
        maxTokens: Int = 256,
        temperature: Float = 0.2f
    ): String = withContext(Dispatchers.IO) {
        if (!nativeLibAvailable) return@withContext "HATA: Yerel AI motoru bulunamadı."
        if (!nativeIsLoaded()) return@withContext "HATA: Önce bir .gguf modeli seçip yükleyin."

        val current = _state.value
        _state.value = current.copy(status = LocalAiStatus.GENERATING, lastError = null)

        val result = try {
            nativeGenerate(prompt, maxTokens, temperature).trim()
        } catch (e: Exception) {
            Log.e(TAG, "nativeGenerate hatasi", e)
            "HATA: ${e.message ?: "Yanıt üretilirken hata oluştu."}"
        }

        _state.value = current.copy(
            status = if (nativeIsLoaded()) LocalAiStatus.READY else LocalAiStatus.UNLOADED,
            lastError = null
        )
        result
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        if (nativeLibAvailable) {
            try {
                nativeUnload()
            } catch (e: Exception) {
                Log.e(TAG, "nativeUnload hatasi", e)
            }
        }
        val current = _state.value
        _state.value = current.copy(status = LocalAiStatus.UNLOADED, lastError = null)
    }
}
