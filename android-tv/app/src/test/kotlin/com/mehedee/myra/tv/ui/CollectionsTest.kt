@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.mehedee.myra.tv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.ui.model.CollectionShelf
import com.mehedee.myra.tv.ui.sample.SampleLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionsTest : TvTest() {
  private val source = SampleLibrary()
  private val family = "7C1D5A60-0000-4000-8000-000000000002"
  private val rainy = "7C1D5A60-0000-4000-8000-000000000001"

  private fun shelf(): CollectionShelf = runBlocking { source.collections.shelf().first() }
  private fun focusedTag(): String = rule.onNode(isFocused()).fetchSemanticsNode().config[SemanticsProperties.TestTag]

  private fun back() {
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    settle()
  }

  private fun type(tag: String, text: String) {
    press(Key.DirectionCenter)
    rule.onNodeWithTag("$tag:input").performTextReplacement(text)
    back()
  }

  private fun openPage() {
    launch(source)
    press(Key.DirectionLeft)
    press(Key.DirectionDown, 5)
    assertFocused("rail:collections")
    press(Key.DirectionCenter)
    assertFocused("collection:$rainy")
  }

  @Test
  fun theRailShowsEveryLabel() {
    launch(source)
    press(Key.DirectionLeft)
    for (label in listOf("Search", "Home", "Movies", "Series", "World", "Collections", "Settings")) {
      val bounds = rule.onNodeWithTag("rail:${label.lowercase()}").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
      assertTrue("$label ends inside the safe area", bounds.bottom / 2 <= 540 - 27)
    }
    press(Key.DirectionDown, 6)
    assertFocused("rail:settings")
    shot("rail_open")
  }

  @Test
  fun thePageListsBothKindsAndOpensOne() {
    openPage()
    shot("collections")
    press(Key.DirectionRight)
    assertFocused("collection:$family")
    press(Key.DirectionDown)
    assertTrue(focusedTag().startsWith("collection:5A1B"))
    press(Key.DirectionUp)
    press(Key.DirectionLeft)
    press(Key.DirectionLeft)
    assertFocused("rail:collections")
    press(Key.DirectionRight)
    assertFocused("collection:$rainy")
    press(Key.DirectionCenter)
    assertTrue(focusedTag().startsWith("grid:"))
    rule.onNodeWithText("Rainy evenings").assertExists()
    shot("collection_page")
    back()
    assertFocused("collection:$rainy")
  }

  @Test
  fun aTitleTakenOutLeavesFocusOnTheNextOne() {
    openPage()
    press(Key.DirectionCenter)
    val first = focusedTag()
    longPressOk()
    // Up from the first item stays in the panel; "Add to collection" is its last item.
    press(Key.DirectionDown, 14)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Add to collection").assertExists()
    assertFocused("menu:0")
    press(Key.DirectionCenter)
    assertFocused("menu:0")
    assertEquals(5, shelf().own.first { it.id == rainy }.count)
    back()
    back()
    assertTrue(focusedTag().startsWith("grid:"))
    assertFalse(focusedTag() == first)
  }

  @Test
  fun aCollectionIsMadeRenamedAndDeleted() {
    openPage()
    press(Key.DirectionUp)
    assertFocused("collections:new")
    press(Key.DirectionCenter)
    assertFocused("name:text")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("name:problem").assertExists()
    press(Key.DirectionUp)
    type("name:text", "Space")
    press(Key.DirectionDown)
    assertFocused("name:save")
    shot("collection_name")
    press(Key.DirectionCenter)
    assertFocused("collections:new")
    val made = shelf().own.last()
    assertEquals("Space", made.name)
    assertEquals(made.id, java.util.UUID.fromString(made.id).toString().uppercase())
    rule.onNodeWithTag("collection:${made.id}").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    rule.onNodeWithText("No titles yet").assertExists()
    assertFocused("collection:edit")
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithText("Delete Space?").assertExists()
    rule.onNodeWithText("no file is deleted", substring = true).assertExists()
    assertFocused("menu:0")
    shot("collection_delete")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertTrue(shelf().own.none { it.name == "Space" })
    // The page is gone with it, and the list has the focus.
    assertTrue(focusedTag(), focusedTag().startsWith("collection"))
    rule.onNodeWithText("Smart collections").assertExists()
  }

  @Test
  fun aSmartCollectionIsMadeWithPanels() {
    openPage()
    press(Key.DirectionUp)
    press(Key.DirectionRight)
    assertFocused("collections:newSmart")
    press(Key.DirectionCenter)
    assertFocused("menu:0")
    // The panel: name, the first rule, Add rule, Save.
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    // The new rule opens: its field, then genre.
    assertFocused("menu:0")
    press(Key.DirectionCenter)
    press(Key.DirectionUp, 2)
    press(Key.DirectionDown, SmartField.GENRE.ordinal)
    press(Key.DirectionCenter)
    press(Key.DirectionDown)
    shot("smart_rule")
    press(Key.DirectionCenter)
    rule.onNodeWithText("Is not").assertExists()
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertFocused("menu:1")
    back()
    assertFocused("menu:2")
    shot("smart_editor")
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    val saved = shelf().smart.last().smart!!
    assertEquals("My collection", saved.name)
    assertEquals(listOf(SmartField.QUALITY, SmartField.GENRE), saved.rules.map { it.field })
    assertEquals(com.mehedee.myra.tv.core.SmartOperator.IS_NOT, saved.rules[1].op)
    assertFocused("collections:newSmart")
  }

  @Test
  fun aSmartCollectionIsPinnedFromItsMenu() {
    openPage()
    press(Key.DirectionDown)
    val id = focusedTag().removePrefix("collection:")
    assertTrue(shelf().smart.first { it.id == id }.smart!!.pinnedToHome)
    longPressOk()
    shot("collection_menu")
    press(Key.DirectionDown, 2)
    press(Key.DirectionCenter)
    assertFalse(shelf().smart.first { it.id == id }.smart!!.pinnedToHome)
    assertFocused("collection:$id")
  }

  @Test
  fun theTitlePageAddsToCollections() {
    launch(source)
    press(Key.DirectionDown, 6)
    press(Key.DirectionCenter)
    assertFocused("btn:play")
    rule.onNodeWithTag("btn:more").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    choose("Add to collection")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(5, shelf().own.first { it.id == family }.count)
    shot("add_to_collection")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    type("name:text", "Orbit night")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(1, shelf().own.last { it.name == "Orbit night" }.count)
  }

  @Test
  fun theSeriesMenuAddsToCollections() {
    launch(source)
    press(Key.DirectionRight)
    press(Key.DirectionCenter)
    rule.onNodeWithTag("btn:more").performSemanticsAction(SemanticsActions.OnClick)
    settle()
    choose("Add to collection")
    press(Key.DirectionDown)
    press(Key.DirectionCenter)
    assertEquals(5, shelf().own.first { it.id == family }.count)
  }
}
