---
"hephaestus": minor
---

A workspace now holds one Outline connection at a time. If you connect a second one, Hephaestus asks you to disconnect the first one.

**Operators:** Before the upgrade, find each workspace that holds two Outline connections, and disconnect until one is left. The database migration stops if a workspace still holds two, and it chooses none. The migration guide has the query that names them, and the recovery. On the previous release, a disconnect of one erases the documents, the selected collections and the feedback of both, and the answers in conversations that used these documents. The documents come back after an administrator selects the collections again. The feedback and the answers do not come back.
