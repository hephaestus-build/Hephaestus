---
"hephaestus": patch
---

GitLab API requests for sync and feedback use the server address and the token of the workspace's active GitLab connection, read together. Without an active GitLab connection, sync and feedback send no request to GitLab.
