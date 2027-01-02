---
"hephaestus": minor
---

The API no longer has a second address for the same work and the same people. These addresses below `/api/workspaces/{workspaceSlug}` are gone:

- the issues, pull requests, merge requests and insights under `/work/github` and `/work/gitlab`. Use `/work/items`, `/work/items/{itemId}` and `/work/counts`.
- the people of one GitHub repository, GitLab project, Outline collection, Outline group or Slack channel, the list of Outline groups, and `/work/outline/memberships` and `/work/slack/memberships`
- `/people/me`. Use `/people/{personKey}`.
- `/connections/setups`. Start the connection again instead.
- `/connections/{connectionId}/sync/resources`. Use `/connections/{connectionId}/sync` and the list of repositories, projects, collections or channels of the connection.
- `/host/previews`

No page of Hephaestus and no Figma plugin used them.
