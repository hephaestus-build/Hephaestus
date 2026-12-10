---
"hephaestus": minor
---

A team project join link now also admits a signed-in person who is not a member of the workspace yet: joining makes them a Member of the workspace and of the team in one step. In a workspace connected to a GitHub organization or a GitLab group, the member list comes from GitHub or GitLab, so only current members can join through the link. When an admin removes a person from the workspace or from a team project, the links that existed at that moment no longer let them back in; a new link does. A person who left by themselves can still join again through a live link.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. The migration creates the `team_join_block` table and changes no stored value; the release adds it to the person-data stores, and a server of the previous release fails a person-data request that names the new store. See *Stop every role before team project join links refuse removed people* in the migration guide.
