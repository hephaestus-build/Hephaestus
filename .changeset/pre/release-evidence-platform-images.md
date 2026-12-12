---
"hephaestus": patch
---

The release evidence now also covers the platform images that the one-host installer runs: k3s and the images it starts, Traefik, cert-manager and the agent-sandbox controller. Each is scanned when the release is published, for both architectures, and a release that one of them would fail is not published. The evidence lists them in `platform-images.json`.
