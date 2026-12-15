import Darwin
import SwiftUI
import WidgetKit

struct MyraEntry: TimelineEntry {
  let date = Date()
  let snapshot: WidgetSnapshot?
  var posters: [String: Data] = [:]
}

struct MyraProvider: TimelineProvider {
  func placeholder(in context: Context) -> MyraEntry {
    MyraEntry(
      snapshot: WidgetSnapshot(
        continuing: true,
        items: [
          .init(
            id: String(repeating: "0", count: 64), title: "Myra", episode: "S1 E4", progress: 60,
            minutesLeft: 18)
        ]))
  }

  func getSnapshot(in context: Context, completion: @escaping (MyraEntry) -> Void) {
    completion(context.isPreview ? placeholder(in: context) : read())
  }

  func getTimeline(in context: Context, completion: @escaping (Timeline<MyraEntry>) -> Void) {
    completion(Timeline(entries: [read()], policy: .never))
  }

  /// The sandbox's home is the extension container. Its read exception covers only Widget/.
  private func read() -> MyraEntry {
    guard let home = getpwuid(getuid())?.pointee.pw_dir else { return MyraEntry(snapshot: nil) }
    let directory = URL(filePath: String(cString: home), directoryHint: .isDirectory)
      .appending(path: "Library/Application Support/com.mehedee.Myra")
      .appending(path: WidgetSnapshot.folder)
    guard let data = try? Data(contentsOf: directory.appending(path: WidgetSnapshot.filename)),
      let snapshot = WidgetSnapshot.decode(data)
    else { return MyraEntry(snapshot: nil) }
    var entry = MyraEntry(snapshot: snapshot)
    for name in snapshot.items.compactMap(\.poster) {
      entry.posters[name] = try? Data(contentsOf: directory.appending(path: name + ".jpg"))
    }
    return entry
  }
}

private struct MyraWidgetView: View {
  let entry: MyraEntry
  @Environment(\.widgetFamily) private var family
  @Environment(\.widgetRenderingMode) private var mode
  @Environment(\.showsWidgetContainerBackground) private var showsBackground

  var body: some View {
    WidgetContent(
      snapshot: entry.snapshot, posters: entry.posters, family: family,
      fullColour: mode == .fullColor && showsBackground
    )
    .containerBackground(for: .widget) { WidgetContent.surface }
    .widgetURL(entry.snapshot?.items.first?.link)
  }
}

@main
struct MyraWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: WidgetSnapshot.kind, provider: MyraProvider()) { entry in
      MyraWidgetView(entry: entry)
    }
    .configurationDisplayName("Continue Watching")
    .description("Resume a film or series, or play a recent addition to your library.")
    .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
  }
}
