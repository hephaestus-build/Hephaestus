---
"hephaestus": patch
---

You can reconnect Slack safely while an older removal notice from Slack is still on its way. Before Hephaestus disconnects Slack, it now asks Slack if the stored token still works. Without a clear answer, it changes nothing. When Slack confirms that someone removed the Hephaestus app, the workspace admins who receive integration alerts now get one email that says which data Hephaestus will delete. If Slack never gives a clear answer, the notice becomes a failed event and the data stays. The runbook row `HephaestusInboxFailedEvent` gives the operator the steps and the deadline.
