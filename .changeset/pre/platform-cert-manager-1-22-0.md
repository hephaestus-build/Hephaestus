---
"hephaestus": patch
---

The one-host k3s platform now runs cert-manager v1.22.0. The certificates of the platform keep their RSA keys and their key usages, so no certificate is issued again. The installer of this release updates cert-manager, and its pods restart once.
