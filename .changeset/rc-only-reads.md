---
"hephaestus": patch
---

A review command event from a pull request or merge request comment no longer carries a note field. No listener has read it since 1.0.0-rc.16. A review in a model call pool now runs with the session limit that its claim reserved, and it refuses to prepare without one; only a claim of 1.0.0-rc.23 or earlier lacked it. These changes need no stopped upgrade of their own. Follow the migration guide of each release that you cross.
