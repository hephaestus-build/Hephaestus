---
"hephaestus": patch
---

**Copy on the work** says when Hephaestus changes a posted copy. It also says when Hephaestus could not confirm the change on every comment.

An edit of feedback that uses up its attempts during a provider's limit no longer raises `HephaestusOutboxUncertain` if the result of each write is known. The comments that keep the earlier words count as failed, and an admin can retry them.
