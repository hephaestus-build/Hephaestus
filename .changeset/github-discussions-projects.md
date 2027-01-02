---
"hephaestus": minor
---

Hephaestus can now read GitHub Discussions and the public Projects of an organization.
Reviews and conversations can read a discussion with its answers, and the Projects that plan an issue or a pull request.

**Operators of an existing GitHub App:** the App asks for more access. Do these steps on GitHub:

1. In the settings of the App, give read access to the repository permission **Discussions** and the organization permission **Projects**.
2. Subscribe the App to the events `discussion`, `discussion_comment`, `projects_v2`, `projects_v2_item` and `projects_v2_status_update`.
3. Ask the owner of each installation to approve the new access.

Until an owner approves, Discussions and Projects stay empty for that installation. All other syncs continue, and the sync names the access that is missing.
After the approval, the next sync reads them. A personal account has no Projects in Hephaestus.
A workspace that uses a fine-grained token needs the same two permissions on the token. A classic token needs the scope `read:project`.

If someone uninstalls the App, Hephaestus deletes its copies of Discussions and Projects at once.
If the workspace closes, it keeps its other data.
