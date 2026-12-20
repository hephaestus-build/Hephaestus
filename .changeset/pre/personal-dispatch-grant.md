---
"hephaestus": patch
---

Hephaestus can now grant each model call of a personal AI conversation: it checks the person's consent, the personal model and both personal caps, and holds the call's cost before the call starts. Nothing starts a personal conversation yet. Operators get the metric `llm_personal_grants_total` and the alerts `HephaestusPersonalGrantsUnbounded` and `HephaestusPersonalSpendUnknown`.
