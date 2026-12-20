---
"hephaestus": patch
---

When GitLab reports a server error or a timeout while Hephaestus reads users or team membership, the event now waits for GitLab to recover.
If a provider stays unavailable for 6 hours, the next failed read makes the event a dead letter.
After the provider recovers, you can replay the event from the dead-letter list.
