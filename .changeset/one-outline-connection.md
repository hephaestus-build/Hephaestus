---
"hephaestus": minor
---

You can now manage each Outline connection of a workspace on its own. Each one has its own key and collections, and a disconnect erases the data of that connection only. A workspace connects the same Outline workspace only once.

**Operators:** Before the upgrade, find each workspace that holds two Outline connections, and disconnect until one is left. The database migration stops if a workspace still holds two, and it chooses none. The migration guide has the query that names them, and the recovery. On the previous release, a disconnect of one erases the documents, the selected collections and the feedback of both, and the answers in conversations that used these documents. The documents come back after an administrator selects the collections again. The feedback and the answers do not come back.
