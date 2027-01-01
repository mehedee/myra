package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing
import kotlin.math.max

@Composable
private fun Message(
  icon: ImageVector,
  title: String,
  message: String,
  action: String,
  onAction: () -> Unit,
  modifier: Modifier,
  buttonModifier: Modifier,
) {
  Column(
    modifier.fillMaxSize().padding(start = Layout.safeX, end = Layout.safeX),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(icon, null, Modifier.size(48.dp), tint = MyraColors.text3)
    Spacer(Modifier.height(Spacing.l))
    Text(title, style = MyraType.headline, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.s))
    Text(message, Modifier.widthIn(max = 460.dp), style = MyraType.body, color = MyraColors.text2, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.xl))
    PillButton(action, onAction, buttonModifier)
  }
}

@Composable
fun ErrorState(
  message: String,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  buttonModifier: Modifier = Modifier,
) = Message(MyraIcons.info, "Something went wrong", message, "Retry", onRetry, modifier, buttonModifier)
