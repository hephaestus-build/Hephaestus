---
"hephaestus": patch
---

A stopped upgrade of a pull-based deployment now also stops while a sandbox claim or a persistent volume claim is left in the sandbox namespace. The upgrade guide has commands that remove the sandboxes of the previous release and fail while a copy of reviewed work remains.
