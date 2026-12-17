package com.mehedee.myra.tv.ui.pages

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect

/** Exists only while the viewer has explicitly requested listening. */
@Composable
internal fun VoiceInput(onText: (String) -> Unit, onEnd: (Boolean) -> Unit) {
  val context = LocalContext.current
  val text by rememberUpdatedState(onText)
  val end by rememberUpdatedState(onEnd)
  var allowed by remember {
    mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
  }
  val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
    if (it) allowed = true else end(false)
  }
  if (!allowed) {
    LaunchedEffect(Unit) {
      if (SpeechRecognizer.isRecognitionAvailable(context)) permission.launch(Manifest.permission.RECORD_AUDIO)
      else end(false)
    }
    return
  }
  LifecycleStartEffect(Unit) {
    var active = true
    val recognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
    val listener = object : RecognitionListener {
      override fun onPartialResults(results: Bundle?) {
        if (active) results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(text)
      }
      override fun onResults(results: Bundle?) {
        onPartialResults(results)
        if (active) end(true)
      }
      override fun onError(error: Int) { if (active) end(false) }
      override fun onReadyForSpeech(params: Bundle?) {}
      override fun onBeginningOfSpeech() {}
      override fun onRmsChanged(rmsdB: Float) {}
      override fun onBufferReceived(buffer: ByteArray?) {}
      override fun onEndOfSpeech() {}
      override fun onEvent(eventType: Int, params: Bundle?) {}
    }
    runCatching {
      checkNotNull(recognizer).setRecognitionListener(listener)
      recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
      })
    }.onFailure { end(false) }
    onStopOrDispose {
      active = false
      recognizer?.destroy()
      end(true)
    }
  }
}
