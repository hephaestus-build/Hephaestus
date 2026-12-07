---
"hephaestus": patch
---

The model proxy can now send a personal AI call for a conversation. Before each call it checks the conversation's lease, its grant and the personal budget, and a refused check sends nothing. A new alert, `HephaestusPersonalCallsUnavailable`, fires when a server cannot run these checks. Nothing changes until personal AI conversations are turned on.
