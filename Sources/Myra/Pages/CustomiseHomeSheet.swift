import SwiftUI

/// Chooses what Home shows: its sections, then the categories, each with its order. Every choice
/// is saved as it is made, and a hidden category stays available on Movies and TV Series.
struct CustomiseHomeSheet: View {
  @ObservedObject var store: EntertainmentStore
  @Environment(\.dismiss) private var dismiss

  private var rows: [ArrangedHomeCategory] { store.arrangedHomeCategories() }
  private var preferences: HomeCategoryPreferences {
    store.personal.homeCategories ?? HomeCategoryPreferences()
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack(alignment: .top) {
        VStack(alignment: .leading, spacing: 4) {
          Text("Customise Home").font(.display(22))
          Text("Changes show on Home at once.")
            .font(.ui(size: 13)).foregroundStyle(MyraColor.text2)
        }
        Spacer()
        Button("Done") { dismiss() }.keyboardShortcut(.defaultAction)
      }
      .padding(22)
      Rectangle().fill(MyraColor.line).frame(height: 1)
      List {
        Section("Sections") {
          let sections = preferences.arrangedSections()
          sectionRow(.tonight, index: nil, count: 0)
          ForEach(Array(sections.enumerated()), id: \.element) { index, section in
            sectionRow(section, index: index, count: sections.count)
          }
          .onMove { source, destination in
            var order = sections
            order.move(fromOffsets: source, toOffset: destination)
            store.setHomeSectionOrder(order)
          }
        }
        Section("Categories") {
          if rows.isEmpty {
            Text("Categories appear here once your library has titles.")
              .foregroundStyle(MyraColor.text2)
          }
          ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
            CustomiseHomeRow(
              row: row, canMoveUp: index > 0, canMoveDown: index < rows.count - 1,
              setHidden: { store.setHomeCategoryHidden(row.id, $0) },
              setPinned: { store.setHomeCategoryPinned(row.id, $0) },
              moveUp: { store.moveHomeCategory(row.id, to: index - 1) },
              moveDown: { store.moveHomeCategory(row.id, to: index + 1) })
          }
          .onMove { source, destination in
            var ids = rows.map(\.id)
            ids.move(fromOffsets: source, toOffset: destination)
            store.setHomeCategoryOrder(ids)
          }
        }
      }
      .listStyle(.inset)
      Rectangle().fill(MyraColor.line).frame(height: 1)
      HStack {
        Button("Restore Defaults") { store.resetHomeCategories() }
          .help("Show every section and category again, in the default order, with no pins")
        Spacer()
        Text(
          "A category without a pin needs \(HomeCategoryRules.minimumTitleCount) titles for its own row."
        )
        .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
      }
      .padding(16)
    }
    .frame(width: 620, height: 620)
  }

  /// The Tonight line keeps its place under the top of Home, so it has a switch and no arrows.
  private func sectionRow(_ section: HomeSection, index: Int?, count: Int) -> some View {
    let hidden = preferences.hiddenSections?.contains(section.rawValue) ?? false
    return HStack(spacing: 12) {
      Toggle(
        "Show \(section.title) on Home",
        isOn: Binding(get: { !hidden }, set: { store.setHomeSectionHidden(section, !$0) })
      )
      .toggleStyle(.switch).controlSize(.small).labelsHidden()
      VStack(alignment: .leading, spacing: 2) {
        Text(section.title).fontWeight(.medium)
        Text(section.detail).font(.ui(size: 12)).foregroundStyle(MyraColor.text2).lineLimit(1)
      }
      Spacer()
      if let index {
        IconButton(systemName: "arrow.up", help: "Move \(section.title) up") {
          store.moveHomeSection(section, by: -1)
        }
        .disabled(index == 0).opacity(index == 0 ? 0.3 : 1)
        IconButton(systemName: "arrow.down", help: "Move \(section.title) down") {
          store.moveHomeSection(section, by: 1)
        }
        .disabled(index == count - 1).opacity(index == count - 1 ? 0.3 : 1)
      }
    }
    .opacity(hidden ? 0.6 : 1)
    .moveDisabled(index == nil)
  }
}

private struct CustomiseHomeRow: View {
  let row: ArrangedHomeCategory
  let canMoveUp: Bool
  let canMoveDown: Bool
  let setHidden: (Bool) -> Void
  let setPinned: (Bool) -> Void
  let moveUp: () -> Void
  let moveDown: () -> Void

  var body: some View {
    HStack(alignment: .center, spacing: 12) {
      Toggle("Show on Home", isOn: Binding(get: { !row.isHidden }, set: { setHidden(!$0) }))
        .toggleStyle(.switch).controlSize(.small).labelsHidden()
        .help("Show \(row.category.displayName) on Home")
      VStack(alignment: .leading, spacing: 3) {
        Text(row.category.displayName).font(.ui(size: 13, weight: .bold))
        Text("\(row.category.count) titles • \(row.category.rule)")
          .font(.ui(size: 10)).foregroundStyle(.secondary).lineLimit(2)
      }
      Spacer(minLength: 8)
      Button {
        setPinned(!row.isPinned)
      } label: {
        Image(systemName: row.isPinned ? "pin.fill" : "pin")
      }
      .buttonStyle(.borderless)
      .help(row.isPinned ? "Unpin \(row.category.displayName)" : "Pin to the top of Home")
      .accessibilityLabel(
        row.isPinned ? "Unpin \(row.category.displayName)" : "Pin \(row.category.displayName)")
      Button(action: moveUp) {
        Image(systemName: "arrow.up")
      }
      .buttonStyle(.borderless).disabled(!canMoveUp)
      .help("Move \(row.category.displayName) up")
      .accessibilityLabel("Move \(row.category.displayName) up")
      Button(action: moveDown) {
        Image(systemName: "arrow.down")
      }
      .buttonStyle(.borderless).disabled(!canMoveDown)
      .help("Move \(row.category.displayName) down")
      .accessibilityLabel("Move \(row.category.displayName) down")
    }
    .padding(.vertical, 4)
    .opacity(row.isHidden ? 0.55 : 1)
  }
}
