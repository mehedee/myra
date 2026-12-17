package com.mehedee.myra.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.LocalContentColor
import com.mehedee.myra.tv.ui.theme.LocalReducedMotion
import com.mehedee.myra.tv.ui.theme.MyraColors

/** Which OK presses started on this element. A press that began elsewhere must not click it. */
private class Press {
  var down = false
  var long = false
}

/**
 * The one focus treatment: scale up over 150 ms with a 2 dp white ring and no shadow.
 * OK is [onClick], long OK or Menu is [onLongClick], Play/Pause is [onPlayKey].
 *
 * The scale is drawn inside the focus target, so focus bounds (and with them scroll positions)
 * do not move while it animates.
 */
@Composable
fun FocusSurface(
  onClick: () -> Unit,
  description: String,
  shape: Shape,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onPlayKey: (() -> Unit)? = null,
  focusedScale: Float = 1.08f,
  containerColor: Color = Color.Transparent,
  focusedContainerColor: Color = containerColor,
  contentColor: Color = MyraColors.text,
  focusedContentColor: Color = contentColor,
  content: @Composable BoxScope.() -> Unit,
) {
  var focused by remember { mutableStateOf(false) }
  val press = remember { Press() }
  val scale = animateFloatAsState(
    targetValue = if (focused) focusedScale else 1f,
    animationSpec = if (LocalReducedMotion.current) snap() else tween(150, easing = FastOutSlowInEasing),
    label = "focusScale",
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
        .graphicsLayer {
          scaleX = scale.value
          scaleY = scale.value
        }
        .clip(shape)
        .background(if (focused) focusedContainerColor else containerColor)
        .then(if (focused) Modifier.border(2.dp, MyraColors.focusRing, shape) else Modifier),
    ) {
      CompositionLocalProvider(LocalContentColor provides if (focused) focusedContentColor else contentColor) {
        content()
      }
    }
  }
}
