---
"hephaestus": patch
---

Hephaestus replaces a GitLab group webhook when, for example, the routing secret changed. If GitLab does not answer, Hephaestus now tries again after 5 minutes, and then at least once an hour. Before, it tried again after 6 hours. The old webhook stays in use until the new one exists.
