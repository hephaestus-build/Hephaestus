---
"hephaestus": patch
---

When GitHub or GitLab gives a retry time, Hephaestus waits up to 24 hours for that time. A restart or a second server keeps the wait.

If the wait reaches the end of the 6-hour retry window, the event becomes a failed event at once. A replay keeps the wait. The API for failed events shows the earliest retry time in `earliestRetryAt`.
