---
"hephaestus": patch
---

On a GitLab instance that is served under a path, such as `https://example.com/gitlab`, Hephaestus now asks the right address whether a removed project was public. Before, that check could stay without an answer.
