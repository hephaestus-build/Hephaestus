---
"hephaestus": patch
---

The server no longer fills its node's disk until Kubernetes evicts it. When the node's disk falls under 20 percent free, the server gives back the Git mirrors it used least recently, even while its own cache volume has room. The new alerts `HephaestusNodeDiskLow` (under 20 percent for 10 minutes) and `HephaestusNodeDiskEvictionNear` (under 17 percent for 2 minutes) warn before Kubernetes evicts every Pod at 15 percent.
