package com.mehedee.myra.tv.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.mehedee.myra.tv.R
import com.mehedee.myra.tv.ui.components.*
import com.mehedee.myra.tv.ui.theme.*
import kotlinx.coroutines.flow.Flow

data class SetupUiState(
  val url: String = "",
  val code: String = "",
  val status: String = "Waiting for your phone…",
  val progress: Float? = null,
  /** What the QR code holds. It may add the pairing code after `#`, which a browser never sends. */
  val qrUrl: String = url,
)

@Composable
fun SetupScreen(states: Flow<SetupUiState>, onBack: () -> Unit) {
  val state by states.collectAsStateWithLifecycle(SetupUiState(status = "Starting setup…"))
  var help by remember { mutableStateOf(false) }
  val button = remember { FocusRequester() }
  LaunchedEffect(Unit) { withFrameNanos { }; button.requestFocus() }
  BackHandler { if (help) help = false else onBack() }
  Box(Modifier.fillMaxSize().background(MyraColors.bg)) {
    Image(painterResource(R.drawable.sample_ember), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
      .05f to MyraColors.bg, .38f to MyraColors.bg.copy(.91f), .71f to MyraColors.bg.copy(.56f), 1f to MyraColors.bg.copy(.6f),
    )).background(Brush.verticalGradient(0f to MyraColors.bg.copy(.69f), .37f to Color.Transparent, .99f to MyraColors.bg)))
    Row(Modifier.padding(start = 64.dp, top = 40.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(MyraIcons.mark, null, tint = Color.Unspecified)
      Text("Myra", Modifier.padding(start = 7.dp), style = MyraType.wordmark)
    }
    Text("Open this address\non your phone", Modifier.padding(start = 64.dp, top = 113.dp),
      style = MyraType.display.copy(fontSize = 36.sp, lineHeight = 39.sp))
    Text("Use the same Wi-Fi as your TV. Scan the QR code\nor enter this address in your browser.",
      Modifier.padding(start = 66.dp, top = 219.dp), style = MyraType.body, color = MyraColors.body)
    Text(state.url, Modifier.padding(start = 66.dp, top = 281.dp).width(510.dp),
      style = MyraType.wordmark.copy(fontSize = 22.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Medium),
      color = MyraColors.selectedText, maxLines = 2)
    if (state.code.matches(Regex("[0-9]{6}"))) {
      Text("ENTER THIS CODE ON YOUR PHONE", Modifier.padding(start = 66.dp, top = 341.dp),
        style = MyraType.section, color = MyraColors.section)
      Text(state.code.chunked(3).joinToString(" "), Modifier.padding(start = 64.dp, top = 366.dp),
        style = MyraType.compact.copy(letterSpacing = 7.sp, fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold))
    }
    Column(Modifier.padding(start = 605.dp, top = 133.dp).size(259.dp)
      .background(if (help || state.url.isBlank()) MyraColors.menu else Color.White, MyraShapes.panel)
      .padding(if (help) 22.dp else 0.dp)) {
      if (help) {
        Text("Setup help", style = MyraType.title)
        Spacer(Modifier.height(16.dp))
        Text("1. Connect your phone to the TV’s Wi-Fi.\n2. Open the address on your phone.\n3. Enter the code and add your sources.",
          style = MyraType.body, color = MyraColors.body)
      } else if (state.url.isNotBlank()) PairingQr(state.qrUrl)
      else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(MyraIcons.mark, "Myra", Modifier.size(80.dp), tint = Color.Unspecified)
      }
    }
    Row(Modifier.padding(start = 67.dp, top = 449.dp), verticalAlignment = Alignment.CenterVertically) {
      PillButton(if (help) "Close help" else "Setup help", { help = !help },
        Modifier.focusRequester(button).testTag("setup:help"), MyraIcons.info)
      Column(Modifier.padding(start = 20.dp).width(390.dp)) {
        Text(state.status, style = MyraType.label, color = MyraColors.text2, maxLines = 2)
        state.progress?.let { ProgressBar(it, Modifier.padding(top = 6.dp).fillMaxWidth()) }
      }
    }
  }
}

@Composable
private fun PairingQr(url: String) {
  val matrix = remember(url) {
    QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 1, 1)
  }
  Canvas(Modifier.fillMaxSize()) {
    val unit = (size.minDimension / matrix.width).toInt().toFloat()
    // Snap to whole pixels to avoid hairlines between adjacent dark modules.
    val start = ((size.width - unit * matrix.width) / 2).toInt().toFloat()
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
      if (matrix[x, y]) drawRect(MyraColors.ink, Offset(start + x * unit, start + y * unit), Size(unit, unit))
    }
  }
}
