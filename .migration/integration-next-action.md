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
- `OTHER_CONNECTED`: this connection ended, and the workspace has another one of a tool that allows only one.
- `PROBLEM`: a problem stops the connection. `problem` says what ends it.
- `ERASING`: Hephaestus still erases the data of the connection that ended. After that, an admin can connect again.

`GET /workspaces/{workspaceSlug}/connections` gives the same two fields for each connection.

A workspace has no `providerType` now, because it can have connections of several tools.
Read `kind` of each connection in `GET /workspaces/{workspaceSlug}/connections`.

The sync status of a connection has no `syncIntervalSeconds` now.
Read `freshness` of the status, of a resource or of a count: `NEVER`, `UNKNOWN`, `FRESH`, `STALE` or `VERY_STALE`.
`STALE` starts after two intervals of the schedule, and `VERY_STALE` after six.
`UNKNOWN` means that the schedule has no regular interval.
