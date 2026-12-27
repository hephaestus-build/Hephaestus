---
"hephaestus": patch
---

The database now refuses to delete a connection while other data still belongs to it. Before, a manual deletion of a connection in the database also removed that data without a message. Hephaestus itself never deletes a connection, so nothing else changes.
