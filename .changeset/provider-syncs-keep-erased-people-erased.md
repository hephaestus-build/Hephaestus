---
"hephaestus": patch
---

A GitHub or GitLab sync no longer stores an erased person's login, profile, or organization, team or repository memberships again after their erasure completes. A sync that lists an erased person leaves them out and still applies everyone else's access. A disabled identity no longer stops a membership sync: it keeps its current workspace access. The upgrade removes profiles and memberships of erased people that an earlier sync stored again. The token in `GITLAB_PAT` must now belong to a user that GitLab returns from `/api/v4/user`: when that lookup fails, the default GitLab workspace is no longer set up from the group in `GITLAB_GROUP_PATH`.
