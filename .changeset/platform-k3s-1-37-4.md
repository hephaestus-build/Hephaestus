---
"hephaestus": patch
---

The one-host k3s platform now pins k3s v1.37.4+k3s1. Its k3s binary is built with a Go release that fixes known vulnerabilities in the Go standard library, and it bundles newer Helm controller and local-path provisioner images. The installer of the next release upgrades k3s and restarts it once.
