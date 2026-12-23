---
"hephaestus": patch
---

After GitLab limits the requests of a token, GraphQL calls and REST calls with this token wait together until the time that GitLab named. The connection page then shows this time.
Feedback goes out as long as GitLab accepts requests. Before, Hephaestus held it back when only a few requests were left.
When Hephaestus renews a GitLab token during a sync, the sync continues with the new token.
