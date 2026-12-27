---
"hephaestus": patch
---

The database now refuses to delete a connection while it still has sync activity, a pause for a rate limit, or a Slack grant for personal context. Before, a manual deletion of a connection in the database also removed these rows without a message. Hephaestus itself never deletes a connection, so nothing else changes.
