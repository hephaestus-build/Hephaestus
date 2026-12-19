---
"hephaestus": patch
---

A review that cannot be closed no longer keeps other reviews open. Before, 100 such reviews stopped the end of every later review on the instance, in all workspaces. The new alert `HephaestusReviewSettlementFailing` fires when the server repeatedly fails to close reviews for 15 minutes. The production operations runbook gives the response.
