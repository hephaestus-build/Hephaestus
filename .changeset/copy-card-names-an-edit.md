---
"hephaestus": patch
---

An edit of feedback that uses up its attempts during a provider's limit no longer raises `HephaestusOutboxUncertain` if the result of each write is known. The comments that keep the earlier words count as failed, and an admin can retry them.
