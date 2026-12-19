---
"hephaestus": patch
---

Removing a workspace no longer fails when an instance admin who belongs to it authorized the erasure of a person's data that runs at the same time. The erasure now waits until the workspace is removed, or the removal waits for the erasure's current step.
