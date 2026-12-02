---
"hephaestus": patch
---

A GitHub sync that you stop after it has done all its work now ends as finished, as a GitLab sync does. It no longer shows as cancelled when nothing was skipped. A sync that you stop while it still has work to do ends as cancelled, and now skips the repository that it was waiting for during a rate limit pause.
