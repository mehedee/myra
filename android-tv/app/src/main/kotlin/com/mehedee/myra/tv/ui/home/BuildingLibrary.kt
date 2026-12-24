package com.mehedee.myra.tv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.ProgressBar
import com.mehedee.myra.tv.ui.model.LibraryBuild
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import com.mehedee.myra.tv.ui.theme.Spacing
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay

/** How long Home may be unready before it says why. A launch with a saved Home never gets there. */
internal const val BUILDING_GRACE_MILLIS = 400L

/**
 * Home before anything is ready to draw: no saved rows and no saved catalogue. A blank screen for a
 * moment, then [BuildingLibrary] if a build is under way. The rail stays usable beside it.
 */
@Composable
internal fun LoadingHome() {
  val source = LocalShell.current.source
  val build by remember(source) { source.libraryBuild() }.collectAsStateWithLifecycle(null)
  val indexing by remember(source) { source.indexingStatus() }.collectAsStateWithLifecycle(null)
  var waited by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    delay(BUILDING_GRACE_MILLIS)
    waited = true
  }
  val current = build
  if (waited && current != null) BuildingLibrary(current, indexing) else Box(Modifier.fillMaxSize())
}

/**
 * The first launch after an install or update. Reading the library takes a while on a slow TV,
 * so this says what is happening and how far it has got. The next launch skips it.
 */
@Composable
fun BuildingLibrary(build: LibraryBuild, indexing: String? = null) {
  // It stays for a while, so the page that follows must not take the focus from the rail.
  val shell = LocalShell.current
  LaunchedEffect(shell) { if (shell.railFocused) shell.entering = false }
  val numbers = remember { NumberFormat.getIntegerInstance(Locale.US) }
  val line = if (build.total > 0) {
    "Reading ${numbers.format(build.done)} of ${numbers.format(build.total)} titles"
  } else {
    "Getting ready…"
  }
  Column(
    Modifier.fillMaxSize().padding(start = Layout.contentStart, end = Layout.safeX).testTag("building")
      .semantics { contentDescription = "Building your library. $line" },
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(MyraIcons.mark, null, Modifier.size(54.dp, 46.dp), tint = Color.Unspecified)
    Spacer(Modifier.height(Spacing.l))
    Text("Building your library…", style = MyraType.headline, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.s))
    Text(line, style = MyraType.body, color = MyraColors.text2, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.m))
    ProgressBar(build.fraction ?: 0f, Modifier.width(360.dp), height = 6)
    Spacer(Modifier.height(Spacing.l))
    Text(
      "This only happens once. Next time Home opens straight away.",
      Modifier.widthIn(max = 460.dp), style = MyraType.label, color = MyraColors.text3, textAlign = TextAlign.Center,
    )
    if (indexing != null) {
      Spacer(Modifier.height(Spacing.m))
      Text(
        indexing,
        Modifier.clip(MyraShapes.pill).background(MyraColors.surfaceRaised).padding(horizontal = 10.dp, vertical = 2.dp),
        style = MyraType.caption, color = MyraColors.text2,
      )
    }
  }
}
