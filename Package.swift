// swift-tools-version: 6.0
import PackageDescription

let package = Package(
  name: "SamBD",
  platforms: [.macOS(.v14)],
  products: [.executable(name: "SamBD", targets: ["SamBD"])],
  dependencies: [
    .package(url: "https://github.com/scinfu/SwiftSoup.git", from: "2.9.6")
  ],
  targets: [
    .binaryTarget(name: "VLCKit", path: "Vendor/VLCKit.xcframework"),
    .systemLibrary(name: "CSQLite", path: "Sources/CSQLite"),
    .executableTarget(
      name: "SamBD",
      dependencies: ["SwiftSoup", "CSQLite", "VLCKit"],
      path: "Sources/SamBD",
      exclude: ["Resources/TMDB.svg"],
      resources: [.copy("Resources/VLC.icns"), .copy("Resources/TMDB.png")]
    ),
    .testTarget(
      name: "SamBDTests",
      dependencies: ["SamBD", "CSQLite"],
      path: "Tests/SamBDTests",
      exclude: ["Fixtures"]
    ),
  ]
)
