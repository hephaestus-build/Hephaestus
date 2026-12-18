---
"hephaestus": patch
---

The one-host k3s platform now runs Traefik v3.8.3 from Traefik chart 43.3.1. It is built with a version of the Go network package that fixes two known vulnerabilities. The installer of this release updates Traefik, and its pod restarts once. During that restart the host does not answer HTTP or HTTPS requests.
