---
"hephaestus": patch
---

Each GitLab webhook that Hephaestus registers now has its own identity, and Hephaestus stores each webhook separately. After the update, Hephaestus replaces the existing GitLab webhooks by itself, within about one minute after the server starts. Until then it refuses their deliveries, and GitLab does not send them again. When the new webhooks exist, Hephaestus starts a sync by itself to read the current work in GitLab. A GitLab event that waited in the inbox during the update stays there as a failed event instead of being handled. You do not have to change anything in GitLab.
