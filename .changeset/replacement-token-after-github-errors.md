---
"hephaestus": patch
---

An admin can now replace a GitHub token also while Hephaestus holds back its other requests to GitHub after repeated errors. Before, the old token could cause those errors and so block its own replacement for a while.

If the workspace is suspended or deleted during the check of a new token, the answer now names the workspace, not the connection. The address of an Outline connection now has at most 512 characters.
