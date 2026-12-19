---
---

No one notices this change. It changes only how the build downloads Gradle: a slow download is tried again, so a build no longer fails on one slow read.
