#### 🔴 Update API callers that connect an integration

- **When:** before the window
- **Action:** Update each program that sends `POST /workspaces/{workspaceSlug}/connections`, or that reads `config` from `GET /workspaces/{workspaceSlug}/connections/{id}`. Do nothing if only the web app uses these addresses.

The request names its fields for each kind. The `userInput` map is gone.

| Kind | Before | After |
| --- | --- | --- |
| `GITLAB` | `userInput.personalAccessToken` | `personalAccessToken` |
| `OUTLINE` | `userInput.server_url`, `userInput.token` | `serverUrl`, `token` |
| `GITHUB`, `SLACK` | `userInput` empty or absent | Only `kind` |

The answer has new fields:

| Before | After |
| --- | --- |
| `type: "LINKED"`, `connectionId` | `connection`, with its `id` and `state` |
| `type: "REDIRECT"`, `vendorUrl` | `nextAction`, with `type: "REDIRECT"`, `url` and `expiresAt`, and no `connection` |

A new connection answers with 201 and a `Location` header. A reconnect and a next action answer with 200.
`GET /workspaces/{workspaceSlug}/connections/{id}` no longer has `config`, the stored configuration.

The operation ID in the API specification changes from `initiate` to `createConnection`. A generated client gets a new method name.
