---
---

The release vulnerability check now holds a short exception for CVE-2026-38754 in the k3s Helm job image. The image runs a bash script and never starts the affected BusyBox shell. The exception ends on 2026-12-31. The released software does not change.
