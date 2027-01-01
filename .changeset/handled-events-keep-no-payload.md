---
"hephaestus": patch
---

Hephaestus now deletes the content of a webhook event when it has handled the event. Before, the content stayed for 3 more days. Events that wait or failed keep their content, so a retry or a replay still works. For troubleshooting, an operator can thus see the content of a waiting or failed event, but not of a handled event. No action is necessary.
