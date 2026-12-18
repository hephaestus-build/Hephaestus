---
"hephaestus": patch
---

The one-host k3s platform now runs agent sandboxes on gVisor release 20261214.0. It fixes a Sentry crash when a file is created at the same moment as a synthetic file, and it sizes the default tmpfs limit of a sandbox from the sandbox's memory instead of the host's memory. The installer of this release replaces `runsc` and restarts k3s once.
