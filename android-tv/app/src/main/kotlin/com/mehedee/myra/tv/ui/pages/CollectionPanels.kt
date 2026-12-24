package com.mehedee.myra.tv.ui.pages

import com.mehedee.myra.tv.core.SmartCollection
import com.mehedee.myra.tv.core.SmartField
import com.mehedee.myra.tv.core.SmartOperator
import com.mehedee.myra.tv.core.SmartRule
import com.mehedee.myra.tv.core.home.SmartCollections
import com.mehedee.myra.tv.core.home.title
import com.mehedee.myra.tv.core.newCollectionId
import com.mehedee.myra.tv.ui.components.MyraIcons
import com.mehedee.myra.tv.ui.components.titles
import com.mehedee.myra.tv.ui.model.CollectionInfo
import com.mehedee.myra.tv.ui.model.CollectionLibrary
import com.mehedee.myra.tv.ui.shell.MenuItem
import com.mehedee.myra.tv.ui.shell.MenuSpec
import com.mehedee.myra.tv.ui.shell.NameRequest
import com.mehedee.myra.tv.ui.shell.PageIcons
import com.mehedee.myra.tv.ui.shell.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A value as the panels show it: "4K", "Series", "90 min", "Korean". */
internal fun valueLabel(field: SmartField, value: String): String = when (field) {
  SmartField.KIND -> if (value.equals("series", true)) "Series" else "Movies"
  SmartField.QUALITY -> if (SmartCollections.resolution(value) == "2160p") "4K" else value
  SmartField.WATCHED -> if (value.equals("yes", true)) "Watched" else "Not watched"
  SmartField.LANGUAGE -> languageName(value, value)
  SmartField.GENRE -> value.replaceFirstChar(Char::titlecase)
  SmartField.RUNTIME -> "$value min"
  SmartField.RATING -> value
  SmartField.ADDED -> "Last $value days"
}

/** One rule in plain words: "Not Korean", "Under 30 min". */
internal fun ruleLabel(rule: SmartRule): String {
  if (rule.value.isBlank()) return "Choose a ${rule.field.title.lowercase()}"
  val value = valueLabel(rule.field, rule.value)
  return when (rule.op) {
    SmartOperator.IS -> value
    SmartOperator.IS_NOT -> if (rule.field == SmartField.KIND) "No ${value.lowercase()}" else "Not $value"
    SmartOperator.UNDER -> "Under $value"
    SmartOperator.AT_LEAST -> if (rule.field == SmartField.RATING) "Rated $value or more" else "$value or longer"
    SmartOperator.WITHIN -> "Added in the last ${rule.value} days"
  }
}

internal fun rulesLabel(rules: List<SmartRule>) = rules.joinToString("  ·  ", transform = ::ruleLabel)

private fun matching(count: Int) = titles(count) + if (count == 1) " matches now" else " match now"

private fun operatorLabel(op: SmartOperator) = when (op) {
  SmartOperator.IS -> "Is"
  SmartOperator.IS_NOT -> "Is not"
  SmartOperator.UNDER -> "Under"
  SmartOperator.AT_LEAST -> "At least"
  SmartOperator.WITHIN -> "In the last"
}

/** The collections of one title, a check on those it is in. The panel stays open, so several can be picked. */
internal fun addToCollection(
  shell: Shell, library: CollectionLibrary, titleId: String, title: String, scope: CoroutineScope, parent: MenuSpec? = null,
) {
  // The panel on screen, renewed after each choice while it is still the one that is open.
  var open = shell.menu
  fun show(at: Int): Job = scope.launch {
    val list = library.memberships(titleId)
    if (shell.menu !== open) return@launch
    val items = list.mapIndexed { index, (collection, member) ->
      MenuItem(collection.name, if (member) MyraIcons.check else PageIcons.collection) {
        scope.launch {
          library.setMember(collection.id, titleId, !member)
          if (shell.menu === open) show(index)
        }
      }
    } + MenuItem("New collection", MyraIcons.plus) {
      newCollection(shell, library, scope, titleId)
    }
    val panel = MenuSpec("Add to collection", title, items, parent = parent, initialIndex = at.coerceAtMost(items.lastIndex))
    open = panel
    shell.showMenu(panel)
  }
  show(0)
}

internal fun newCollection(shell: Shell, library: CollectionLibrary, scope: CoroutineScope, titleId: String? = null) =
  askName(shell, scope, "New collection", "") { library.create(it, titleId) }

internal fun renameCollection(shell: Shell, library: CollectionLibrary, collection: CollectionInfo, scope: CoroutineScope) =
  askName(shell, scope, "Rename collection", collection.name) { library.rename(collection.id, it) }

private fun askName(shell: Shell, scope: CoroutineScope, title: String, initial: String, save: suspend (String) -> Unit) {
  fun close() {
    shell.naming = null
    shell.close(false, scope)
  }
  shell.menu = null
  shell.naming = NameRequest(title, initial, onDismiss = ::close) { name ->
    scope.launch {
      save(name)
      close()
    }
  }
}

/** Asks first. [parent] is the panel that Back returns to. */
internal fun deleteCollection(shell: Shell, library: CollectionLibrary, collection: CollectionInfo, scope: CoroutineScope, parent: MenuSpec? = null) {
  shell.showMenu(MenuSpec(
    "Delete ${collection.name}?", "Only the collection goes. Its titles stay in your library and no file is deleted.", parent = parent,
    items = listOf(
      MenuItem("Keep") { shell.close(false, scope) },
      MenuItem("Delete", MyraIcons.delete) {
        shell.close(false, scope)
        scope.launch { if (collection.smart != null) library.deleteSmart(collection.id) else library.delete(collection.id) }
      },
    ),
  ))
}

private fun pinItem(shell: Shell, library: CollectionLibrary, smart: SmartCollection, scope: CoroutineScope) =
  MenuItem(if (smart.pinnedToHome) "Unpin from Home" else "Pin to Home", MyraIcons.home) {
    scope.launch {
      library.pinSmart(smart.id, !smart.pinnedToHome)
      shell.close(false, scope)
    }
  }

/** What else a smart collection's page offers. */
internal fun smartMenu(shell: Shell, library: CollectionLibrary, collection: CollectionInfo, scope: CoroutineScope) {
  val smart = collection.smart ?: return
  lateinit var menu: MenuSpec
  menu = MenuSpec(collection.name, null, listOf(
    pinItem(shell, library, smart, scope),
    MenuItem("Delete", MyraIcons.delete) { deleteCollection(shell, library, collection, scope, menu) },
  ))
  shell.showMenu(menu)
}

/** The menu of a collection card. */
internal fun collectionMenu(shell: Shell, library: CollectionLibrary, collection: CollectionInfo, scope: CoroutineScope) {
  lateinit var menu: MenuSpec
  val smart = collection.smart
  menu = MenuSpec(collection.name, titles(collection.count), listOfNotNull(
    MenuItem("Open", PageIcons.collection) {
      shell.menu = null
      shell.openCollection(collection.id)
    },
    if (smart == null) MenuItem("Rename", MyraIcons.note) { renameCollection(shell, library, collection, scope) }
    else MenuItem("Edit rules", MyraIcons.settings) { SmartEditor(shell, library, scope, smart, isNew = false).show() },
    smart?.let { pinItem(shell, library, it, scope) },
    MenuItem("Delete", MyraIcons.delete) { deleteCollection(shell, library, collection, scope, menu) },
  ))
  shell.showMenu(menu)
}

/**
 * Makes or changes a smart collection with side panels: its name and rules, then for each rule the
 * field, the condition and the value. Nothing is saved before Save; Back on the first panel drops it.
 */
internal class SmartEditor(
  private val shell: Shell,
  private val library: CollectionLibrary,
  private val scope: CoroutineScope,
  private var draft: SmartCollection,
  private val isNew: Boolean,
) {
  fun show(at: Int = 0) {
    scope.launch { shell.showMenu(root(at)) }
  }

  private suspend fun root(at: Int): MenuSpec {
    val rules = draft.rules
    val complete = rules.all { it.isValid }
    val items = buildList {
      add(MenuItem("Name", MyraIcons.note, draft.name) { rename() })
      rules.forEachIndexed { index, rule ->
        add(MenuItem(ruleLabel(rule), MyraIcons.check.takeIf { rule.isValid } ?: MyraIcons.info, rule.field.title) { rule(index) })
      }
      if (rules.size < SmartCollections.MAXIMUM_RULES) add(MenuItem("Add rule", MyraIcons.plus) {
        draft = draft.copy(rules = rules + SmartCollections.rule(SmartField.WATCHED, "no"))
        rule(rules.size)
      })
      add(MenuItem("Save", MyraIcons.bookmark) {
        if (draft.isValid) scope.launch {
          library.saveSmart(draft)
          shell.close(false, scope)
        }
      })
    }
    return MenuSpec(
      if (isNew) "New smart collection" else "Edit rules",
      if (complete) matching(library.count(rules)) else "Complete every rule to save.",
      items, initialIndex = at.coerceIn(0, items.lastIndex),
    )
  }

  private fun rename() {
    fun back() {
      shell.naming = null
      show(0)
    }
    shell.menu = null
    shell.naming = NameRequest("Name", draft.name, onDismiss = ::back) {
      draft = draft.copy(name = it)
      back()
    }
  }

  private fun change(index: Int, rule: SmartRule, at: Int) {
    draft = draft.copy(rules = draft.rules.mapIndexed { i, old -> if (i == index) rule else old })
    rule(index, at)
  }

  private fun rule(index: Int, at: Int = 0) {
    scope.launch {
      val rule = draft.rules[index]
      val items = buildList {
        add(MenuItem("Field", MyraIcons.versions, rule.field.title) { fields(index) })
        if (rule.field.operators.size > 1) add(MenuItem("Condition", MyraIcons.similar, operatorLabel(rule.op)) { operators(index) })
        val row = size
        add(MenuItem("Value", MyraIcons.check, if (rule.value.isBlank()) "Choose" else valueLabel(rule.field, rule.value)) { values(index, row) })
        if (draft.rules.size > 1) add(MenuItem("Remove rule", MyraIcons.delete) {
          draft = draft.copy(rules = draft.rules.filterIndexed { i, _ -> i != index })
          show(index.coerceAtMost(draft.rules.size))
        })
      }
      val count = if (draft.rules.all { it.isValid }) matching(library.count(draft.rules)) else "Choose a value"
      shell.showMenu(MenuSpec(ruleLabel(rule), count, items, parent = root(index + 1), initialIndex = at.coerceAtMost(items.lastIndex)))
    }
  }

  private fun fields(index: Int) {
    val rule = draft.rules[index]
    shell.showMenu(MenuSpec("Field", parent = shell.menu, initialIndex = rule.field.ordinal, items = SmartField.entries.map { field ->
      MenuItem(field.title, MyraIcons.check.takeIf { field == rule.field }) {
        scope.launch {
          val next = if (field == rule.field) rule else SmartCollections.rule(field, library.values(field).firstOrNull().orEmpty())
          change(index, next, 0)
        }
      }
    }))
  }

  private fun operators(index: Int) {
    val rule = draft.rules[index]
    shell.showMenu(MenuSpec("Condition", rule.field.title, parent = shell.menu, initialIndex = rule.field.operators.indexOf(rule.op).coerceAtLeast(0),
      items = rule.field.operators.map { op ->
        MenuItem(operatorLabel(op), MyraIcons.check.takeIf { op == rule.op }) { change(index, rule.copy(op = op), 1) }
      }))
  }

  private fun values(index: Int, row: Int) {
    val rule = draft.rules[index]
    val parent = shell.menu
    scope.launch {
      val offered = library.values(rule.field)
      // A value from the Mac that is not in the list stays available.
      val values = (offered + rule.value.takeIf { it.isNotBlank() && offered.none { value -> value.equals(it, true) } }).filterNotNull()
      val items = values.map { value ->
        MenuItem(valueLabel(rule.field, value), MyraIcons.check.takeIf { value.equals(rule.value, true) }) { change(index, rule.copy(value = value), row) }
      }
      shell.showMenu(
        if (items.isEmpty()) MenuSpec("Value", "No ${rule.field.title.lowercase()} is known yet. TMDB details bring them.", listOf(MenuItem("Back") { rule(index, row) }), parent = parent)
        else MenuSpec(rule.field.title, operatorLabel(rule.op), items, parent = parent, initialIndex = values.indexOfFirst { it.equals(rule.value, true) }.coerceAtLeast(0)),
      )
    }
  }

  companion object {
    /** What the Mac starts a new one with. */
    fun starter() = SmartCollection(newCollectionId(), "My collection", listOf(SmartCollections.rule(SmartField.QUALITY, "2160p")), pinnedToHome = false)
  }
}
