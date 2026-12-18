---
"hephaestus": patch
---

A practice whose result check failed or timed out on the host now stops as unavailable and stays open for another attempt. Before, it stopped as wrong format, which blamed the model's answer for a failure of the host.
