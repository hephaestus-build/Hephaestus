---
"hephaestus": patch
---

The privacy journal now records the boundary below which it deleted old facts. A later restore uses it to tell a fact that the backup already holds from one that the restore lost. With backups on, the journal keeps each fact one day longer. A privacy journal retention of 24 hours or less now stops startup.

A schema rollback past the personal goal receipt change now stops with a message that names the forgotten-goal receipts, and leaves the data unchanged. Before, it failed with a bare constraint error.
