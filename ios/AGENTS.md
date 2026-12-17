# iOS app

Use Xcode 27.2 and the iOS 27.2 simulator.
Open `ios/Hephaestus/Hephaestus.xcodeproj` directly.
Review the OpenAPI plugin before you enable it.
Run these commands at the repository root.

```sh
swift format lint --strict --recursive ios
xcodebuild -project ios/Hephaestus/Hephaestus.xcodeproj -scheme Hephaestus \
  -destination 'platform=iOS Simulator,name=iPhone 17,OS=27.2' build test
```

Keep local state and actions in the SwiftUI view.
Use `@Observable` and the environment when views share data.
Keep networking outside `body`.
Select operations in `ios/Hephaestus/openapi-generator-config.yaml`.
The plugin reads `server/openapi.yaml` at build time.
Keep the plugin revision in `ios/ci/plugins.json` in sync with the project.

For an open project, allow external agents in Xcode's Intelligence settings and connect through `xcrun mcpbridge`.
For headless simulator tests, use `mobilebuildmcp simulator test` from MobileBuildMCP (formerly XcodeBuildMCP).
