---
"hephaestus": patch
---

GitLab sync no longer removes a stored label or milestone when GitLab lists an entry without its name. A label or milestone list that does not end is now reported as an incomplete sync, and the next sync reads it again.
