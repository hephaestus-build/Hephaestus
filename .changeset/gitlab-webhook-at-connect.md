---
"hephaestus": patch
---

Hephaestus now registers the GitLab webhook as soon as a workspace connects, also when the first list of projects is not complete. On a GitLab without group webhooks, a project gets or loses its webhook within about 5 minutes after Hephaestus starts or stops to monitor it. Before, the first waited for a complete list, and the second for a sync. A sync no longer warns about the webhook. If GitLab refuses every webhook, the GitLab page of the workspace says so, now also when GitLab rejects only the creation. If the group has no webhook and GitLab refuses the webhooks of only some projects, the page now says how many, names up to three of these projects, and says what to do. Workspace admins also get an email about it. If a list of projects is not complete, a sync now monitors the projects that it found.
