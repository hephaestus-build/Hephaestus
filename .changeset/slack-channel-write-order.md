---
"hephaestus": patch
---

Hephaestus now takes the storage of a Slack message and the removal of its channel in turn.
A message that arrives while a channel is removed, or while Slack is disconnected, waits for the removal and is then not stored.
