---
"hephaestus": patch
---

Two practices in the bundled catalog now apply to changes that they skipped before.
"Keep the test suite honest" also reviews a change to Go, Rust, Ruby, C#, C, C++, Objective-C, PHP, Dart or Scala source outside a test folder, because checks can be there too.
"Change dependencies deliberately" also reviews a change to a CocoaPods `.podspec` file or a Bazel `MODULE.bazel` file.
A workspace that already uses one of these practices keeps its current version until an admin accepts the catalog update.
After that, the practice reviews more changes, so it makes more model calls.
