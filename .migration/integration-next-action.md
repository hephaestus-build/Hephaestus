#### 🔴 Update API callers that read whether an integration is connected

- **When:** before the window
- **Action:** Update each program that reads one of the fields below. Do nothing if only the web app uses these addresses.

`GET /workspaces/{workspaceSlug}/connections/catalog` gives `nextAction` instead of `connected` and `connectable`.

| Before | After |
| --- | --- |
| `connected: true` | `connectionState: "ACTIVE"` |
| `connectable: false` | `nextAction: "NONE"` with `noActionReason: "NOT_ENABLED"`, if the integration is not connected |

`nextAction` is `CONNECT`, `RECONNECT`, `SYNC` or `NONE`. With `NONE`, `noActionReason` says why:

- `NOT_ENABLED`: this instance does not offer the integration.
- `CHOSEN_WITH_WORKSPACE`: an admin chooses GitHub or GitLab when they create the workspace.
- `PROBLEM`: a problem stops the connection. `problem` says what ends it.
- `ERASING`: Hephaestus still erases the data of the connection that ended. After that, an admin can connect again.

The sync status of a connection has no `syncIntervalSeconds` now.
Read `freshness` of the status, of a resource or of a count: `NEVER`, `UNKNOWN`, `FRESH`, `STALE` or `VERY_STALE`.
`STALE` starts after two intervals of the schedule, and `VERY_STALE` after six.
`UNKNOWN` means that the schedule has no regular interval.
