---
"hephaestus": patch
---

If a server stops while it rotates a GitLab token, or GitLab does not answer in time, the next check waits two minutes, because GitLab can still work on the rotation. It then asks GitLab whether the stored token still works. If GitLab refuses it, the workspace shows that it needs a new token. The time of the next try for a GitLab or Outline webhook also stays after a restart.
