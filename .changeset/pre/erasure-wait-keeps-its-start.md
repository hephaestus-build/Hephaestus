---
"hephaestus": patch
---

An erasure that waits for Slack now keeps the time its wait started when one pass fails for a temporary reason. `HephaestusPersonErasureStuck` and the oldest-wait gauge then fire at the first wait's deadline, not up to about 20 hours later.
