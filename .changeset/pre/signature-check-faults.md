---
"hephaestus": patch
---

If the server itself fails while it checks the signature of a webhook, it now answers `500`, not `401`. Hephaestus then asks GitHub to send a GitHub App event again. Before, it treated the event as refused on purpose, so the event was lost until the next sync. The failure now also counts as a server error in the metrics and alerts. A wrong or malformed signature still gets `401`.
