import SwiftUI

/// Measurements from the approved preview's Settings window (`.settings`, `.tabs`, `.group`, `.toggle`, `.select`).
enum SettingsMetrics {
  static let windowWidth: CGFloat = 720
  static let tabBarPadding: CGFloat = 10
  static let tabMinWidth: CGFloat = 62
  static let tabRadius: CGFloat = 8
  static let tabIconSize: CGFloat = 20
  static let tabLabelSize: CGFloat = 11
  static let groupRadius: CGFloat = 10
  static let rowHorizontalPadding: CGFloat = 12
  static let rowVerticalPadding: CGFloat = 9
  static let rowSpacing: CGFloat = 16
  static let switchWidth: CGFloat = 34
  static let switchHeight: CGFloat = 20
  static let knobDiameter: CGFloat = 16
}

/// Colours that the preview defines outside `MyraColor`. The "on" state of a switch is the system green.
enum SettingsStyle {
  static let switchOn = MyraColor.dynamic((0x1F9D55, 1), (0x34C759, 1))
  /// 3:1 against the group behind it, so a switch that is off still reads as a control.
  static let switchOffLight: UInt32 = 0x85858A
  static let switchOffDark: UInt32 = 0x7A7A80
  static let switchOff = MyraColor.dynamic((switchOffLight, 1), (switchOffDark, 1))
}

/// A section title, one rounded box of rows separated by lines, and an optional note under it.
struct SettingsGroup<Content: View>: View {
  let title: String
  var note: String?
  @ViewBuilder var content: Content
  @Environment(\.myraGlass) private var glass

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: SettingsMetrics.groupRadius, style: .continuous)
    VStack(alignment: .leading, spacing: 6) {
      Text(title)
        .font(.ui(size: 12, weight: .semibold))
        .foregroundStyle(MyraColor.text2)
        .padding(.leading, 4)
        .accessibilityAddTraits(.isHeader)
      VStack(spacing: 0) { content }
        .background(MyraColor.content.opacity(glass.style == .off ? 1 : 0.5), in: shape)
        // Every row draws a line above itself; the first one belongs to the box's own edge.
        .clipShape(shape)
        .overlay(shape.stroke(MyraColor.line, lineWidth: 1))
      if let note {
        Text(note)
          .font(.ui(size: 11))
          .foregroundStyle(MyraColor.text2)
          .fixedSize(horizontal: false, vertical: true)
          .padding(.leading, 4)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}

/// One `.f` row: a label with an optional secondary line on the left and a control on the right.
struct SettingsRow<Control: View>: View {
  let title: String
  var detail: String?
  @ViewBuilder var control: Control

  var body: some View {
    HStack(spacing: SettingsMetrics.rowSpacing) {
      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(.ui(size: 13))
          .foregroundStyle(MyraColor.text)
          .fixedSize(horizontal: false, vertical: true)
        if let detail {
          Text(detail)
            .font(.ui(size: 11))
            .foregroundStyle(MyraColor.text2)
            .fixedSize(horizontal: false, vertical: true)
        }
      }
      Spacer(minLength: 8)
      control
    }
    .padding(.horizontal, SettingsMetrics.rowHorizontalPadding)
    .padding(.vertical, SettingsMetrics.rowVerticalPadding)
    .frame(maxWidth: .infinity, alignment: .leading)
    .overlay(alignment: .top) {
      Rectangle().fill(MyraColor.line).frame(height: 1)
    }
  }
}

/// A row whose control is a switch (`.toggle`), bound to a stored value.
struct SettingsToggleRow: View {
  let title: String
  var detail: String?
  @Binding var isOn: Bool

  var body: some View {
    SettingsRow(title: title, detail: detail) {
      Toggle(title, isOn: $isOn)
        .labelsHidden()
        .toggleStyle(SettingsSwitchStyle(title: title))
    }
  }
}

/// A row whose control is a slider with its value beside it.
struct SettingsSliderRow: View {
  let title: String
  var detail: String?
  @Binding var value: Double
  let range: ClosedRange<Double>
  let step: Double
  let unit: String

  var body: some View {
    SettingsRow(title: title, detail: detail) {
      HStack(spacing: 10) {
        // Rounded here rather than with `step:`, which draws a tick for every stop.
        Slider(
          value: Binding(get: { value }, set: { value = ($0 / step).rounded() * step }), in: range
        ) { Text(title) }
        .labelsHidden()
        .frame(width: 180)
        .accessibilityLabel(title)
        .accessibilityValue("\(Int(value.rounded()))\(unit)")
        .accessibilityAdjustableAction { direction in
          let change = direction == .increment ? step : -step
          value = min(range.upperBound, max(range.lowerBound, value + change))
        }
        Text("\(Int(value.rounded()))\(unit)")
          .font(.ui(size: 12)).monospacedDigit().foregroundStyle(MyraColor.text2)
          .frame(width: 52, alignment: .trailing)
          .accessibilityHidden(true)
      }
    }
  }
}

/// The 34 by 20 switch from the preview: a green track when on, a white knob that slides.
struct SettingsSwitchStyle: ToggleStyle {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  let title: String

  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    Button {
      configuration.isOn.toggle()
    } label: {
      ZStack {
        Capsule()
          .fill(configuration.isOn ? SettingsStyle.switchOn : SettingsStyle.switchOff)
        Circle()
          .fill(Color.white)
          .shadow(color: .black.opacity(0.3), radius: 1, y: 1)
          .frame(width: SettingsMetrics.knobDiameter, height: SettingsMetrics.knobDiameter)
          .frame(
            maxWidth: .infinity,
            alignment: configuration.isOn ? .trailing : .leading
          )
          .padding(2)
      }
      .frame(width: SettingsMetrics.switchWidth, height: SettingsMetrics.switchHeight)
      .animation(
        MyraMotion.animation(.easeInOut(duration: 0.15), reduceMotion: reduceMotion),
        value: configuration.isOn)
    }
    .buttonStyle(.plain)
    .opacity(isEnabled ? 1 : 0.4)
    .accessibilityLabel(Text(title))
    .accessibilityValue(configuration.isOn ? "On" : "Off")
    .accessibilityAddTraits(.isToggle)
  }
}

/// One choice in a `SettingsSelect`.
struct SettingsOption<Value: Hashable>: Identifiable {
  let value: Value
  let title: String

  var id: Value { value }
}

/// A native pop-up menu, sized to its longest choice.
struct SettingsSelect<Value: Hashable>: View {
  let title: String
  @Binding var selection: Value
  let options: [SettingsOption<Value>]

  var body: some View {
    Picker(title, selection: $selection) {
      ForEach(options) { Text($0.title).tag($0.value) }
    }
    .pickerStyle(.menu)
    .labelsHidden()
    .fixedSize()
    .accessibilityLabel(title)
  }
}

/// A row that opens to show more rows under it.
struct SettingsDisclosure<Content: View>: View {
  let title: String
  var detail: String?
  @ViewBuilder var content: Content
  @State private var isOpen = false
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    Button {
      withAnimation(MyraMotion.animation(MyraMotion.standard, reduceMotion: reduceMotion)) {
        isOpen.toggle()
      }
    } label: {
      SettingsRow(title: title, detail: detail) {
        Image(systemName: "chevron.right")
          .font(.ui(size: 11, weight: .semibold))
          .foregroundStyle(MyraColor.text2)
          .rotationEffect(.degrees(isOpen ? 90 : 0))
      }
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(title)
    .accessibilityValue(isOpen ? "Open" : "Closed")
    .accessibilityAddTraits(.isButton)
    if isOpen { VStack(spacing: 0) { content }.padding(.leading, 12) }
  }
}

/// A validation or status line inside a group, shown under its rows in the same panel.
struct SettingsInlineMessage: View {
  let text: String
  var color: Color = MyraColor.text2

  var body: some View {
    Text(text)
      .font(.ui(size: 11))
      .foregroundStyle(color)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, SettingsMetrics.rowHorizontalPadding)
      .padding(.vertical, SettingsMetrics.rowVerticalPadding)
      .overlay(alignment: .top) {
        Rectangle().fill(MyraColor.line).frame(height: 1)
      }
  }
}

/// Options for the preview's select pills ("3 ▾", "Unlimited ▾"). A stored value outside the
/// presets stays listed, so opening a select never changes a setting.
enum SettingsChoices {
  static func numbers(
    _ presets: [Int], current: Int, title: (Int) -> String = { "\($0)" }
  ) -> [SettingsOption<Int>] {
    var values = presets
    if !values.contains(current) { values = (values + [current]).sorted() }
    return values.map { SettingsOption(value: $0, title: title($0)) }
  }

  static func strings(_ presets: [(String, String)], current: String) -> [SettingsOption<String>] {
    var options = presets.map { SettingsOption(value: $0.0, title: $0.1) }
    if !presets.contains(where: { $0.0 == current }) {
      options.append(SettingsOption(value: current, title: current))
    }
    return options
  }
}
