---
"hephaestus": patch
---

An accepted webhook waits for a server that can handle its event type.

**Operators:** On the first upgrade, stop the old webhook workers before a new server receives events. Older workers can still mark an event complete without handling it.
