---
---

Only the internal contracts between the server modules change. Workspace activation, setup and repository sync read the
same connection status as before. The log line for a workspace that activation skips because its GitLab token is missing
now reads `reason=patModeWithoutToken` with `kind=GITLAB`, as for GitHub. It no longer reads
`reason=gitlabPatModeWithoutToken`.
