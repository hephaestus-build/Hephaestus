---
"hephaestus": patch
---

If a server stops while it rotates a GitLab token, the next server no longer rotates the token blindly. It waits two minutes and then asks GitLab whether the stored token still works. If GitLab refuses it, the workspace shows that it needs a new token. The time of the next try for a GitLab or Outline webhook also stays after a restart.
