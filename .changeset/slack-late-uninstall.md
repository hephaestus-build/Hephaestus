---
"hephaestus": patch
---

You can reconnect Slack safely while an older removal notice from Slack is still on its way. Before Hephaestus disconnects Slack and erases its data, it now asks Slack if the stored token still works. Without a clear answer, it erases nothing. When someone removes the Hephaestus app in Slack, the workspace admins who receive integration alerts now get one email that says which data was deleted. If a workspace has two Slack connections, a removal of one stops with an error instead of erasing the data of both. If Slack never gives a clear answer, the operator alert `HephaestusConsumerPoison` starts, and its runbook row gives the steps and the deadline.
