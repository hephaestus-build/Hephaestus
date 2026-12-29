---
"hephaestus": patch
---

If the webhook route has already changed when Hephaestus checks an Outline event, the event leaves the last activity time unchanged.
This also applies to deletions. The scheduled sync checks for changes that the webhook missed.
