#### 🔴 Update API callers that create a workspace or read its providers

- **When:** at the upgrade
- **Action:** Change each program that calls `POST /workspaces` or `GET /workspaces/providers`. Do nothing if only the web app uses these addresses.

To create a workspace, send only `workspaceSlug` and `displayName` to `POST /workspaces`. A request with another field gets a 400.
Then connect the GitLab group with `POST /workspaces/{workspaceSlug}/connections`:

| Before, in `POST /workspaces`     | After, in `POST /workspaces/{workspaceSlug}/connections` |
| --------------------------------- | -------------------------------------------------------- |
| `kind: "GITLAB"`                  | `kind: "GITLAB"`                                         |
| `accountLogin`                    | `groupPath`                                              |
| `personalAccessToken`             | `accessToken`                                            |
| `serverUrl`, `repositorySelection`, `selectedProjectIds` | The same names                    |

The people of the group join only after a workspace admin allows it for this connection.
For GitHub, connect the GitHub App. A new connection cannot use a GitHub token.

`GET /tools` replaces `GET /workspaces/providers`:

| Before                      | After                                                        |
| --------------------------- | ------------------------------------------------------------ |
| `github.appInstallationUrl` | `setupUrl` of the entry in `available` with `kind: "GITHUB"` |
| `gitlab.defaultServerUrl`   | `setupUrl` of the entry in `available` with `kind: "GITLAB"` |

A code host that is not available is not in the list.
