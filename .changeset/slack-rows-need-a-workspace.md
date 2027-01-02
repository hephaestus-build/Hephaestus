---
"hephaestus": patch
---

The database now refuses a read or a change of stored Slack records when a server step names no workspace. Before, such a step found no records and reported success, so a retention run, an export or an erasure could look complete while it had done nothing.
