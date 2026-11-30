---
"hephaestus": patch
---

A request that still carries the headers of the removed **View as user** now gets 400 instead of 403, also before sign-in, so a script or an old open tab sees that the feature is gone rather than a missing permission.
