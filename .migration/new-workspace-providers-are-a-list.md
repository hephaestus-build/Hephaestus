#### 🔴 Update API callers that read the providers of a new workspace

- **When:** before the window
- **Action:** Make each program that reads `GET /workspaces/providers` accept the old and the new answer. Do nothing if only the web app uses this address.

The answer has one list in place of a field for each provider. A provider that is not available is not in the list.
Until the upgrade, the server sends the old answer.
After all servers run the new release, a program can read only the new one.

| Before                      | After                                                        |
| --------------------------- | ------------------------------------------------------------ |
| `github.appInstallationUrl` | `setupUrl` of the entry in `available` with `kind: "GITHUB"` |
| `gitlab.defaultServerUrl`   | `setupUrl` of the entry in `available` with `kind: "GITLAB"` |
