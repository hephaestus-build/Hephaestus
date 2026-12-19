---
"hephaestus": patch
---

The one-host k3s platform now runs cert-manager v1.21.4. It is built with a Go release that fixes known vulnerabilities in the Go standard library and its network package. The installer of this release updates cert-manager, and its pods restart once.
