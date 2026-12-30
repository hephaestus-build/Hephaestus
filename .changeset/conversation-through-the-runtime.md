---
"hephaestus": minor
---

refactor(server): the web app's conversation with Hephaestus is available only when the workflow runtime is connected.

**Operators:** Set `HEPHAESTUS_RUNTIME_URL`. Without it, the server has no conversation routes. The metrics `conversation_live_streams` and `conversation_live_read_failures_total` and the alert `HephaestusConversationLiveReadsFailing` are gone. Remove them from your own dashboards.
