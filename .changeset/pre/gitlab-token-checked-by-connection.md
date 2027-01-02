---
"hephaestus": patch
---

Hephaestus now checks the token of a GitLab workspace every 6 hours. Before, it checked once a day, and when the workspace connected or the server started. It also asks about a refused token every 5 minutes. Thus, the problem ends soon after GitLab accepts the token again, and the next sync runs.
