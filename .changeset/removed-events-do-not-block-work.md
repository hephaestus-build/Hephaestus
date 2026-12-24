---
"hephaestus": patch
---

After an upgrade, stored work that the new release cannot read no longer takes the places of other work. The server logs `event.publication.unreadable`, tries the work again after its backoff, and counts it in `event_publications_exhausted` after ten attempts. The operations runbook says what to do with it, and how to free the places that an earlier release left taken.
