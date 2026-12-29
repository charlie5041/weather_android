package com.charlie.weather.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * 離線語音辨識：Android 13 起可以查手機上的離線辨識支不支援台灣華語，並請系統下載語言模型。
 * 下載好之後語音輸入改用手機上的辨識器，不需要網路；沒下載或手機不支援時照常上網辨識。
 */
object OfflineVoice {
    enum class Status { Checking, Unsupported, Available, Downloading, Installed, Failed }

    /** 台灣華語在不同辨識服務裡的寫法 */
    private val languages = listOf("zh-TW", "cmn-Hant-TW", "zh-Hant-TW")

    /** 這支手機可以用離線辨識（Android 13 以上，且有離線辨識服務） */
    fun supported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun match(list: List<String>): String? =
        list.firstOrNull { tag -> languages.any { it.equals(tag, ignoreCase = true) } }

    private fun intent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)

    /** 查離線台灣華語的狀態；回傳狀態與辨識服務用的語言代碼。要在主執行緒呼叫。 */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun check(context: Context, onResult: (Status, String?) -> Unit) {
        val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrElse {
            onResult(Status.Unsupported, null)
            return
        }
        recognizer.checkRecognitionSupport(
            intent("zh-TW"),
            ContextCompat.getMainExecutor(context),
            object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    recognizer.destroy()
                    val installed = match(support.installedOnDeviceLanguages)
                    val pending = match(support.pendingOnDeviceLanguages)
                    val available = match(support.supportedOnDeviceLanguages)
                    when {
                        installed != null -> onResult(Status.Installed, installed)
                        pending != null -> onResult(Status.Downloading, pending)
                        available != null -> onResult(Status.Available, available)
                        else -> onResult(Status.Unsupported, null)
                    }
                }

                override fun onError(error: Int) {
                    recognizer.destroy()
                    onResult(Status.Unsupported, null)
                }
            },
        )
    }

    /**
     * 請系統下載語言模型。Android 14 起回報進度與結果；Android 13 只能排入下載，
     * 完成與否要回到設定頁時再查一次。要在主執行緒呼叫。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun download(context: Context, language: String, progress: (Int) -> Unit, onDone: (Status) -> Unit) {
        val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrElse {
            onDone(Status.Failed)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            recognizer.triggerModelDownload(
                intent(language),
                ContextCompat.getMainExecutor(context),
                object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) = progress(completedPercent)
                    override fun onSuccess() {
                        recognizer.destroy()
                        onDone(Status.Installed)
                    }

                    override fun onScheduled() {
                        recognizer.destroy()
                        onDone(Status.Downloading)
                    }

                    override fun onError(error: Int) {
                        recognizer.destroy()
                        onDone(Status.Failed)
                    }
                },
            )
        } else {
            val ok = runCatching { recognizer.triggerModelDownload(intent(language)) }.isSuccess
            recognizer.destroy()
            onDone(if (ok) Status.Downloading else Status.Failed)
        }
    }
}
