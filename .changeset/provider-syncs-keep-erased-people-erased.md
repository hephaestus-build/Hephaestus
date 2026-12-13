---
"hephaestus": patch
---

A GitHub or GitLab sync no longer stores an erased person's login, profile, or organization, team or repository memberships again after their erasure completes. A sync that lists an erased person leaves them out and still applies everyone else's access. A disabled identity no longer stops a membership sync: it keeps its current workspace access.

The upgrade corrects existing data once. It copies each person erasure to every other provider entry of the same type for the same server, for example a GitHub server that is registered twice. For each erased person's GitHub or GitLab profile, it replaces the stored login with `erased:<id>`, clears the name, email, avatar and profile link, and deletes the organization, team and repository memberships that an earlier sync stored again. The memberships of an erasure that is still running or stopped stay: that erasure deletes them itself. These changes cannot be rolled back: to go back, restore the backup that you took before the upgrade. If a provider entry has no server URL, or another profile of the same provider already holds the login `erased:<id>` of an erased person (in any letter case), the upgrade stops before that correction and changes nothing in it; report the message to the maintainers.

The token in `GITLAB_PAT` must now belong to a user that GitLab returns from `/api/v4/user`: when that lookup fails, the default GitLab workspace is no longer set up from the group in `GITLAB_GROUP_PATH`.
