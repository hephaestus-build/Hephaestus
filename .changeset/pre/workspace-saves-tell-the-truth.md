---
"hephaestus": patch
---

When two admins change the same workspace feature or the passkey rule at the same moment, the later choice is saved. Before, Hephaestus could report it as saved and keep the other one. If GitLab reports a group path of more than 120 characters while the workspace is created, Hephaestus now names the path as the reason. Before, it said that the workspace slug was taken.
