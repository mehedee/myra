package com.mehedee.myra.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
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

/**
 * Paint outside the clipped artwork. Neither layout nor scroll bounds change on focus. The stroke,
 * the corner radius and the sizes are built once per size; [visible] is read only while drawing, so
 * a focus change redraws the ring and does not rebuild it.
 */
private fun Modifier.focusRing(shape: Shape, visible: () -> Boolean) = drawWithCache {
  val width = Layout.ring.toPx()
  val inset = Layout.ringSpace.toPx() - width / 2
  val outline = shape.createOutline(size, layoutDirection, this)
  val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
  val stroke = Stroke(width)
  val corner = CornerRadius(radius + inset)
  val origin = Offset(-inset, -inset)
  val ringSize = Size(size.width + 2 * inset, size.height + 2 * inset)
  onDrawBehind {
    if (visible()) drawRoundRect(MyraColors.focusRing, origin, ringSize, corner, style = stroke)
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
  /**
   * Growth of the focused element, anchored at its bottom centre, so it rises and widens and
   * whatever sits below it stays put. 1 keeps the size. "Remove animations" also keeps it.
   */
  focusScale: Float = 1f,
  content: @Composable BoxScope.() -> Unit,
) {
  var focused by remember { mutableStateOf(false) }
  val press = remember { Press() }
  // Read only while drawing: the fade composes nothing.
  val fill = animateColorAsState(
    targetValue = if (focused) focusedContainerColor else containerColor,
    animationSpec = if (LocalReducedMotion.current) snap() else tween(Motion.focus, easing = FastOutSlowInEasing),
    label = "focusFill",
  )
  val reduced = LocalReducedMotion.current
  val scale by animateFloatAsState(
    targetValue = if (focused && focusScale > 1f && !reduced) focusScale else 1f,
    animationSpec = tween(Motion.focus, easing = FastOutSlowInEasing),
    label = "focusScale",
  )
  Box(
    modifier
      .zIndex(if (focused) 1f else 0f)
      .then(
        if (focusScale > 1f) Modifier.graphicsLayer {
          scaleX = scale
          scaleY = scale
          transformOrigin = TransformOrigin(.5f, 1f)
        } else Modifier,
      )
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
        .focusRing(shape) { focused }
        .clip(shape)
        .drawBehind { if (fill.value.alpha > 0f) drawRect(fill.value) },
    ) {
      CompositionLocalProvider(LocalContentColor provides if (focused) focusedContentColor else contentColor) {
        content()
      }
    }
  }
}
