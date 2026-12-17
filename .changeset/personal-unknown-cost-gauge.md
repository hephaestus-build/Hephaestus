---
"hephaestus": patch
---

Operators can now see how many model calls of this month have a cost that nobody knows, with the new gauge `llm_usage_unknown_cost_calls`. `HephaestusPersonalSpendUnknown` now reads it. The alert stays active while such a call blocks personal AI, also when nobody tries to use it. Personal AI calls also no longer delay a waiting feedback draft in a shared model pool.
