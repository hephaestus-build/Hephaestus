#### 🔴 Update clients that read the provider of a failed event

- **When:** before the window
- **Action:** Accept both upper-case and lower-case provider names in clients that read the failed events of a workspace or of the instance.

The `provider` field now uses the integration name, for example `GITHUB`.
During an upgrade, an older server can still send `github`.
After all servers run the new release, clients can use only the upper-case names.
