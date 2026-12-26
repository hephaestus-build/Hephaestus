---
"hephaestus": minor
---

The API now says what an admin can do next with an integration: connect it, reconnect it, sync it, or nothing, with the reason. It also says whether a person can release a removal at the provider, and how old the last sync is, measured against its schedule.

While Hephaestus still erases the data of a connection that ended, the card and the page of the integration say so. They offer a new connection when the erasure is complete.

**Operators:** If your own program reads `connected`, `connectable` or `syncIntervalSeconds` from the API, update it before the upgrade. The web app needs no change.
