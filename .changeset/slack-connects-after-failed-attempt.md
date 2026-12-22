---
"hephaestus": patch
---

If a connection to Slack fails because of a short fault, you can now start it again. Before, Hephaestus refused that Slack workspace until an instance admin released it under **Provider removals**. The upgrade removes these entries from the list. A Slack app removal that is still in progress blocks the workspace as before.
