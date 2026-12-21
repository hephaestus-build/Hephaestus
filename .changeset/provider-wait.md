---
"hephaestus": patch
---

When GitHub or GitLab limits its rate and names the end of the limit, Hephaestus makes no attempt for a waiting provider event before that time. Before, it retried at least every five minutes, so a second or restarted server could ask the provider too early.

If the limit outlasts the retry window of 6 hours, the event becomes a dead letter at once, with the reason `provider-limit`. A replay also waits for the limit, and the dead-letter API shows its end as `earliestRetryAt`.
