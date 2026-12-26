---
"hephaestus": minor
---

A workspace has one address: `/w/<short name>` on the host of your instance. The optional host name for each workspace, such as `acme.hephaestus.example.com`, is gone. It only redirected to that address.

**Operators:** remove `publicWorkspaceHosts` from your site values before the upgrade, also when it is `false`. The installer wrote it into each `site.yaml`, and the chart now refuses it. If it was on, links to the old host names stop working after the upgrade, unless you add a redirect of your own.
