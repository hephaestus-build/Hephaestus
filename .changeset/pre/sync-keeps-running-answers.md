---
"hephaestus": patch
---

A sync no longer interrupts the answers that Hephaestus is writing. Before, every GitHub or GitLab sync stopped the running answers of the workspace, also when its repositories had not changed. The answer then started again, or ended with "Hephaestus could not finish this reply". A sync now stops them only if the workspace gains or loses a repository, or if a repository is no longer public.
