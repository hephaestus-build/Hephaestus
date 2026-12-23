#### 🔴 Update API callers that read the providers of a new workspace

- **When:** before the window
- **Action:** Update each program that reads `GET /workspaces/providers`. Do nothing if only the web app uses this address.

The answer has one list in place of a field for each provider. A provider that is not available is not in the list.

| Before                      | After                                                        |
| --------------------------- | ------------------------------------------------------------ |
| `github.appInstallationUrl` | `setupUrl` of the entry in `available` with `kind: "GITHUB"` |
| `gitlab.defaultServerUrl`   | `setupUrl` of the entry in `available` with `kind: "GITLAB"` |
