// swift-tools-version:5.9
import PackageDescription

// Everything but the screens, so that it also builds and is tested on Linux.
let package = Package(
    name: "OdinCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "OdinCore", targets: ["OdinCore"])],
    targets: [
        .target(name: "OdinCore"),
        .testTarget(name: "OdinCoreTests", dependencies: ["OdinCore"]),
    ]
)
