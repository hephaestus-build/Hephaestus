---
"hephaestus": minor
---

When you create a workspace with a GitHub token through the API, Hephaestus now asks GitHub about the token first. If GitHub refuses the token, or has no organization or person with that name, the answer says so and nothing is created. Before, the workspace was created and its first sync failed.

The workspace also keeps the type of account that GitHub reports. A person's workspace is no longer stored as an organization because the request said so.

**Operators:** The API no longer creates a GitHub workspace for a server other than `https://github.com`. Hephaestus never read work from such a server. A workspace that already names one does not change.
