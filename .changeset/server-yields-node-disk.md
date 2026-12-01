---
"hephaestus": patch
---

The server no longer fills its node's disk until Kubernetes evicts it. When the node's disk falls under 20 percent free, the server gives back the Git mirrors it used least recently, even while its own cache volume has room. The new alerts `HephaestusNodeDiskLow` (under 20 percent for 10 minutes) and `HephaestusNodeDiskEvictionNear` (under 17 percent for 2 minutes) warn before Kubernetes starts to evict Pods at 15 percent. `git_mirror_evictions_total` gains a `cause` label: `volume` for the cache's own budget and `node` for a low node disk. `HephaestusGitMirrorsEvicted` counts `volume` only.
