---
"hephaestus": patch
---

The chart's monitoring stack runs the minimal builds of VictoriaMetrics and vmalert v1.156.0, which hold only the program and its CA certificates. They carry no operating system packages, so an OpenSSL or Alpine advisory no longer applies to them.
