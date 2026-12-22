#### 🔴 Update API callers that read the problem of a connection

- **When:** before the window
- **Action:** Update each program that reads one of the fields below from `GET /workspaces/{workspaceSlug}/connections`, `GET /workspaces/{workspaceSlug}/connections/{id}` or `GET /workspaces/{workspaceSlug}/connections/catalog`. Do nothing if only the web app uses these addresses.

`problem` holds the one problem that an admin acts on first. It is absent when nothing is wrong, and for a connection that is not active.
When several problems apply at the same time, the next one appears after the first one ends.
It has a `type`, an `action` and, when Hephaestus recorded it, the time `since`.

| Before | After |
| --- | --- |
| `credentialsUnreadableSince` | `problem.type: "CREDENTIAL_UNREADABLE"`, with the time in `problem.since` |
| `attentionProblem: "PROVIDER_SUSPENDED"` | `problem.type: "PROVIDER_SUSPENDED"` |
| `attentionProblem: "CREDENTIAL_REVOKED"` | `problem.type: "CREDENTIAL_REFUSED"` |
| `attentionProblem: "CREDENTIAL_EXPIRING"` | `problem.type: "CREDENTIAL_EXPIRING"` |
| `attentionProblem: "WEBHOOK_UNAVAILABLE"` | `problem.type: "WEBHOOK_UNAVAILABLE"` |
| `webhookFailure: "CONNECTION_ERROR"` | `problem.type: "WEBHOOK_CONNECTION_ERROR"` |
| `webhookFailure: "HTTP_ERROR"` | `problem.type: "WEBHOOK_HTTP_ERROR"` |

An active connection with a problem now has the health `DEGRADED`, or `FAILED` when its last sync failed.
A problem that Hephaestus stored before the upgrade has no `since`.
