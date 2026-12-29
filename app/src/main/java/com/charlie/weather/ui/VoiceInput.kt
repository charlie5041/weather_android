package com.charlie.weather.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.charlie.weather.data.AppSettings
import com.charlie.weather.ui.theme.Palette

/** 麥克風圖示（core 圖示集沒有，照 Material 的 Mic 畫） */
val MicIcon: ImageVector by lazy {
    ImageVector.Builder("Mic", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = addPathNodes(
                "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z" +
                    "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/** 出門頁的說法範例 */
val RouteVoiceExamples = listOf("從家到公司", "去日月潭", "公司回家，騎腳踏車")

private enum class VoiceState { Listening, Error, Unavailable, NoPermission }

/** 一種辨識方式：手機上的離線辨識器，或某個辨識服務（null＝系統預設），加上語言 */
private data class VoiceAttempt(val service: ComponentName?, val language: String, val onDevice: Boolean = false)

/**
 * 依序嘗試的辨識方式：
 * 1. 已在出門設定下載離線語音：用手機上的離線辨識器，不用網路
 * 2. 系統預設的辨識服務，zh-TW（跟抱寶一樣，不要求離線；要求離線而沒有語言包會回報「語言不可用」）
 * 3. Google 的辨識服務（預設是別家時）、語言改用 cmn-Hant-TW
 */
private fun voiceAttempts(context: Context): List<VoiceAttempt> {
    val google = runCatching {
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName.startsWith("com.google.") }
            // Google App 的辨識服務排在 Speech Services 前面
            .sortedBy { if (it.packageName == "com.google.android.googlequicksearchbox") 0 else 1 }
            .map { ComponentName(it.packageName, it.name) }
    }.getOrDefault(emptyList())
    val offline = AppSettings(context).offlineVoiceLanguage
        ?.takeIf { OfflineVoice.supported(context) }
        ?.let { listOf(VoiceAttempt(null, it, onDevice = true)) }
        .orEmpty()
    return offline +
        VoiceAttempt(null, "zh-TW") +
        google.map { VoiceAttempt(it, "zh-TW") } +
        VoiceAttempt(null, "cmn-Hant-TW") +
        google.map { VoiceAttempt(it, "cmn-Hant-TW") }
}

/**
 * 語音輸入面板：邊說邊出字，停頓後自動結束，結果交給 [onResult]。
 * 用系統的語音辨識（台灣華語），手機有離線語言包時優先離線；不存錄音。
 * 背景要模糊由呼叫的畫面處理（面板打開時對自己的內容加 blur）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceSheet(
    examples: List<String>,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
    /** 「改用打字」；null 時不顯示 */
    onType: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var state by remember { mutableStateOf(VoiceState.Listening) }
    var partial by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    // 每加一就重新開始聽（「再說一次」）
    var attempt by remember { mutableIntStateOf(0) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) state = VoiceState.NoPermission
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.RECORD_AUDIO) }
    val result by rememberUpdatedState(onResult)
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    val attempts = remember { voiceAttempts(context) }
    // 目前用第幾種辨識方式；不支援語言時換下一種，全部不行再用系統的語音輸入畫面
    var method by remember { mutableIntStateOf(0) }
    val systemVoice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }
        if (text != null) {
            partial = text
            result(text)
        } else {
            state = VoiceState.Error
            message = "沒聽清楚，再說一次"
        }
    }
    fun systemVoiceIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-TW")
        .putExtra(RecognizerIntent.EXTRA_PROMPT, "說起點和目的地")

    fun useSystemVoice(): Boolean = runCatching { systemVoice.launch(systemVoiceIntent()) }.isSuccess

    DisposableEffect(granted, attempt, method) {
        if (!granted) return@DisposableEffect onDispose { }
        val current = attempts.getOrNull(method)
        if (current == null || !SpeechRecognizer.isRecognitionAvailable(context)) {
            if (!useSystemVoice()) state = VoiceState.Unavailable
            return@DisposableEffect onDispose { }
        }
        state = VoiceState.Listening
        partial = ""
        message = null
        val sr = runCatching {
            when {
                current.onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                current.service != null -> SpeechRecognizer.createSpeechRecognizer(context, current.service)
                else -> SpeechRecognizer.createSpeechRecognizer(context)
            }
        }.getOrNull()
        if (sr == null) {
            method++
            return@DisposableEffect onDispose { }
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { partial = it }
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: partial
                if (text.isBlank()) {
                    state = VoiceState.Error
                    message = "沒聽清楚，再說一次"
                } else {
                    partial = text
                    result(text)
                }
            }

            override fun onError(error: Int) {
                // 不支援語言、服務連不上：換下一種辨識方式（還沒聽到任何字時才換）
                if (partial.isEmpty() && error in setOf(12, 13, SpeechRecognizer.ERROR_CLIENT, 11)) {
                    android.util.Log.i("VoiceSheet", "recognizer $current failed with $error, trying next")
                    method++
                    return
                }
                state = VoiceState.Error
                message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "沒聽清楚，再說一次"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        "語音辨識需要網路；也可以在系統設定下載離線中文語音"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "沒有麥克風權限"
                    // ERROR_LANGUAGE_NOT_SUPPORTED、ERROR_LANGUAGE_UNAVAILABLE（Android 12）
                    12, 13 -> "這支手機的語音辨識不支援中文"
                    else -> "語音辨識出了問題，再試一次"
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, current.language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        sr.startListening(intent)
        onDispose {
            sr.cancel()
            sr.destroy()
            recognizer = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White,
        scrimColor = Palette.Scrim,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                when (state) {
                    VoiceState.Listening -> "正在聽…"
                    VoiceState.Error -> message ?: "沒聽清楚"
                    VoiceState.Unavailable -> "這支手機沒有語音辨識服務"
                    VoiceState.NoPermission -> "沒有麥克風權限，可以改用打字"
                },
                color = if (state == VoiceState.Listening) Palette.Primary else Palette.Ink2,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                partial.ifEmpty { if (state == VoiceState.Listening) "說起點和目的地" else "" },
                color = if (partial.isEmpty()) Palette.InkDisabled else Palette.Ink,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp).heightIn(min = 34.dp),
            )
            Spacer(Modifier.height(24.dp))
            MicButton(
                listening = state == VoiceState.Listening,
                onClick = {
                    when (state) {
                        VoiceState.Listening -> recognizer?.stopListening()
                        VoiceState.NoPermission -> permission.launch(Manifest.permission.RECORD_AUDIO)
                        VoiceState.Unavailable -> onType?.invoke() ?: onDismiss()
                        VoiceState.Error -> if (method >= attempts.size) {
                            if (!useSystemVoice()) state = VoiceState.Unavailable
                        } else {
                            attempt++
                        }
                    }
                },
            )
            Text(
                when (state) {
                    VoiceState.Listening -> "說完停一下就會自動結束"
                    VoiceState.Error -> "按麥克風再說一次"
                    else -> ""
                },
                color = Palette.Ink3,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 10.dp),
            )
            if (examples.isNotEmpty()) {
                Text("可以這樣說", color = Palette.Ink2, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    examples.forEach { ex ->
                        Text(
                            ex,
                            color = Color(0xFF075985),
                            fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.PrimarySoft).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SheetButton("取消", primary = false, modifier = Modifier.weight(1f), onClick = onDismiss)
                if (onType != null) SheetButton("改用打字", primary = true, modifier = Modifier.weight(1f), onClick = onType)
            }
            Text(
                if (attempts.firstOrNull()?.onDevice == true) "用手機上的離線語音辨識；不存錄音" else "由系統語音服務辨識，需要網路；不存錄音",
                color = Palette.Ink3,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

@Composable
private fun MicButton(listening: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val reduceMotion = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val pulse = if (listening && !reduceMotion) {
        rememberInfiniteTransition(label = "mic").animateFloat(
            initialValue = 1f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse",
        ).value
    } else {
        1f
    }
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        if (listening) {
            Box(Modifier.size(76.dp).scale(pulse).clip(CircleShape).background(Palette.Primary.copy(alpha = 0.18f)))
        }
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(if (listening) Palette.Primary else Palette.PrimarySoft)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = if (listening) "說完了" else "再說一次" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(MicIcon, contentDescription = null, tint = if (listening) Color.White else Palette.Primary, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun SheetButton(text: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(if (primary) Modifier.background(Palette.PrimarySoft) else Modifier.border(1.dp, Palette.Divider, RoundedCornerShape(14.dp)))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (primary) Color(0xFF075985) else Palette.Ink, fontSize = 16.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal)
    }
}
