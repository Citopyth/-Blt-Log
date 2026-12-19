// swift-tools-version:5.9
import PackageDescription

// Pure logic of the iPhone app (no CoreBluetooth, no UI), so it builds and
// is unit tested on Linux as well as on macOS.
let package = Package(
    name: "BltCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "BltCore", targets: ["BltCore"]),
    ],
    targets: [
        .target(
            name: "BltCore",
            resources: [
                .copy("Resources/companies.tsv"),
                .copy("Resources/bluetooth-numbers-LICENSE.txt"),
            ]
        ),
        .testTarget(name: "BltCoreTests", dependencies: ["BltCore"]),
    ]
)
