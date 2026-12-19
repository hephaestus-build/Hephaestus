---
"hephaestus": patch
---

Silent Mode now also holds a delivery check that was already under way. When Hephaestus checks whether an earlier comment reached GitHub or GitLab and Silent Mode turns on during that check, it stops before it reads the pull request or merge request back. That read can delete a leftover private draft. The check continues when Silent Mode is off.
