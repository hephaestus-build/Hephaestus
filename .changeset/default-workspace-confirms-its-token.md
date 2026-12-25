---
"hephaestus": patch
---

When a new instance creates its default workspace from the configured token, Hephaestus now always asks GitHub or GitLab about the token first. If the token is refused, the log says why and no workspace is created. The next start tries again. Before, a GitHub token could be stored without this check when its owner was already known.

The default GitLab workspace now accepts only the GitLab server of the instance, as every other GitLab workspace does.
