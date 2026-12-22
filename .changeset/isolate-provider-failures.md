---
"hephaestus": patch
---

A failing GitHub, GitLab, or Outline server no longer blocks requests to other servers. Each connection still observes its provider's rate limits.
Commit link correction also keeps an email in its queue while the provider cannot be reached, and asks again later.
