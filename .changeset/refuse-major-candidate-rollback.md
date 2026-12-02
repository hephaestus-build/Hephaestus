---
"hephaestus": patch
---

After a major release cutover, pull-based deployments require database recovery before you can return to a candidate of that release.
A pull-based host on a candidate of a major release, such as `v1.0.0-rc.28`, now also does the stopped upgrade when its channel names a later candidate, such as `v1.0.1-rc.1`.
