// swift-tools-version:5.9
// Adion Terminal pour iOS : encaisser en présentiel (Tap to Pay on iPhone) sur un compte Adion Pay.

import PackageDescription

let package = Package(
    name: "AdionTerminal",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "AdionTerminal", targets: ["AdionTerminal"]),
    ],
    dependencies: [
        // Le moteur de paiement en présentiel, le seul certifié pour la plateforme d'Adion Pay.
        // L'application ne le voit jamais : tout passe par AdionTerminal.
        .package(url: "https://github.com/stripe/stripe-terminal-ios", exact: "5.8.0"),
    ],
    targets: [
        .target(
            name: "AdionTerminal",
            dependencies: [.product(name: "StripeTerminal", package: "stripe-terminal-ios")],
            path: "ios/Sources/AdionTerminal"
        ),
    ]
)
