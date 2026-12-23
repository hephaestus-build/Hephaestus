---
"hephaestus": patch
---

After GitLab limits the requests of a token, GraphQL calls and REST calls with this token wait together until the time that GitLab named. The connection page then shows this time.
Feedback now waits only if GitLab has fewer requests left than the feedback needs.
When Hephaestus renews a GitLab token during a sync, the sync continues with the new token.
