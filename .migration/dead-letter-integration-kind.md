#### 🔴 Update clients that read the provider of a dead letter

- **When:** before the window
- **Action:** Accept both upper-case and lower-case provider names in clients of the workspace and instance dead letter APIs.

The `provider` field now uses the integration name, for example `GITHUB`.
During an upgrade, an older server can still send `github`.
After all servers run the new release, clients can use only the upper-case names.
