---
"hephaestus": minor
---

Moving between workspaces, instance administration, settings and product feedback no longer reloads the page, because the signed-in app now runs only on your instance's own address. With workspace subdomains, now called public workspace hosts, `<short name>.<host>` redirects to `<host>/w/<short name>`.

**Operators:** if `site.yaml` sets `workspaceSubdomains`, replace it with `publicWorkspaceHosts` before the upgrade. The endpoint `GET /api/auth/csrf` is removed; read the CSRF cookie instead.
