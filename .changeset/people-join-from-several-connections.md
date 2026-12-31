---
"hephaestus": minor
---

A workspace admin can choose for each GitHub or GitLab connection whether its people can join the workspace, and sees how many people would join. A person stays a member while one of these connections or an invitation link holds the membership. The choice is off for every connection that is added later. Invitation links now also work in a workspace that gets its members from a connection.

**Operators:** The upgrade keeps the connection that supplies the members today. It deletes the invitation links that this connection had blocked, and a workspace admin can create a new one. From now on, a disconnect ends the memberships that only that connection gave. The migration guide has the details.
