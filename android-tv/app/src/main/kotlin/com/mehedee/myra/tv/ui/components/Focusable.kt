package com.mehedee.myra.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawscope.Stroke
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.Motion
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.tv.material3.LocalContentColor
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors

/** Which OK presses started on this element. A press that began elsewhere must not click it. */
private class Press {
  var down = false
  var long = false
}

/** Paint outside the clipped artwork. Neither layout nor scroll bounds change on focus. */
private fun Modifier.focusRing(shape: Shape) = drawWithCache {
  val width = Layout.ring.toPx()
  val inset = Layout.ringSpace.toPx() - width / 2
  val outline = shape.createOutline(size, layoutDirection, this)
  val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
  val stroke = Stroke(width)
  onDrawBehind {
    drawRoundRect(
      MyraColors.focusRing, Offset(-inset, -inset),
      Size(size.width + 2 * inset, size.height + 2 * inset),
      CornerRadius(radius + inset), style = stroke,
    )
  }
}

@Composable
fun FocusSurface(
  onClick: () -> Unit,
  description: String,
  shape: Shape,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
  containerColor: Color = Color.Transparent,
  focusedContainerColor: Color = containerColor,
  contentColor: Color = MyraColors.text,
  focusedContentColor: Color = contentColor,
  content: @Composable BoxScope.() -> Unit,
) {
  var focused by remember { mutableStateOf(false) }
  val press = remember { Press() }
  val fill by animateColorAsState(
    targetValue = if (focused) focusedContainerColor else containerColor,
    animationSpec = if (LocalReducedMotion.current) snap() else tween(Motion.focus, easing = FastOutSlowInEasing),
    label = "focusFill",
  )
  Box(
    modifier
      .zIndex(if (focused) 1f else 0f)
      .onKeyEvent { event ->
        val down = event.type == KeyEventType.KeyDown
        when (event.key) {
          Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
            if (down) {
              val repeat = event.nativeKeyEvent.repeatCount
              if (repeat == 0) {
                press.down = true
                press.long = false
              } else if (press.down && !press.long && onLongClick != null) {
                press.long = true
                onLongClick()
              }
            } else {
              if (press.down && !press.long) onClick()
              press.down = false
            }
            true
          }
          Key.MediaPlayPause, Key.MediaPlay -> {
            if (!down) onPlayKey?.invoke()
            onPlayKey != null
          }
          Key.Menu -> {
            if (!down) onLongClick?.invoke()
            onLongClick != null
          }
          else -> false
        }
      }
      .semantics(mergeDescendants = true) {
        contentDescription = description
        onClick {
          onClick()
          true
        }
        if (onLongClick != null) {
          onLongClick {
            onLongClick()
            true
          }
        }
      }
      .onFocusChanged {
        focused = it.isFocused
        if (!it.isFocused) press.down = false
      }
      .focusable(),
    propagateMinConstraints = true,
  ) {
    Box(
      Modifier
        .then(if (focused) Modifier.focusRing(shape) else Modifier)
        .clip(shape)
        .background(fill),
    ) {
      CompositionLocalProvider(LocalContentColor provides if (focused) focusedContentColor else contentColor) {
        content()
      }
    }
  }
}
