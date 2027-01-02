---
"hephaestus": patch
---

The server again logs and counts the moment when a workspace uses up its shared AI budget. Before, the check after the call failed, so `llm.budget.exhausted` stayed at zero. The budget itself was always enforced.
