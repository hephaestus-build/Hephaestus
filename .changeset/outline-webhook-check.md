---
"hephaestus": patch
---

Hephaestus now checks its webhook in Outline every 6 hours, independent of the schedule of the document sync. If someone deleted the webhook, or Outline disabled it, that check registers a new one. A sync, also **Sync now**, no longer does this.
