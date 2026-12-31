#### 🔴 Update API callers that list or choose repositories

- **When:** before the window
- **Action:** Update each program that calls an address under `/workspaces/{workspaceSlug}/repositories`. Do nothing if only the web app uses these addresses.

The new addresses start with `/workspaces/{workspaceSlug}/connections/{connectionId}`.
They name a repository or a project by `nativeId`, its ID in GitHub or GitLab.

| Before | GitHub | GitLab |
| --- | --- | --- |
| `GET /repositories` | `GET …/repositories` | `GET …/projects` |
| `POST /repositories?nameWithOwner=` | `POST …/repositories` with `repositories`, each with `nativeId` and `name` | `POST …/projects` with `projects`, each with `nativeId` and `path` |
| `DELETE /repositories?nameWithOwner=` | `DELETE …/repositories/{nativeId}?version=` | `PATCH …/projects/{nativeId}` with `paused: true` |
| `GET /repositories/stopped` | None | `GET …/projects`, the rows with `state: "paused"` |
| `DELETE /repositories/stopped/{repositoryItemId}?stopReceipt=` | None | `DELETE …/projects/{nativeId}?version=` |
| `GET /repositories/selection` | None | `newProjects` in `GET …/projects` |
| `PATCH /repositories/selection` | None | `PATCH …/projects` with `newProjects` |

`version` is a field of each row in the list.
`newProjects: true` replaces `ALL`, and `newProjects: false` replaces `SELECTED`.
Only an admin of the workspace can use these addresses.
A member finds what they can open under `/workspaces/{workspaceSlug}/work/github/repositories` and `/workspaces/{workspaceSlug}/work/gitlab/projects`.
