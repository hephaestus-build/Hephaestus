---
"hephaestus": patch
---

The chart's monitoring stack runs Alertmanager v0.35.1, which fixes a known vulnerability in its compression library. If your `alertmanager.yml` configures `eventrecorder` outputs, give each output a `name`: Alertmanager v0.35 refuses to load an output without one.
