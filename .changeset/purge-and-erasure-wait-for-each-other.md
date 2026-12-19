---
"hephaestus": patch
---

Removing a workspace no longer fails when an instance admin who belongs to it authorized the erasure of a person's data that runs at the same time. The erasure now waits for the removal, and continues by itself when it has ended. A removal that starts later waits for the erasure's current step.
