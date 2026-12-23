---
"hephaestus": patch
---

When two admins change the same workspace feature or the passkey rule at the same moment, the later choice is saved. Before, Hephaestus could report it as saved and keep the other one. A new workspace whose GitLab group has a path of more than 120 characters is now refused with that reason. Before, Hephaestus said that the workspace slug was taken.
