---
"hephaestus": patch
---

A model call is now checked against the budget that pays for it. A conversation turn whose price cannot be read is paid from the shared-model budget, even on the workspace's own provider. Before, such a call was checked against the own-provider budget and could start after the shared-model budget was used up. A refused call now names the budget that refused it.
