package com.mehedee.myra.tv.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.mehedee.myra.tv.core.InsightsPeriod
import com.mehedee.myra.tv.core.InsightsSummary
import com.mehedee.myra.tv.ui.components.ErrorState
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.PageSkeleton
import com.mehedee.myra.tv.ui.components.PillButton
import com.mehedee.myra.tv.ui.components.ReturnLabel
import com.mehedee.myra.tv.ui.model.LibraryPages
import com.mehedee.myra.tv.ui.shell.Load
import com.mehedee.myra.tv.ui.shell.LocalShell
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.PageFocus
import com.mehedee.myra.tv.ui.shell.rememberFocusMemory
import com.mehedee.myra.tv.ui.shell.rememberLoad
import com.mehedee.myra.tv.ui.shell.remembersFocus
import com.mehedee.myra.tv.ui.theme.Layout
import com.mehedee.myra.tv.ui.theme.MyraColors
import com.mehedee.myra.tv.ui.theme.MyraShapes
import com.mehedee.myra.tv.ui.theme.MyraType
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

private val chartHeight = 150.dp

/** Hours, streak and favourites from the playback history of this TV. */
@Composable
fun InsightsScreen() {
  val shell = LocalShell.current
  val library = (shell.source as? LibraryPages)?.insights ?: return
  val scope = rememberCoroutineScope()
  var period by rememberSaveable { mutableStateOf(InsightsPeriod.THIS_YEAR) }
  val (load, retry) = rememberLoad("insights:$period") { library.insights(period) }
  val memory = rememberFocusMemory("period")
  Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 56.dp, top = 30.dp)) {
    ReturnLabel("Settings")
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("Insights", Modifier.weight(1f), style = MyraType.headline)
      PillButton(period.title, {
        shell.showMenu(MenuSpec("Period", initialIndex = period.ordinal, items = InsightsPeriod.entries.map { choice ->
          MenuItem(choice.title, MyraIcons.check.takeIf { choice == period }) {
            period = choice
            shell.close(false, scope)
          }
        }))
      }, Modifier.remembersFocus(memory, "period").testTag("insights:period"))
    }
    when (load) {
      Load.Loading -> PageSkeleton(Layout.safeX)
      is Load.Failed -> ErrorState(load.message, retry)
      is Load.Ready -> if (load.value.hasHistory) Summary(load.value) else Empty()
    }
  }
  PageFocus(memory)
}

@Composable
private fun Empty() = Column(Modifier.fillMaxSize().padding(bottom = 90.dp), Arrangement.Center, Alignment.CenterHorizontally) {
  Text("No watch history yet", style = MyraType.title)
  Text(
    "Play a title and your hours, streak and favourites appear here.", Modifier.padding(top = 6.dp),
    style = MyraType.label, color = MyraColors.text2,
  )
}

@Composable
private fun Summary(summary: InsightsSummary) {
  Row(Modifier.fillMaxWidth().padding(top = 22.dp), Arrangement.spacedBy(16.dp)) {
    Fact("${InsightsSummary.hoursText(summary.hoursWatched)} h", "Hours watched")
    Fact("${summary.titlesFinished}", "Titles finished")
    Fact("${summary.currentStreakDays} ${if (summary.currentStreakDays == 1) "day" else "days"}", "Current streak")
    Fact(summary.topGenre?.name ?: "None yet", if (summary.topGenre == null) "Top genre" else "Top genre, ${summary.topGenrePercent}% of hours")
  }
  Row(Modifier.fillMaxWidth().padding(top = 28.dp), Arrangement.spacedBy(40.dp)) {
    Column(Modifier.weight(1.15f)) {
      Text("Hours per month", style = MyraType.title)
      if (summary.hoursByMonth.isEmpty()) Note("Monthly hours are shown for a single year.") else Months(summary)
    }
    Column(Modifier.weight(1f)) {
      Text("Most watched", style = MyraType.title)
      if (summary.mostWatched.isEmpty()) Note("Nothing watched in this period yet.")
      Spacer(Modifier.height(8.dp))
      summary.mostWatched.forEach { title ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(title.name, Modifier.weight(1f).padding(end = 16.dp), style = MyraType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text("${InsightsSummary.hoursText(title.hours)} h", style = MyraType.label, color = MyraColors.text2)
        }
      }
    }
  }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(top = 10.dp), style = MyraType.label, color = MyraColors.text2)

@Composable
private fun RowScope.Fact(value: String, label: String) =
  Column(Modifier.weight(1f).background(MyraColors.surface, MyraShapes.card).padding(horizontal = 18.dp, vertical = 14.dp)) {
    Text(value, style = MyraType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(label, Modifier.padding(top = 3.dp), style = MyraType.label, color = MyraColors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }

/** One bar per month, with its hours above it: there is no pointer to ask for a value. */
@Composable
private fun Months(summary: InsightsSummary) {
  val peak = summary.hoursByMonth.max().coerceAtLeast(.1)
  val spoken = summary.hoursByMonth.mapIndexedNotNull { at, hours ->
    if (hours > 0) "${Month.of(at + 1).getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${InsightsSummary.hoursText(hours)} hours" else null
  }
  Row(
    Modifier.fillMaxWidth().padding(top = 12.dp).clearAndSetSemantics { contentDescription = "Hours per month: ${spoken.joinToString()}" },
    Arrangement.spacedBy(6.dp),
  ) {
    summary.hoursByMonth.forEachIndexed { at, hours ->
      Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(chartHeight + 20.dp), Alignment.BottomCenter) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (hours > 0) Text(InsightsSummary.hoursText(hours), style = MyraType.caption, color = MyraColors.text2, maxLines = 1, softWrap = false)
            Box(
              Modifier.fillMaxWidth().height((chartHeight * (hours / peak).toFloat()).coerceAtLeast(3.dp))
                .background(if (hours > 0) MyraColors.accent else MyraColors.track, MyraShapes.badge),
            )
          }
        }
        Text(
          Month.of(at + 1).getDisplayName(TextStyle.NARROW, Locale.ENGLISH), Modifier.padding(top = 5.dp),
          style = MyraType.caption, color = MyraColors.text3,
        )
      }
    }
  }
}
