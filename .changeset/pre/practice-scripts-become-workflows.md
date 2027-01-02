---
"hephaestus": minor
---

Workflows replace practice scripts. A practice from the catalog whose script nobody changed gets a new version with the workflow that this release ships for it, also if the script came from an earlier release. Its other text stays the same, and earlier observations stay comparable. A practice stops if its script is its own or was changed, or if this release ships no workflow for it. While the catalog has a script that an instance admin wrote, a copy of that practice with an older shipped script also stops. The upgrade guide names a changed script that the upgrade cannot recognize. If the catalog still offers the practice, an admin can reset it to the catalog's version in Practice setup and resume it. Older versions with a script stay readable, but nobody can use them again. Hephaestus refuses a script when a person or an MCP client saves a practice, and it does not offer a catalog practice that still has one.

If you write workflow packages, use `defineWorkflow`: the function `definePracticeScript` is gone. The function `issueReferences` now always needs the work as its second argument.

**Operators:** Rehearse the migration on a copy. It stops before the first change if the stored text of a practice is damaged. After the upgrade, ask workspace admins to look for stopped practices.
