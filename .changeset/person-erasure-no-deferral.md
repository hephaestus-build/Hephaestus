---
"hephaestus": minor
---

A person erasure whose request names a person-data store that the server does not know now stops with `STORE_ERASURE_FAILED`, which an instance admin resumes, instead of waiting for another server. A release that adds a person-data store stops every role, so no older server meets such a request. The `HephaestusPersonErasureDeferred` alert now fires only for an erasure that waits for a lock, for example during a workspace purge.
