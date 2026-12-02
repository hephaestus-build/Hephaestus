---
"hephaestus": patch
---

After a major release cutover, pull-based deployments require database recovery before you can return to a candidate of that release.
A pull-based host on a candidate of a major release now also needs a stopped upgrade for a later patch or minor candidate.
An example is `v1.0.1-rc.1`.
