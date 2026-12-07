---
"hephaestus": patch
---

Person erasure no longer leaves a purged personal workspace named after the person's login. When a login was itself `erased-<id>`, in any case or written as GitLab writes it, the workspace kept that login as its new name. It now takes the next free `erased-<id>-<n>` name.
