#### 🔴 Create GitHub workspaces only for github.com

- **When:** before the window
- **Action:** Find each program that sends `POST /workspaces` for a GitHub workspace with another `serverUrl` than `https://github.com`. Remove `serverUrl` or do not create that workspace. Do nothing if only the web app creates workspaces.

Hephaestus reads GitHub only from `https://github.com`. A request that names another GitHub server now gets 422 and creates nothing.

The request also gets 422 if GitHub refuses the token, or has no organization or person with the name in `accountLogin`.
It gets 502 if GitHub gives no answer. Then you can send it again.
A workspace that exists does not change.
