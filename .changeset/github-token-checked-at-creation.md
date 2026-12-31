---
"hephaestus": minor
---

A new workspace can no longer start with a GitHub token through the API. Connect the GitHub App to the workspace instead. A workspace that already reads GitHub with a token keeps its connection, and an admin can still replace the token.

**Operators:** If your own program creates workspaces with a GitHub token, change it with this upgrade.
