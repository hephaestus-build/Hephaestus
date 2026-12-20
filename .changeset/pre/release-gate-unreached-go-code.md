---
---

The release vulnerability check now accepts a reviewed claim that affected Go code is never called, for byte-identical Go binaries of an image. It adds short exceptions for CVE-2026-97050 in the server image buildpack programs and in seven pinned upstream images, whose newest releases have no build with Go 1.27.5. The released software does not change.
