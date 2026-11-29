#### 🔴 Replace `workspaceSubdomains` with `publicWorkspaceHosts`

- **When:** before the window
- **Action:** In `site.yaml`, replace `workspaceSubdomains` with `publicWorkspaceHosts.enabled: true` to keep the workspace host names, or remove it.

| Where | Before | After |
| --- | --- | --- |
| Site values | `workspaceSubdomains.enabled` | `publicWorkspaceHosts.enabled` |
| Installer option | `--workspace-subdomains` | `--public-workspace-hosts` |

The signed-in web app and the API now run only on `host`. The chart refuses the old value, and the new one is off by default.

- With the switch on, keep the wildcard DNS record, the DNS API token and the certificate. A read of `<short name>.<host>/<path>`, including links in earlier email, Slack messages and provider comments, redirects to `<host>/w/<short name>/<path>`.
- With the switch off, those links no longer reach Hephaestus. Remove the wildcard DNS record, the DNS API token and the certificate.
- The browser extension no longer turns a workspace host into the instance address. A person enters the address of the instance.
- Sessions do not change. A tab that is still open on a workspace host stops working; its next load follows the redirect.
- `GET /api/auth/csrf` is removed. A script that used it reads the cookie `__Host-XSRF-TOKEN` and sends its value in the header `X-XSRF-TOKEN`.
