---
"hephaestus": patch
---

Two shipped practices now apply to changes that they skipped before.
"Keep the test suite honest" also reviews a change to Go, Rust, Ruby, C#, C, C++, Objective-C, PHP, Dart or Scala source outside a test folder, because checks can be there too.
"Change dependencies deliberately" also reviews a change to a CocoaPods `.podspec` file or a Bazel `MODULE.bazel` file.
Only new workspaces get the new versions. There, the practices review more changes, so they make more model calls.
