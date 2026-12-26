---
"hephaestus": minor
---

The database now uses the same words for connections as the app. A connection that ended is stored as disconnected, also in its history. The ID of the connected account stands in a column of its own. Your connections, their history and their credentials stay as they are. Nothing changes in the app.

**Operators:** Stop every role for the upgrade. Before the window, run the query in the migration guide. It must return no row. If your own reports read the database, change the names that the guide lists.
