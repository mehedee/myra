package com.mehedee.myra.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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

/** A loading card: grey, without shimmer. */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier) = SkeletonBlock(modifier.size(PosterSize))

/** Page skeleton: a title block and two rows of grey cards. */
@Composable
fun PageSkeleton(start: androidx.compose.ui.unit.Dp = Layout.contentStart) {
  Column(Modifier.fillMaxSize().padding(start = start, top = 72.dp)) {
    SkeletonBlock(Modifier.width(320.dp).height(40.dp))
    Spacer(Modifier.height(Spacing.m))
    SkeletonBlock(Modifier.width(420.dp).height(64.dp))
    Spacer(Modifier.height(Spacing.xxl))
    repeat(2) {
      Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) { repeat(6) { SkeletonCard() } }
      Spacer(Modifier.height(Spacing.xl))
    }
  }
}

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
    modifier.fillMaxSize().padding(start = Layout.contentStart, end = Layout.safeX),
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
fun EmptyState(
  icon: ImageVector,
  title: String,
  message: String,
  action: String,
  onAction: () -> Unit,
  modifier: Modifier = Modifier,
  buttonModifier: Modifier = Modifier,
) = Message(icon, title, message, action, onAction, modifier, buttonModifier)

@Composable
fun ErrorState(
  message: String,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  buttonModifier: Modifier = Modifier,
) = Message(MyraIcons.info, "Something went wrong", message, "Retry", onRetry, modifier, buttonModifier)
